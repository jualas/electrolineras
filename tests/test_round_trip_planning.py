from __future__ import annotations

from datetime import UTC, datetime

from api.routing.charging_plan import VehicleEnergyProfile, build_route_charging_plan
from api.routing.corridor import RoutePolyline, rank_stations_for_charging_plan
from models.station import Connector, Station, StationLocation


def _make_station(station_id: str, lat: float, lon: float, power_kw: float = 150.0) -> Station:
    return Station(
        id=station_id,
        source="datex2_es",
        country="ES",
        site_name=f"Cargador {station_id}",
        operator="Demo",
        location=StationLocation(lat=lat, lon=lon, address="Autovía"),
        connectors=[Connector(connector_type="CCS2", power_kw=power_kw)],
        max_power_kw=power_kw,
        access="public",
        raw_ref=station_id,
        dynamic_status="AVAILABLE",
        dynamic_updated_at=datetime.now(UTC),
    )


def test_round_trip_origin_does_not_snap_to_return_end_and_plans_stops() -> None:
    # Ruta cerrada de ida y vuelta (~310 km): Granada -> Cazorla -> Granada,
    # con el último vértice ligeramente más cerca del GPS de origen que el primero.
    coords = [
        (-3.6000, 37.1800),  # salida (100 m al sur del GPS)
        (-3.5500, 37.5500),  # mitad ida (~42 km)
        (-3.3500, 37.9000),  # ~90 km ida
        (-3.0010, 37.9110),  # Cazorla (~155 km, punto de giro)
        (-3.3500, 37.9000),  # ~220 km vuelta
        (-3.5500, 37.5500),  # ~268 km vuelta
        (-3.6001, 37.1808),  # llegada (a 10 m del GPS de origen!)
    ]
    polyline = RoutePolyline(coords)
    origin_lat, origin_lon = 37.1809, -3.6001

    assert polyline.origin_position_m(origin_lat, origin_lon) == 0.0

    # Cargador en la autovía a mitad de camino (disponible tanto a la ida como a la vuelta)
    mid_charger = _make_station("hpc-mid", lat=37.5500, lon=-3.5500, power_kw=150.0)
    upper_charger = _make_station("hpc-upper", lat=37.9000, lon=-3.3500, power_kw=150.0)

    ranking = rank_stations_for_charging_plan(
        polyline,
        [mid_charger, upper_charger],
        origin_lat=origin_lat,
        origin_lon=origin_lon,
        corridor_m=10_000.0,
        behind_margin_m=2_000.0,
        wrong_side_penalty_m=5_000.0,
        average_speed_mps=25.0,
        route_distance_km=polyline.length_m / 1000.0,
        display_limit=20,
    )

    # Ambos cargadores deben aparecer proyectados en ida y en vuelta
    mid_positions = [m.route_position_m / 1000.0 for m in ranking.planning if m.station.id == "hpc-mid"]
    assert len(mid_positions) == 2
    assert mid_positions[0] < 80.0
    assert mid_positions[1] > 180.0

    profile = VehicleEnergyProfile(
        soc_percent=65.0,
        usable_capacity_kwh=57.5,
        consumption_wh_per_km=160.0,
        reserve_soc_percent=10.0,
        max_charge_power_kw=170.0,
    )
    comp = build_route_charging_plan(
        ranking.planning,
        origin_position_km=polyline.origin_position_m(origin_lat, origin_lon) / 1000.0,
        destination_distance_km=polyline.length_m / 1000.0,
        profile=profile,
        route_distance_km=polyline.length_m / 1000.0,
        route_duration_minutes=220.0,
        corridor_stops=ranking.display,
    )
    assert not comp.reachable_without_stop
    assert len(comp.planned_stops) >= 1
    # Debe planificar la parada cerca de la zona óptima (no a 0 km)
    assert comp.planned_stops[0].route_distance_km >= 70.0
