from __future__ import annotations

from models.station import Station
from models.station_access import (
    PARKING_KEYWORDS,
    RETAIL_COMMERCIAL_KEYWORDS,
    SUPERMARKET_KEYWORDS,
    StationAccessProfile,
    inspect_station_access,
)

CC_KEYWORDS = SUPERMARKET_KEYWORDS + RETAIL_COMMERCIAL_KEYWORDS

# Super/CC con DC ≥ este umbral se mantienen en mapa y plan (carga + compra/comer).
COMMERCIAL_KEEP_MIN_KW = 60.0

__all__ = [
    "CC_KEYWORDS",
    "COMMERCIAL_KEEP_MIN_KW",
    "PARKING_KEYWORDS",
    "StationAccessProfile",
    "classify_access",
    "has_ad_hoc_payment",
    "inspect_station_access",
    "is_high_power_commercial",
    "passes_access_filters",
]


def classify_access(station: Station) -> str:
    return inspect_station_access(station).access_class


def is_high_power_commercial(station: Station, *, min_kw: float = COMMERCIAL_KEEP_MIN_KW) -> bool:
    return classify_access(station) == "commercial_parking" and station.max_power_kw >= min_kw


def has_ad_hoc_payment(station: Station) -> bool:
    if not station.payment_methods:
        return True
    ad_hoc_tokens = {"card", "nfc", "creditcard", "debitcard", "credit", "debit"}
    return any(method.lower() in ad_hoc_tokens for method in station.payment_methods)


def passes_access_filters(
    station: Station,
    *,
    public_open_only: bool = False,
    exclude_commercial: bool = False,
    exclude_parking: bool = False,
    exclude_restricted_hours: bool = False,
    ad_hoc_only: bool = False,
) -> bool:
    profile = inspect_station_access(station)
    access_class = profile.access_class

    if exclude_commercial and access_class == "commercial_parking":
        return False

    if exclude_restricted_hours and (profile.restricted_hours or profile.is_supermarket):
        return False

    if exclude_parking and profile.is_indoor_parking:
        return False

    if public_open_only and access_class == "indoor":
        return False

    if public_open_only and access_class == "commercial_parking":
        return station.max_power_kw >= COMMERCIAL_KEEP_MIN_KW

    if ad_hoc_only and not has_ad_hoc_payment(station):
        return False

    return True
