from __future__ import annotations

import math
from dataclasses import dataclass, replace
from typing import Literal

from fastapi import HTTPException

from api.access_filters import passes_access_filters
from api.config import settings
from api.query_params import parse_country_list
from api.routing.charging_plan import (
    VehicleEnergyProfile,
    allows_origin_zone_charging,
    build_emergency_charging_plan,
    build_route_charging_plan,
    estimate_charging_reach_km,
    estimate_range_km,
)
from api.routing.charging_preferences import ChargingPreferences, parse_preferred_operators
from api.routing.corridor import RoutePolyline, rank_stations_for_charging_plan
from api.routing.destination_stay import analyze_destination_stay, append_destination_strategy
from api.routing.osrm import (
    RoutePreference,
    RoutingError,
    geodesic_path_km,
    normalize_waypoints,
)
from api.routing.provider import (
    fetch_route as fetch_osrm_route,
)
from api.routing.provider import (
    fetch_route_with_alternatives as fetch_osrm_route_with_alternatives,
)
from api.routing.station_reliability import (
    StationReliabilityReport,
    find_planned_stop_alternatives,
    inspect_station_reliability,
)
from api.routing.trip_metrics import assign_stop_arrival_timings
from api.schemas import DestinationStayAdviceResult
from db.repository import StationRepository
from db.spatial import haversine_m
from models.station import Station


@dataclass(frozen=True)
class ChargingPlanBuildResult:
    mode: Literal["route", "emergency"]
    vehicle: VehicleEnergyProfile
    origin_lat: float
    origin_lon: float
    destination_lat: float | None
    destination_lon: float | None
    corridor_km: float | None
    route_distance_km: float | None
    route_duration_minutes: float | None
    route_shortest_distance_km: float | None
    route_fastest_distance_km: float | None
    geodesic_distance_km: float | None
    route_conventional_distance_km: float | None
    route_conventional_duration_minutes: float | None
    shortest_excess_km: float | None
    route_variants_approximate: bool
    route_geometry: dict | None
    preview_route_geometry: dict | None
    route_preference: RoutePreference | None
    avoid_highways: bool
    computation: object
    candidates_in_bbox: int
    destination_stay: DestinationStayAdviceResult | None
    route_shortest_geometry: dict | None = None
    route_fastest_geometry: dict | None = None
    route_conventional_geometry: dict | None = None
    route_eco_geometry: dict | None = None
    preferred_operators: tuple[str, ...] = ()
    max_price_eur_kwh: float | None = None
    exclude_slow_chargers: bool = False
    route_shortest_duration_minutes: float | None = None
    route_fastest_duration_minutes: float | None = None
    route_eco_distance_km: float | None = None
    route_eco_duration_minutes: float | None = None
    stop_reliabilities: dict[str, StationReliabilityReport] | None = None
    stop_alternatives: dict[str, list[tuple[Station, float]]] | None = None


def charging_preferences_from_inputs(
    preferred_operators: str | None = None,
    max_price_eur_kwh: float | None = None,
) -> ChargingPreferences:
    return ChargingPreferences(
        preferred_operators=parse_preferred_operators(preferred_operators),
        max_price_eur_kwh=max_price_eur_kwh,
    )


def rank_stations_near_point(
    repo: StationRepository,
    *,
    lat: float,
    lon: float,
    min_kw: float | None,
    max_kw: float | None,
    countries: list[str] | None,
    search_radius_m: float,
) -> list[tuple[Station, float]]:
    lat_pad = search_radius_m / 111_320.0
    cos_lat = max(0.1, abs(math.cos(math.radians(lat))))
    lon_pad = search_radius_m / (111_320.0 * cos_lat)
    candidates = repo.search(
        west=lon - lon_pad,
        south=lat - lat_pad,
        east=lon + lon_pad,
        north=lat + lat_pad,
        min_kw=min_kw,
        max_kw=max_kw,
        countries=countries,
        limit=10_000,
        offset=0,
    )
    return sorted(
        (
            (
                station,
                haversine_m(lat, lon, station.location.lat, station.location.lon) / 1000.0,
            )
            for station in candidates
        ),
        key=lambda item: item[1],
    )


def vehicle_profile_from_inputs(
    soc_percent: float,
    usable_capacity_kwh: float,
    consumption_wh_per_km: float,
    terrain_factor: float,
    reserve_soc_percent: float,
    vehicle_preset_id: str | None = None,
    *,
    max_charge_power_kw: float = 100.0,
    min_destination_soc_pct: float = 10.0,
    min_stop_arrival_soc_pct: float = 10.0,
    max_charge_soc_pct: float = 80.0,
) -> VehicleEnergyProfile:
    if usable_capacity_kwh <= 0:
        raise HTTPException(status_code=422, detail="usable_capacity_kwh debe ser mayor que 0")
    if consumption_wh_per_km <= 0:
        raise HTTPException(status_code=422, detail="consumption_wh_per_km debe ser mayor que 0")
    if terrain_factor <= 0:
        raise HTTPException(status_code=422, detail="terrain_factor debe ser mayor que 0")
    if max_charge_power_kw <= 0:
        raise HTTPException(status_code=422, detail="max_charge_power_kw debe ser mayor que 0")
    preset_id = vehicle_preset_id.strip() if vehicle_preset_id else None
    if preset_id == "":
        preset_id = None
    return VehicleEnergyProfile(
        soc_percent=soc_percent,
        usable_capacity_kwh=usable_capacity_kwh,
        consumption_wh_per_km=consumption_wh_per_km,
        terrain_factor=terrain_factor,
        reserve_soc_percent=reserve_soc_percent,
        vehicle_preset_id=preset_id,
        max_charge_power_kw=max_charge_power_kw,
        min_destination_soc_pct=min_destination_soc_pct,
        min_stop_arrival_soc_pct=min_stop_arrival_soc_pct,
        max_charge_soc_pct=max_charge_soc_pct,
    )


TRIP_PREFERRED_MIN_KW = 150.0
"""Suelo de viaje en carretera (ultrarrápido HPC ≥150 kW)."""
TRIP_BACKUP_MIN_KW = 100.0
"""Plan alternativo / emergencia en carretera si no hay suficientes ≥150 kW."""
TRIP_FALLBACK_MIN_KW = 50.0
"""Último respaldo si el corredor tampoco cierra con ≥100 kW."""


def resolve_planning_min_kw(
    min_kw: float | None,
    *,
    exclude_slow_chargers: bool,
) -> float | None:
    """REVE/viaje: excluir AC y DC <150 kW del corredor principal cuando se solicita."""
    slow_floor = TRIP_PREFERRED_MIN_KW if exclude_slow_chargers else 0.0
    if min_kw is None:
        return slow_floor if exclude_slow_chargers else None
    return max(min_kw, slow_floor)


def resolve_fallback_planning_steps(
    min_kw: float | None,
    *,
    preferred_min_kw: float | None,
) -> tuple[float, ...]:
    """Escalones de respaldo: ≥150 -> ≥100 (alternativo) -> ≥50 (emergencia)."""
    if preferred_min_kw is None:
        return ()
    if min_kw is not None and min_kw > TRIP_PREFERRED_MIN_KW + 1e-6:
        return ()
    if preferred_min_kw >= TRIP_PREFERRED_MIN_KW - 1e-6:
        return (TRIP_BACKUP_MIN_KW, TRIP_FALLBACK_MIN_KW)
    if preferred_min_kw >= TRIP_BACKUP_MIN_KW - 1e-6:
        return (TRIP_FALLBACK_MIN_KW,)
    return ()


def resolve_fallback_planning_min_kw(
    min_kw: float | None,
    *,
    preferred_min_kw: float | None,
) -> float | None:
    """Primer escalón de respaldo disponible si el umbral preferido no cierra el viaje."""
    steps = resolve_fallback_planning_steps(min_kw, preferred_min_kw=preferred_min_kw)
    return steps[0] if steps else None


def route_plan_needs_power_fallback(computation: object, vehicle: VehicleEnergyProfile) -> bool:
    """True si con el min_kw actual no hay plan usable hasta el destino."""
    if getattr(computation, "reachable_without_stop", False):
        return False
    projected = getattr(computation, "projected_soc_at_destination_with_plan", None)
    if projected is None:
        return True
    return float(projected) + 1e-6 < float(vehicle.min_destination_soc_pct)


def _route_plan_viability_score(
    computation: object,
    vehicle: VehicleEnergyProfile,
) -> tuple[bool, float, int]:
    """Ordenación: plan completo > mayor SOC proyectado > más paradas útiles."""
    complete = not route_plan_needs_power_fallback(computation, vehicle)
    projected = getattr(computation, "projected_soc_at_destination_with_plan", None)
    projected_v = float(projected) if projected is not None else -1.0
    stops = getattr(computation, "stops", ()) or ()
    return (complete, projected_v, len(stops))


def _build_corridor_route_computation(
    repo: StationRepository,
    *,
    polyline: RoutePolyline,
    osrm_route,
    origin_lat: float,
    origin_lon: float,
    vehicle: VehicleEnergyProfile,
    planning_min_kw: float | None,
    max_kw: float | None,
    countries: list[str] | None,
    corridor_km: float,
    behind_margin_km: float,
    limit: int,
    emergency_radius_km: float,
    range_km: float,
    charging_reach_km: float,
    safe_margin_pct: float,
    adjusted_min_pct: float,
    charging_preferences: ChargingPreferences,
    route_preference: RoutePreference,
    exclude_commercial_hours: bool = False,
    exclude_parking: bool = False,
) -> tuple[object, int]:
    west, south, east, north = polyline.bbox_expanded(corridor_km * 1000)
    candidates = repo.search(
        west=west,
        south=south,
        east=east,
        north=north,
        min_kw=planning_min_kw,
        max_kw=max_kw,
        countries=countries,
        limit=10_000,
        offset=0,
    )
    if exclude_commercial_hours or exclude_parking:
        candidates = [
            station
            for station in candidates
            if passes_access_filters(
                station,
                exclude_parking=exclude_parking,
                exclude_restricted_hours=exclude_commercial_hours,
            )
        ]

    wrong_side_penalty_m = settings.route_wrong_side_penalty_km_default * 1000
    route_distance_km = osrm_route.distance_m / 1000.0
    corridor_ranking = rank_stations_for_charging_plan(
        polyline,
        candidates,
        origin_lat=origin_lat,
        origin_lon=origin_lon,
        corridor_m=corridor_km * 1000,
        behind_margin_m=behind_margin_km * 1000,
        wrong_side_penalty_m=wrong_side_penalty_m,
        average_speed_mps=osrm_route.average_speed_mps,
        route_distance_km=route_distance_km,
        display_limit=limit * 3,
    )
    planning_matches = corridor_ranking.planning
    matches = corridor_ranking.display

    origin_position_km = polyline.origin_position_m(origin_lat, origin_lon) / 1000.0
    destination_distance_km = polyline.length_m / 1000.0

    origin_search_radius_m = max(emergency_radius_km, charging_reach_km, range_km) * 1000.0
    origin_ranked = rank_stations_near_point(
        repo,
        lat=origin_lat,
        lon=origin_lon,
        min_kw=planning_min_kw,
        max_kw=max_kw,
        countries=countries,
        search_radius_m=origin_search_radius_m,
    )
    origin_stops: list = []
    if allows_origin_zone_charging(vehicle.soc_percent):
        origin_computation = build_emergency_charging_plan(
            origin_ranked,
            profile=vehicle,
            safe_margin_pct=safe_margin_pct,
            adjusted_min_pct=adjusted_min_pct,
            limit=min(limit, 15),
            preferences=charging_preferences,
        )
        origin_stops = origin_computation.stops

    computation = build_route_charging_plan(
        planning_matches,
        origin_position_km=origin_position_km,
        destination_distance_km=destination_distance_km,
        profile=vehicle,
        origin_stops=origin_stops,
        safe_margin_pct=safe_margin_pct,
        adjusted_min_pct=adjusted_min_pct,
        limit=limit,
        preferences=charging_preferences,
        route_distance_km=route_distance_km,
        route_duration_minutes=osrm_route.duration_s / 60.0,
        corridor_stops=matches,
        route_preference=route_preference,
    )
    return computation, len(candidates)


def resolve_consumption_wh_per_km(
    consumption_wh_per_km: float,
    consumption_kwh_per_100km: float | None,
) -> float:
    if consumption_kwh_per_100km is not None:
        if consumption_kwh_per_100km <= 0:
            raise HTTPException(status_code=422, detail="consumption_kwh_per_100km debe ser mayor que 0")
        return consumption_kwh_per_100km * 10.0
    return consumption_wh_per_km


def _enrich_with_destination_stay(
    repo: StationRepository,
    *,
    dest_lat: float,
    dest_lon: float,
    vehicle: VehicleEnergyProfile,
    destination_radius_km: float,
    local_mobility_km: float,
    countries: list[str] | None,
    computation,
    projected_soc_at_arrival_pct: float | None,
    fast_backup_radius_km: float = 50.0,
) -> tuple[object, DestinationStayAdviceResult]:
    from api.agent_narration import destination_stay_to_schema

    dest_ranked = rank_stations_near_point(
        repo,
        lat=dest_lat,
        lon=dest_lon,
        min_kw=None,
        max_kw=None,
        countries=countries,
        search_radius_m=destination_radius_km * 1000.0,
    )
    fast_backup_ranked = rank_stations_near_point(
        repo,
        lat=dest_lat,
        lon=dest_lon,
        min_kw=50.0,
        max_kw=None,
        countries=countries,
        search_radius_m=fast_backup_radius_km * 1000.0,
    )
    advice = analyze_destination_stay(
        dest_ranked,
        profile=vehicle,
        radius_km=destination_radius_km,
        local_mobility_km=local_mobility_km,
        projected_soc_at_arrival_pct=projected_soc_at_arrival_pct,
        fast_backup_candidates=fast_backup_ranked,
        fast_backup_radius_km=fast_backup_radius_km,
    )
    enriched = type(computation)(
        range_km=computation.range_km,
        charging_reach_km=computation.charging_reach_km,
        soc_at_destination_pct=computation.soc_at_destination_pct,
        reachable_without_stop=computation.reachable_without_stop,
        stops=computation.stops,
        origin_stops=computation.origin_stops,
        strategies=append_destination_strategy(computation.strategies, advice),
        warnings=[*computation.warnings, *advice.warnings],
        planned_stops=computation.planned_stops,
        projected_soc_at_destination_with_plan=computation.projected_soc_at_destination_with_plan,
    )
    return enriched, destination_stay_to_schema(advice, dest_ranked)


def _sum_optional(a: float | None, b: float | None, *, digits: int = 2) -> float | None:
    if a is None or b is None:
        return None
    return round(a + b, digits)


def _merge_geojson_linestrings(first: dict | None, second: dict | None) -> dict | None:
    if not first and not second:
        return None
    if not first:
        return second
    if not second:
        return first
    coords_a = list(first.get("coordinates") or [])
    coords_b = list(second.get("coordinates") or [])
    if not coords_a:
        return second
    if not coords_b:
        return first
    merged = coords_a + (coords_b[1:] if coords_a[-1] == coords_b[0] else coords_b)
    return {"type": "LineString", "coordinates": merged}


def _format_reset_charge_hint(
    *,
    vehicle: VehicleEnergyProfile,
    arrival_soc_pct: float | None,
    departure_soc_pct: float,
    best_dest_kw: float,
) -> str:
    if arrival_soc_pct is not None and arrival_soc_pct >= departure_soc_pct:
        return (
            f"Reseteo en destino: llegas con ~{arrival_soc_pct:.0f} %, "
            f"ya por encima del mínimo ({departure_soc_pct:.0f} %) para iniciar la vuelta."
        )
    start_soc = arrival_soc_pct if arrival_soc_pct is not None else vehicle.min_destination_soc_pct
    delta_soc = max(0.0, departure_soc_pct - start_soc)
    kwh_needed = vehicle.usable_capacity_kwh * delta_soc / 100.0
    if best_dest_kw <= 0:
        return (
            f"Reseteo en destino: sin cargador público en 10 km; se asume recarga privada/alojamiento "
            f"de ~{start_soc:.0f} % al {departure_soc_pct:.0f} % (~{kwh_needed:.0f} kWh) antes de la vuelta."
        )
    # En AC lenta el cargador embarcado de la mayoría de EVs limita a ~11 kW aunque el poste sea de 22 kW.
    eff_kw = min(best_dest_kw, 11.0) if best_dest_kw <= 22.0 else min(best_dest_kw, vehicle.max_charge_power_kw)
    hours = kwh_needed / max(eff_kw, 1.0)
    total_min = int(round(hours * 60))
    h, m = divmod(total_min, 60)
    dur = f"{h}h {m:02d}m" if h > 0 else f"{m} min"
    return (
        f"Reseteo en destino: cargar de ~{start_soc:.0f} % al {departure_soc_pct:.0f} % "
        f"(~{kwh_needed:.0f} kWh) ≈ {dur} a {eff_kw:.0f} kW durante la visita/estancia."
    )


def build_charging_plan(
    repo: StationRepository,
    *,
    origin_lat: float,
    origin_lon: float,
    soc_percent: float,
    usable_capacity_kwh: float,
    consumption_wh_per_km: float,
    terrain_factor: float = 1.0,
    reserve_soc_percent: float = 10.0,
    safe_margin_pct: float = 15.0,
    adjusted_min_pct: float = 10.0,
    dest_lat: float | None = None,
    dest_lon: float | None = None,
    waypoints: list[tuple[float, float]] | None = None,
    min_kw: float | None = 150.0,
    max_kw: float | None = None,
    country: str | None = None,
    corridor_km: float = settings.route_corridor_km_default,
    behind_margin_km: float = settings.route_behind_margin_km_default,
    limit: int = settings.route_results_limit_default,
    include_route: bool = True,
    emergency_radius_km: float = 80.0,
    destination_radius_km: float = 10.0,
    local_mobility_km: float = 40.0,
    route_preference: RoutePreference = "fastest",
    avoid_highways: bool = True,
    vehicle_preset_id: str | None = None,
    preferred_operators: str | None = None,
    max_price_eur_kwh: float | None = None,
    max_charge_power_kw: float = 100.0,
    min_destination_soc_pct: float = 10.0,
    min_stop_arrival_soc_pct: float = 10.0,
    max_charge_soc_pct: float = 80.0,
    exclude_slow_chargers: bool = False,
    exclude_commercial_hours: bool = False,
    exclude_parking: bool = False,
    include_destination_stay: bool = True,
    destination_departure_soc_pct: float = 90.0,
    consumption_kwh_per_100km: float | None = None,
) -> ChargingPlanBuildResult:
    if min_kw is not None and max_kw is not None and min_kw > max_kw:
        raise HTTPException(status_code=422, detail="min_kw no puede ser mayor que max_kw")

    has_destination = dest_lat is not None and dest_lon is not None
    if (dest_lat is None) ^ (dest_lon is None):
        raise HTTPException(status_code=422, detail="dest_lat y dest_lon deben enviarse juntos o omitirse")

    resolved_waypoints = normalize_waypoints(waypoints)
    if has_destination and not resolved_waypoints:
        same_point_km = geodesic_path_km(origin_lat, origin_lon, dest_lat, dest_lon)
        if same_point_km < 0.2:
            raise HTTPException(
                status_code=422,
                detail=(
                    "Origen y destino son el mismo punto (ruta 0 km). "
                    "Añade al menos una parada intermedia para un viaje de ida y vuelta."
                ),
            )

    vehicle = vehicle_profile_from_inputs(
        soc_percent,
        usable_capacity_kwh,
        resolve_consumption_wh_per_km(consumption_wh_per_km, consumption_kwh_per_100km),
        terrain_factor,
        reserve_soc_percent,
        vehicle_preset_id,
        max_charge_power_kw=max_charge_power_kw,
        min_destination_soc_pct=min_destination_soc_pct,
        min_stop_arrival_soc_pct=min_stop_arrival_soc_pct,
        max_charge_soc_pct=max_charge_soc_pct,
    )
    planning_min_kw = resolve_planning_min_kw(min_kw, exclude_slow_chargers=exclude_slow_chargers)
    countries = parse_country_list(country)
    charging_preferences = charging_preferences_from_inputs(
        preferred_operators,
        max_price_eur_kwh,
    )

    if not has_destination:
        range_km = estimate_range_km(vehicle)
        charging_reach_km = estimate_charging_reach_km(vehicle)
        search_radius_m = max(emergency_radius_km, charging_reach_km, range_km) * 1000.0
        ranked = rank_stations_near_point(
            repo,
            lat=origin_lat,
            lon=origin_lon,
            min_kw=planning_min_kw,
            max_kw=max_kw,
            countries=countries,
            search_radius_m=search_radius_m,
        )
        if exclude_commercial_hours or exclude_parking:
            ranked = [
                (station, dist)
                for station, dist in ranked
                if passes_access_filters(
                    station,
                    exclude_parking=exclude_parking,
                    exclude_restricted_hours=exclude_commercial_hours,
                )
            ]
        computation = build_emergency_charging_plan(
            ranked,
            profile=vehicle,
            safe_margin_pct=safe_margin_pct,
            adjusted_min_pct=adjusted_min_pct,
            limit=limit,
            preferences=charging_preferences,
        )
        preview_route_geometry = None
        route_distance_km = None
        route_duration_minutes = None
        if computation.stops:
            nearest = computation.stops[0]
            try:
                osrm_nearest = fetch_osrm_route(
                    origin_lat,
                    origin_lon,
                    nearest.station.location.lat,
                    nearest.station.location.lon,
                )
                preview_route_geometry = osrm_nearest.geojson_geometry
                route_distance_km = round(osrm_nearest.distance_m / 1000.0, 2)
                route_duration_minutes = round(osrm_nearest.duration_s / 60.0, 1)
            except RoutingError:
                preview_route_geometry = None

        return ChargingPlanBuildResult(
            mode="emergency",
            vehicle=vehicle,
            origin_lat=origin_lat,
            origin_lon=origin_lon,
            destination_lat=None,
            destination_lon=None,
            corridor_km=None,
            route_distance_km=route_distance_km,
            route_duration_minutes=route_duration_minutes,
            route_shortest_distance_km=None,
            route_fastest_distance_km=None,
            geodesic_distance_km=None,
            route_conventional_distance_km=None,
            route_conventional_duration_minutes=None,
            shortest_excess_km=None,
            route_variants_approximate=False,
            route_geometry=None,
            preview_route_geometry=preview_route_geometry,
            route_preference=None,
            avoid_highways=avoid_highways,
            exclude_slow_chargers=exclude_slow_chargers,
            computation=computation,
            candidates_in_bbox=len(ranked),
            destination_stay=None,
            preferred_operators=charging_preferences.preferred_operators,
            max_price_eur_kwh=charging_preferences.max_price_eur_kwh,
        )

    is_round_trip_dest = geodesic_path_km(origin_lat, origin_lon, dest_lat, dest_lon) < 1.0
    if is_round_trip_dest and include_destination_stay and resolved_waypoints:
        stay_lat, stay_lon = resolved_waypoints[-1]
        outbound_waypoints = resolved_waypoints[:-1] or None
        outbound = build_charging_plan(
            repo,
            origin_lat=origin_lat,
            origin_lon=origin_lon,
            soc_percent=soc_percent,
            usable_capacity_kwh=usable_capacity_kwh,
            consumption_wh_per_km=consumption_wh_per_km,
            terrain_factor=terrain_factor,
            reserve_soc_percent=reserve_soc_percent,
            safe_margin_pct=safe_margin_pct,
            adjusted_min_pct=adjusted_min_pct,
            dest_lat=stay_lat,
            dest_lon=stay_lon,
            waypoints=outbound_waypoints,
            min_kw=min_kw,
            max_kw=max_kw,
            country=country,
            corridor_km=corridor_km,
            behind_margin_km=behind_margin_km,
            limit=limit,
            include_route=include_route,
            emergency_radius_km=emergency_radius_km,
            destination_radius_km=destination_radius_km,
            local_mobility_km=local_mobility_km,
            route_preference=route_preference,
            avoid_highways=avoid_highways,
            vehicle_preset_id=vehicle_preset_id,
            preferred_operators=preferred_operators,
            max_price_eur_kwh=max_price_eur_kwh,
            max_charge_power_kw=max_charge_power_kw,
            min_destination_soc_pct=min_destination_soc_pct,
            min_stop_arrival_soc_pct=min_stop_arrival_soc_pct,
            max_charge_soc_pct=max_charge_soc_pct,
            exclude_slow_chargers=exclude_slow_chargers,
            exclude_commercial_hours=exclude_commercial_hours,
            exclude_parking=exclude_parking,
            include_destination_stay=True,
            destination_departure_soc_pct=destination_departure_soc_pct,
            consumption_kwh_per_100km=consumption_kwh_per_100km,
        )
        outbound_arrival_soc = (
            outbound.computation.projected_soc_at_destination_with_plan
            if outbound.computation.projected_soc_at_destination_with_plan is not None
            else outbound.computation.soc_at_destination_pct
        )
        clamped_target = max(50.0, min(100.0, destination_departure_soc_pct))
        return_start_soc = min(
            100.0,
            max(clamped_target, outbound_arrival_soc if outbound_arrival_soc is not None else 0.0),
        )
        return_leg = build_charging_plan(
            repo,
            origin_lat=stay_lat,
            origin_lon=stay_lon,
            soc_percent=return_start_soc,
            usable_capacity_kwh=usable_capacity_kwh,
            consumption_wh_per_km=consumption_wh_per_km,
            terrain_factor=terrain_factor,
            reserve_soc_percent=reserve_soc_percent,
            safe_margin_pct=safe_margin_pct,
            adjusted_min_pct=adjusted_min_pct,
            dest_lat=origin_lat,
            dest_lon=origin_lon,
            waypoints=None,
            min_kw=min_kw,
            max_kw=max_kw,
            country=country,
            corridor_km=corridor_km,
            behind_margin_km=behind_margin_km,
            limit=limit,
            include_route=include_route,
            emergency_radius_km=emergency_radius_km,
            destination_radius_km=destination_radius_km,
            local_mobility_km=local_mobility_km,
            route_preference=route_preference,
            avoid_highways=avoid_highways,
            vehicle_preset_id=vehicle_preset_id,
            preferred_operators=preferred_operators,
            max_price_eur_kwh=max_price_eur_kwh,
            max_charge_power_kw=max_charge_power_kw,
            min_destination_soc_pct=min_destination_soc_pct,
            min_stop_arrival_soc_pct=min_stop_arrival_soc_pct,
            max_charge_soc_pct=max_charge_soc_pct,
            exclude_slow_chargers=exclude_slow_chargers,
            exclude_commercial_hours=exclude_commercial_hours,
            exclude_parking=exclude_parking,
            include_destination_stay=False,
            destination_departure_soc_pct=destination_departure_soc_pct,
            consumption_kwh_per_100km=consumption_kwh_per_100km,
        )

        outbound_stops = [
            replace(stop, order=idx, trip_leg="outbound")
            for idx, stop in enumerate(outbound.computation.planned_stops, start=1)
        ]
        return_offset = len(outbound_stops)
        return_stops = [
            replace(stop, order=return_offset + idx, trip_leg="return")
            for idx, stop in enumerate(return_leg.computation.planned_stops, start=1)
        ]
        combined_planned = assign_stop_arrival_timings([*outbound_stops, *return_stops])

        seen_corridor_ids: set[str] = set()
        merged_corridor = []
        for s in [*outbound.computation.stops, *return_leg.computation.stops]:
            if s.station.id not in seen_corridor_ids:
                seen_corridor_ids.add(s.station.id)
                merged_corridor.append(s)

        return_warnings = [
            f"Vuelta · {w}" if w.startswith("Parada ") else w
            for w in return_leg.computation.warnings
        ]
        merged_warnings = list(dict.fromkeys([*outbound.computation.warnings, *return_warnings]))
        merged_stay = outbound.destination_stay
        if merged_stay is not None:
            reset_hint = _format_reset_charge_hint(
                vehicle=vehicle,
                arrival_soc_pct=outbound_arrival_soc,
                departure_soc_pct=return_start_soc,
                best_dest_kw=merged_stay.bands.best_max_kw,
            )
            merged_stay = merged_stay.model_copy(
                update={
                    "reset_applied": True,
                    "departure_soc_pct": round(return_start_soc, 1),
                    "projected_soc_at_arrival_pct": (
                        round(outbound_arrival_soc, 1) if outbound_arrival_soc is not None else None
                    ),
                    "charge_time_hint": reset_hint,
                    "outbound_distance_km": outbound.route_distance_km,
                    "outbound_duration_minutes": outbound.route_duration_minutes,
                    "return_distance_km": return_leg.route_distance_km,
                    "return_duration_minutes": return_leg.route_duration_minutes,
                }
            )

        final_home_soc = (
            return_leg.computation.projected_soc_at_destination_with_plan
            if return_leg.computation.projected_soc_at_destination_with_plan is not None
            else return_leg.computation.soc_at_destination_pct
        )
        merged_computation = type(outbound.computation)(
            range_km=outbound.computation.range_km,
            charging_reach_km=outbound.computation.charging_reach_km,
            soc_at_destination_pct=final_home_soc,
            reachable_without_stop=(
                outbound.computation.reachable_without_stop
                and return_leg.computation.reachable_without_stop
            ),
            stops=merged_corridor[:limit],
            origin_stops=outbound.computation.origin_stops,
            strategies=outbound.computation.strategies,
            warnings=merged_warnings,
            planned_stops=combined_planned,
            projected_soc_at_destination_with_plan=final_home_soc,
        )
        merged_reliabilities = {
            **(outbound.stop_reliabilities or {}),
            **(return_leg.stop_reliabilities or {}),
        }
        merged_alternatives = {
            **(outbound.stop_alternatives or {}),
            **(return_leg.stop_alternatives or {}),
        }
        return ChargingPlanBuildResult(
            mode="route",
            vehicle=vehicle,
            origin_lat=origin_lat,
            origin_lon=origin_lon,
            destination_lat=dest_lat,
            destination_lon=dest_lon,
            corridor_km=corridor_km,
            route_distance_km=_sum_optional(outbound.route_distance_km, return_leg.route_distance_km, digits=2),
            route_duration_minutes=_sum_optional(
                outbound.route_duration_minutes, return_leg.route_duration_minutes, digits=1
            ),
            route_shortest_distance_km=_sum_optional(
                outbound.route_shortest_distance_km, return_leg.route_shortest_distance_km, digits=2
            ),
            route_fastest_distance_km=_sum_optional(
                outbound.route_fastest_distance_km, return_leg.route_fastest_distance_km, digits=2
            ),
            geodesic_distance_km=_sum_optional(
                outbound.geodesic_distance_km, return_leg.geodesic_distance_km, digits=2
            ),
            route_conventional_distance_km=_sum_optional(
                outbound.route_conventional_distance_km, return_leg.route_conventional_distance_km, digits=2
            ),
            route_conventional_duration_minutes=_sum_optional(
                outbound.route_conventional_duration_minutes,
                return_leg.route_conventional_duration_minutes,
                digits=1,
            ),
            route_eco_distance_km=_sum_optional(
                outbound.route_eco_distance_km, return_leg.route_eco_distance_km, digits=2
            ),
            route_eco_duration_minutes=_sum_optional(
                outbound.route_eco_duration_minutes, return_leg.route_eco_duration_minutes, digits=1
            ),
            route_shortest_duration_minutes=_sum_optional(
                outbound.route_shortest_duration_minutes, return_leg.route_shortest_duration_minutes, digits=1
            ),
            route_fastest_duration_minutes=_sum_optional(
                outbound.route_fastest_duration_minutes, return_leg.route_fastest_duration_minutes, digits=1
            ),
            shortest_excess_km=_sum_optional(outbound.shortest_excess_km, return_leg.shortest_excess_km, digits=2),
            route_variants_approximate=(
                outbound.route_variants_approximate or return_leg.route_variants_approximate
            ),
            route_geometry=_merge_geojson_linestrings(outbound.route_geometry, return_leg.route_geometry),
            preview_route_geometry=None,
            route_shortest_geometry=_merge_geojson_linestrings(
                outbound.route_shortest_geometry, return_leg.route_shortest_geometry
            ),
            route_fastest_geometry=_merge_geojson_linestrings(
                outbound.route_fastest_geometry, return_leg.route_fastest_geometry
            ),
            route_conventional_geometry=_merge_geojson_linestrings(
                outbound.route_conventional_geometry, return_leg.route_conventional_geometry
            ),
            route_eco_geometry=_merge_geojson_linestrings(
                outbound.route_eco_geometry, return_leg.route_eco_geometry
            ),
            route_preference=route_preference,
            avoid_highways=avoid_highways,
            exclude_slow_chargers=exclude_slow_chargers,
            computation=merged_computation,
            candidates_in_bbox=outbound.candidates_in_bbox + return_leg.candidates_in_bbox,
            destination_stay=merged_stay,
            preferred_operators=charging_preferences.preferred_operators,
            max_price_eur_kwh=charging_preferences.max_price_eur_kwh,
            stop_reliabilities=merged_reliabilities or None,
            stop_alternatives=merged_alternatives or None,
        )

    try:
        osrm_route, route_alternatives, osrm_warnings, variant_routes = fetch_osrm_route_with_alternatives(
            origin_lat,
            origin_lon,
            dest_lat,
            dest_lon,
            route_preference=route_preference,
            avoid_highways=avoid_highways,
            waypoints=resolved_waypoints,
        )
    except RoutingError as exc:
        raise HTTPException(
            status_code=502,
            detail=f"No se pudo calcular la ruta: {exc}",
        ) from exc

    polyline = RoutePolyline(osrm_route.coordinates)
    range_km = estimate_range_km(vehicle)
    charging_reach_km = estimate_charging_reach_km(vehicle)

    # En ida y vuelta, el destino real de visita es el último punto intermedio; en solo ida es dest_lat/lon.
    is_round_trip_dest = geodesic_path_km(origin_lat, origin_lon, dest_lat, dest_lon) < 1.0
    stay_lat, stay_lon = (
        resolved_waypoints[-1]
        if is_round_trip_dest and resolved_waypoints
        else (dest_lat, dest_lon)
    )
    planning_vehicle = vehicle
    if include_destination_stay and not is_round_trip_dest and vehicle.min_destination_soc_pct <= 15.0:
        pre_dest_ranked = rank_stations_near_point(
            repo,
            lat=stay_lat,
            lon=stay_lon,
            min_kw=None,
            max_kw=None,
            countries=countries,
            search_radius_m=destination_radius_km * 1000.0,
        )
        if pre_dest_ranked:
            pre_backup_ranked = rank_stations_near_point(
                repo,
                lat=stay_lat,
                lon=stay_lon,
                min_kw=50.0,
                max_kw=None,
                countries=countries,
                search_radius_m=50_000.0,
            )
            pre_advice = analyze_destination_stay(
                pre_dest_ranked,
                profile=vehicle,
                radius_km=destination_radius_km,
                local_mobility_km=local_mobility_km,
                fast_backup_candidates=pre_backup_ranked,
            )
            if pre_advice.infrastructure_level == "ac_slow" and pre_advice.fast_backup_min_soc_pct is not None:
                safe_arrival = min(40.0, max(vehicle.min_destination_soc_pct, pre_advice.fast_backup_min_soc_pct))
                planning_vehicle = replace(vehicle, min_destination_soc_pct=safe_arrival)

    computation, candidates_count = _build_corridor_route_computation(
        repo,
        polyline=polyline,
        osrm_route=osrm_route,
        origin_lat=origin_lat,
        origin_lon=origin_lon,
        vehicle=planning_vehicle,
        planning_min_kw=planning_min_kw,
        max_kw=max_kw,
        countries=countries,
        corridor_km=corridor_km,
        behind_margin_km=behind_margin_km,
        limit=limit,
        emergency_radius_km=emergency_radius_km,
        range_km=range_km,
        charging_reach_km=charging_reach_km,
        safe_margin_pct=safe_margin_pct,
        adjusted_min_pct=adjusted_min_pct,
        charging_preferences=charging_preferences,
        route_preference=route_preference,
        exclude_commercial_hours=exclude_commercial_hours,
        exclude_parking=exclude_parking,
    )

    power_fallback_warnings: list[str] = []
    fallback_steps = resolve_fallback_planning_steps(
        min_kw,
        preferred_min_kw=planning_min_kw,
    )
    if fallback_steps and route_plan_needs_power_fallback(computation, planning_vehicle):
        initial_kw = int(round(planning_min_kw or TRIP_PREFERRED_MIN_KW))
        power_fallback_warnings.append(
            f"No hay suficientes cargadores ≥{initial_kw} kW en el corredor para cerrar el viaje."
        )
        improved_kw: float | None = None
        for step_kw in fallback_steps:
            fallback_computation, fallback_candidates = _build_corridor_route_computation(
                repo,
                polyline=polyline,
                osrm_route=osrm_route,
                origin_lat=origin_lat,
                origin_lon=origin_lon,
                vehicle=planning_vehicle,
                planning_min_kw=step_kw,
                max_kw=max_kw,
                countries=countries,
                corridor_km=corridor_km,
                behind_margin_km=behind_margin_km,
                limit=limit,
                emergency_radius_km=emergency_radius_km,
                range_km=range_km,
                charging_reach_km=charging_reach_km,
                safe_margin_pct=safe_margin_pct,
                adjusted_min_pct=adjusted_min_pct,
                charging_preferences=charging_preferences,
                route_preference=route_preference,
                exclude_commercial_hours=exclude_commercial_hours,
                exclude_parking=exclude_parking,
            )
            if _route_plan_viability_score(fallback_computation, planning_vehicle) > _route_plan_viability_score(
                computation,
                planning_vehicle,
            ):
                computation = fallback_computation
                candidates_count = fallback_candidates
                improved_kw = step_kw
                if not route_plan_needs_power_fallback(computation, planning_vehicle):
                    break

        if improved_kw is not None:
            if route_plan_needs_power_fallback(computation, planning_vehicle):
                power_fallback_warnings.append(
                    f"Alternativa de emergencia con DC ≥{int(improved_kw)} kW tampoco completa el destino; "
                    "valora parar antes, subir SOC de salida o ampliar el corredor."
                )
            else:
                power_fallback_warnings.append(
                    f"Se usa plan alternativo con cargadores ≥{int(improved_kw)} kW para completar la ruta."
                )
        else:
            power_fallback_warnings.append(
                f"Se mantiene el filtro ≥{initial_kw} kW; bajar potencia no mejora el plan."
            )

    destination_stay = None
    if include_destination_stay:
        computation, destination_stay = _enrich_with_destination_stay(
            repo,
            dest_lat=stay_lat,
            dest_lon=stay_lon,
            vehicle=planning_vehicle,
            destination_radius_km=destination_radius_km,
            local_mobility_km=local_mobility_km,
            countries=countries,
            computation=computation,
            projected_soc_at_arrival_pct=(
                None
                if is_round_trip_dest
                else (
                    computation.projected_soc_at_destination_with_plan
                    if computation.projected_soc_at_destination_with_plan is not None
                    else computation.soc_at_destination_pct
                )
            ),
        )

    extra_warnings = [*power_fallback_warnings, *(osrm_warnings or [])]
    stop_reliabilities: dict[str, StationReliabilityReport] = {}
    stop_alternatives: dict[str, list[tuple[Station, float]]] = {}
    for planned in computation.planned_stops:
        report = inspect_station_reliability(
            repo,
            planned.station,
            verify_google=False,
        )
        stop_reliabilities[planned.station.id] = report
        stop_alternatives[planned.station.id] = find_planned_stop_alternatives(
            repo,
            planned.station,
            radius_km=30.0,
            preferred_min_kw=100.0,
            fallback_min_kw=50.0,
            limit=2,
        )
        stop_name = planned.station.site_name or planned.station.operator or planned.station.id
        if report.level == "low":
            extra_warnings.append(f"Parada {planned.order} ({stop_name}): {report.summary}")
        elif report.isolated_area:
            extra_warnings.append(
                f"Parada {planned.order} ({stop_name}): zona aislada sin otro cargador rápido "
                f"en {report.isolation_radius_km:.0f} km — verifica estado y reseñas antes de salir."
            )
        elif report.reve_status is None:
            extra_warnings.append(
                f"Parada {planned.order} ({stop_name}): sin telemetría REVE en vivo — "
                "pulsa 'Verificar Google' antes de apurar batería."
            )
        elif report.reve_age_minutes is not None and report.reve_age_minutes > 60:
            extra_warnings.append(
                f"Parada {planned.order} ({stop_name}): estado REVE antiguo "
                f"(hace ~{int(report.reve_age_minutes)} min) — conviene verificar en vivo."
            )
        if planned.station.access_warning:
            extra_warnings.append(
                f"Parada {planned.order} ({stop_name}): {planned.station.access_warning}."
            )

    if extra_warnings:
        computation = replace(
            computation,
            warnings=[*computation.warnings, *extra_warnings],
        )

    if computation.planned_stops:
        computation = replace(
            computation,
            planned_stops=assign_stop_arrival_timings(computation.planned_stops),
        )

    return ChargingPlanBuildResult(
        mode="route",
        vehicle=vehicle,
        origin_lat=origin_lat,
        origin_lon=origin_lon,
        destination_lat=dest_lat,
        destination_lon=dest_lon,
        corridor_km=corridor_km,
        route_distance_km=round(osrm_route.distance_m / 1000.0, 2),
        route_duration_minutes=round(osrm_route.duration_s / 60.0, 1),
        route_shortest_distance_km=route_alternatives.shortest_distance_km,
        route_fastest_distance_km=route_alternatives.fastest_distance_km,
        geodesic_distance_km=route_alternatives.geodesic_distance_km,
        route_conventional_distance_km=route_alternatives.conventional_distance_km,
        route_conventional_duration_minutes=route_alternatives.conventional_duration_minutes,
        route_eco_distance_km=route_alternatives.eco_distance_km,
        route_eco_duration_minutes=route_alternatives.eco_duration_minutes,
        route_shortest_duration_minutes=route_alternatives.shortest_duration_minutes,
        route_fastest_duration_minutes=route_alternatives.fastest_duration_minutes,
        shortest_excess_km=route_alternatives.shortest_excess_km,
        route_variants_approximate=route_alternatives.variants_approximate,
        route_geometry=osrm_route.geojson_geometry if include_route else None,
        preview_route_geometry=None,
        route_shortest_geometry=(
            variant_routes["shortest"].geojson_geometry
            if include_route and "shortest" in variant_routes
            else None
        ),
        route_fastest_geometry=(
            variant_routes["fastest"].geojson_geometry
            if include_route and "fastest" in variant_routes
            else None
        ),
        route_conventional_geometry=(
            variant_routes["conventional"].geojson_geometry
            if include_route and "conventional" in variant_routes
            else None
        ),
        route_eco_geometry=(
            variant_routes["eco"].geojson_geometry
            if include_route and "eco" in variant_routes
            else None
        ),
        route_preference=route_preference,
        avoid_highways=avoid_highways,
        exclude_slow_chargers=exclude_slow_chargers,
        computation=computation,
        candidates_in_bbox=candidates_count,
        destination_stay=destination_stay,
        preferred_operators=charging_preferences.preferred_operators,
        max_price_eur_kwh=charging_preferences.max_price_eur_kwh,
        stop_reliabilities=stop_reliabilities or None,
        stop_alternatives=stop_alternatives or None,
    )
