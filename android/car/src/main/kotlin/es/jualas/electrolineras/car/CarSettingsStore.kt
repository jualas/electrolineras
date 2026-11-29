package es.jualas.electrolineras.car

import android.content.Context
import es.jualas.electrolineras.core.data.remote.JsonParsers
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.TripLegStop
import es.jualas.electrolineras.core.domain.model.VehicleProfile

/**
 * Preferencias compartidas entre la app móvil (:mobile), Android Auto (:car)
 * y Android Automotive OS (:automotive).
 */
class CarSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var apiBaseUrl: String
        get() = prefs.getString(KEY_API_URL, DEFAULT_API_URL)?.trim().orEmpty().ifEmpty { DEFAULT_API_URL }
        set(value) {
            val cleaned = value.trim().trimEnd('/').ifEmpty { DEFAULT_API_URL }
            prefs.edit().putString(KEY_API_URL, cleaned).apply()
        }

    var privateToken: String?
        get() = prefs.getString(KEY_PRIVATE_TOKEN, null)?.trim()?.ifEmpty { null }
        set(value) {
            prefs.edit().putString(KEY_PRIVATE_TOKEN, value?.trim()?.ifEmpty { null }).apply()
        }

    var powerPreset: PowerPreset
        get() = PowerPreset.fromId(prefs.getString(KEY_POWER_PRESET, PowerPreset.TRIP_100.id))
        set(value) {
            prefs.edit().putString(KEY_POWER_PRESET, value.id).apply()
        }

    var excludeCommercialHours: Boolean
        get() = prefs.getBoolean(KEY_EXCLUDE_COMMERCIAL_HOURS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_EXCLUDE_COMMERCIAL_HOURS, value).apply()
        }

    var vehiclePresetIndex: Int
        get() = prefs.getInt(KEY_VEHICLE_INDEX, 0).coerceIn(0, VehicleProfile.PRESETS.lastIndex)
        set(value) {
            prefs.edit().putInt(KEY_VEHICLE_INDEX, value.coerceIn(0, VehicleProfile.PRESETS.lastIndex)).apply()
        }

    var vehicleSocPercent: Int
        get() = prefs.getInt(KEY_VEHICLE_SOC, 75).coerceIn(5, 100)
        set(value) {
            prefs.edit().putInt(KEY_VEHICLE_SOC, value.coerceIn(5, 100)).apply()
        }

    fun saveVehicleProfile(profile: VehicleProfile) {
        prefs.edit()
            .putString(KEY_VEHICLE_NAME, profile.name.trim().ifEmpty { "Mi coche" })
            .putString(KEY_VEHICLE_PRESET_ID, profile.presetId)
            .putFloat(KEY_VEHICLE_CAPACITY_KWH, profile.usableCapacityKwh.toFloat())
            .putFloat(KEY_VEHICLE_CONSUMPTION_WH, profile.consumptionWhPerKm.toFloat())
            .putFloat(KEY_VEHICLE_MAX_CHARGE_KW, profile.maxChargePowerKw.toFloat())
            .putInt(KEY_VEHICLE_SOC, profile.socPercent.coerceIn(5, 100))
            .apply()
    }

    fun currentVehicleProfile(): VehicleProfile {
        val defaultProfile = VehicleProfile.TESLA_MODEL_3_RWD
        val capacity = prefs.getFloat(KEY_VEHICLE_CAPACITY_KWH, defaultProfile.usableCapacityKwh.toFloat()).toDouble()
        val consumption = prefs.getFloat(KEY_VEHICLE_CONSUMPTION_WH, defaultProfile.consumptionWhPerKm.toFloat()).toDouble()
        val maxCharge = prefs.getFloat(KEY_VEHICLE_MAX_CHARGE_KW, defaultProfile.maxChargePowerKw.toFloat()).toDouble()
        val name = prefs.getString(KEY_VEHICLE_NAME, defaultProfile.name)?.trim().orEmpty().ifEmpty { "Mi coche" }
        val presetId = if (prefs.contains(KEY_VEHICLE_CAPACITY_KWH)) {
            prefs.getString(KEY_VEHICLE_PRESET_ID, null)?.trim()?.ifEmpty { null }
        } else {
            defaultProfile.presetId
        }
        return VehicleProfile(
            name = name,
            presetId = presetId,
            socPercent = vehicleSocPercent,
            usableCapacityKwh = capacity.coerceIn(15.0, 150.0),
            consumptionWhPerKm = consumption.coerceIn(90.0, 400.0),
            maxChargePowerKw = maxCharge.coerceIn(22.0, 350.0),
        )
    }

    fun saveActiveTrip(title: String, stops: List<TripLegStop>) {
        prefs.edit()
            .putString(KEY_ACTIVE_TRIP_TITLE, title.trim().ifEmpty { "Mi viaje" })
            .putString(KEY_ACTIVE_TRIP_STOPS, JsonParsers.encodeTripStops(stops))
            .apply()
    }

    fun clearActiveTrip() {
        prefs.edit()
            .remove(KEY_ACTIVE_TRIP_TITLE)
            .remove(KEY_ACTIVE_TRIP_STOPS)
            .apply()
    }

    fun activeTripTitle(): String =
        prefs.getString(KEY_ACTIVE_TRIP_TITLE, null)?.trim().orEmpty().ifEmpty { "Mi viaje" }

    fun loadActiveTripStops(): List<TripLegStop> =
        JsonParsers.parseTripStops(prefs.getString(KEY_ACTIVE_TRIP_STOPS, null))

    companion object {
        const val PREFS_NAME = "electrolineras_native_prefs"
        const val DEFAULT_API_URL = "https://electro.jualas.es"

        private const val KEY_API_URL = "api_base_url"
        private const val KEY_PRIVATE_TOKEN = "private_token"
        private const val KEY_POWER_PRESET = "power_preset"
        private const val KEY_EXCLUDE_COMMERCIAL_HOURS = "exclude_commercial_hours"
        private const val KEY_VEHICLE_INDEX = "vehicle_preset_index"
        private const val KEY_VEHICLE_SOC = "vehicle_soc_pct"
        private const val KEY_VEHICLE_NAME = "vehicle_name"
        private const val KEY_VEHICLE_PRESET_ID = "vehicle_preset_id"
        private const val KEY_VEHICLE_CAPACITY_KWH = "vehicle_capacity_kwh"
        private const val KEY_VEHICLE_CONSUMPTION_WH = "vehicle_consumption_wh_km"
        private const val KEY_VEHICLE_MAX_CHARGE_KW = "vehicle_max_charge_kw"
        private const val KEY_ACTIVE_TRIP_TITLE = "active_trip_title"
        private const val KEY_ACTIVE_TRIP_STOPS = "active_trip_stops_json"
    }
}
