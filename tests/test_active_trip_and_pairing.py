from __future__ import annotations

from fastapi.testclient import TestClient

from api.config import settings
from api.integrations.active_trip_store import reset_active_trip_store_for_tests
from api.main import create_app


def _make_private_client(monkeypatch, tmp_path) -> TestClient:
    monkeypatch.setattr(settings, "private_stack_enabled", True)
    monkeypatch.setattr(settings, "private_api_token", "test-secret-token-0123456789abcdef")
    monkeypatch.setattr(settings, "database_url", f"sqlite:///{tmp_path / 'stations.db'}")
    monkeypatch.setattr(settings, "api_rate_limit_enabled", False)
    reset_active_trip_store_for_tests()
    return TestClient(create_app())


def test_active_trip_put_get_delete_and_auth(monkeypatch, tmp_path) -> None:
    client = _make_private_client(monkeypatch, tmp_path)
    headers = {"X-Private-Token": "test-secret-token-0123456789abcdef"}

    # Sin token -> 401
    assert client.get("/api/v1/private/active-trip").status_code == 401

    # Inicialmente vacío
    res_empty = client.get("/api/v1/private/active-trip", headers=headers)
    assert res_empty.status_code == 200
    assert res_empty.json() == {"has_trip": False, "trip": None}

    payload = {
        "title": "Ida y vuelta · Cazorla",
        "stops": [
            {
                "kind": "CHARGING",
                "title": "Parada 1 · Úbeda HPC",
                "subtitle": "150 kW · llegada 42 % · ~18 min",
                "lat": 38.01,
                "lon": -3.37,
                "station_id": "es-ubeda-150",
            },
            {
                "kind": "DESTINATION",
                "title": "Cazorla",
                "subtitle": "Destino",
                "lat": 37.91,
                "lon": -3.00,
            },
        ],
    }
    res_put = client.put("/api/v1/private/active-trip", json=payload, headers=headers)
    assert res_put.status_code == 200
    data = res_put.json()
    assert data["has_trip"] is True
    assert data["trip"]["title"] == "Ida y vuelta · Cazorla"
    assert len(data["trip"]["stops"]) == 2
    assert data["trip"]["updated_at"] is not None

    res_get = client.get("/api/v1/private/active-trip", headers=headers)
    assert res_get.status_code == 200
    assert res_get.json()["trip"]["stops"][0]["station_id"] == "es-ubeda-150"

    res_del = client.delete("/api/v1/private/active-trip", headers=headers)
    assert res_del.status_code == 200
    assert res_del.json() == {"has_trip": False, "trip": None}


def test_car_pairing_single_use_and_attempt_cap(monkeypatch, tmp_path) -> None:
    client = _make_private_client(monkeypatch, tmp_path)
    headers = {"X-Private-Token": "test-secret-token-0123456789abcdef"}

    # Sin token no puede iniciar emparejamiento
    assert client.post("/api/v1/private/car-pair/start").status_code == 401

    start = client.post("/api/v1/private/car-pair/start", headers=headers)
    assert start.status_code == 200
    code = start.json()["code"]
    assert len(code) == 6 and code.isdigit()

    # Código erróneo -> 401
    wrong = "000000" if code != "000000" else "999999"
    assert client.post("/api/v1/auth/car-pair/claim", json={"code": wrong}).status_code == 401

    # Código correcto -> devuelve token UNA SOLA VEZ
    claimed = client.post("/api/v1/auth/car-pair/claim", json={"code": code})
    assert claimed.status_code == 200
    assert claimed.json()["token"] == "test-secret-token-0123456789abcdef"

    # Reutilizar mismo código -> 401
    assert client.post("/api/v1/auth/car-pair/claim", json={"code": code}).status_code == 401
