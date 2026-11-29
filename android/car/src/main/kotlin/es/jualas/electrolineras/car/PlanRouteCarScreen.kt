package es.jualas.electrolineras.car

import android.location.Location
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import es.jualas.electrolineras.core.domain.model.GeocodePlace
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.TripExport
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Pantalla «Ruta» en Android Auto y Android Automotive OS (Kia PV5):
 * - Permite escribir o dictar un destino y planificar paradas ≥150 kW con la batería real del coche.
 * - También permite introducir el código de 6 dígitos generado en el móvil para vincular el coche
 *   o sincronizar al instante el último viaje enviado desde el móvil.
 */
class PlanRouteCarScreen(
    carContext: CarContext,
    private val settings: CarSettingsStore,
    private val repository: ElectrolinerasRepository,
    private val telemetryManager: CarTelemetryManager,
    private val originLocationProvider: () -> Location?,
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var searchJob: Job? = null

    private var queryText: String = ""
    private var loading: Boolean = false
    private var statusMessage: String? = null
    private var suggestions: List<GeocodePlace> = emptyList()

    init {
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    scope.cancel()
                }
            },
        )
    }

    override fun onGetTemplate(): Template {
        val builder = SearchTemplate.Builder(
            object : SearchTemplate.SearchCallback {
                override fun onSearchTextChanged(searchText: String) {
                    queryText = searchText
                    statusMessage = null
                    scheduleSearch(searchText)
                }

                override fun onSearchSubmitted(searchText: String) {
                    queryText = searchText
                    statusMessage = null
                    handleSubmit(searchText)
                }
            },
        )
            .setHeaderAction(Action.BACK)
            .setSearchHint("Destino (ej. Madrid) o código 6 dígitos")
            .setShowKeyboardByDefault(true)
            .setLoading(loading)

        if (!loading) {
            builder.setItemList(buildItemList())
        }
        return builder.build()
    }

    private fun buildItemList(): ItemList {
        val listBuilder = ItemList.Builder()
        val trimmed = queryText.trim()

        if (isSixDigitCode(trimmed)) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Vincular coche con código $trimmed")
                    .addText("Conecta este coche con tu móvil para recibir viajes y enviar telemetría")
                    .setOnClickListener { claimPairingCode(trimmed) }
                    .build(),
            )
            return listBuilder.build()
        }

        if (suggestions.isNotEmpty()) {
            suggestions.take(MAX_SUGGESTIONS).forEach { place ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(place.label)
                        .addText(
                            String.format(
                                Locale.getDefault(),
                                "Planificar viaje (≥150 kW) · batería actual %d%%",
                                currentSocForPlan(),
                            ),
                        )
                        .setOnClickListener { planRouteTo(place) }
                        .build(),
                )
            }
            return listBuilder.build()
        }

        val hasToken = !settings.privateToken.isNullOrBlank()
        if (hasToken) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Recibir viaje del móvil")
                    .addText("Descarga la última ruta enviada con «Enviar al coche»")
                    .setOnClickListener { syncTripFromPhone() }
                    .build(),
            )
        } else {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Vincular con el móvil")
                    .addText("Abre Móvil → Vehículo → «Vincular coche» y escribe aquí el código de 6 dígitos")
                    .build(),
            )
        }

        val infoText = statusMessage ?: String.format(
            Locale.getDefault(),
            "Escribe un destino arriba para calcular paradas (batería %d%%).",
            currentSocForPlan(),
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Planificar desde el coche")
                .addText(infoText)
                .build(),
        )
        return listBuilder.build()
    }

    private fun scheduleSearch(raw: String) {
        searchJob?.cancel()
        val trimmed = raw.trim()
        if (isSixDigitCode(trimmed)) {
            suggestions = emptyList()
            loading = false
            invalidate()
            return
        }
        if (trimmed.length < 3) {
            suggestions = emptyList()
            loading = false
            invalidate()
            return
        }
        searchJob = scope.launch {
            delay(450)
            runGeocode(trimmed)
        }
    }

    private fun handleSubmit(raw: String) {
        searchJob?.cancel()
        val trimmed = raw.trim()
        if (isSixDigitCode(trimmed)) {
            claimPairingCode(trimmed)
            return
        }
        if (trimmed.length < 2) return
        searchJob = scope.launch {
            runGeocode(trimmed)
        }
    }

    private suspend fun runGeocode(query: String) {
        loading = true
        statusMessage = null
        invalidate()
        try {
            val found = withContext(Dispatchers.IO) {
                repository.geocodePlace(query, limit = MAX_SUGGESTIONS)
            }
            suggestions = found
            if (found.isEmpty()) {
                statusMessage = "No se encontraron lugares para «$query»."
            }
        } catch (_: Exception) {
            suggestions = emptyList()
            statusMessage = "No se pudo buscar el destino. Comprueba conexión."
        } finally {
            loading = false
            invalidate()
        }
    }

    private fun planRouteTo(place: GeocodePlace) {
        val origin = originLocationProvider()
        if (origin == null) {
            CarToast.makeText(carContext, "Esperando posición GPS del coche…", CarToast.LENGTH_SHORT).show()
            return
        }
        val baseVehicle = settings.currentVehicleProfile()
        val vehicle = baseVehicle.copy(socPercent = currentSocForPlan())

        loading = true
        statusMessage = "Calculando ruta a ${place.label}…"
        invalidate()

        scope.launch {
            try {
                val plan = withContext(Dispatchers.IO) {
                    repository.fetchChargingPlan(
                        originLat = origin.latitude,
                        originLon = origin.longitude,
                        destinationLat = place.lat,
                        destinationLon = place.lon,
                        vehicle = vehicle,
                        preference = RoutePreference.ECO,
                        minKw = 150.0,
                        excludeCommercialHours = settings.excludeCommercialHours,
                    )
                }
                val stops = TripExport.buildOrderedTripStops(plan, place.label)
                settings.saveActiveTrip("Viaje a ${place.label}", stops)
                loading = false
                screenManager.push(
                    TripStopsScreen(
                        carContext = carContext,
                        settings = settings,
                        repository = repository,
                        telemetryManager = telemetryManager,
                        originLocationProvider = originLocationProvider,
                    ),
                )
            } catch (_: Exception) {
                loading = false
                statusMessage = "No se pudo calcular la ruta a ${place.label}."
                invalidate()
            }
        }
    }

    private fun claimPairingCode(code: String) {
        loading = true
        statusMessage = "Vinculando coche…"
        invalidate()
        scope.launch {
            try {
                val token = withContext(Dispatchers.IO) {
                    repository.claimCarPairing(code)
                }
                settings.privateToken = token
                CarToast.makeText(carContext, "Coche vinculado con el móvil", CarToast.LENGTH_SHORT).show()
                syncTripFromPhone()
            } catch (_: Exception) {
                loading = false
                statusMessage = "Código incorrecto o caducado. Genera uno nuevo en el móvil."
                invalidate()
            }
        }
    }

    private fun syncTripFromPhone() {
        loading = true
        statusMessage = "Buscando viaje enviado desde el móvil…"
        invalidate()
        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) {
                    repository.fetchActiveTrip()
                }
                loading = false
                if (remote != null && remote.stops.isNotEmpty()) {
                    settings.saveActiveTrip(remote.title, remote.stops)
                    CarToast.makeText(carContext, "Viaje recibido: ${remote.title}", CarToast.LENGTH_SHORT).show()
                    screenManager.push(
                        TripStopsScreen(
                            carContext = carContext,
                            settings = settings,
                            repository = repository,
                            telemetryManager = telemetryManager,
                            originLocationProvider = originLocationProvider,
                        ),
                    )
                } else {
                    statusMessage = "No hay ningún viaje pendiente enviado desde el móvil."
                    invalidate()
                }
            } catch (_: Exception) {
                loading = false
                statusMessage = "Error sincronizando con el servidor. Revisa el código de vinculación."
                invalidate()
            }
        }
    }

    private fun currentSocForPlan(): Int =
        telemetryManager.snapshot.batteryPercent?.toInt()?.coerceIn(5, 100)
            ?: settings.vehicleSocPercent

    private fun isSixDigitCode(text: String): Boolean {
        val digits = text.filter { it.isDigit() }
        return digits.length == 6 && text.all { it.isDigit() || it == ' ' || it == '-' }
    }

    companion object {
        private const val MAX_SUGGESTIONS = 5
    }
}
