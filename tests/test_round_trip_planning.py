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


def test_assign_stop_arrival_timings_resets_between_outbound_and_return() -> None:
    from api.routing.charging_plan import PlannedRouteStop
    from api.routing.trip_metrics import assign_stop_arrival_timings

    s1 = _make_station("s1", 38.0, -1.5, 150.0)
    s2 = _make_station("s2", 39.2, -2.0, 150.0)
    s3 = _make_station("s3", 38.5, -1.7, 150.0)
    raw = [
        PlannedRouteStop(
            order=1,
            station=s1,
            deviation_km=0.5,
            route_distance_km=160.0,
            extra_minutes=1.0,
            wrong_side=False,
            distance_from_origin_km=160.0,
            leg_distance_km=160.0,
            leg_driving_minutes=95.0,
            soc_arrival_pct=25.0,
            soc_departure_pct=80.0,
            charge_minutes=20.0,
            classification="safe",
            trip_leg="outbound",
        ),
        PlannedRouteStop(
            order=2,
            station=s2,
            deviation_km=0.5,
            route_distance_km=310.0,
            extra_minutes=1.0,
            wrong_side=False,
            distance_from_origin_km=310.0,
            leg_distance_km=150.0,
            leg_driving_minutes=85.0,
            soc_arrival_pct=28.0,
            soc_departure_pct=75.0,
            charge_minutes=18.0,
            classification="safe",
            trip_leg="outbound",
        ),
        PlannedRouteStop(
            order=3,
            station=s3,
            deviation_km=0.5,
            route_distance_km=210.0,
            extra_minutes=1.0,
            wrong_side=False,
            distance_from_origin_km=210.0,
            leg_distance_km=210.0,
            leg_driving_minutes=125.0,
            soc_arrival_pct=24.0,
            soc_departure_pct=80.0,
            charge_minutes=22.0,
            classification="safe",
            trip_leg="return",
        ),
    ]
    timed = assign_stop_arrival_timings(raw)
    assert timed[0].cumulative_arrival_minutes == 95.0
    # 95 (conducción) + 20 (carga) + 85 (conducción tramo 2) = 200 min
    assert timed[1].cumulative_arrival_minutes == 200.0
    # Al cambiar a vuelta se resetea el reloj al salir del destino
    assert timed[2].cumulative_arrival_minutes == 125.0


def test_round_trip_with_destination_stay_resets_return_soc_to_90(monkeypatch) -> None:
    from api import charging_plan_service as svc
    from api.routing.osrm import OsrmRoute, RouteAlternativesSummary

    origin = (37.6056, -0.9864)
    stay_dest = (40.4494, -2.3125)
    mid_out = (39.02, -1.65)

    def fake_fetch_routes(o_lat, o_lon, d_lat, d_lon, *, route_preference="fastest", avoid_highways=True, waypoints=None):
        coords = [(o_lon, o_lat), ((o_lon + d_lon) / 2.0, (o_lat + d_lat) / 2.0), (d_lon, d_lat)]
        route = OsrmRoute(distance_m=380_000.0, duration_s=13_200.0, coordinates=coords)
        alts = RouteAlternativesSummary(
            geodesic_distance_km=335.0,
            shortest_distance_km=380.0,
            shortest_duration_minutes=220.0,
            fastest_distance_km=380.0,
            fastest_duration_minutes=220.0,
        )
        return route, alts, [], {"fastest": route}

    monkeypatch.setattr(svc, "fetch_osrm_route_with_alternatives", fake_fetch_routes)

    stations = [
        _make_station("mid-hpc", lat=mid_out[0], lon=mid_out[1], power_kw=150.0),
        _make_station("dest-ac", lat=stay_dest[0], lon=stay_dest[1], power_kw=20.0),
        _make_station("backup-150", lat=40.07, lon=-2.13, power_kw=150.0),
    ]

    class FakeRepo:
        def search(
            self,
            *,
            west=None,
            south=None,
            east=None,
            north=None,
            min_kw=None,
            max_kw=None,
            countries=None,
            limit=10_000,
            offset=0,
            **_kwargs,
        ):
            out = []
            for st in stations:
                if west is not None and st.location.lon < west:
                    continue
                if east is not None and st.location.lon > east:
                    continue
                if south is not None and st.location.lat < south:
                    continue
                if north is not None and st.location.lat > north:
                    continue
                if min_kw is not None and st.max_power_kw < min_kw:
                    continue
                if max_kw is not None and st.max_power_kw > max_kw:
                    continue
                out.append(st)
            return out[offset : offset + limit]

    built = svc.build_charging_plan(
        FakeRepo(),  # type: ignore[arg-type]
        origin_lat=origin[0],
        origin_lon=origin[1],
        dest_lat=origin[0],
        dest_lon=origin[1],
        waypoints=[stay_dest],
        soc_percent=80.0,
        usable_capacity_kwh=57.5,
        consumption_wh_per_km=160.0,
        max_charge_power_kw=170.0,
        include_destination_stay=True,
        destination_departure_soc_pct=90.0,
    )

    assert built.destination_stay is not None
    assert built.destination_stay.reset_applied is True
    assert built.destination_stay.departure_soc_pct == 90.0
    assert built.destination_stay.outbound_distance_km == 380.0
    assert built.destination_stay.return_distance_km == 380.0
    assert built.route_distance_km == 760.0
    legs = [s.trip_leg for s in built.computation.planned_stops]
    assert "outbound" in legs
    assert "return" in legs
    for s in built.computation.planned_stops:
        assert s.cumulative_arrival_minutes is not None
        assert s.cumulative_arrival_minutes > 0.0
    # Con salida de vuelta al 90 % en vez de 80 %, llega a la parada intermedia de vuelta con más batería
    out_stop = next(s for s in built.computation.planned_stops if s.trip_leg == "outbound")
    ret_stop = next(s for s in built.computation.planned_stops if s.trip_leg == "return")
    assert ret_stop.soc_arrival_pct > out_stop.soc_arrival_pct
