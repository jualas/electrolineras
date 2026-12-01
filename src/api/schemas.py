from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field

from models.station import Station


class Pagination(BaseModel):
    total: int
    limit: int
    offset: int
    has_more: bool


class StationListResponse(BaseModel):
    stations: list[Station]
    pagination: Pagination


class GeoJSONStationCollection(BaseModel):
    type: Literal["FeatureCollection"] = "FeatureCollection"
    features: list[dict[str, Any]]
    pagination: Pagination


class CountryStats(BaseModel):
    country: str
    count: int
    max_kw: float | None = None


class PowerBandStats(BaseModel):
    country: str
    total: int
    slow_ac: int
    ac_fast: int
    dc_fast: int
    hpc: int
    ultra_fast: int


class MetaStatsResponse(BaseModel):
    total_stations: int
    by_country: list[CountryStats]
    by_power_band: list[PowerBandStats]


class OperatorCount(BaseModel):
    operator: str
    count: int


class MetaOperatorsResponse(BaseModel):
    operators: list[OperatorCount]
    country: str | None = None
    limit: int


class MetaOcmResponse(BaseModel):
    configured: bool
    stations_with_ratings: int
    last_sync_status: str | None = None
    last_sync_finished_at: str | None = None
    last_sync_enriched: int | None = None


class GeocodeResultItem(BaseModel):
    lat: float
    lon: float
    label: str


class RouteEndpoint(BaseModel):
    lat: float
    lon: float


class AlongRouteStationResult(BaseModel):
    station: Station
    deviation_km: float
    route_distance_km: float
    extra_minutes: float
    wrong_side: bool


RoutePreference = Literal["fastest", "shortest", "conventional", "eco"]


class AlongRouteResponse(BaseModel):
    origin: RouteEndpoint
    destination: RouteEndpoint
    corridor_km: float
    behind_margin_km: float
    geodesic_distance_km: float | None = None
    route_distance_km: float
    route_duration_minutes: float
    route_shortest_distance_km: float | None = None
    route_fastest_distance_km: float | None = None
    route_conventional_distance_km: float | None = None
    route_conventional_duration_minutes: float | None = None
    route_eco_distance_km: float | None = None
    route_eco_duration_minutes: float | None = None
    shortest_excess_km: float | None = None
    route_variants_approximate: bool = False
    route_geometry: dict[str, Any] | None = None
    route_shortest_geometry: dict[str, Any] | None = None
    route_fastest_geometry: dict[str, Any] | None = None
    route_conventional_geometry: dict[str, Any] | None = None
    route_eco_geometry: dict[str, Any] | None = None
    route_preference: RoutePreference = "fastest"
    avoid_highways: bool = True
    results: list[AlongRouteStationResult]
    candidates_in_bbox: int


ChargingClassification = Literal["safe", "adjusted", "critical", "unreachable"]
ReliabilityLevel = Literal["high", "medium", "low"]


class StationReliabilityResponse(BaseModel):
    station_id: str
    level: ReliabilityLevel
    score: int
    summary: str
    warnings: list[str] = Field(default_factory=list)
    connector_count: int = 0
    single_connector: bool = False
    isolation_radius_km: float = 50.0
    isolated_area: bool = False
    backup_stations_in_radius: int = 0
    backup_station_km: float | None = None
    backup_station_label: str | None = None
    reve_status: str | None = None
    reve_updated_at: datetime | None = None
    reve_age_minutes: float | None = None
    google_checked: bool = False
    google_matched: bool = False
    google_status: str | None = None
    google_available_count: int | None = None
    google_out_of_service_count: int | None = None
    google_total_connectors: int | None = None
    google_last_update: str | None = None
    google_rating: float | None = None
    google_rating_count: int | None = None
    google_maps_uri: str | None = None


class VehicleEnergyInput(BaseModel):
    soc_percent: float
    usable_capacity_kwh: float
    consumption_wh_per_km: float
    terrain_factor: float = 1.0
    reserve_soc_percent: float = 10.0
    vehicle_preset_id: str | None = None
    max_charge_power_kw: float = 100.0
    min_destination_soc_pct: float = 10.0
    min_stop_arrival_soc_pct: float = 10.0
    max_charge_soc_pct: float = 80.0
    consumption_kwh_per_100km: float | None = None


class ChargingPlanStopResult(BaseModel):
    station: Station
    deviation_km: float
    route_distance_km: float
    extra_minutes: float
    wrong_side: bool
    distance_from_origin_km: float
    soc_arrival_pct: float
    classification: ChargingClassification


class PlannedStopAlternativeResult(BaseModel):
    station: Station
    distance_from_stop_km: float


class PlannedRouteStopResult(BaseModel):
    order: int
    station: Station
    deviation_km: float
    route_distance_km: float
    extra_minutes: float
    wrong_side: bool
    distance_from_origin_km: float
    leg_distance_km: float
    leg_driving_minutes: float = 0.0
    cumulative_arrival_minutes: float | None = None
    cumulative_departure_minutes: float | None = None
    trip_leg: Literal["outbound", "return"] | None = None
    soc_arrival_pct: float
    soc_departure_pct: float
    charge_minutes: float
    classification: ChargingClassification
    leg_energy_kwh: float | None = None
    recommended_charge_from_pct: float | None = None
    recommended_charge_to_pct: float | None = None
    effective_charge_power_kw: float | None = None
    estimated_charge_cost_eur: float | None = None
    operator: str | None = None
    reliability: StationReliabilityResponse | None = None
    alternatives: list[PlannedStopAlternativeResult] = Field(default_factory=list)


class RouteTripSummaryResult(BaseModel):
    total_duration_minutes: float
    driving_duration_minutes: float
    total_charge_minutes: float
    total_energy_kwh: float
    estimated_charge_cost_eur: float | None = None
    projected_destination_soc_pct: float | None = None
    stop_count: int


class ChargingPlanStrategyResult(BaseModel):
    id: str
    label: str
    station_id: str | None
    soc_arrival_pct: float | None
    classification: ChargingClassification | None
    summary: str


class DestinationChargingBandsResult(BaseModel):
    ac_slow: int
    ac_slow_surface: int = 0
    ac_slow_parking: int = 0
    ac_fast: int
    dc_fast: int
    hpc: int
    total: int
    best_max_kw: float
    nearest_km: float | None = None


class DestinationChargerOption(BaseModel):
    station_id: str
    label: str
    operator: str | None = None
    max_power_kw: float
    distance_km: float
    lat: float
    lon: float
    power_band: str
    dynamic_status: str | None = None
    dynamic_updated_at: datetime | None = None
    access_class: str | None = None
    is_indoor_parking: bool = False
    is_supermarket: bool = False
    access_warning: str | None = None


class DestinationStayAdviceResult(BaseModel):
    radius_km: float
    local_mobility_km: float
    local_soc_needed_pct: float
    recommended_soc_at_arrival_pct: float
    minimum_soc_at_arrival_pct: float
    projected_soc_at_arrival_pct: float | None = None
    arrival_gap_pct: float | None = None
    bands: DestinationChargingBandsResult
    infrastructure_level: str
    charge_time_hint: str
    summary: str
    warnings: list[str] = Field(default_factory=list)
    nearest_chargers: list[DestinationChargerOption] = Field(default_factory=list)
    fast_backup_radius_km: float = 50.0
    fast_backup_min_soc_pct: float | None = None
    fast_backup_charger: DestinationChargerOption | None = None
    reset_applied: bool = False
    departure_soc_pct: float | None = None
    outbound_distance_km: float | None = None
    outbound_duration_minutes: float | None = None
    return_distance_km: float | None = None
    return_duration_minutes: float | None = None


class ChargingPlanResponse(BaseModel):
    mode: Literal["route", "emergency"]
    vehicle: VehicleEnergyInput
    range_km: float
    charging_reach_km: float
    origin: RouteEndpoint
    destination: RouteEndpoint | None = None
    corridor_km: float | None = None
    geodesic_distance_km: float | None = None
    route_distance_km: float | None = None
    route_duration_minutes: float | None = None
    route_shortest_distance_km: float | None = None
    route_fastest_distance_km: float | None = None
    route_conventional_distance_km: float | None = None
    route_conventional_duration_minutes: float | None = None
    route_eco_distance_km: float | None = None
    route_eco_duration_minutes: float | None = None
    route_shortest_duration_minutes: float | None = None
    route_fastest_duration_minutes: float | None = None
    shortest_excess_km: float | None = None
    route_variants_approximate: bool = False
    exclude_slow_chargers: bool = False
    soc_at_destination_pct: float | None = None
    reachable_without_stop: bool
    route_geometry: dict[str, Any] | None = None
    route_shortest_geometry: dict[str, Any] | None = None
    route_fastest_geometry: dict[str, Any] | None = None
    route_conventional_geometry: dict[str, Any] | None = None
    route_eco_geometry: dict[str, Any] | None = None
    preview_route_geometry: dict[str, Any] | None = None
    route_preference: RoutePreference | None = None
    avoid_highways: bool = True
    preferred_operators: list[str] = Field(default_factory=list)
    max_price_eur_kwh: float | None = None
    stops: list[ChargingPlanStopResult]
    origin_stops: list[ChargingPlanStopResult] = Field(default_factory=list)
    planned_stops: list[PlannedRouteStopResult] = Field(default_factory=list)
    projected_soc_at_destination_with_plan: float | None = None
    route_trip_summary: RouteTripSummaryResult | None = None
    strategies: list[ChargingPlanStrategyResult]
    warnings: list[str]
    candidates_in_bbox: int
    destination_stay: DestinationStayAdviceResult | None = None


class VehicleTelemetryResult(BaseModel):
    car_id: int
    display_name: str | None = None
    state: str | None = None
    lat: float
    lon: float
    battery_level_pct: float
    usable_battery_level_pct: float | None = None
    est_battery_range_km: float | None = None
    rated_battery_range_km: float | None = None
    ideal_battery_range_km: float | None = None
    model: str | None = None
    trim_badging: str | None = None
    car_model_label: str | None = None
    version: str | None = None
    charging_state: str | None = None
    inside_temp_c: float | None = None
    outside_temp_c: float | None = None
    odometer_km: float | None = None
    efficiency_kwh_per_km: float | None = None
    source: str = "teslamateapi"


TelemetryPushSource = Literal["android_car", "obd2", "home_assistant", "custom"]


class VehicleTelemetryIngestRequest(BaseModel):
    """Telemetría enviada desde la app Android Auto / AAOS, OBD-II BLE o Home Assistant."""

    lat: float = Field(ge=-90.0, le=90.0)
    lon: float = Field(ge=-180.0, le=180.0)
    battery_level_pct: float = Field(ge=0.0, le=100.0)
    usable_battery_level_pct: float | None = Field(default=None, ge=0.0, le=100.0)
    est_battery_range_km: float | None = Field(default=None, ge=0.0, le=2000.0)
    rated_battery_range_km: float | None = Field(default=None, ge=0.0, le=2000.0)
    charging_state: str | None = Field(default=None, max_length=64)
    state: str | None = Field(default=None, max_length=64)
    display_name: str | None = Field(default=None, max_length=120)
    car_model_label: str | None = Field(default=None, max_length=120)
    outside_temp_c: float | None = Field(default=None, ge=-60.0, le=80.0)
    odometer_km: float | None = Field(default=None, ge=0.0)
    efficiency_kwh_per_km: float | None = Field(default=None, gt=0.0, le=2.0)
    car_id: int = Field(default=1, ge=1)
    source: TelemetryPushSource = "android_car"


class TripAdviceResponse(BaseModel):
    """Respuesta enriquecida para agentes (Dify / Cursor CLI)."""

    plan: ChargingPlanResponse
    agent_summary: str
    agent_bullets: list[str] = Field(default_factory=list)
    vehicle: VehicleTelemetryResult | None = None
    live_soc_percent: float | None = None
    departure_soc_percent: float | None = Field(
        default=None,
        description="SOC usado en el plan (simulación de carga previa si difiere del vivo)",
    )


class TripGuideContext(BaseModel):
    """Contexto estructurado de la guía de viaje (no inventar SOC/estaciones)."""

    destination_label: str | None = None
    cultural_poi_enabled: bool = False
    user_note: str | None = None
    poi_hints: list[str] = Field(default_factory=list)
    nearest_destination_chargers: list[DestinationChargerOption] = Field(default_factory=list)
    charging_while_visiting_hint: str | None = None
    vehicle_snapshot: dict[str, Any] = Field(default_factory=dict)
    plan_snapshot: dict[str, Any] = Field(default_factory=dict)


class TripGuideResponse(TripAdviceResponse):
    guide_text: str
    guide_source: Literal["deterministic"]
    context: TripGuideContext


class TripChatMessage(BaseModel):
    role: Literal["user", "assistant"]
    content: str = Field(max_length=4000)


class TripChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=2000)
    history: list[TripChatMessage] = Field(default_factory=list, max_length=20)
    plan_snapshot: dict[str, Any] | None = None
    allow_llm: bool = True


class TripChatResponse(BaseModel):
    reply: str
    reply_source: Literal["deterministic", "llm", "fallback"]
    intent_id: str | None = None
    needs_replan: bool = False
    overrides: dict[str, Any] = Field(default_factory=dict)
    chips: list[dict[str, str]] = Field(default_factory=list)


class HomeLocationResult(BaseModel):
    """Ubicación de casa del usuario (solo API privado; no se incluye en el frontend público)."""

    label: str
    lat: float
    lon: float


class PrivateStackStatusResult(BaseModel):
    private_stack_enabled: bool
    token_required: bool
    teslamate_configured: bool
    charging_agent_enabled: bool
    login_enabled: bool = False
    mqtt_configured: bool = False
    teslamate_api_configured: bool = False
    push_telemetry_active: bool = False
    cursor_bridge_configured: bool = False


class AuthConfigResponse(BaseModel):
    private_stack_enabled: bool
    login_enabled: bool
    token_fallback_enabled: bool


class AuthSessionResponse(BaseModel):
    authenticated: bool
    private_stack_enabled: bool
    login_enabled: bool
    username: str | None = None


class NearbyStationResult(BaseModel):
    station: Station
    distance_m: float
    distance_km: float
    access_class: str


class NearbyResponse(BaseModel):
    reference: RouteEndpoint
    reference_label: str | None = None
    radius_m: float | None = None
    bbox: list[float] | None = None
    results: list[NearbyStationResult]


class NearestLiveResponse(BaseModel):
    """Cargador de alta potencia más cercano a una posición GPS (modo En vivo)."""

    reference: RouteEndpoint
    radius_m: float
    min_kw: float
    used_min_kw: float
    station: Station | None = None
    distance_m: float | None = None
    distance_km: float | None = None
    access_class: str | None = None


class GooglePlacesChargerItem(BaseModel):
    """Cargador obtenido en vivo desde Google Places API (New), efímero y no persistido."""

    place_id: str
    display_name: str
    lat: float
    lon: float
    distance_m: float
    distance_km: float
    address: str | None = None
    business_status: str | None = None
    google_maps_uri: str | None = None
    rating: float | None = None
    user_rating_count: int | None = None
    total_connectors: int | None = None
    available_count: int | None = None
    out_of_service_count: int | None = None
    max_charge_rate_kw: float | None = None
    availability_last_update: str | None = None
    matched_local_station_id: str | None = None


class GooglePlacesAreaResponse(BaseModel):
    configured: bool
    reference: RouteEndpoint
    radius_m: float
    total_google: int
    deduped_local_count: int
    results: list[GooglePlacesChargerItem]


class ActiveTripStopSchema(BaseModel):
    kind: Literal["CHARGING", "WAYPOINT", "DESTINATION"]
    title: str = Field(min_length=1, max_length=120)
    subtitle: str | None = Field(default=None, max_length=180)
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)
    station_id: str | None = Field(default=None, max_length=120)


class ActiveTripPayload(BaseModel):
    title: str = Field(min_length=1, max_length=120)
    stops: list[ActiveTripStopSchema] = Field(min_length=1, max_length=25)
    updated_at: str | None = None


class ActiveTripResponse(BaseModel):
    has_trip: bool
    trip: ActiveTripPayload | None = None


class CarPairStartResponse(BaseModel):
    code: str
    expires_in_seconds: int


class CarPairClaimRequest(BaseModel):
    code: str = Field(min_length=6, max_length=12, description="Código de 6 dígitos generado desde el móvil")


class CarPairClaimResponse(BaseModel):
    token: str


DEFAULT_NEARBY_LIMIT = 50
MAX_NEARBY_LIMIT = 200


DEFAULT_STATIONS_LIMIT = 100
MAX_STATIONS_LIMIT = 5000
MAX_OPERATORS_LIMIT = 100
MAX_ROUTE_RESULTS_LIMIT = 50
MAX_CORRIDOR_KM = 50.0
