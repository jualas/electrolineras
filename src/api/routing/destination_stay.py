from __future__ import annotations

from dataclasses import dataclass

from api.routing.charging_plan import (
    ChargingStrategyOption,
    VehicleEnergyProfile,
    clamp_display_soc_pct,
    effective_consumption_wh_per_km,
)
from api.routing.station_status import is_station_inactive
from models.station import Station
from models.station_access import inspect_station_access

STRATEGY_ARRIVE_WITH_BUFFER = "arrive_with_buffer"

POWER_BAND_AC_SLOW = "ac_slow"
POWER_BAND_AC_FAST = "ac_fast"
POWER_BAND_DC = "dc_fast"
POWER_BAND_HPC = "hpc"


@dataclass(frozen=True)
class DestinationChargingBands:
    ac_slow: int
    ac_fast: int
    dc_fast: int
    hpc: int
    total: int
    best_max_kw: float
    nearest_km: float | None
    ac_slow_surface: int = 0
    ac_slow_parking: int = 0


@dataclass(frozen=True)
class DestinationStayAdvice:
    radius_km: float
    local_mobility_km: float
    local_soc_needed_pct: float
    recommended_soc_at_arrival_pct: float
    minimum_soc_at_arrival_pct: float
    projected_soc_at_arrival_pct: float | None
    arrival_gap_pct: float | None
    bands: DestinationChargingBands
    infrastructure_level: str
    charge_time_hint: str
    summary: str
    warnings: list[str]
    fast_backup_radius_km: float = 50.0
    fast_backup_min_soc_pct: float | None = None
    fast_backup_station: tuple[Station, float] | None = None


def classify_power_band(max_kw: float) -> str:
    if max_kw >= 150:
        return POWER_BAND_HPC
    if max_kw >= 43:
        return POWER_BAND_DC
    if max_kw > 22:
        return POWER_BAND_AC_FAST
    return POWER_BAND_AC_SLOW


def _band_counts(stations: list[Station]) -> DestinationChargingBands:
    counts = {POWER_BAND_AC_SLOW: 0, POWER_BAND_AC_FAST: 0, POWER_BAND_DC: 0, POWER_BAND_HPC: 0}
    ac_slow_surface = 0
    ac_slow_parking = 0
    best_kw = 0.0
    for station in stations:
        band = classify_power_band(station.max_power_kw)
        counts[band] += 1
        if band == POWER_BAND_AC_SLOW:
            access_profile = inspect_station_access(station)
            if access_profile.is_indoor_parking:
                ac_slow_parking += 1
            else:
                ac_slow_surface += 1
        best_kw = max(best_kw, station.max_power_kw)
    return DestinationChargingBands(
        ac_slow=counts[POWER_BAND_AC_SLOW],
        ac_slow_surface=ac_slow_surface,
        ac_slow_parking=ac_slow_parking,
        ac_fast=counts[POWER_BAND_AC_FAST],
        dc_fast=counts[POWER_BAND_DC],
        hpc=counts[POWER_BAND_HPC],
        total=len(stations),
        best_max_kw=round(best_kw, 1),
        nearest_km=None,
    )


def _pick_fast_backup_station(
    candidates: list[tuple[Station, float]] | None,
    *,
    max_radius_km: float,
) -> tuple[Station, float] | None:
    if not candidates:
        return None
    eligible: list[tuple[tuple[int, int, float], Station, float]] = []
    for station, dist_km in candidates:
        if dist_km > max_radius_km or station.max_power_kw < 50.0 or is_station_inactive(station):
            continue
        access_penalty = 1 if (station.restricted_hours or station.is_supermarket or station.is_indoor_parking) else 0
        # Priorizar sin horario comercial y distancia razonable (con leve preferencia por ≥150 kW si está a distancia similar)
        power_bonus_km = -8.0 if station.max_power_kw >= 150.0 else 0.0
        eligible.append(((access_penalty, 0 if station.max_power_kw >= 100.0 else 1, dist_km + power_bonus_km), station, dist_km))
    if not eligible:
        return None
    eligible.sort(key=lambda item: item[0])
    _, best_station, best_km = eligible[0]
    return best_station, round(best_km, 1)


def analyze_destination_stay(
    stations_with_distance: list[tuple[Station, float]],
    *,
    profile: VehicleEnergyProfile,
    radius_km: float,
    local_mobility_km: float = 40.0,
    projected_soc_at_arrival_pct: float | None = None,
    fast_backup_candidates: list[tuple[Station, float]] | None = None,
    fast_backup_radius_km: float = 50.0,
) -> DestinationStayAdvice:
    active_stations_with_distance = [
        (station, dist) for station, dist in stations_with_distance if not is_station_inactive(station)
    ]
    stations = [station for station, _ in active_stations_with_distance]
    bands = _band_counts(stations)
    if active_stations_with_distance:
        nearest_km = min(distance_km for _, distance_km in active_stations_with_distance)
        bands = DestinationChargingBands(
            ac_slow=bands.ac_slow,
            ac_slow_surface=bands.ac_slow_surface,
            ac_slow_parking=bands.ac_slow_parking,
            ac_fast=bands.ac_fast,
            dc_fast=bands.dc_fast,
            hpc=bands.hpc,
            total=bands.total,
            best_max_kw=bands.best_max_kw,
            nearest_km=round(nearest_km, 2),
        )

    consumption_kwh_per_km = effective_consumption_wh_per_km(profile) / 1000.0
    local_soc_needed = 0.0
    if profile.usable_capacity_kwh > 0 and local_mobility_km > 0:
        local_energy_kwh = local_mobility_km * consumption_kwh_per_km
        local_soc_needed = (local_energy_kwh / profile.usable_capacity_kwh) * 100.0

    fast_backup = _pick_fast_backup_station(
        fast_backup_candidates,
        max_radius_km=fast_backup_radius_km,
    )
    fast_backup_min_soc: float | None = None
    if fast_backup is not None and profile.usable_capacity_kwh > 0:
        # Factor 1.25 sobre línea recta para estimar distancia real por carretera + reserva de seguridad
        road_to_backup_km = fast_backup[1] * 1.25
        backup_soc = (road_to_backup_km * consumption_kwh_per_km / profile.usable_capacity_kwh) * 100.0
        fast_backup_min_soc = min(90.0, round(profile.reserve_soc_percent + backup_soc + 5.0, 1))

    minimum_soc = profile.reserve_soc_percent + local_soc_needed
    if fast_backup_min_soc is not None and bands.best_max_kw < 50.0:
        minimum_soc = max(minimum_soc, fast_backup_min_soc)
    warnings: list[str] = []

    if bands.total == 0:
        infrastructure_level = "none"
        recommended_soc = min(85.0, max(minimum_soc + 25.0, 50.0))
        charge_time_hint = (
            "Sin cargadores públicos activos en el radio analizado: llega con mucha batería "
            "o planifica una parada de carga antes del último tramo."
        )
        warnings.append("No hay cargadores detectados cerca del destino en el radio analizado.")
    elif bands.best_max_kw >= 100:
        infrastructure_level = "hpc"
        recommended_soc = max(minimum_soc, 20.0)
        charge_time_hint = (
            "HPC/DC rápido disponible: puedes llegar con menos batería y recuperar movilidad local en ~30–45 min."
        )
    elif bands.best_max_kw >= 43:
        infrastructure_level = "dc"
        recommended_soc = max(minimum_soc, 30.0)
        charge_time_hint = "DC disponible: cuenta 45–90 min de carga para movilidad local cómoda."
    elif bands.best_max_kw > 22:
        infrastructure_level = "ac_fast"
        recommended_soc = max(minimum_soc, 40.0)
        charge_time_hint = "Solo AC rápido (22–43 kW): útil durante la visita; verifica que esté operativo."
    else:
        infrastructure_level = "ac_slow"
        if fast_backup is not None and fast_backup_min_soc is not None:
            recommended_soc = max(fast_backup_min_soc, min(minimum_soc, 45.0))
            backup_st, backup_km = fast_backup
            backup_name = backup_st.site_name or backup_st.operator or backup_st.id
            charge_time_hint = (
                f"Carga lenta (≤22 kW) útil durante la visita (verifica que esté activa). "
                f"Plan B rápido a {backup_km:.1f} km ({backup_name}, {backup_st.max_power_kw:.0f} kW): "
                f"llega con ≥{fast_backup_min_soc:.0f} % para alcanzarlo si el lento falla."
            )
        else:
            recommended_soc = max(minimum_soc, 50.0)
            charge_time_hint = (
                "Infraestructura lenta (≤22 kW) sin rápido en 50 km: verifica que el poste funcione "
                "y llega con margen alto (≥50 %)."
            )
            if fast_backup_candidates is not None:
                warnings.append(
                    f"Sin cargador rápido (≥50 kW) de respaldo en {fast_backup_radius_km:.0f} km alrededor del destino."
                )

    recommended_soc = min(95.0, round(recommended_soc, 1))
    minimum_soc = min(95.0, round(minimum_soc, 1))
    local_soc_needed = round(local_soc_needed, 1)

    arrival_gap = None
    projected_display = (
        round(clamp_display_soc_pct(projected_soc_at_arrival_pct), 1)
        if projected_soc_at_arrival_pct is not None
        else None
    )
    if projected_soc_at_arrival_pct is not None:
        projected_for_gap = clamp_display_soc_pct(projected_soc_at_arrival_pct)
        arrival_gap = round(recommended_soc - projected_for_gap, 1)
        if projected_soc_at_arrival_pct < profile.reserve_soc_percent:
            warnings.append(
                "Sin paradas en ruta agotarías la batería antes de llegar al destino."
            )
        elif arrival_gap > 5:
            warnings.append(
                f"Con el plan actual llegarías con ~{projected_display:.0f} %; "
                f"recomendamos ≥{recommended_soc:.0f} % para moverte en la zona."
            )

    if bands.ac_slow > 0 and bands.ac_slow_surface == 0:
        warnings.append(
            "Los cargadores lentos (≤22 kW) del destino están dentro de parkings o garajes "
            "(sin lentos en superficie detectados)."
        )

    summary_parts = [
        f"{bands.total} cargadores en {radius_km:.0f} km",
        f"mejor potencia {bands.best_max_kw:.0f} kW",
        f"recomendado llegar con ≥{recommended_soc:.0f} %",
    ]
    if bands.ac_slow > 0:
        summary_parts.append(
            f"lentos superficie: {bands.ac_slow_surface}/{bands.ac_slow}"
        )
    if bands.nearest_km is not None:
        summary_parts.insert(1, f"más cercano {bands.nearest_km:.1f} km")

    return DestinationStayAdvice(
        radius_km=radius_km,
        local_mobility_km=local_mobility_km,
        local_soc_needed_pct=local_soc_needed,
        recommended_soc_at_arrival_pct=recommended_soc,
        minimum_soc_at_arrival_pct=minimum_soc,
        projected_soc_at_arrival_pct=projected_soc_at_arrival_pct,
        arrival_gap_pct=arrival_gap,
        bands=bands,
        infrastructure_level=infrastructure_level,
        charge_time_hint=charge_time_hint,
        summary=" · ".join(summary_parts),
        warnings=warnings,
        fast_backup_radius_km=fast_backup_radius_km,
        fast_backup_min_soc_pct=fast_backup_min_soc,
        fast_backup_station=fast_backup,
    )


def build_destination_buffer_strategy(advice: DestinationStayAdvice) -> ChargingStrategyOption | None:
    if advice.projected_soc_at_arrival_pct is None:
        return None
    if advice.arrival_gap_pct is None or advice.arrival_gap_pct <= 3:
        return None
    projected = advice.projected_soc_at_arrival_pct
    projected_label = (
        f"{clamp_display_soc_pct(projected):.0f} %"
        if projected is not None and projected < advice.recommended_soc_at_arrival_pct
        else f"{projected:.0f} %"
        if projected is not None
        else "—"
    )
    if projected is not None and projected < 0:
        projected_label = "agotada (sin paradas en ruta)"
    return ChargingStrategyOption(
        id=STRATEGY_ARRIVE_WITH_BUFFER,
        label="Llegar con margen en destino",
        station_id=None,
        soc_arrival_pct=advice.recommended_soc_at_arrival_pct,
        classification=None,
        summary=(
            f"Objetivo {advice.recommended_soc_at_arrival_pct:.0f} % al llegar "
            f"(sin paradas estimas {projected_label}). "
            f"{advice.charge_time_hint}"
        ),
    )


def append_destination_strategy(
    strategies: list[ChargingStrategyOption],
    advice: DestinationStayAdvice,
) -> list[ChargingStrategyOption]:
    extra = build_destination_buffer_strategy(advice)
    if extra is None:
        return strategies
    return [extra, *strategies]
