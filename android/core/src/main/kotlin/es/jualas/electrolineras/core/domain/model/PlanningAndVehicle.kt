package es.jualas.electrolineras.core.domain.model

enum class PowerPreset(
    val id: String,
    val label: String,
    val minKw: Double?,
    val maxKw: Double?,
    val excludeParking: Boolean = false,
) {
    ALL("all", "Todos", null, null, false),
    TRIP_150("trip150", "≥150 kW", 150.0, null, false),
    BACKUP_100("trip", "≥100 kW", 100.0, null, false),
    FAST_50("fast", "≥50 kW", 50.0, null, false),
    SLOW_SURFACE("slow_surface", "≤22 superficie", null, 22.0, true),
    SLOW_AC("slow", "≤22 todos", null, 22.0, false),
    ;

    fun nextForCar(): PowerPreset =
        when (this) {
            TRIP_150 -> BACKUP_100
            BACKUP_100 -> FAST_50
            FAST_50 -> SLOW_SURFACE
            SLOW_SURFACE -> SLOW_AC
            SLOW_AC -> ALL
            ALL -> TRIP_150
        }

    companion object {
        fun fromId(id: String?): PowerPreset =
            entries.firstOrNull { it.id == id } ?: ALL
    }
}

enum class RoutePreference(
    val apiValue: String,
    val label: String,
) {
    FASTEST("fastest", "Rápida"),
    ECO("eco", "Eco VE"),
    SHORTEST("shortest", "Corta"),
    CONVENTIONAL("conventional", "Sin autovía"),
}

enum class TripCondition(
    val factor: Double,
    val label: String,
    val hint: String,
) {
    NORMAL(1.0, "Normal", "Consumo base"),
    FAST_OR_COLD(1.15, "Invierno / 120", "+15 % consumo"),
    MOUNTAIN_OR_LOADED(1.25, "Sierra / Cargado", "+25 % consumo"),
}

data class VehicleProfile(
    val name: String = "Personalizado",
    val presetId: String? = null,
    val socPercent: Int = 75,
    val usableCapacityKwh: Double = 57.5,
    val consumptionWhPerKm: Double = 155.0,
    val maxChargePowerKw: Double = 170.0,
    val reserveSocPercent: Int = 10,
) {
    val consumptionKwhPer100Km: Double
        get() = consumptionWhPerKm / 10.0

    fun estimatedUsableRangeKm(terrainFactor: Double = 1.0): Int {
        val usableKwh = usableCapacityKwh * ((socPercent - reserveSocPercent).coerceAtLeast(0) / 100.0)
        val effKwhPerKm = (consumptionWhPerKm * terrainFactor.coerceAtLeast(0.5)) / 1000.0
        if (effKwhPerKm <= 0.0) return 0
        return (usableKwh / effKwhPerKm).toInt()
    }

    companion object {
        val TESLA_MODEL_3_RWD = VehicleProfile(
            name = "Tesla Model 3 RWD",
            presetId = "tesla-model3-sr-2023",
            socPercent = 75,
            usableCapacityKwh = 57.5,
            consumptionWhPerKm = 155.0,
            maxChargePowerKw = 170.0,
        )

        val KIA_PV5_LONG_RANGE = VehicleProfile(
            name = "Kia PV5 (71 kWh)",
            presetId = "kia-pv5-71",
            socPercent = 80,
            usableCapacityKwh = 71.2,
            consumptionWhPerKm = 215.0,
            maxChargePowerKw = 150.0,
        )

        val PRESETS = listOf(TESLA_MODEL_3_RWD, KIA_PV5_LONG_RANGE)
    }
}

data class LiveVehicleState(
    val displayName: String?,
    val modelLabel: String?,
    val batteryLevelPct: Double,
    val estRangeKm: Double?,
    val efficiencyKwhPer100Km: Double?,
    val chargingState: String?,
    val source: String?,
    val lat: Double?,
    val lon: Double?,
)

data class GeocodePlace(
    val lat: Double,
    val lon: Double,
    val label: String,
)

data class RoutePoint(
    val lat: Double,
    val lon: Double,
)

data class RouteVariantSummary(
    val preference: RoutePreference,
    val distanceKm: Double?,
    val durationMinutes: Double?,
    val points: List<RoutePoint>,
)

data class CorridorStop(
    val station: Station,
    val deviationKm: Double,
    val routeDistanceKm: Double,
    val socArrivalPct: Double,
    val classification: String,
)

data class StopAlternative(
    val station: Station,
    val distanceFromStopKm: Double,
)

data class PlannedStop(
    val order: Int,
    val station: Station,
    val legDistanceKm: Double,
    val socArrivalPct: Double,
    val socDeparturePct: Double,
    val chargeMinutes: Double,
    val classification: String,
    val reliability: StationReliability?,
    val alternatives: List<StopAlternative> = emptyList(),
    val legDrivingMinutes: Double = 0.0,
    val cumulativeArrivalMinutes: Double? = null,
    val cumulativeDepartureMinutes: Double? = null,
    val tripLeg: String? = null,
)

data class DestinationChargerInfo(
    val stationId: String,
    val label: String,
    val operator: String?,
    val maxPowerKw: Double,
    val distanceKm: Double,
    val lat: Double,
    val lon: Double,
    val powerBand: String,
    val dynamicStatusRaw: String? = null,
    val dynamicUpdatedAtIso: String? = null,
    val isIndoorParking: Boolean = false,
    val isSupermarket: Boolean = false,
    val accessWarning: String? = null,
) {
    fun toStation(): Station = Station(
        id = stationId,
        name = label,
        operator = operator,
        address = null,
        lat = lat,
        lon = lon,
        maxPowerKw = maxPowerKw,
        dynamicStatusRaw = dynamicStatusRaw,
        dynamicUpdatedAtIso = dynamicUpdatedAtIso,
        distanceKm = distanceKm,
        isIndoorParking = isIndoorParking,
        isSupermarket = isSupermarket,
        accessWarning = accessWarning,
    )
}

data class DestinationStaySummary(
    val infrastructureLevel: String,
    val recommendedSocPct: Double,
    val projectedSocAtArrivalPct: Double? = null,
    val summary: String,
    val chargeTimeHint: String,
    val acSlowTotal: Int,
    val acSlowSurface: Int,
    val nearestChargers: List<DestinationChargerInfo> = emptyList(),
    val fastBackupRadiusKm: Double = 50.0,
    val fastBackupMinSocPct: Double? = null,
    val fastBackupCharger: DestinationChargerInfo? = null,
    val resetApplied: Boolean = false,
    val departureSocPct: Double? = null,
    val outboundDistanceKm: Double? = null,
    val outboundDurationMinutes: Double? = null,
    val returnDistanceKm: Double? = null,
    val returnDurationMinutes: Double? = null,
    val warnings: List<String> = emptyList(),
)

data class ChargingPlan(
    val origin: RoutePoint? = null,
    val destination: RoutePoint? = null,
    val waypoints: List<GeocodePlace> = emptyList(),
    val isRoundTrip: Boolean = false,
    val activePreference: RoutePreference = RoutePreference.FASTEST,
    val routeDistanceKm: Double?,
    val routeDurationMinutes: Double?,
    val rangeKm: Double,
    val reachableWithoutStop: Boolean,
    val socAtDestinationPct: Double?,
    val projectedSocAtDestinationPct: Double?,
    val routePoints: List<RoutePoint> = emptyList(),
    val variants: List<RouteVariantSummary> = emptyList(),
    val plannedStops: List<PlannedStop>,
    val corridorStops: List<CorridorStop> = emptyList(),
    val warnings: List<String>,
    val destinationStay: DestinationStaySummary? = null,
)

data class CarTelemetrySnapshot(
    val batteryPercent: Float? = null,
    val rangeRemainingKm: Float? = null,
    val modelLabel: String? = null,
    val source: String = "android_car",
)
