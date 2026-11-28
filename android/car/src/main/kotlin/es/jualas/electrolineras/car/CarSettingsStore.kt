package es.jualas.electrolineras.car

import android.content.Context
import es.jualas.electrolineras.core.domain.model.PowerPreset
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

    fun currentVehicleProfile(): VehicleProfile {
        val base = VehicleProfile.PRESETS[vehiclePresetIndex]
        return base.copy(socPercent = vehicleSocPercent)
    }

    companion object {
        const val PREFS_NAME = "electrolineras_native_prefs"
        const val DEFAULT_API_URL = "https://electro.jualas.es"

        private const val KEY_API_URL = "api_base_url"
        private const val KEY_PRIVATE_TOKEN = "private_token"
        private const val KEY_POWER_PRESET = "power_preset"
        private const val KEY_VEHICLE_INDEX = "vehicle_preset_index"
        private const val KEY_VEHICLE_SOC = "vehicle_soc_pct"
    }
}
