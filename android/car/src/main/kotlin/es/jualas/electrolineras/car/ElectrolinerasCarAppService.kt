package es.jualas.electrolineras.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import es.jualas.electrolineras.core.data.remote.ElectrolinerasApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Servicio compartido de Android Auto proyectado (:mobile) y Android Automotive OS (:automotive).
 */
class ElectrolinerasCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = ElectrolinerasCarSession()
}

class ElectrolinerasCarSession : Session() {
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var telemetryManager: CarTelemetryManager? = null

    override fun onCreateScreen(intent: Intent): Screen {
        val settings = CarSettingsStore(carContext)
        val repository = ElectrolinerasApiClient.create(
            baseUrlProvider = { settings.apiBaseUrl },
            privateTokenProvider = { settings.privateToken },
        )
        val telemetry = CarTelemetryManager(carContext, repository, sessionScope).also {
            telemetryManager = it
        }

        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    telemetry.start()
                }

                override fun onStop(owner: LifecycleOwner) {
                    telemetry.stop()
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    telemetry.stop()
                    sessionScope.cancel()
                }
            },
        )

        return NearbyChargersScreen(carContext, settings, repository, telemetry)
    }
}
