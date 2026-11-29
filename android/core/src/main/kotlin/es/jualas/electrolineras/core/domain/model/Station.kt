package es.jualas.electrolineras.core.domain.model

import java.time.Duration
import java.time.Instant
import kotlin.math.roundToLong

enum class OperationalStatus {
    AVAILABLE,
    BUSY,
    INACTIVE,
    UNCONFIRMED,
    ;

    companion object {
        private val INACTIVE_CODES = setOf("OUTOFORDER", "INOPERATIVE", "REMOVED", "OUTOFSERVICE")
        private val BUSY_CODES = setOf("CHARGING", "RESERVED", "BLOCKED", "OCCUPIED")

        fun fromRaw(raw: String?): OperationalStatus {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            return when {
                normalized == "AVAILABLE" -> AVAILABLE
                normalized in BUSY_CODES -> BUSY
                normalized in INACTIVE_CODES -> INACTIVE
                else -> UNCONFIRMED
            }
        }
    }
}

data class Connector(
    val type: String,
    val powerKw: Double,
)

data class Station(
    val id: String,
    val name: String,
    val operator: String?,
    val address: String?,
    val lat: Double,
    val lon: Double,
    val maxPowerKw: Double,
    val connectors: List<Connector> = emptyList(),
    val dynamicStatusRaw: String? = null,
    val dynamicPriceEurKwh: Double? = null,
    val dynamicUpdatedAtIso: String? = null,
    val distanceKm: Double? = null,
    val accessClass: String? = null,
    val isSupermarket: Boolean = false,
    val isIndoorParking: Boolean = false,
    val restrictedHours: Boolean = false,
    val sundayClosed: Boolean = false,
    val likelyClosedNow: Boolean = false,
    val accessWarning: String? = null,
) {
    val operationalStatus: OperationalStatus
        get() = OperationalStatus.fromRaw(dynamicStatusRaw)

    val isInactive: Boolean
        get() = operationalStatus == OperationalStatus.INACTIVE

    fun environmentBadge(): String? = when {
        isSupermarket && likelyClosedNow -> "Supermercado · posible cerrado"
        isSupermarket -> "Supermercado · horario comercial"
        isIndoorParking -> "Parking / garaje"
        restrictedHours && likelyClosedNow -> "Horario comercial · cerrado ahora"
        restrictedHours -> "Horario comercial"
        else -> null
    }

    fun telemetryAgeMinutes(nowEpochMs: Long = System.currentTimeMillis()): Long? {
        val raw = dynamicUpdatedAtIso?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return try {
            val updated = Instant.parse(raw)
            val diff = Duration.between(updated, Instant.ofEpochMilli(nowEpochMs)).toMinutes()
            diff.coerceAtLeast(0L)
        } catch (_: Exception) {
            null
        }
    }

    fun formatAgeLabel(nowEpochMs: Long = System.currentTimeMillis()): String? {
        val mins = telemetryAgeMinutes(nowEpochMs) ?: return null
        return when {
            mins < 1L -> "ahora mismo"
            mins < 60L -> "hace $mins min"
            mins < 1440L -> "hace ${(mins / 60.0).roundToLong()} h"
            else -> "hace ${(mins / 1440.0).roundToLong()} d"
        }
    }

    fun isTelemetryStale(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        val mins = telemetryAgeMinutes(nowEpochMs) ?: return false
        return mins > 60L
    }
}
