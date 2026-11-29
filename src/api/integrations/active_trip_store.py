from __future__ import annotations

import hmac
import json
import os
import secrets
import threading
import time
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from api.config import settings


def _active_trip_file_path() -> Path | None:
    url = settings.database_url.strip()
    if not url.startswith("sqlite:///"):
        return None
    raw_path = url.removeprefix("sqlite:///")
    if not raw_path or raw_path == ":memory:":
        return None
    db_path = Path(raw_path)
    return db_path.parent / "active_trip.json"


@dataclass
class _PairingEntry:
    code: str
    expires_at: float
    remaining_attempts: int = 5


class _ActiveTripAndPairingStore:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._trip: dict[str, Any] | None = None
        self._loaded_from_disk = False
        self._pairing: _PairingEntry | None = None

    def _ensure_loaded_locked(self) -> None:
        if self._loaded_from_disk:
            return
        self._loaded_from_disk = True
        path = _active_trip_file_path()
        if path is None or not path.is_file():
            return
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(raw, dict) and isinstance(raw.get("stops"), list):
                self._trip = raw
        except Exception:
            self._trip = None

    def _persist_locked(self) -> None:
        path = _active_trip_file_path()
        if path is None:
            return
        try:
            if self._trip is None:
                if path.exists():
                    path.unlink(missing_ok=True)
                return
            path.parent.mkdir(parents=True, exist_ok=True)
            tmp_path = path.with_suffix(".json.tmp")
            tmp_path.write_text(
                json.dumps(self._trip, ensure_ascii=False),
                encoding="utf-8",
            )
            os.chmod(tmp_path, 0o600)
            os.replace(tmp_path, path)
        except OSError:
            # En tests con rutas solo lectura o temporales sin permisos mantenemos estado en memoria
            pass

    def save_trip(self, payload: dict[str, Any]) -> dict[str, Any]:
        stored = {
            **payload,
            "updated_at": datetime.now(UTC).isoformat(),
        }
        with self._lock:
            self._loaded_from_disk = True
            self._trip = stored
            self._persist_locked()
            return dict(stored)

    def get_trip(self) -> dict[str, Any] | None:
        with self._lock:
            self._ensure_loaded_locked()
            return dict(self._trip) if self._trip is not None else None

    def clear_trip(self) -> None:
        with self._lock:
            self._loaded_from_disk = True
            self._trip = None
            self._persist_locked()

    def create_pair_code(self, *, ttl_seconds: int = 300) -> tuple[str, int]:
        code = f"{secrets.randbelow(1_000_000):06d}"
        ttl = max(30, min(ttl_seconds, 600))
        with self._lock:
            self._pairing = _PairingEntry(
                code=code,
                expires_at=time.monotonic() + ttl,
                remaining_attempts=5,
            )
        return code, ttl

    def claim_pair_code(self, candidate: str) -> bool:
        cleaned = "".join(ch for ch in candidate.strip() if ch.isdigit())
        if len(cleaned) != 6:
            return False
        now = time.monotonic()
        with self._lock:
            entry = self._pairing
            if entry is None:
                return False
            if entry.expires_at <= now or entry.remaining_attempts <= 0:
                self._pairing = None
                return False
            if hmac.compare_digest(cleaned.encode(), entry.code.encode()):
                self._pairing = None
                return True
            entry.remaining_attempts -= 1
            if entry.remaining_attempts <= 0:
                self._pairing = None
            return False

    def reset_for_tests(self) -> None:
        with self._lock:
            self._trip = None
            self._loaded_from_disk = True
            self._pairing = None


_store = _ActiveTripAndPairingStore()


def save_active_trip(payload: dict[str, Any]) -> dict[str, Any]:
    return _store.save_trip(payload)


def get_active_trip() -> dict[str, Any] | None:
    return _store.get_trip()


def clear_active_trip() -> None:
    _store.clear_trip()


def create_car_pair_code(*, ttl_seconds: int = 300) -> tuple[str, int]:
    return _store.create_pair_code(ttl_seconds=ttl_seconds)


def claim_car_pair_code(candidate: str) -> bool:
    return _store.claim_pair_code(candidate)


def reset_active_trip_store_for_tests() -> None:
    _store.reset_for_tests()
