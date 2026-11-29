package es.jualas.electrolineras.car

import android.content.Intent
import android.location.Location
import android.net.Uri
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarLocation
import androidx.car.app.model.ItemList
import androidx.car.app.model.Metadata
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.TripLegStop
import es.jualas.electrolineras.core.domain.model.TripStopKind
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Pantalla «Mi viaje» en Android Auto y Android Automotive OS (Kia PV5):
 * muestra las paradas ordenadas del viaje (enviado desde el móvil o creado en el coche)
 * para lanzar la navegación tramo a tramo o verificar REVE + Google en cada recarga.
 */
class TripStopsScreen(
    carContext: CarContext,
    private val settings: CarSettingsStore,
    private val repository: ElectrolinerasRepository,
    private val telemetryManager: CarTelemetryManager? = null,
    private val originLocationProvider: (() -> Location?)? = null,
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var syncing = false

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
        val stops = settings.loadActiveTripStops().take(MAX_CAR_ITEMS)
        val builder = PlaceListMapTemplate.Builder()
            .setTitle(settings.activeTripTitle())
            .setHeaderAction(Action.BACK)
            .setActionStrip(buildActionStrip())

        if (syncing) {
            return builder.setLoading(true).build()
        }

        val listBuilder = ItemList.Builder()
        if (stops.isEmpty()) {
            listBuilder.setNoItemsMessage(
                "Sin viaje activo. Pulsa «Nueva ruta» o envía una ruta desde el móvil.",
            )
        } else {
            stops.forEach { stop ->
                listBuilder.addItem(buildStopRow(stop))
            }
        }

        stops.firstOrNull()?.let { first ->
            builder.setAnchor(
                Place.Builder(CarLocation.create(first.lat, first.lon)).build(),
            )
        }

        return builder.setItemList(listBuilder.build()).build()
    }

    private fun buildActionStrip(): ActionStrip {
        val strip = ActionStrip.Builder()
        if (telemetryManager != null && originLocationProvider != null) {
            strip.addAction(
                Action.Builder()
                    .setTitle("Nueva ruta")
                    .setOnClickListener {
                        screenManager.push(
                            PlanRouteCarScreen(
                                carContext = carContext,
                                settings = settings,
                                repository = repository,
                                telemetryManager = telemetryManager,
                                originLocationProvider = originLocationProvider,
                            ),
                        )
                    }
                    .build(),
            )
        }
        if (!settings.privateToken.isNullOrBlank()) {
            strip.addAction(
                Action.Builder()
                    .setTitle("Recibir móvil")
                    .setOnClickListener { syncFromServer() }
                    .build(),
            )
        }
        return strip.build()
    }

    private fun syncFromServer() {
        syncing = true
        invalidate()
        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) {
                    repository.fetchActiveTrip()
                }
                if (remote != null && remote.stops.isNotEmpty()) {
                    settings.saveActiveTrip(remote.title, remote.stops)
                    CarToast.makeText(carContext, "Actualizado: ${remote.title}", CarToast.LENGTH_SHORT).show()
                } else {
                    CarToast.makeText(carContext, "No hay viaje nuevo en el servidor", CarToast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                CarToast.makeText(carContext, "Error al sincronizar con el móvil", CarToast.LENGTH_SHORT).show()
            } finally {
                syncing = false
                invalidate()
            }
        }
    }

    private fun buildStopRow(stop: TripLegStop): Row {
        val color = when (stop.kind) {
            TripStopKind.CHARGER -> CarColor.BLUE
            TripStopKind.WAYPOINT -> CarColor.YELLOW
            TripStopKind.DESTINATION -> CarColor.RED
        }
        val place = Place.Builder(CarLocation.create(stop.lat, stop.lon))
            .setMarker(PlaceMarker.Builder().setColor(color).build())
            .build()

        val rowBuilder = Row.Builder()
            .setTitle(stop.title)
            .setMetadata(Metadata.Builder().setPlace(place).build())

        stop.subtitle?.takeIf { it.isNotBlank() }?.let { rowBuilder.addText(it) }

        if (stop.kind == TripStopKind.CHARGER && !stop.stationId.isNullOrBlank()) {
            rowBuilder
                .setBrowsable(true)
                .setOnClickListener {
                    val station = Station(
                        id = stop.stationId!!,
                        name = stop.title,
                        operator = null,
                        address = stop.subtitle,
                        lat = stop.lat,
                        lon = stop.lon,
                        maxPowerKw = stop.maxPowerKw ?: 150.0,
                    )
                    screenManager.push(StationDetailScreen(carContext, repository, station))
                }
        } else {
            rowBuilder.setOnClickListener { navigateTo(stop) }
        }
        return rowBuilder.build()
    }

    private fun navigateTo(stop: TripLegStop) {
        val uri = String.format(
            Locale.US,
            "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
            stop.lat,
            stop.lon,
            stop.lat,
            stop.lon,
            Uri.encode(stop.title),
        )
        val navIntent = Intent(CarContext.ACTION_NAVIGATE, Uri.parse(uri))
        try {
            carContext.startCarApp(navIntent)
        } catch (_: Exception) {
            CarToast.makeText(carContext, "No se pudo abrir la navegación", CarToast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val MAX_CAR_ITEMS = 6
    }
}
