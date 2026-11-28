from __future__ import annotations

from models.station import Station

INACTIVE_DYNAMIC_STATUSES = frozenset({"OUTOFORDER", "INOPERATIVE", "REMOVED", "OUTOFSERVICE"})
BUSY_DYNAMIC_STATUSES = frozenset({"CHARGING", "RESERVED", "BLOCKED", "OCCUPIED"})
AVAILABLE_DYNAMIC_STATUSES = frozenset({"AVAILABLE"})


def normalize_dynamic_status(status: str | None) -> str | None:
    if not status:
        return None
    cleaned = status.strip().upper()
    return cleaned or None


def is_inactive_status(status: str | None) -> bool:
    normalized = normalize_dynamic_status(status)
    return normalized in INACTIVE_DYNAMIC_STATUSES


def is_station_inactive(station: Station) -> bool:
    return is_inactive_status(station.dynamic_status)


def dynamic_status_penalty(status: str | None) -> float:
    """Penalización relativa por estado dinámico REVE para ordenación de paradas."""
    normalized = normalize_dynamic_status(status)
    if normalized in AVAILABLE_DYNAMIC_STATUSES:
        return 0.0
    if normalized in BUSY_DYNAMIC_STATUSES:
        return 1.0
    if normalized in INACTIVE_DYNAMIC_STATUSES:
        return 10.0
    # Sin telemetría en vivo: ligera desventaja frente a un cargador confirmado libre.
    return 0.35
