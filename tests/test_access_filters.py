from __future__ import annotations

from api.access_filters import classify_access, passes_access_filters
from models.station import Connector, Station, StationLocation


def _station(
    site_name: str | None = None,
    address: str | None = None,
    access: str | None = "public",
    payment_methods: list[str] | None = None,
    max_power_kw: float = 22.0,
) -> Station:
    return Station(
        id="test-1",
        source="es-nap-dgt",
        country="ES",
        site_name=site_name,
        location=StationLocation(lat=40.4, lon=-3.7, address=address),
        connectors=[Connector(connector_type="iec62196T2", power_kw=max_power_kw)],
        max_power_kw=max_power_kw,
        access=access,
        payment_methods=payment_methods or [],
        raw_ref="test-1",
    )


def test_classify_commercial_from_name() -> None:
    station = _station(site_name="Centro Comercial Nevada")
    assert classify_access(station) == "commercial_parking"


def test_classify_public_open() -> None:
    station = _station(site_name="Calle Mayor", access="public")
    assert classify_access(station) == "public_open"


def test_exclude_commercial_filter() -> None:
    commercial = _station(site_name="Shopping Xanadú")
    public = _station(site_name="Plaza del Carmen")
    assert passes_access_filters(commercial, exclude_commercial=True) is False
    assert passes_access_filters(public, exclude_commercial=True) is True


def test_ad_hoc_only_filter() -> None:
    app_only = _station(payment_methods=["app"])
    card = _station(payment_methods=["card"])
    assert passes_access_filters(app_only, ad_hoc_only=True) is False
    assert passes_access_filters(card, ad_hoc_only=True) is True


def test_public_open_only_keeps_high_power_commercial() -> None:
    mercadona_slow = _station(site_name="Mercadona Centro", max_power_kw=22.0)
    cc_fast = _station(site_name="CC Mazarrón Park", max_power_kw=90.0)
    assert passes_access_filters(mercadona_slow, public_open_only=True) is False
    assert passes_access_filters(cc_fast, public_open_only=True) is True


def test_exclude_commercial_still_drops_all_commercial() -> None:
    cc_fast = _station(site_name="CC Mazarrón Park", max_power_kw=90.0)
    assert passes_access_filters(cc_fast, exclude_commercial=True) is False


def test_exclude_parking_filter() -> None:
    parking = _station(site_name="Parking Almadrabillas", address="C. Ángel Jover 2")
    street = _station(site_name="Plaza del Carmen", address="Plaza del Carmen 1")
    assert classify_access(parking) == "public_parking"
    assert passes_access_filters(parking, exclude_parking=True) is False
    assert passes_access_filters(street, exclude_parking=True) is True


def test_public_open_with_exclude_parking() -> None:
    parking = _station(site_name="ALPARKING Rambla", access="public")
    street = _station(site_name="Calle Real", access="public")
    assert passes_access_filters(parking, public_open_only=True, exclude_parking=True) is False
    assert passes_access_filters(street, public_open_only=True, exclude_parking=True) is True


def test_supermarket_consum_detected_and_sunday_aware() -> None:
    from datetime import datetime
    from zoneinfo import ZoneInfo

    from models.station_access import inspect_station_access

    consum = Station(
        id="consum-100",
        source="es-nap-dgt",
        country="ES",
        site_name="Consum - Villajoyosa",
        operator="CHARGING TOGETHER SL",
        location=StationLocation(lat=38.5, lon=-0.23, address="Calle Principal 11"),
        connectors=[Connector(connector_type="CCS2", power_kw=100.0)],
        max_power_kw=100.0,
        access="public",
        opening_hours=(
            "Lunes (09:00 - 21:30) Martes (09:00 - 21:30) Miercoles (09:00 - 21:30) "
            "Jueves (09:00 - 21:30) Viernes (09:00 - 21:30) Sabado (09:00 - 21:30)"
        ),
        raw_ref="consum-100",
    )
    tz = ZoneInfo("Europe/Madrid")
    tuesday_noon = datetime(2026, 11, 24, 12, 0, tzinfo=tz)
    sunday_noon = datetime(2026, 11, 29, 12, 0, tzinfo=tz)
    tuesday_night = datetime(2026, 11, 24, 23, 0, tzinfo=tz)

    p_tue = inspect_station_access(consum, now=tuesday_noon)
    p_sun = inspect_station_access(consum, now=sunday_noon)
    p_night = inspect_station_access(consum, now=tuesday_night)

    assert p_tue.is_supermarket is True
    assert p_tue.restricted_hours is True
    assert p_tue.sunday_closed is True
    assert p_tue.likely_closed_now is False
    assert p_sun.likely_closed_now is True
    assert p_night.likely_closed_now is True
    assert passes_access_filters(consum, exclude_restricted_hours=True) is False
    assert passes_access_filters(consum, exclude_restricted_hours=False) is True


def test_exclude_parking_also_drops_restricted_telpark_apk_and_hotels() -> None:
    telpark = _station(site_name="Telpark - San Agustín", access="restricted", max_power_kw=22.0)
    apk = Station(
        id="apk-1",
        source="es-nap-dgt",
        country="ES",
        site_name="Escolapios",
        operator="APK ELECTRIC, S.L.",
        location=StationLocation(lat=37.17, lon=-3.60, address="Virgen del Mayor Dolor 11"),
        connectors=[Connector(connector_type="iec62196T2", power_kw=7.4)],
        max_power_kw=7.4,
        access=None,
        raw_ref="apk-1",
    )
    hotel = _station(site_name="21XP22", address="Hotel Vincci Albayzín - Carrera de la Virgen", max_power_kw=22.0)
    street = _station(site_name="E-GR-001", address="Calle María Moliner 1", access="public", max_power_kw=22.0)

    assert passes_access_filters(telpark, exclude_parking=True) is False
    assert passes_access_filters(apk, exclude_parking=True) is False
    assert passes_access_filters(hotel, exclude_parking=True) is False
    assert passes_access_filters(street, exclude_parking=True) is True


def test_destination_stay_segments_surface_vs_parking_slow_chargers() -> None:
    from api.routing.charging_plan import VehicleEnergyProfile
    from api.routing.destination_stay import analyze_destination_stay

    profile = VehicleEnergyProfile(
        soc_percent=75.0,
        usable_capacity_kwh=57.5,
        consumption_wh_per_km=160.0,
    )
    telpark = _station(site_name="Telpark Centro", access="restricted", max_power_kw=22.0)
    advice = analyze_destination_stay([(telpark, 0.4)], profile=profile, radius_km=10.0)
    assert advice.bands.ac_slow == 1
    assert advice.bands.ac_slow_surface == 0
    assert advice.bands.ac_slow_parking == 1
    assert any("en superficie" in w for w in advice.warnings)


def test_planned_stop_alternatives_prioritize_unrestricted_over_supermarket() -> None:
    from api.routing.station_reliability import find_planned_stop_alternatives

    consum = Station(
        id="consum-1",
        source="es-nap-dgt",
        country="ES",
        site_name="Consum Benaguasil",
        location=StationLocation(lat=39.59, lon=-0.58, address="Av. Principal"),
        connectors=[Connector(connector_type="CCS2", power_kw=100.0)],
        max_power_kw=100.0,
        access="public",
        raw_ref="consum-1",
    )
    lidl_close = Station(
        id="lidl-close",
        source="es-nap-dgt",
        country="ES",
        site_name="Lidl Cercano",
        location=StationLocation(lat=39.60, lon=-0.58, address="Polígono"),
        connectors=[Connector(connector_type="CCS2", power_kw=150.0)],
        max_power_kw=150.0,
        access="public",
        raw_ref="lidl-close",
    )
    highway_24h = Station(
        id="zunder-24h",
        source="es-nap-dgt",
        country="ES",
        site_name="Zunder Autovía A7",
        location=StationLocation(lat=39.63, lon=-0.58, address="Autovía A-7"),
        connectors=[Connector(connector_type="CCS2", power_kw=180.0)],
        max_power_kw=180.0,
        access="public",
        opening_hours="24/7",
        raw_ref="zunder-24h",
    )

    class _FakeRepo:
        def search(self, **_kwargs):
            return [consum, lidl_close, highway_24h]

    alts = find_planned_stop_alternatives(_FakeRepo(), consum, radius_km=30.0, limit=2)
    assert len(alts) == 2
    assert alts[0][0].id == "zunder-24h"
    assert alts[1][0].id == "lidl-close"
