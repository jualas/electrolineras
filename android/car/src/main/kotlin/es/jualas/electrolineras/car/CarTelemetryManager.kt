package es.jualas.electrolineras.car

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.EnergyLevel
import androidx.car.app.hardware.info.Model
import androidx.core.content.ContextCompat
import es.jualas.electrolineras.core.domain.model.CarTelemetrySnapshot
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Lector agnóstico de telemetría del vehículo para Android Automotive OS (Kia PV5 / Pleos Connect)
 * y Android Auto proyectado cuando el coche expone `CarHardwareManager`.
 */
class CarTelemetryManager(
    private val carContext: CarContext,
    private val repository: ElectrolinerasRepository,
    private val scope: CoroutineScope,
) {
    private val mainExecutor = ContextCompat.getMainExecutor(carContext)

    @Volatile
    var snapshot: CarTelemetrySnapshot = CarTelemetrySnapshot()
        private set

    private var listener: ((CarTelemetrySnapshot) -> Unit)? = null
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastPushMs: Long = 0L
    private var listening = false

    private val energyListener = { energyLevel: EnergyLevel ->
        val pct = energyLevel.batteryPercent.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
        val rangeMeters = energyLevel.rangeRemainingMeters.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value
        val rangeKm = rangeMeters?.let { it / 1000f }
        if (pct != null || rangeKm != null) {
            val prev = snapshot
            val next = prev.copy(
                batteryPercent = pct ?: prev.batteryPercent,
                rangeRemainingKm = rangeKm ?: prev.rangeRemainingKm,
            )
            snapshot = next
            val visibleChanged =
                prev.batteryPercent?.toInt() != next.batteryPercent?.toInt() ||
                    prev.rangeRemainingKm?.toInt() != next.rangeRemainingKm?.toInt()
            if (visibleChanged) {
                listener?.invoke(next)
            }
            maybePushTelemetry()
        }
    }

    fun setListener(onUpdate: ((CarTelemetrySnapshot) -> Unit)?) {
        listener = onUpdate
    }

    fun updateLocation(lat: Double, lon: Double) {
        lastLat = lat
        lastLon = lon
        maybePushTelemetry()
    }

    fun start() {
        if (listening) return
        try {
            val hwManager = carContext.getCarService(CarHardwareManager::class.java)
            val carInfo: CarInfo = hwManager.carInfo
            carInfo.fetchModel(mainExecutor) { model: Model ->
                val maker = model.manufacturer.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value.orEmpty()
                val name = model.name.takeIf { it.status == CarValue.STATUS_SUCCESS }?.value.orEmpty()
                val label = "$maker $name".trim().ifEmpty { null }
                if (label != null) {
                    snapshot = snapshot.copy(modelLabel = label)
                    listener?.invoke(snapshot)
                }
            }
            carInfo.addEnergyLevelListener(mainExecutor, energyListener)
            listening = true
        } catch (exc: Exception) {
            Log.i(TAG, "Telemetría nativa de coche no disponible en este host: ${exc.message}")
        }
    }

    fun stop() {
        if (!listening) return
        try {
            val hwManager = carContext.getCarService(CarHardwareManager::class.java)
            hwManager.carInfo.removeEnergyLevelListener(energyListener)
        } catch (_: Exception) {
            // Host sin soporte hardware
        } finally {
            listening = false
        }
    }

    private fun maybePushTelemetry() {
        val lat = lastLat ?: return
        val lon = lastLon ?: return
        if (snapshot.batteryPercent == null) return
        val now = System.currentTimeMillis()
        if (now - lastPushMs < PUSH_INTERVAL_MS) return
        lastPushMs = now
        val current = snapshot
        scope.launch(Dispatchers.IO) {
            repository.pushVehicleTelemetry(lat, lon, current)
        }
    }

    companion object {
        private const val TAG = "ElectrolinerasCarTel"
        private const val PUSH_INTERVAL_MS = 120_000L
    }
}
