package es.jualas.electrolineras.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import es.jualas.electrolineras.BuildConfig
import es.jualas.electrolineras.core.domain.model.CorridorStop
import es.jualas.electrolineras.core.domain.model.GoogleExtraCharger
import es.jualas.electrolineras.core.domain.model.OperationalStatus
import es.jualas.electrolineras.core.domain.model.PlannedStop
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.TripExport
import es.jualas.electrolineras.core.domain.port.BoundingBox
import es.jualas.electrolineras.platform.ExternalActions
import es.jualas.electrolineras.ui.components.OperationalStatusRow
import es.jualas.electrolineras.ui.components.PowerFilterChips
import es.jualas.electrolineras.ui.components.ReliabilityBox
import es.jualas.electrolineras.ui.components.StationNavButtons
import es.jualas.electrolineras.ui.theme.ElectroColors
import es.jualas.electrolineras.viewmodel.ElectrolinerasUiState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    state: ElectrolinerasUiState,
    onSelectPower: (PowerPreset) -> Unit,
    onBoundsChanged: (BoundingBox) -> Unit,
    onToggleTraffic: () -> Unit,
    onSearchGoogleExtra: (Double, Double, Int) -> Unit,
    onClearGoogleExtra: () -> Unit,
    onClearPlan: () -> Unit,
    onVerifyStation: (String) -> Unit,
) {
    if (BuildConfig.MAPS_API_KEY.isBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                Icons.Default.Map,
                contentDescription = null,
                modifier = Modifier.size(52.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Falta activar la clave de Maps SDK for Android",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Añade MAPS_API_KEY en android/local.properties (clave gratuita de Google Cloud restringida a Maps SDK for Android + paquete es.jualas.electrolineras) y recompila la app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val initialLatLng = remember(state.location) {
        state.location?.let { LatLng(it.lat, it.lon) } ?: LatLng(37.18, -3.60)
    }
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(initialLatLng, if (state.location != null) 12f else 6.2f)
    }

    var mapLoaded by remember { mutableStateOf(false) }
    var showAlternativeStops by remember { mutableStateOf(true) }
    var selectedStation by remember { mutableStateOf<Station?>(null) }
    var selectedPlannedStop by remember { mutableStateOf<PlannedStop?>(null) }
    var selectedCorridorStop by remember { mutableStateOf<CorridorStop?>(null) }
    var selectedGoogleExtra by remember { mutableStateOf<GoogleExtraCharger?>(null) }

    val plan = state.chargingPlan
    val alternativeStops = remember(plan) {
        if (plan == null) {
            emptyList()
        } else {
            val plannedIds = plan.plannedStops.map { it.station.id }.toSet()
            plan.corridorStops.filter { it.station.id !in plannedIds }.take(12)
        }
    }

    LaunchedEffect(mapLoaded, plan, state.planFocusNonce) {
        if (!mapLoaded || plan == null) return@LaunchedEffect
        val builder = LatLngBounds.Builder()
        var count = 0
        plan.origin?.let {
            builder.include(LatLng(it.lat, it.lon))
            count++
        }
        plan.destination?.let {
            builder.include(LatLng(it.lat, it.lon))
            count++
        }
        plan.routePoints.forEach {
            builder.include(LatLng(it.lat, it.lon))
            count++
        }
        plan.waypoints.forEach {
            builder.include(LatLng(it.lat, it.lon))
            count++
        }
        plan.plannedStops.forEach {
            builder.include(LatLng(it.station.lat, it.station.lon))
            count++
        }
        if (count >= 2) {
            try {
                cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(builder.build(), 110))
            } catch (_: Exception) {
                // Si la vista aún no tiene tamaño, ignorar encuadre animado
            }
        }
    }

    // Solo cargar todos los cargadores del viewport cuando NO hay ruta planificada activa.
    LaunchedEffect(mapLoaded, plan, cameraPositionState.isMoving, state.powerPreset) {
        if (plan != null) return@LaunchedEffect
        if (mapLoaded && !cameraPositionState.isMoving) {
            val visible = cameraPositionState.projection?.visibleRegion?.latLngBounds
            if (visible != null) {
                onBoundsChanged(
                    BoundingBox(
                        west = visible.southwest.longitude,
                        south = visible.southwest.latitude,
                        east = visible.northeast.longitude,
                        north = visible.northeast.latitude,
                    ),
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            onMapLoaded = { mapLoaded = true },
            properties = MapProperties(
                isMyLocationEnabled = state.hasLocationPermission,
                isTrafficEnabled = state.mapTrafficEnabled,
            ),
            uiSettings = MapUiSettings(
                myLocationButtonEnabled = state.hasLocationPermission,
                zoomControlsEnabled = false,
            ),
        ) {
            // 1. Rutas alternativas en gris de fondo
            if (plan != null) {
                plan.variants
                    .filter { it.preference != plan.activePreference && it.points.size >= 2 }
                    .forEach { alt ->
                        Polyline(
                            points = alt.points.map { LatLng(it.lat, it.lon) },
                            color = Color(0x9964748B),
                            width = 9f,
                            zIndex = 2f,
                        )
                    }

                // 2. Ruta activa destacada (verde en Eco VE, azul eléctrico en el resto)
                if (plan.routePoints.size >= 2) {
                    val activeLatLngs = plan.routePoints.map { LatLng(it.lat, it.lon) }
                    val activeColor = if (plan.activePreference == RoutePreference.ECO) {
                        Color(0xFF059669)
                    } else {
                        Color(0xFF2563EB)
                    }
                    Polyline(
                        points = activeLatLngs,
                        color = Color.White,
                        width = 18f,
                        zIndex = 4f,
                    )
                    Polyline(
                        points = activeLatLngs,
                        color = activeColor,
                        width = 11f,
                        zIndex = 5f,
                    )
                }

                // 3. Marcadores de Origen, Destino, Puntos intermedios y Paradas planificadas
                plan.origin?.let { orig ->
                    Marker(
                        state = MarkerState(position = LatLng(orig.lat, orig.lon)),
                        title = if (plan.isRoundTrip) "Salida y regreso" else "Origen",
                        icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN),
                        zIndex = 8f,
                    )
                }
                if (!plan.isRoundTrip) {
                    plan.destination?.let { dest ->
                        Marker(
                            state = MarkerState(position = LatLng(dest.lat, dest.lon)),
                            title = state.selectedDestination?.label ?: "Destino",
                            icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ROSE),
                            zIndex = 8f,
                        )
                    }
                }
                plan.waypoints.forEachIndexed { idx, wp ->
                    val isRoundTripTurnaround = plan.isRoundTrip && idx == plan.waypoints.lastIndex
                    Marker(
                        state = MarkerState(position = LatLng(wp.lat, wp.lon)),
                        title = if (isRoundTripTurnaround) {
                            "Destino (ida y vuelta) · ${wp.label}"
                        } else {
                            "Paso ${idx + 1} · ${wp.label}"
                        },
                        icon = BitmapDescriptorFactory.defaultMarker(
                            if (isRoundTripTurnaround) BitmapDescriptorFactory.HUE_ROSE else BitmapDescriptorFactory.HUE_CYAN,
                        ),
                        zIndex = 9f,
                    )
                }
                plan.plannedStops.forEach { stop ->
                    Marker(
                        state = MarkerState(position = LatLng(stop.station.lat, stop.station.lon)),
                        title = "Parada ${stop.order} · ${stop.station.name}",
                        snippet = String.format(
                            Locale.getDefault(),
                            "%.0f kW · llegada %.0f%% → salida %.0f%% (~%.0f min)",
                            stop.station.maxPowerKw,
                            stop.socArrivalPct,
                            stop.socDeparturePct,
                            stop.chargeMinutes,
                        ),
                        icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_BLUE),
                        zIndex = 10f,
                        onClick = {
                            selectedGoogleExtra = null
                            selectedCorridorStop = null
                            selectedStation = stop.station
                            selectedPlannedStop = stop
                            true
                        },
                    )
                }

                // 4. Solo cargadores alternativos del corredor (opcionales y discretos)
                if (showAlternativeStops) {
                    alternativeStops.forEach { alt ->
                        val altHue = when (alt.classification) {
                            "safe" -> BitmapDescriptorFactory.HUE_AZURE
                            "adjusted" -> BitmapDescriptorFactory.HUE_ORANGE
                            else -> BitmapDescriptorFactory.HUE_YELLOW
                        }
                        Marker(
                            state = MarkerState(position = LatLng(alt.station.lat, alt.station.lon)),
                            title = "Alternativo · ${alt.station.name}",
                            snippet = String.format(
                                Locale.getDefault(),
                                "%.0f kW · desvío %.1f km · llegada ~%.0f%%",
                                alt.station.maxPowerKw,
                                alt.deviationKm,
                                alt.socArrivalPct,
                            ),
                            icon = BitmapDescriptorFactory.defaultMarker(altHue),
                            alpha = 0.8f,
                            zIndex = 6f,
                            onClick = {
                                selectedGoogleExtra = null
                                selectedPlannedStop = null
                                selectedCorridorStop = alt
                                selectedStation = alt.station
                                true
                            },
                        )
                    }
                }
            } else {
                // Sin ruta activa: mostrar los cargadores del viewport filtrados por potencia.
                state.mapStations.forEach { station ->
                    val hue = when (station.operationalStatus) {
                        OperationalStatus.AVAILABLE -> BitmapDescriptorFactory.HUE_GREEN
                        OperationalStatus.BUSY -> BitmapDescriptorFactory.HUE_ORANGE
                        OperationalStatus.INACTIVE -> BitmapDescriptorFactory.HUE_RED
                        OperationalStatus.UNCONFIRMED -> BitmapDescriptorFactory.HUE_AZURE
                    }
                    Marker(
                        state = MarkerState(position = LatLng(station.lat, station.lon)),
                        title = station.name,
                        snippet = String.format(Locale.getDefault(), "%.0f kW", station.maxPowerKw),
                        icon = BitmapDescriptorFactory.defaultMarker(hue),
                        onClick = {
                            selectedGoogleExtra = null
                            selectedPlannedStop = null
                            selectedCorridorStop = null
                            selectedStation = station
                            true
                        },
                    )
                }
            }

            state.googleExtraChargers.forEach { extra ->
                Marker(
                    state = MarkerState(position = LatLng(extra.lat, extra.lon)),
                    title = "${extra.displayName} (Google)",
                    icon = BitmapDescriptorFactory.defaultMarker(
                        if (extra.isUnavailable) BitmapDescriptorFactory.HUE_RED else BitmapDescriptorFactory.HUE_VIOLET,
                    ),
                    onClick = {
                        selectedStation = null
                        selectedGoogleExtra = extra
                        true
                    },
                )
            }
        }

        // Barra superior: en modo ruta solo resumen + toggle Alternativos; en modo libre chips de potencia.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (plan == null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    tonalElevation = 4.dp,
                    shadowElevation = 4.dp,
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        PowerFilterChips(selected = state.powerPreset, onSelect = onSelectPower)
                    }
                }
            } else {
                val routeSummary = buildList {
                    add(plan.activePreference.label)
                    if (plan.isRoundTrip) add("Ida y vuelta")
                    plan.routeDistanceKm?.let { add(String.format(Locale.getDefault(), "%.0f km", it)) }
                    plan.routeDurationMinutes?.let {
                        val h = it.toInt() / 60
                        val m = it.toInt() % 60
                        add(if (h > 0) "${h}h ${m}m" else "${m} min")
                    }
                    add(
                        if (plan.plannedStops.isEmpty()) "Sin paradas" else "${plan.plannedStops.size} parada(s)",
                    )
                }.joinToString(" · ")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (plan.activePreference == RoutePreference.ECO) {
                            ElectroColors.AvailableBg
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                    ),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = routeSummary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onClearPlan) {
                                Icon(Icons.Default.Close, contentDescription = "Ocultar ruta")
                            }
                        }
                        val mapContext = LocalContext.current
                        val fullMapsUrl = remember(plan, state.selectedDestination) {
                            TripExport.buildGoogleMapsDirectionsUrl(plan, state.selectedDestination?.label)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (fullMapsUrl != null) {
                                TextButton(
                                    onClick = { ExternalActions.openFullRouteInGoogleMaps(mapContext, fullMapsUrl) },
                                ) {
                                    Icon(
                                        Icons.Default.Directions,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.size(4.dp))
                                    Text("Abrir en Google Maps", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (alternativeStops.isNotEmpty()) {
                                TextButton(onClick = { showAlternativeStops = !showAlternativeStops }) {
                                    Text(
                                        text = if (showAlternativeStops) {
                                            "Ocultar ${alternativeStops.size} alt."
                                        } else {
                                            "Ver ${alternativeStops.size} alt."
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Controles inferiores del mapa (+ Google Maps y Tráfico)
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.googleExtraNotice?.let { notice ->
                Card {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectroColors.GoogleExtra,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = {
                        val visible = cameraPositionState.projection?.visibleRegion?.latLngBounds
                        val target = cameraPositionState.position.target
                        val radiusM = if (visible != null) {
                            val latSpan = abs(visible.northeast.latitude - visible.southwest.latitude) * 111_320.0
                            val lonSpan = abs(visible.northeast.longitude - visible.southwest.longitude) *
                                111_320.0 * cos(Math.toRadians(target.latitude)).coerceAtLeast(0.2)
                            (hypot(latSpan, lonSpan) / 2.0).toInt().coerceIn(2_000, 30_000)
                        } else {
                            12_000
                        }
                        onSearchGoogleExtra(target.latitude, target.longitude, radiusM)
                    },
                    enabled = !state.googleExtraLoading,
                ) {
                    Icon(Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (state.googleExtraLoading) "Google…" else "+ Google Maps")
                }
                if (state.googleExtraChargers.isNotEmpty()) {
                    FilledTonalButton(onClick = onClearGoogleExtra) {
                        Text("×")
                    }
                }
                FilledTonalButton(onClick = onToggleTraffic) {
                    Icon(Icons.Default.Traffic, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (state.mapTrafficEnabled) "Tráfico ON" else "Tráfico")
                }
            }
        }
    }

    selectedStation?.let { station ->
        ModalBottomSheet(
            onDismissRequest = {
                selectedStation = null
                selectedPlannedStop = null
                selectedCorridorStop = null
            },
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                selectedPlannedStop?.let { stop ->
                    Text(
                        text = String.format(
                            Locale.getDefault(),
                            "PARADA %d · Llegada %.0f %% → Salida %.0f %% (~%.0f min)",
                            stop.order,
                            stop.socArrivalPct,
                            stop.socDeparturePct,
                            stop.chargeMinutes,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                selectedCorridorStop?.let { alt ->
                    Text(
                        text = String.format(
                            Locale.getDefault(),
                            "ALTERNATIVO EN RUTA · Desvío %.1f km · Llegada ~%.0f %%",
                            alt.deviationKm,
                            alt.socArrivalPct,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectroColors.Primary,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = station.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = listOfNotNull(
                        String.format(Locale.getDefault(), "%.0f kW", station.maxPowerKw),
                        station.operator,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OperationalStatusRow(station = station)
                val sheetMeta = listOfNotNull(
                    if (station.connectors.isNotEmpty()) "${station.connectors.size} conector(es)" else null,
                    station.dynamicPriceEurKwh?.let {
                        String.format(Locale.getDefault(), "%.2f €/kWh sin IVA", it)
                    } ?: "Precio no publicado",
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = sheetMeta.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!station.address.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(station.address!!, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(12.dp))
                val rel = state.reliabilities[station.id]
                ReliabilityBox(
                    reliability = rel,
                    verifying = station.id in state.verifyingStationIds,
                    onVerify = { onVerifyStation(station.id) },
                )
                Spacer(Modifier.height(12.dp))
                StationNavButtons(
                    lat = station.lat,
                    lon = station.lon,
                    label = station.name,
                    isLowReliability = rel?.level == ReliabilityLevel.LOW,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    selectedGoogleExtra?.let { extra ->
        val context = LocalContext.current
        ModalBottomSheet(onDismissRequest = { selectedGoogleExtra = null }) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    text = "GOOGLE MAPS (EXTRA)",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectroColors.GoogleExtra,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = extra.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (!extra.address.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(extra.address!!, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                val details = buildList {
                    extra.maxChargeRateKw?.let { add("${it.toInt()} kW") }
                    if (extra.availableCount != null) {
                        add("${extra.availableCount}/${extra.totalConnectors ?: "?"} libres en vivo")
                    }
                    if ((extra.outOfServiceCount ?: 0) > 0) add("${extra.outOfServiceCount} averiado(s)")
                    extra.rating?.let { add(String.format(Locale.getDefault(), "%.1f/5 (%d)", it, extra.userRatingCount ?: 0)) }
                }
                if (details.isNotEmpty()) {
                    Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                }
                if (!extra.googleMapsUri.isNullOrBlank()) {
                    TextButton(onClick = { ExternalActions.openHttpsUrl(context, extra.googleMapsUri) }) {
                        Text("Ver reseñas en Google Maps ↗")
                    }
                }
                Spacer(Modifier.height(12.dp))
                StationNavButtons(
                    lat = extra.lat,
                    lon = extra.lon,
                    label = extra.displayName,
                    isLowReliability = extra.isUnavailable,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
