package es.jualas.electrolineras.car

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarLocation
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.Metadata
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import es.jualas.electrolineras.core.domain.model.CarTelemetrySnapshot
import es.jualas.electrolineras.core.domain.model.OperationalStatus
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Pantalla principal para Android Auto y Android Automotive OS (Kia PV5):
 * mapa nativo del vehículo + hasta 6 cargadores activos cercanos.
 */
class NearbyChargersScreen(
    carContext: CarContext,
    private val settings: CarSettingsStore,
    private val repository: ElectrolinerasRepository,
    private val telemetryManager: CarTelemetryManager,
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activePreset: PowerPreset = settings.powerPreset
    private var loading = true
    private var errorMessage: String? = null
    private var lastLocation: Location? = null
    private var stations: List<Station> = emptyList()
    private var telemetry: CarTelemetrySnapshot = telemetryManager.snapshot
    private var activeLocationListener: LocationListener? = null

    init {
        telemetryManager.setListener { snap ->
            val prevPct = telemetry.batteryPercent?.toInt()
            val nextPct = snap.batteryPercent?.toInt()
            telemetry = snap
            if (prevPct != nextPct) {
                invalidate()
            }
        }
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    stopLocationUpdates()
                    telemetryManager.setListener(null)
                    scope.cancel()
                }
            },
        )
        loadNearby()
        syncRemoteTripInBackground()
    }

    override fun onGetTemplate(): Template {
        val builder = PlaceListMapTemplate.Builder()
            .setTitle(buildTitle())
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(buildActionStrip())
            .setCurrentLocationEnabled(hasLocationPermission())

        if (loading) {
            return builder.setLoading(true).build()
        }

        val listBuilder = ItemList.Builder()
        when {
            errorMessage != null -> listBuilder.setNoItemsMessage(errorMessage!!)
            stations.isEmpty() -> listBuilder.setNoItemsMessage(
                "Sin cargadores activos (${activePreset.label}) en 50 km. Cambia el filtro.",
            )
            else -> stations.take(MAX_CAR_ITEMS).forEach { station ->
                listBuilder.addItem(buildStationRow(station))
            }
        }

        lastLocation?.let { loc ->
            builder.setAnchor(
                Place.Builder(CarLocation.create(loc.latitude, loc.longitude)).build(),
            )
        }

        return builder.setItemList(listBuilder.build()).build()
    }

    private fun buildTitle(): String {
        val pct = telemetry.batteryPercent
        return if (pct != null) {
            String.format(Locale.getDefault(), "%.0f%% · %s", pct, activePreset.label)
        } else {
            "Electrolineras · ${activePreset.label}"
        }
    }

    private fun buildActionStrip(): ActionStrip {
        val hasTrip = settings.loadActiveTripStops().isNotEmpty()
        val builder = ActionStrip.Builder()
        if (hasTrip) {
            builder.addAction(
                Action.Builder()
                    .setTitle("Mi viaje")
                    .setOnClickListener {
                        screenManager.push(
                            TripStopsScreen(
                                carContext = carContext,
                                settings = settings,
                                repository = repository,
                                telemetryManager = telemetryManager,
                                originLocationProvider = { lastLocation ?: resolveBestLocation() },
                            ),
                        )
                    }
                    .build(),
            )
        } else {
            builder.addAction(
                Action.Builder()
                    .setTitle("Ruta")
                    .setOnClickListener {
                        screenManager.push(
                            PlanRouteCarScreen(
                                carContext = carContext,
                                settings = settings,
                                repository = repository,
                                telemetryManager = telemetryManager,
                                originLocationProvider = { lastLocation ?: resolveBestLocation() },
                            ),
                        )
                    }
                    .build(),
            )
        }
        builder.addAction(
            Action.Builder()
                .setTitle("Potencia")
                .setOnClickListener { openPowerFilter() }
                .build(),
        )
        return builder.build()
    }

    private fun syncRemoteTripInBackground() {
        if (settings.privateToken.isNullOrBlank()) return
        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) {
                    repository.fetchActiveTrip()
                }
                if (remote != null && remote.stops.isNotEmpty()) {
                    val prevTitle = settings.activeTripTitle()
                    val prevStops = settings.loadActiveTripStops()
                    settings.saveActiveTrip(remote.title, remote.stops)
                    if (prevTitle != remote.title || prevStops.size != remote.stops.size) {
                        invalidate()
                    }
                }
            } catch (_: Exception) {
                // Sincronización silenciosa en segundo plano
            }
        }
    }

    private fun openPowerFilter() {
        screenManager.push(
            PowerFilterScreen(
                carContext = carContext,
                currentPreset = activePreset,
                excludeCommercialHours = settings.excludeCommercialHours,
                onSelectPreset = { chosen ->
                    activePreset = chosen
                    settings.powerPreset = chosen
                    loadNearby()
                },
                onToggleCommercialHours = { enabled ->
                    settings.excludeCommercialHours = enabled
                    loadNearby()
                },
            ),
        )
    }

    private fun buildStationRow(station: Station): Row {
        val title = String.format(Locale.getDefault(), "%s · %.0f kW", station.name, station.maxPowerKw)
        val statusLabel = when (station.operationalStatus) {
            OperationalStatus.AVAILABLE -> "Libre"
            OperationalStatus.BUSY -> "Ocupado"
            OperationalStatus.INACTIVE -> "AVERIADO"
            OperationalStatus.UNCONFIRMED -> "Sin telemetría"
        }
        val metaParts = buildList {
            station.operator?.let(::add)
            add(statusLabel)
            station.environmentBadge()?.let(::add)
            station.dynamicPriceEurKwh?.let {
                add(String.format(Locale.getDefault(), "%.2f €/kWh", it))
            }
        }
        val metaText = "  " + metaParts.joinToString(" · ")
        val spannable = SpannableString(metaText).apply {
            setSpan(
                DistanceSpan.create(
                    Distance.create(
                        (station.distanceKm ?: 0.1).coerceAtLeast(0.1),
                        Distance.UNIT_KILOMETERS,
                    ),
                ),
                0,
                1,
                Spanned.SPAN_INCLUSIVE_INCLUSIVE,
            )
        }

        val markerColor = when (station.operationalStatus) {
            OperationalStatus.AVAILABLE -> CarColor.GREEN
            OperationalStatus.INACTIVE -> CarColor.RED
            OperationalStatus.BUSY, OperationalStatus.UNCONFIRMED -> CarColor.YELLOW
        }
        val place = Place.Builder(CarLocation.create(station.lat, station.lon))
            .setMarker(PlaceMarker.Builder().setColor(markerColor).build())
            .build()

        return Row.Builder()
            .setTitle(title)
            .addText(spannable)
            .setBrowsable(true)
            .setMetadata(Metadata.Builder().setPlace(place).build())
            .setOnClickListener {
                screenManager.push(StationDetailScreen(carContext, repository, station))
            }
            .build()
    }

    private fun loadNearby() {
        loading = true
        errorMessage = null
        invalidate()

        if (!hasLocationPermission()) {
            loading = false
            errorMessage = "Abre Electrolineras y concede permiso de ubicación (GPS)."
            invalidate()
            return
        }

        val loc = resolveBestLocation()
        if (loc == null) {
            requestFreshLocation()
            loading = false
            errorMessage = "Esperando señal GPS. Cargará automáticamente al fijar posición."
            invalidate()
            return
        }
        fetchStationsForLocation(loc)
    }

    private fun fetchStationsForLocation(loc: Location) {
        lastLocation = loc
        telemetryManager.updateLocation(loc.latitude, loc.longitude)
        loading = true
        errorMessage = null
        invalidate()

        scope.launch {
            try {
                val fetched = withContext(Dispatchers.IO) {
                    repository.fetchNearbyStations(
                        lat = loc.latitude,
                        lon = loc.longitude,
                        radiusMeters = SEARCH_RADIUS_M,
                        minKw = activePreset.minKw,
                        maxKw = activePreset.maxKw,
                        excludeInactive = true,
                        excludeParking = activePreset.excludeParking,
                        excludeRestrictedHours = settings.excludeCommercialHours,
                        limit = MAX_CAR_ITEMS,
                    )
                }
                stations = fetched
                errorMessage = null
            } catch (_: Exception) {
                stations = emptyList()
                errorMessage = "Sin conexión con Electrolineras. Reintenta con Actualizar."
            } finally {
                loading = false
                invalidate()
            }
        }
    }

    private fun requestFreshLocation() {
        val lm = carContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        stopLocationUpdates()
        val listener = LocationListener { freshLoc ->
            stopLocationUpdates()
            fetchStationsForLocation(freshLoc)
        }
        activeLocationListener = listener
        try {
            val providers = lm.getProviders(true).ifEmpty { listOf(LocationManager.GPS_PROVIDER) }
            for (provider in providers) {
                try {
                    lm.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
                } catch (_: Exception) {
                    // Proveedor no soportado en este host
                }
            }
        } catch (_: SecurityException) {
            stopLocationUpdates()
        }
    }

    private fun stopLocationUpdates() {
        val listener = activeLocationListener ?: return
        activeLocationListener = null
        val lm = carContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            lm.removeUpdates(listener)
        } catch (_: Exception) {
            // Ignorar al liberar
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(carContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(carContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun resolveBestLocation(): Location? {
        val lm = carContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        var best: Location? = null
        return try {
            for (provider in lm.getProviders(true)) {
                val cand = lm.getLastKnownLocation(provider) ?: continue
                if (best == null || cand.time > best.time) {
                    best = cand
                }
            }
            best
        } catch (_: SecurityException) {
            null
        }
    }

    companion object {
        private const val MAX_CAR_ITEMS = 6
        private const val SEARCH_RADIUS_M = 50_000
    }
}
