from __future__ import annotations

import sqlite3
from unittest.mock import MagicMock, patch

from fastapi.testclient import TestClient

from api.config import settings
from api.dependencies import get_repository
from api.integrations.google_places_ev import (
    clear_google_places_ev_cache,
    fetch_google_places_ev_area,
)
from api.main import app
from db.repository import StationRepository
from models.station import Connector, Station, StationLocation


def _local_station(station_id: str, lat: float, lon: float) -> Station:
    return Station(
        id=station_id,
        source="datex2_es",
        country="ES",
        site_name="Cargador Local",
        operator="Iberdrola",
        location=StationLocation(lat=lat, lon=lon, address="Av. Local 1"),
        connectors=[Connector(connector_type="CCS2", power_kw=100.0)],
        max_power_kw=100.0,
        access="public",
        raw_ref=station_id,
    )


def test_fetch_google_places_ev_area_parses_and_caches() -> None:
    clear_google_places_ev_cache()
    calls = 0

    def fake_post(url: str, *, json: dict, headers: dict, timeout: float):
        nonlocal calls
        calls += 1
        assert json["maxResultCount"] == 20
        assert "places.formattedAddress" in headers["X-Goog-FieldMask"]
        resp = MagicMock()
        resp.status_code = 200
        resp.json.return_value = {
            "places": [
                {
                    "id": "ChIJ-extra-1",
                    "displayName": {"text": "Supercharger Sierra"},
                    "formattedAddress": "Autovía A-92, km 250",
                    "location": {"latitude": 37.21, "longitude": -3.59},
                    "businessStatus": "OPERATIONAL",
                    "googleMapsUri": "https://maps.google.com/?cid=42",
                    "rating": 4.7,
                    "userRatingCount": 85,
                    "evChargeOptions": {
                        "connectorCount": 8,
                        "connectorAggregations": [
                            {
                                "maxChargeRateKw": 250,
                                "count": 8,
                                "availableCount": 6,
                                "outOfServiceCount": 0,
                            }
                        ],
                    },
                }
            ]
        }
        return resp

    with patch("api.integrations.google_places_ev.httpx.post", side_effect=fake_post):
        first = fetch_google_places_ev_area(37.20, -3.60, radius_m=10_000, api_key="test-key")
        second = fetch_google_places_ev_area(37.20, -3.60, radius_m=10_000, api_key="test-key")

    assert calls == 1
    assert len(first) == 1
    assert second == first
    assert first[0].place_id == "ChIJ-extra-1"
    assert first[0].available_count == 6
    assert first[0].max_charge_rate_kw == 250.0


def test_api_google_places_area_dedupes_local_and_filters_closed() -> None:
    clear_google_places_ev_cache()
    conn = sqlite3.connect(":memory:", check_same_thread=False)
    conn.row_factory = sqlite3.Row
    repo = StationRepository(conn)
    repo.upsert_stations([_local_station("es-existing-1", 37.2000, -3.6000)])

    fake_payload = {
        "places": [
            # Mismo sitio que la estación local (<150 m) -> deduplicado
            {
                "id": "ChIJ-dup",
                "displayName": {"text": "Cargador Local"},
                "location": {"latitude": 37.2002, "longitude": -3.6001},
                "businessStatus": "OPERATIONAL",
                "evChargeOptions": {"connectorCount": 2},
            },
            # Cerrado temporalmente -> excluido por defecto
            {
                "id": "ChIJ-closed",
                "displayName": {"text": "Poste Cerrado"},
                "location": {"latitude": 37.2050, "longitude": -3.6050},
                "businessStatus": "CLOSED_TEMPORARILY",
            },
            # Cargador extra real que nuestra BD no tenía
            {
                "id": "ChIJ-new-tesla",
                "displayName": {"text": "Tesla Supercharger Nuevo"},
                "formattedAddress": "Ctra. Nacional 323",
                "location": {"latitude": 37.2200, "longitude": -3.5800},
                "businessStatus": "OPERATIONAL",
                "googleMapsUri": "https://maps.google.com/?cid=777",
                "rating": 4.8,
                "userRatingCount": 40,
                "evChargeOptions": {
                    "connectorCount": 12,
                    "connectorAggregations": [
                        {
                            "maxChargeRateKw": 250,
                            "count": 12,
                            "availableCount": 10,
                            "outOfServiceCount": 0,
                        }
                    ],
                },
            },
        ]
    }

    resp_mock = MagicMock()
    resp_mock.status_code = 200
    resp_mock.json.return_value = fake_payload

    app.dependency_overrides[get_repository] = lambda: repo
    orig_key = settings.google_maps_api_key
    try:
        settings.google_maps_api_key = "test-key"
        client = TestClient(app)
        with patch("api.integrations.google_places_ev.httpx.post", return_value=resp_mock):
            res = client.get(
                "/api/v1/stations/google-places?lat=37.20&lon=-3.60&radius_m=10000&min_kw=100"
            )
        assert res.status_code == 200
        body = res.json()
        assert body["configured"] is True
        assert body["total_google"] == 3
        assert body["deduped_local_count"] == 1
        assert len(body["results"]) == 1
        extra = body["results"][0]
        assert extra["place_id"] == "ChIJ-new-tesla"
        assert extra["display_name"] == "Tesla Supercharger Nuevo"
        assert extra["available_count"] == 10
        assert extra["matched_local_station_id"] is None
    finally:
        app.dependency_overrides.pop(get_repository, None)
        settings.google_maps_api_key = orig_key
        conn.close()
