from __future__ import annotations

from datetime import datetime

from pydantic import BaseModel, Field, computed_field

from models.station_access import AccessClass, inspect_station_access


class ExternalUserComment(BaseModel):
    rating: int | None = None
    comment: str | None = None
    username: str | None = None
    created_at: datetime | None = None
    checkin_label: str | None = None


class Connector(BaseModel):
    connector_type: str
    power_kw: float
    voltage_v: float | None = None
    current_a: float | None = None
    charging_mode: str | None = None


class StationLocation(BaseModel):
    lat: float
    lon: float
    address: str | None = None


class Station(BaseModel):
    id: str
    source: str
    country: str
    site_name: str | None = None
    operator: str | None = None
    location: StationLocation
    connectors: list[Connector] = Field(default_factory=list)
    max_power_kw: float = 0.0
    access: str | None = None
    payment_methods: list[str] = Field(default_factory=list)
    opening_hours: str | None = None
    raw_ref: str
    fetched_at: datetime | None = None
    source_version: str | None = None
    dynamic_status: str | None = None
    dynamic_price_eur_kwh: float | None = None
    dynamic_updated_at: datetime | None = None
    external_rating_avg: float | None = None
    external_rating_count: int = 0
    external_comments: list[ExternalUserComment] = Field(default_factory=list)
    external_rating_updated_at: datetime | None = None
    ocm_poi_id: int | None = None

    @computed_field
    @property
    def access_class(self) -> AccessClass:
        return inspect_station_access(self).access_class

    @computed_field
    @property
    def is_supermarket(self) -> bool:
        return inspect_station_access(self).is_supermarket

    @computed_field
    @property
    def is_indoor_parking(self) -> bool:
        return inspect_station_access(self).is_indoor_parking

    @computed_field
    @property
    def restricted_hours(self) -> bool:
        return inspect_station_access(self).restricted_hours

    @computed_field
    @property
    def sunday_closed(self) -> bool:
        return inspect_station_access(self).sunday_closed

    @computed_field
    @property
    def likely_closed_now(self) -> bool:
        return inspect_station_access(self).likely_closed_now

    @computed_field
    @property
    def access_warning(self) -> str | None:
        return inspect_station_access(self).access_warning


class ParseStats(BaseModel):
    sites_seen: int = 0
    sites_parsed: int = 0
    sites_skipped: int = 0
    skip_reasons: dict[str, int] = Field(default_factory=dict)


class ParseResult(BaseModel):
    stations: list[Station]
    stats: ParseStats
    source: str
    country: str
    source_version: str | None = None
