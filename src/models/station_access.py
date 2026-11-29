from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass
from datetime import datetime
from typing import TYPE_CHECKING, Literal
from zoneinfo import ZoneInfo

if TYPE_CHECKING:
    from models.station import Station

AccessClass = Literal[
    "public_open",
    "public_parking",
    "indoor",
    "commercial_parking",
    "unknown",
]

SPAIN_TZ = ZoneInfo("Europe/Madrid")

SUPERMARKET_KEYWORDS = (
    "consum",
    "mercadona",
    "lidl",
    "aldi",
    "carrefour",
    "alcampo",
    "eroski",
    "supermercado dia",
    "dia market",
    "dia maxi",
    "ahorramas",
    "bonpreu",
    "esclat",
    "hipercor",
    "supercor",
    "masymas",
    "hiperber",
    "family cash",
    "coviran",
    "gadis",
    "froiz",
    "hiperdino",
    "supersol",
    "alimerka",
    "supeco",
    "makro",
)

# Patrones con límite de palabra para siglas cortas (p. ej. "dia")
SUPERMARKET_WORD_PATTERNS = (
    re.compile(r"\bdia\b"),
    re.compile(r"\bspar\b"),
)

RETAIL_COMMERCIAL_KEYWORDS = (
    "centro comercial",
    "shopping",
    "cc ",
    " c.c.",
    "c.c ",
    "leroy merlin",
    "ikea",
    "decathlon",
    "obramat",
    "bricomart",
    "bauhaus",
    "conforama",
    "el corte ingles",
    "outlet",
    "mall",
    "galeria comercial",
    "parque comercial",
    "retail park",
    "walmart",
)

PARKING_KEYWORDS = (
    "parking",
    "praking",
    "aparcamiento",
    "garaje",
    "estacionamento",
    "subterraneo",
    "subterr",
    "sotano",
    "planta -",
    "p-1",
    "p-2",
    "telpark",
    "apk2",
    "ipark",
    "empark",
    "interparking",
    "saba ",
    "saba-",
    "indigo",
    "eysa",
    "hotel",
    "eurostars",
    "vincci",
    "parador",
    "nh ",
    "melia",
    "barcelo",
    "ac hotel",
    "ibis ",
)

PARKING_OPERATOR_KEYWORDS = (
    "apk electric",
    "maksu",
    "telpark",
    "empark",
    "saba",
    "interparking",
    "ipark",
    "eysa",
)

_DAY_TO_WEEKDAY = {
    "lunes": 0,
    "martes": 1,
    "miercoles": 2,
    "jueves": 3,
    "viernes": 4,
    "sabado": 5,
    "domingo": 6,
}

_DAY_SCHEDULE_RE = re.compile(
    r"(lunes|martes|miercoles|jueves|viernes|sabado|domingo)\s*\(\s*(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})\s*\)"
)


def _normalize_text(raw: str) -> str:
    decomposed = unicodedata.normalize("NFKD", raw)
    stripped = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return re.sub(r"\s+", " ", stripped.lower()).strip()


def _parse_opening_hours(
    opening_hours: str | None,
    *,
    now: datetime | None = None,
) -> tuple[bool, bool, bool]:
    """Devuelve (restricted_hours, sunday_closed, likely_closed_now) a partir de opening_hours."""
    if not opening_hours:
        return False, False, False

    norm = _normalize_text(opening_hours)
    if norm == "24/7" or "24h" in norm or "24 horas" in norm:
        return False, False, False

    schedule: dict[int, tuple[int, int]] = {}
    for match in _DAY_SCHEDULE_RE.finditer(norm):
        day_name = match.group(1)
        sh, sm, eh, em = (
            int(match.group(2)),
            int(match.group(3)),
            int(match.group(4)),
            int(match.group(5)),
        )
        weekday = _DAY_TO_WEEKDAY[day_name]
        schedule[weekday] = (sh * 60 + sm, eh * 60 + em)

    if not schedule:
        return False, False, False

    # Un día con (00:00 - 00:00) cuando otros días tienen horario comercial significa cerrado ese día.
    # Cuando TODOS los 7 días son (00:00 - 00:00) o (00:00 - 23:59), los operadores lo usan como 24/7.
    full_day_entries = sum(
        1 for start_m, end_m in schedule.values() if (start_m == 0 and end_m in (0, 23 * 60 + 59, 24 * 60))
    )
    if len(schedule) == 7 and full_day_entries == 7:
        return False, False, False

    has_commercial_window = any(
        (end_m - start_m) > 0 and not (start_m == 0 and end_m >= 23 * 60 + 59)
        for start_m, end_m in schedule.values()
    )

    sunday_window = schedule.get(6)
    sunday_closed = (
        sunday_window is None
        or (sunday_window == (0, 0) and has_commercial_window)
    )
    restricted_hours = has_commercial_window or sunday_closed or len(schedule) < 7

    ref_now = now or datetime.now(SPAIN_TZ)
    if ref_now.tzinfo is None:
        ref_now = ref_now.replace(tzinfo=SPAIN_TZ)
    else:
        ref_now = ref_now.astimezone(SPAIN_TZ)

    today_wd = ref_now.weekday()
    now_min = ref_now.hour * 60 + ref_now.minute
    today_window = schedule.get(today_wd)
    if today_window is None:
        likely_closed_now = True
    elif today_window == (0, 0) and has_commercial_window:
        likely_closed_now = True
    elif today_window[0] == 0 and today_window[1] >= 23 * 60 + 59:
        likely_closed_now = False
    else:
        start_m, end_m = today_window
        likely_closed_now = not (start_m <= now_min <= end_m)

    return restricted_hours, sunday_closed, likely_closed_now


@dataclass(frozen=True)
class StationAccessProfile:
    access_class: AccessClass
    is_supermarket: bool
    is_indoor_parking: bool
    is_surface: bool
    restricted_hours: bool
    sunday_closed: bool
    likely_closed_now: bool
    access_warning: str | None


def inspect_station_access(
    station: Station,
    *,
    now: datetime | None = None,
) -> StationAccessProfile:
    name_addr_norm = _normalize_text(f"{station.site_name or ''} {station.location.address or ''}")
    operator_norm = _normalize_text(station.operator or "")

    is_supermarket = any(kw in name_addr_norm for kw in SUPERMARKET_KEYWORDS) or any(
        pat.search(name_addr_norm) is not None for pat in SUPERMARKET_WORD_PATTERNS
    )
    is_retail_commercial = is_supermarket or any(
        kw in name_addr_norm for kw in RETAIL_COMMERCIAL_KEYWORDS
    )
    is_parking_by_text = any(kw in name_addr_norm for kw in PARKING_KEYWORDS) or any(
        op_kw in operator_norm for op_kw in PARKING_OPERATOR_KEYWORDS
    )

    if is_retail_commercial:
        access_class: AccessClass = "commercial_parking"
    elif station.access in {"restricted", "inBuilding"}:
        access_class = "indoor"
    elif is_parking_by_text:
        access_class = "public_parking"
    elif station.access == "public":
        access_class = "public_open"
    else:
        access_class = "unknown"

    is_indoor_parking = access_class in {"public_parking", "indoor"} or (
        is_parking_by_text and not is_supermarket
    )
    is_surface = not is_indoor_parking

    hours_restricted, hours_sunday_closed, hours_closed_now = _parse_opening_hours(
        station.opening_hours,
        now=now,
    )

    ref_now = now or datetime.now(SPAIN_TZ)
    if ref_now.tzinfo is None:
        ref_now = ref_now.replace(tzinfo=SPAIN_TZ)
    else:
        ref_now = ref_now.astimezone(SPAIN_TZ)

    restricted_hours = hours_restricted or is_retail_commercial
    sunday_closed = hours_sunday_closed or is_supermarket
    # En supermercados (Consum, Mercadona, Lidl, Aldi...) muchos operadores ponen 24/7 por error
    # aunque cierren domingos y festivos.
    likely_closed_now = hours_closed_now or (is_supermarket and ref_now.weekday() == 6)

    access_warning: str | None = None
    if is_supermarket:
        if likely_closed_now:
            access_warning = "Supermercado · puede estar cerrado ahora (domingo o fuera de horario)"
        else:
            access_warning = "Supermercado · horario comercial (suele cerrar domingos y festivos)"
    elif access_class == "commercial_parking":
        if likely_closed_now:
            access_warning = "Centro comercial · puede estar cerrado ahora"
        else:
            access_warning = "Centro comercial · sujeto a horario comercial"
    elif is_indoor_parking:
        access_warning = "Parking o garaje cerrado (posible barrera, pago o límite de altura)"
    elif restricted_hours:
        if likely_closed_now:
            access_warning = "Horario restringido · posiblemente cerrado ahora"
        elif sunday_closed:
            access_warning = "Horario restringido (cerrado domingos)"
        else:
            access_warning = "Horario restringido"

    return StationAccessProfile(
        access_class=access_class,
        is_supermarket=is_supermarket,
        is_indoor_parking=is_indoor_parking,
        is_surface=is_surface,
        restricted_hours=restricted_hours,
        sunday_closed=sunday_closed,
        likely_closed_now=likely_closed_now,
        access_warning=access_warning,
    )
