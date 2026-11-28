package es.jualas.electrolineras.core.domain.model

enum class ReliabilityLevel {
    HIGH,
    MEDIUM,
    LOW,
    ;

    companion object {
        fun fromRaw(raw: String?): ReliabilityLevel =
            when (raw?.trim()?.lowercase()) {
                "high" -> HIGH
                "low" -> LOW
                else -> MEDIUM
            }
    }
}

data class StationReliability(
    val stationId: String,
    val level: ReliabilityLevel,
    val score: Int,
    val summary: String,
    val warnings: List<String>,
    val connectorCount: Int,
    val singleConnector: Boolean,
    val isolatedArea: Boolean,
    val isolationRadiusKm: Double,
    val backupStationsInRadius: Int,
    val backupStationKm: Double?,
    val backupStationLabel: String?,
    val reveStatus: String?,
    val reveAgeMinutes: Double?,
    val googleChecked: Boolean,
    val googleMatched: Boolean,
    val googleStatus: String?,
    val googleAvailableCount: Int?,
    val googleOutOfServiceCount: Int?,
    val googleTotalConnectors: Int?,
    val googleRating: Double?,
    val googleRatingCount: Int?,
    val googleMapsUri: String?,
) {
    val isGoogleClosed: Boolean
        get() = googleStatus.equals("CLOSED_TEMPORARILY", ignoreCase = true) ||
            googleStatus.equals("CLOSED_PERMANENTLY", ignoreCase = true)
}

data class GoogleExtraCharger(
    val placeId: String,
    val displayName: String,
    val lat: Double,
    val lon: Double,
    val distanceKm: Double,
    val address: String?,
    val businessStatus: String?,
    val googleMapsUri: String?,
    val rating: Double?,
    val userRatingCount: Int?,
    val totalConnectors: Int?,
    val availableCount: Int?,
    val outOfServiceCount: Int?,
    val maxChargeRateKw: Double?,
) {
    val isUnavailable: Boolean
        get() {
            val closed = businessStatus.equals("CLOSED_TEMPORARILY", ignoreCase = true) ||
                businessStatus.equals("CLOSED_PERMANENTLY", ignoreCase = true)
            val allBroken = outOfServiceCount != null &&
                totalConnectors != null &&
                totalConnectors > 0 &&
                outOfServiceCount >= totalConnectors
            return closed || allBroken
        }
}

data class GooglePlacesAreaResult(
    val configured: Boolean,
    val totalGoogle: Int,
    val dedupedLocalCount: Int,
    val chargers: List<GoogleExtraCharger>,
)
