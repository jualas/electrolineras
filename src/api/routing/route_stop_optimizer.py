"""
Optimizador global de paradas (#6087): minimiza tiempo total (conducción + recarga DC).

Algoritmo: programación dinámica sobre candidatos del corredor (solo hacia delante),
con poda por bins espaciales para mantener n acotado.
"""

from __future__ import annotations

from dataclasses import dataclass

from api.routing.charging_plan import (
    CHARGING_MIN_ARRIVAL_SOC_PCT,
    MAX_PLANNED_ROUTE_STOPS,
    MIN_FORWARD_PROGRESS_KM,
    MIN_WORTHWHILE_CHARGE_MINUTES,
    MIN_WORTHWHILE_SOC_GAIN_PCT,
    ORIGIN_ZONE_MIN_FORWARD_KM,
    PREFERRED_ON_ROUTE_TIME_BONUS_MIN,
    PlannedRouteStop,
    VehicleEnergyProfile,
    _bump_departure_soc_for_next_hop,
    _is_final_driving_hop,
    _is_meaningful_charging_stop,
    _is_worth_charging_stop,
    _optimal_departure_soc_for_stop,
    _profile_at_soc,
    _stop_from_corridor_match,
    allows_origin_zone_charging,
    clamp_display_soc_pct,
    driving_minutes_for_distance,
    estimate_charge_minutes,
    estimate_charging_reach_km,
    estimate_range_km,
    first_stop_comfort_matches,
    hop_min_forward_km,
    resolve_avg_speed_kmh,
    soc_at_distance_km,
)
from api.routing.charging_preferences import ChargingPreferences, preferred_on_route_time_bonus_min
from api.routing.corridor import CorridorMatch
from api.routing.station_status import dynamic_status_penalty, is_station_inactive

_CANDIDATE_BIN_KM = 35.0
_MAX_CANDIDATES_PER_BIN = 6
_MAX_CANDIDATES = 120
_INF = 1e18


@dataclass(frozen=True)
class _RouteCandidate:
    match: CorridorMatch
    route_km: float
    deviation_km: float
    extra_minutes: float
    wrong_side: bool


@dataclass
class _NodeState:
    time_min: float
    dep_soc: float
    prev: int


def _route_km(match: CorridorMatch) -> float:
    return match.route_position_m / 1000.0


def _reduce_corridor_candidates(
    matches: list[CorridorMatch],
    *,
    origin_route_km: float,
    destination_km: float,
    origin_exclusion_km: float,
    min_forward_km: float = MIN_FORWARD_PROGRESS_KM,
) -> list[_RouteCandidate]:
    """Mantiene los mejores cargadores por bin espacial (~35 km)."""
    bins: dict[int, list[CorridorMatch]] = {}
    for match in matches:
        if is_station_inactive(match.station):
            continue
        km = _route_km(match)
        if km <= origin_route_km + min_forward_km:
            continue
        if km >= destination_km - 5.0:
            continue
        if origin_exclusion_km > 0 and (km - origin_route_km) < origin_exclusion_km - 1e-6:
            continue
        bin_id = int(km // _CANDIDATE_BIN_KM)
        bins.setdefault(bin_id, []).append(match)

    selected: list[_RouteCandidate] = []
    for bin_id, bin_matches in bins.items():
        ranked = sorted(
            bin_matches,
            key=lambda m: (
                dynamic_status_penalty(m.station.dynamic_status),
                m.deviation_m,
                -m.station.max_power_kw,
            ),
        )
        seen_in_bin: set[str] = set()
        for match in ranked:
            if match.station.id in seen_in_bin:
                continue
            seen_in_bin.add(match.station.id)
            selected.append(
                _RouteCandidate(
                    match=match,
                    route_km=_route_km(match),
                    deviation_km=match.deviation_m / 1000.0,
                    extra_minutes=match.extra_minutes,
                    wrong_side=match.wrong_side,
                )
            )
            if len(seen_in_bin) >= _MAX_CANDIDATES_PER_BIN or len(selected) >= _MAX_CANDIDATES:
                break
        if len(selected) >= _MAX_CANDIDATES:
            break

    selected.sort(key=lambda c: c.route_km)
    return selected


def _min_leg_km_for_stop(
    *,
    profile: VehicleEnergyProfile,
    from_soc: float,
    is_first_hop: bool = False,
    trip_start_soc: float | None = None,
) -> float:
    """Avance mínimo entre paradas: solo autonomía / zona origen."""
    start_soc = trip_start_soc if trip_start_soc is not None else from_soc
    return hop_min_forward_km(trip_start_soc_pct=start_soc, is_first_hop=is_first_hop)


def _worth_stop_transition(
    *,
    profile: VehicleEnergyProfile,
    from_soc: float,
    arrival_soc: float,
    departure_soc: float,
    charge_min: float,
    leg_km: float,
    cand_route_km: float,
    trip_start_route_km: float,
    origin_exclusion_km: float,
    is_first_hop: bool,
    avg_speed_kmh: float,
    route_preference: str | None = None,
) -> bool:
    _ = route_preference
    min_leg_km = _min_leg_km_for_stop(
        profile=profile,
        from_soc=from_soc,
        is_first_hop=is_first_hop,
        trip_start_soc=profile.soc_percent,
    )
    return _is_worth_charging_stop(
        arrival_soc_pct=arrival_soc,
        departure_soc_pct=departure_soc,
        charge_minutes=charge_min,
        leg_distance_km=leg_km,
        min_leg_km=min_leg_km,
        stop_route_km=cand_route_km,
        trip_start_route_km=trip_start_route_km,
        origin_exclusion_km=origin_exclusion_km if is_first_hop else 0.0,
        trip_start_soc_pct=profile.soc_percent,
        avg_speed_kmh=avg_speed_kmh,
    )


def _drive_and_arrival(
    profile: VehicleEnergyProfile,
    *,
    from_km: float,
    from_soc: float,
    to_km: float,
    avg_speed_kmh: float,
    extra_minutes: float,
) -> tuple[float, float, float] | None:
    leg_km = to_km - from_km
    if leg_km <= 0:
        return None
    segment = _profile_at_soc(profile, from_soc)
    charging_reach = estimate_charging_reach_km(segment)
    if leg_km > charging_reach + 1e-6:
        return None
    arrival = soc_at_distance_km(segment, leg_km)
    if arrival < CHARGING_MIN_ARRIVAL_SOC_PCT - 1e-6:
        return None
    drive_min = driving_minutes_for_distance(leg_km, avg_speed_kmh) + extra_minutes
    return leg_km, arrival, drive_min


def _charge_at_stop(
    *,
    profile: VehicleEnergyProfile,
    arrival_soc: float,
    candidate_km: float,
    destination_km: float,
    avg_speed_kmh: float,
    destination_target_soc: float,
    station_max_kw: float,
) -> tuple[float, float]:
    remaining = max(0.0, destination_km - candidate_km)
    is_final = _is_final_driving_hop(remaining, profile, avg_speed_kmh)
    departure = _optimal_departure_soc_for_stop(
        arrival_soc_pct=arrival_soc,
        remaining_km=remaining,
        profile=profile,
        destination_target_soc_pct=destination_target_soc,
        is_final_hop=is_final,
        avg_speed_kmh=avg_speed_kmh,
    )
    charge_min = estimate_charge_minutes(
        arrival_soc,
        departure,
        usable_capacity_kwh=profile.usable_capacity_kwh,
        max_power_kw=station_max_kw,
        vehicle_preset_id=profile.vehicle_preset_id,
        vehicle_max_charge_kw=profile.max_charge_power_kw,
    )
    return departure, charge_min


def _finish_from(
    profile: VehicleEnergyProfile,
    *,
    from_km: float,
    from_soc: float,
    destination_km: float,
    avg_speed_kmh: float,
    min_destination_soc: float,
) -> tuple[float, float] | None:
    remaining = destination_km - from_km
    if remaining <= 0:
        return 0.0, from_soc
    segment = _profile_at_soc(profile, from_soc)
    projected = soc_at_distance_km(segment, remaining)
    if projected + 1e-6 < min_destination_soc:
        return None
    drive_min = driving_minutes_for_distance(remaining, avg_speed_kmh)
    return drive_min, projected


def optimize_planned_route_stops(
    matches: list[CorridorMatch],
    *,
    origin_position_km: float,
    destination_distance_km: float,
    profile: VehicleEnergyProfile,
    safe_margin_pct: float = 15.0,
    adjusted_min_pct: float = 10.0,
    destination_target_soc_pct: float | None = None,
    max_stops: int = MAX_PLANNED_ROUTE_STOPS,
    preferences: ChargingPreferences | None = None,
    route_distance_km: float | None = None,
    route_duration_minutes: float | None = None,
    trip_start_route_km: float | None = None,
    route_preference: str | None = None,
) -> tuple[list[PlannedRouteStop], list[str], float | None] | None:
    """
    Devuelve el plan de mínimo tiempo total o None si no hay solución factible.
    """
    resolved_destination_soc = (
        destination_target_soc_pct
        if destination_target_soc_pct is not None
        else profile.min_destination_soc_pct
    )
    trip_start = origin_position_km if trip_start_route_km is None else trip_start_route_km
    avg_speed_kmh = resolve_avg_speed_kmh(route_distance_km, route_duration_minutes)
    # Batería-primero (#6162): sin exclusión por tiempo de conducción.
    origin_exclusion_km = 0.0

    distance_to_dest = max(0.0, destination_distance_km - origin_position_km)
    if distance_to_dest <= estimate_range_km(profile) + 1e-6:
        projected = soc_at_distance_km(profile, distance_to_dest)
        return [], [], round(clamp_display_soc_pct(projected), 1)

    early_first_stop_warning = False
    charging_reach_km = estimate_charging_reach_km(profile)
    origin_zone = allows_origin_zone_charging(profile.soc_percent)
    min_forward_km = hop_min_forward_km(
        trip_start_soc_pct=profile.soc_percent,
        is_first_hop=True,
    )

    candidates = _reduce_corridor_candidates(
        matches,
        origin_route_km=origin_position_km,
        destination_km=destination_distance_km,
        origin_exclusion_km=0.0,
        min_forward_km=min_forward_km,
    )
    if not candidates:
        return None

    # Comfort: preferir 1.ª parada con llegada ≥20 % si existe en el alcance.
    reach_end = origin_position_km + charging_reach_km
    reachable_first = [c for c in candidates if c.route_km <= reach_end + 1e-6]
    comfort_matches = first_stop_comfort_matches(
        [c.match for c in reachable_first],
        current_route_km=origin_position_km,
        profile=profile,
    )
    comfort_first_keys = {(m.station.id, round(m.route_position_m, 1)) for m in comfort_matches}
    if comfort_first_keys and len(comfort_first_keys) < len(reachable_first):
        early_first_stop_warning = True

    n = len(candidates)
    best: list[_NodeState | None] = [None] * n

    def _transition_cost(
        *,
        drive_min: float,
        charge_min: float,
        cand: _RouteCandidate,
        leg_km: float,
        is_first_hop: bool,
    ) -> float:
        bonus = preferred_on_route_time_bonus_min(
            cand.match.station.operator,
            preferences,
            cand.deviation_km,
            bonus_min=PREFERRED_ON_ROUTE_TIME_BONUS_MIN,
        )
        # Tiempo fijo realista por parada (salir de vía, aparcar, enchufar/autenticar y volver a salir)
        # para evitar partir un viaje en 2 micro-paradas cuando 1 parada en hub rápido es más ágil.
        cost = drive_min + charge_min + 8.0 - bonus
        # Preferencia suave por autonomía: penaliza 1.ª parada muy temprana (poco uso de batería).
        if (
            is_first_hop
            and not origin_zone
            and charging_reach_km > 0
            and leg_km + 1e-6 < charging_reach_km * 0.45
            and profile.soc_percent > 10.0
        ):
            shortfall_km = charging_reach_km * 0.45 - leg_km
            cost += shortfall_km / max(avg_speed_kmh, 1.0) * 60.0 * 0.25
        return cost

    # Salida → primera parada (solo alcanzables; comfort si hay alternativa ≥20 %).
    for j, cand in enumerate(candidates):
        if cand.route_km > reach_end + 1e-6:
            continue
        if comfort_first_keys and (cand.match.station.id, round(cand.match.route_position_m, 1)) not in comfort_first_keys:
            continue
        leg = _drive_and_arrival(
            profile,
            from_km=origin_position_km,
            from_soc=profile.soc_percent,
            to_km=cand.route_km,
            avg_speed_kmh=avg_speed_kmh,
            extra_minutes=cand.extra_minutes,
        )
        if leg is None:
            continue
        leg_km, arrival, drive_min = leg
        dep_soc, charge_min = _charge_at_stop(
            profile=profile,
            arrival_soc=arrival,
            candidate_km=cand.route_km,
            destination_km=destination_distance_km,
            avg_speed_kmh=avg_speed_kmh,
            destination_target_soc=resolved_destination_soc,
            station_max_kw=cand.match.station.max_power_kw,
        )
        if not _worth_stop_transition(
            profile=profile,
            from_soc=profile.soc_percent,
            arrival_soc=arrival,
            departure_soc=dep_soc,
            charge_min=charge_min,
            leg_km=leg_km,
            cand_route_km=cand.route_km,
            trip_start_route_km=trip_start,
            origin_exclusion_km=0.0,
            is_first_hop=True,
            avg_speed_kmh=avg_speed_kmh,
            route_preference=route_preference,
        ):
            useful = (
                charge_min + 1e-6 >= MIN_WORTHWHILE_CHARGE_MINUTES
                or (dep_soc - arrival) + 1e-6 >= MIN_WORTHWHILE_SOC_GAIN_PCT
            )
            if not (origin_zone or useful or early_first_stop_warning):
                continue
            if leg_km + 1e-6 < max(
                ORIGIN_ZONE_MIN_FORWARD_KM if origin_zone else MIN_FORWARD_PROGRESS_KM,
                0.0,
            ):
                continue
        best[j] = _NodeState(
            time_min=_transition_cost(
                drive_min=drive_min,
                charge_min=charge_min,
                cand=cand,
                leg_km=leg_km,
                is_first_hop=True,
            ),
            dep_soc=dep_soc,
            prev=-1,
        )

    # Parada → parada (solo hacia delante)
    for _hop in range(max_stops - 1):
        updated = False
        for i in range(n):
            state_i = best[i]
            if state_i is None:
                continue
            for j in range(i + 1, n):
                cand_j = candidates[j]
                leg = _drive_and_arrival(
                    profile,
                    from_km=candidates[i].route_km,
                    from_soc=state_i.dep_soc,
                    to_km=cand_j.route_km,
                    avg_speed_kmh=avg_speed_kmh,
                    extra_minutes=cand_j.extra_minutes,
                )
                if leg is None:
                    continue
                leg_km, arrival, drive_min = leg
                dep_soc, charge_min = _charge_at_stop(
                    profile=profile,
                    arrival_soc=arrival,
                    candidate_km=cand_j.route_km,
                    destination_km=destination_distance_km,
                    avg_speed_kmh=avg_speed_kmh,
                    destination_target_soc=resolved_destination_soc,
                    station_max_kw=cand_j.match.station.max_power_kw,
                )
                if not _worth_stop_transition(
                    profile=profile,
                    from_soc=state_i.dep_soc,
                    arrival_soc=arrival,
                    departure_soc=dep_soc,
                    charge_min=charge_min,
                    leg_km=leg_km,
                    cand_route_km=cand_j.route_km,
                    trip_start_route_km=trip_start,
                    origin_exclusion_km=origin_exclusion_km,
                    is_first_hop=False,
                    avg_speed_kmh=avg_speed_kmh,
                    route_preference=route_preference,
                ):
                    continue
                new_time = state_i.time_min + _transition_cost(
                    drive_min=drive_min,
                    charge_min=charge_min,
                    cand=cand_j,
                    leg_km=leg_km,
                    is_first_hop=False,
                )
                if best[j] is None or new_time < best[j].time_min - 1e-6:
                    best[j] = _NodeState(time_min=new_time, dep_soc=dep_soc, prev=i)
                    updated = True
        if not updated:
            break

    # Mejor llegada al destino (directo o tras paradas)
    best_total = _INF
    best_end_prev = -3
    best_projected = None

    direct = _finish_from(
        profile,
        from_km=origin_position_km,
        from_soc=profile.soc_percent,
        destination_km=destination_distance_km,
        avg_speed_kmh=avg_speed_kmh,
        min_destination_soc=resolved_destination_soc,
    )
    if direct is not None:
        drive_min, projected = direct
        if drive_min < best_total:
            best_total = drive_min
            best_end_prev = -2
            best_projected = projected

    for i in range(n):
        state_i = best[i]
        if state_i is None:
            continue
        finish = _finish_from(
            profile,
            from_km=candidates[i].route_km,
            from_soc=state_i.dep_soc,
            destination_km=destination_distance_km,
            avg_speed_kmh=avg_speed_kmh,
            min_destination_soc=resolved_destination_soc,
        )
        if finish is None:
            continue
        drive_min, projected = finish
        total = state_i.time_min + drive_min
        if total < best_total:
            best_total = total
            best_end_prev = i
            best_projected = projected

    if best_end_prev == -2:
        projected = round(clamp_display_soc_pct(best_projected or 0.0), 1)
        return [], [], projected

    if best_end_prev < 0 or best_projected is None:
        return None

    # Reconstruir cadena de paradas
    chain: list[int] = []
    idx = best_end_prev
    while idx >= 0:
        chain.append(idx)
        state = best[idx]
        if state is None:
            return None
        idx = state.prev
    chain.reverse()

    if len(chain) > max_stops:
        return None

    warnings: list[str] = []
    if early_first_stop_warning:
        warnings.append(
            "Primera parada anticipada: al final del alcance de batería la llegada "
            "sería crítica; se sugiere cargar antes."
        )
    planned: list[PlannedRouteStop] = []
    previous_km = origin_position_km
    from_soc = profile.soc_percent

    for order, cand_idx in enumerate(chain, start=1):
        cand = candidates[cand_idx]
        leg = _drive_and_arrival(
            profile,
            from_km=previous_km,
            from_soc=from_soc,
            to_km=cand.route_km,
            avg_speed_kmh=avg_speed_kmh,
            extra_minutes=cand.extra_minutes,
        )
        if leg is None:
            return None
        leg_km, arrival, drive_min = leg
        dep_soc, charge_min = _charge_at_stop(
            profile=profile,
            arrival_soc=arrival,
            candidate_km=cand.route_km,
            destination_km=destination_distance_km,
            avg_speed_kmh=avg_speed_kmh,
            destination_target_soc=resolved_destination_soc,
            station_max_kw=cand.match.station.max_power_kw,
        )
        used_ids = {candidates[i].match.station.id for i in chain[: order - 1]}
        used_ids.add(cand.match.station.id)
        bumped_dep, bumped_charge = _bump_departure_soc_for_next_hop(
            arrival_soc_pct=arrival,
            departure_soc_pct=dep_soc,
            stop_route_km=cand.route_km,
            station_max_kw=cand.match.station.max_power_kw,
            matches=matches,
            profile=profile,
            destination_distance_km=destination_distance_km,
            used_station_ids=used_ids,
        )
        if bumped_dep > dep_soc + 0.5:
            dep_soc = bumped_dep
            charge_min = bumped_charge
            warnings.append(
                "Carga más alta en esta parada: con la carga intermedia no habría "
                "cargador alcanzable en el siguiente tramo."
            )
        arrival_round = round(clamp_display_soc_pct(arrival), 1)
        charging_reach = estimate_charging_reach_km(_profile_at_soc(profile, from_soc))
        scored = _stop_from_corridor_match(
            cand.match,
            origin_position_km=previous_km,
            profile=_profile_at_soc(profile, from_soc),
            charging_reach_km=charging_reach,
            safe_margin_pct=safe_margin_pct,
            adjusted_min_pct=adjusted_min_pct,
        )
        if not _is_meaningful_charging_stop(
            arrival_soc_pct=arrival_round,
            departure_soc_pct=dep_soc,
            charge_minutes=charge_min,
            leg_distance_km=leg_km,
            min_leg_km=_min_leg_km_for_stop(
                profile=profile,
                from_soc=from_soc,
                is_first_hop=order == 1,
                trip_start_soc=profile.soc_percent,
            ),
            stop_route_km=cand.route_km,
            trip_start_route_km=trip_start,
            origin_exclusion_km=0.0,
            allow_short_origin_leg=origin_zone and order == 1,
        ):
            # #6154: no publicar micro-paradas «por tiempo global»; invalidar y usar greedy.
            return None
        leg_driving = driving_minutes_for_distance(leg_km, avg_speed_kmh)
        planned.append(
            PlannedRouteStop(
                order=order,
                station=cand.match.station,
                deviation_km=round(cand.deviation_km, 2),
                route_distance_km=round(cand.route_km, 2),
                extra_minutes=round(cand.extra_minutes, 1),
                wrong_side=cand.wrong_side,
                distance_from_origin_km=round(cand.route_km - trip_start, 2),
                leg_distance_km=round(leg_km, 2),
                leg_driving_minutes=round(leg_driving, 1),
                soc_arrival_pct=arrival_round,
                soc_departure_pct=round(dep_soc, 1),
                charge_minutes=charge_min,
                classification=scored.classification,
            )
        )
        previous_km = cand.route_km
        from_soc = dep_soc

    projected = round(clamp_display_soc_pct(best_projected), 1)
    if best_projected < resolved_destination_soc:
        warnings.append(
            f"Con {len(planned)} parada(s) llegarías con ~{projected:.0f} % "
            f"(objetivo {resolved_destination_soc:.0f} %)."
        )
    warnings.append(
        f"Plan optimizado: {len(planned)} parada(s), "
        f"~{best_total:.0f} min conducción+recarga hasta destino."
    )
    return planned, warnings, projected
