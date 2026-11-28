from __future__ import annotations

import sqlite3
from datetime import UTC, datetime

from fastapi.testclient import TestClient

from api.dependencies import get_repository
from api.main import app
from api.routing.charging_plan import (
    VehicleEnergyProfile,
    build_emergency_charging_plan,
    build_planned_route_stops,
)
from api.routing.corridor import CorridorMatch
from api.routing.station_status import dynamic_status_penalty, is_station_inactive
from db.repository import StationRepository
from models.station import Connector, Station, StationLocation


def _station(
    station_id: str,
    *,
    lat: float = 37.20,
    lon: float = -3.60,
    power_kw: float = 150.0,
    dynamic_status: str | None = "AVAILABLE",
) -> Station:
    return Station(
        id=station_id,
        source="datex2_es",
        country="ES",
        site_name=f"Cargador {station_id}",
        operator="Operador Demo",
        location=StationLocation(lat=lat, lon=lon, address="Autovía A-92"),
        connectors=[Connector(connector_type="CCS2", power_kw=power_kw)],
        max_power_kw=power_kw,
        access="public",
        raw_ref=station_id,
        dynamic_status=dynamic_status,
        dynamic_updated_at=datetime.now(UTC) if dynamic_status else None,
    )


def test_station_status_helpers_detect_inactive_and_penalize_correctly() -> None:
    assert is_station_inactive(_station("s1", dynamic_status="OUTOFORDER"))
    assert is_station_inactive(_station("s2", dynamic_status="INOPERATIVE"))
    assert is_station_inactive(_station("s3", dynamic_status="REMOVED"))
    assert is_station_inactive(_station("s4", dynamic_status="outofservice"))
    assert not is_station_inactive(_station("s5", dynamic_status="AVAILABLE"))
    assert not is_station_inactive(_station("s6", dynamic_status=None))

    assert dynamic_status_penalty("AVAILABLE") < dynamic_status_penalty(None)
    assert dynamic_status_penalty(None) < dynamic_status_penalty("CHARGING")
    assert dynamic_status_penalty("CHARGING") < dynamic_status_penalty("OUTOFORDER")


def test_nearby_and_nearest_live_exclude_inactive_by_default() -> None:
    conn = sqlite3.connect(":memory:", check_same_thread=False)
    conn.row_factory = sqlite3.Row
    repo = StationRepository(conn)
    repo.upsert_stations(
        [
            # Muy cerca pero fuera de servicio
            _station("broken-close", lat=37.2001, lon=-3.6001, dynamic_status="OUTOFORDER"),
            _station("inop-close", lat=37.2002, lon=-3.6002, dynamic_status="INOPERATIVE"),
            # Algo más lejos pero operativo
            _station("ok-farther", lat=37.2100, lon=-3.6000, dynamic_status="AVAILABLE"),
        ]
    )

    app.dependency_overrides[get_repository] = lambda: repo
    try:
        client = TestClient(app)

        res_nearby = client.get("/api/v1/stations/nearby?lat=37.20&lon=-3.60&radius_m=5000&min_kw=50")
        assert res_nearby.status_code == 200
        ids = [item["station"]["id"] for item in res_nearby.json()["results"]]
        assert ids == ["ok-farther"]

        res_nearby_all = client.get(
            "/api/v1/stations/nearby?lat=37.20&lon=-3.60&radius_m=5000&min_kw=50&exclude_inactive=false"
        )
        assert res_nearby_all.status_code == 200
        ids_all = [item["station"]["id"] for item in res_nearby_all.json()["results"]]
        assert set(ids_all) == {"broken-close", "inop-close", "ok-farther"}

        res_live = client.get("/api/v1/stations/nearest-live?lat=37.20&lon=-3.60&min_kw=100")
        assert res_live.status_code == 200
        assert res_live.json()["station"]["id"] == "ok-farther"
    finally:
        app.dependency_overrides.clear()
        conn.close()


def test_planned_route_stops_skip_inactive_chargers() -> None:
    profile = VehicleEnergyProfile(
        soc_percent=60.0,
        usable_capacity_kwh=60.0,
        consumption_wh_per_km=180.0,
        reserve_soc_percent=10.0,
        max_charge_power_kw=150.0,
    )
    broken_best = CorridorMatch(
        station=_station("broken-hpc", power_kw=350.0, dynamic_status="OUTOFORDER"),
        deviation_m=50.0,
        route_position_m=150_000.0,
        extra_minutes=0.5,
        wrong_side=False,
        behind_route=False,
    )
    active_alt = CorridorMatch(
        station=_station("active-hpc", power_kw=150.0, dynamic_status="AVAILABLE"),
        deviation_m=400.0,
        route_position_m=145_000.0,
        extra_minutes=1.5,
        wrong_side=False,
        behind_route=False,
    )

    planned, _warnings, _projected = build_planned_route_stops(
        [broken_best, active_alt],
        origin_position_km=0.0,
        destination_distance_km=320.0,
        profile=profile,
        route_distance_km=320.0,
        route_duration_minutes=190.0,
    )
    assert len(planned) >= 1
    assert all(stop.station.id != "broken-hpc" for stop in planned)
    assert planned[0].station.id == "active-hpc"


def test_emergency_plan_excludes_inactive_or_warns_when_all_inactive() -> None:
    profile = VehicleEnergyProfile(
        soc_percent=12.0,
        usable_capacity_kwh=60.0,
        consumption_wh_per_km=180.0,
        reserve_soc_percent=10.0,
    )
    broken = _station("only-broken", dynamic_status="INOPERATIVE")
    ok = _station("ok-station", dynamic_status="AVAILABLE")

    plan_mixed = build_emergency_charging_plan([(broken, 2.0), (ok, 5.0)], profile=profile)
    assert [s.station.id for s in plan_mixed.stops] == ["ok-station"]

    plan_all_broken = build_emergency_charging_plan([(broken, 2.0)], profile=profile)
    assert [s.station.id for s in plan_all_broken.stops] == ["only-broken"]
    assert any("fuera de servicio" in w.lower() for w in plan_all_broken.warnings)
