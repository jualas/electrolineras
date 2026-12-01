package es.jualas.electrolineras.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import es.jualas.electrolineras.core.domain.model.DestinationChargerInfo
import es.jualas.electrolineras.core.domain.model.DestinationStaySummary
import es.jualas.electrolineras.core.domain.model.GeocodePlace
import es.jualas.electrolineras.core.domain.model.PlannedStop
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.core.domain.model.StopAlternative
import es.jualas.electrolineras.core.domain.model.TripCondition
import es.jualas.electrolineras.core.domain.model.TripExport
import es.jualas.electrolineras.core.domain.model.VehicleProfile
import es.jualas.electrolineras.platform.ExternalActions
import es.jualas.electrolineras.ui.components.OperationalStatusRow
import es.jualas.electrolineras.ui.components.ReliabilityBox
import es.jualas.electrolineras.ui.components.StationNavButtons
import es.jualas.electrolineras.ui.theme.ElectroColors
import es.jualas.electrolineras.viewmodel.ElectrolinerasUiState
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanScreen(
    state: ElectrolinerasUiState,
    onSelectVehiclePreset: (VehicleProfile, Boolean) -> Unit,
    onDestinationQueryChange: (String) -> Unit,
    onSearchDestination: () -> Unit,
    onSelectDestination: (GeocodePlace) -> Unit,
    onWaypointQueryChange: (String) -> Unit,
    onSearchWaypoint: () -> Unit,
    onAddWaypoint: (GeocodePlace) -> Unit,
    onRemoveWaypoint: (Int) -> Unit,
    onMoveWaypoint: (Int, Int) -> Unit,
    onToggleRoundTrip: (Boolean, Boolean) -> Unit,
    onToggleExcludeCommercialHours: (Boolean, Boolean) -> Unit,
    onToggleDestinationStay: (Boolean, Boolean) -> Unit,
    onSelectPreference: (RoutePreference, Boolean) -> Unit,
    onSelectTripCondition: (TripCondition, Boolean) -> Unit,
    onSocChange: (Int) -> Unit,
    onComputePlan: () -> Unit,
    onViewRouteOnMap: () -> Unit,
    onSendToCar: () -> Unit,
    onReplacePlannedStop: (Int, StopAlternative) -> Unit,
    onClearPlan: () -> Unit,
    onVerifyStation: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "Planificador de viaje",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VehicleProfile.PRESETS.forEach { preset ->
                    FilterChip(
                        selected = state.currentVehicle.presetId == preset.presetId,
                        onClick = { onSelectVehiclePreset(preset, state.chargingPlan != null) },
                        label = { Text(preset.name) },
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = String.format(
                    Locale.getDefault(),
                    "%s · %.1f kWh · %.1f kWh/100 km · máx. %.0f kW · ~%d km útiles",
                    state.currentVehicle.name,
                    state.currentVehicle.usableCapacityKwh,
                    state.currentVehicle.consumptionKwhPer100Km,
                    state.currentVehicle.maxChargePowerKw,
                    state.currentVehicle.estimatedUsableRangeKm(state.tripCondition.factor),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            OutlinedTextField(
                value = state.destinationQuery,
                onValueChange = onDestinationQueryChange,
                label = { Text("Destino (ciudad o dirección)") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = onSearchDestination) {
                        Icon(Icons.Default.Search, contentDescription = "Buscar destino")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (state.geocodeSuggestions.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        state.geocodeSuggestions.forEachIndexed { idx, place ->
                            Text(
                                text = place.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectDestination(place) }
                                    .padding(12.dp),
                            )
                            if (idx < state.geocodeSuggestions.lastIndex) {
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }

        // Ida y vuelta + Puntos intermedios
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.SyncAlt, contentDescription = null, modifier = Modifier.size(20.dp))
                            Column {
                                Text(
                                    text = "Ida y vuelta",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "Regresa al punto de salida calculando recargas para todo el viaje",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = state.roundTrip,
                            onCheckedChange = { onToggleRoundTrip(it, state.chargingPlan != null) },
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Evitar horario comercial",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Oculta supermercados (Consum, Lidl, Mercadona…) y comercios que cierran domingos, festivos o de noche. Mantiene áreas de servicio, autovía y calle.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.excludeCommercialHours,
                            onCheckedChange = { onToggleExcludeCommercialHours(it, state.chargingPlan != null) },
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Carga en destino (visita / fin de semana)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "En ida y vuelta resetea la carga en destino y sale de vuelta con ≥90 %. Muestra cargador activo + Plan B rápido (<50 km).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.includeDestinationStay,
                            onCheckedChange = { onToggleDestinationStay(it, state.chargingPlan != null) },
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))

                    Text(
                        text = "Puntos intermedios (${state.waypoints.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))

                    state.waypoints.forEachIndexed { index, wp ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${index + 1}. ${wp.label}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            if (index > 0) {
                                IconButton(onClick = { onMoveWaypoint(index, -1) }) {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = "Subir", modifier = Modifier.size(18.dp))
                                }
                            }
                            if (index < state.waypoints.lastIndex) {
                                IconButton(onClick = { onMoveWaypoint(index, 1) }) {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = "Bajar", modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(onClick = { onRemoveWaypoint(index) }) {
                                Icon(Icons.Default.Close, contentDescription = "Quitar", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.waypointQuery,
                        onValueChange = onWaypointQueryChange,
                        label = { Text("Añadir punto intermedio (opcional)") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(onClick = onSearchWaypoint) {
                                Icon(Icons.Default.AddLocationAlt, contentDescription = "Buscar punto intermedio")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (state.waypointSuggestions.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        state.waypointSuggestions.forEachIndexed { idx, place ->
                            Text(
                                text = "+ ${place.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAddWaypoint(place) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                            )
                            if (idx < state.waypointSuggestions.lastIndex) {
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }

        item {
            Column {
                Text(
                    text = "Batería de salida: ${state.vehicleSocPercent} %",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Slider(
                    value = state.vehicleSocPercent.toFloat(),
                    onValueChange = { onSocChange(it.roundToInt()) },
                    valueRange = 10f..100f,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoutePreference.entries.forEach { pref ->
                        FilterChip(
                            selected = pref == state.routePreference,
                            onClick = { onSelectPreference(pref, state.chargingPlan != null) },
                            label = { Text(pref.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Condiciones de consumo:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TripCondition.entries.forEach { cond ->
                        FilterChip(
                            selected = cond == state.tripCondition,
                            onClick = { onSelectTripCondition(cond, state.chargingPlan != null) },
                            label = { Text(cond.label) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onComputePlan,
                    enabled = !state.planLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.planLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                        Text("Calculando con Google Routes…")
                    } else {
                        Text("Calcular ruta y paradas")
                    }
                }
            }
        }

        state.planError?.let { error ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = ElectroColors.InactiveBg)) {
                    Text(
                        text = error,
                        color = ElectroColors.Inactive,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        state.chargingPlan?.let { plan ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (plan.reachableWithoutStop) {
                            ElectroColors.AvailableBg
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = if (plan.reachableWithoutStop) {
                                "Llegas sin necesidad de parar"
                            } else {
                                "${plan.plannedStops.size} parada(s) de recarga planificada(s)"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        val summaryParts = buildList {
                            plan.routeDistanceKm?.let { add(String.format(Locale.getDefault(), "%.0f km", it)) }
                            plan.routeDurationMinutes?.let {
                                val h = it.toInt() / 60
                                val m = it.toInt() % 60
                                add(if (h > 0) "${h}h ${m}m" else "${m} min")
                            }
                            val finalSoc = plan.projectedSocAtDestinationPct ?: plan.socAtDestinationPct
                            finalSoc?.let { add(String.format(Locale.getDefault(), "Llegada ~%.0f %%", it)) }
                        }
                        if (summaryParts.isNotEmpty()) {
                            Text(summaryParts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                        }
                        plan.destinationStay?.takeIf { it.resetApplied }?.let { stay ->
                            Spacer(Modifier.height(6.dp))
                            val depSoc = stay.departureSocPct?.roundToInt() ?: 90
                            val arrSocText = stay.projectedSocAtArrivalPct?.let {
                                String.format(Locale.getDefault(), "Llegas ~%.0f %% → ", it)
                            } ?: ""
                            Text(
                                text = "Reseteo en destino: ${arrSocText}vuelta saliendo al $depSoc %",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (plan.variants.size > 1) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Comparativa de rutas (toca para cambiar):",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                plan.variants.forEach { variant ->
                                    val vLabel = buildString {
                                        append(variant.preference.label)
                                        variant.distanceKm?.let { append(String.format(Locale.getDefault(), " %.0f km", it)) }
                                        variant.durationMinutes?.let {
                                            val vh = it.toInt() / 60
                                            val vm = it.toInt() % 60
                                            append(if (vh > 0) " · ${vh}h ${vm}m" else " · ${vm}m")
                                        }
                                    }
                                    FilterChip(
                                        selected = variant.preference == plan.activePreference,
                                        onClick = {
                                            if (variant.preference != plan.activePreference) {
                                                onSelectPreference(variant.preference, true)
                                            }
                                        },
                                        label = { Text(vLabel, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val context = LocalContext.current
                        val fullMapsUrl = TripExport.buildGoogleMapsDirectionsUrl(
                            plan,
                            state.selectedDestination?.label,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onViewRouteOnMap,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Ver en el mapa")
                            }
                            OutlinedButton(onClick = onClearPlan) {
                                Text("Limpiar")
                            }
                        }
                        if (fullMapsUrl != null) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { ExternalActions.openFullRouteInGoogleMaps(context, fullMapsUrl) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Abrir ruta completa en Google Maps")
                            }
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = onSendToCar,
                                enabled = !state.sendToCarLoading,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.DirectionsCar, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(if (state.sendToCarLoading) "Enviando al coche…" else "Enviar al coche (Kia PV5 / AAOS)")
                            }
                            state.sendToCarNotice?.let { notice ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = notice,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (notice.contains("✓")) ElectroColors.Available else ElectroColors.Busy,
                                )
                            }
                        }
                        plan.warnings.forEach { w ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "• $w",
                                style = MaterialTheme.typography.bodySmall,
                                color = ElectroColors.Busy,
                            )
                        }
                    }
                }
            }

            val destStay = plan.destinationStay
            val showResetTimeline = state.includeDestinationStay && destStay != null && destStay.resetApplied
            if (showResetTimeline && destStay != null) {
                val outboundStops = plan.plannedStops.filter { it.tripLeg != "return" }
                val returnStops = plan.plannedStops.filter { it.tripLeg == "return" }

                if (outboundStops.isNotEmpty()) {
                    item(key = "header_outbound") {
                        Text(
                            text = buildString {
                                append("Ida")
                                destStay.outboundDistanceKm?.let {
                                    append(String.format(Locale.getDefault(), " · %.0f km", it))
                                }
                                destStay.outboundDurationMinutes?.let {
                                    append(" · ${formatDurationMinutes(it)}")
                                }
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(outboundStops, key = { "stop_out_${it.order}_${it.station.id}" }) { stop ->
                        PlannedStopCard(
                            stop = stop,
                            reliability = state.reliabilities[stop.station.id] ?: stop.reliability,
                            verifying = stop.station.id in state.verifyingStationIds,
                            excludeCommercialHours = state.excludeCommercialHours,
                            onVerify = { onVerifyStation(stop.station.id) },
                            onUseAlternative = { alt -> onReplacePlannedStop(stop.order, alt) },
                            onAvoidCommercialHours = { onToggleExcludeCommercialHours(true, true) },
                        )
                    }
                }

                item(key = "destination_stay_card") {
                    DestinationStayCard(
                        destinationLabel = state.selectedDestination?.label,
                        stay = destStay,
                        reliabilities = state.reliabilities,
                        verifyingIds = state.verifyingStationIds,
                        onVerify = onVerifyStation,
                    )
                }

                item(key = "header_return") {
                    val depSoc = destStay.departureSocPct?.roundToInt() ?: 90
                    Text(
                        text = buildString {
                            append("Vuelta (saliendo al $depSoc %)")
                            destStay.returnDistanceKm?.let {
                                append(String.format(Locale.getDefault(), " · %.0f km", it))
                            }
                            destStay.returnDurationMinutes?.let {
                                append(" · ${formatDurationMinutes(it)}")
                            }
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (returnStops.isEmpty()) {
                    item(key = "return_no_stops") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = ElectroColors.AvailableBg),
                        ) {
                            Text(
                                text = "Vuelta directa sin paradas saliendo al ${destStay.departureSocPct?.roundToInt() ?: 90} % desde destino.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                } else {
                    items(returnStops, key = { "stop_ret_${it.order}_${it.station.id}" }) { stop ->
                        PlannedStopCard(
                            stop = stop,
                            reliability = state.reliabilities[stop.station.id] ?: stop.reliability,
                            verifying = stop.station.id in state.verifyingStationIds,
                            excludeCommercialHours = state.excludeCommercialHours,
                            onVerify = { onVerifyStation(stop.station.id) },
                            onUseAlternative = { alt -> onReplacePlannedStop(stop.order, alt) },
                            onAvoidCommercialHours = { onToggleExcludeCommercialHours(true, true) },
                        )
                    }
                }
            } else {
                if (state.includeDestinationStay && destStay != null) {
                    item(key = "destination_stay_card") {
                        DestinationStayCard(
                            destinationLabel = state.selectedDestination?.label,
                            stay = destStay,
                            reliabilities = state.reliabilities,
                            verifyingIds = state.verifyingStationIds,
                            onVerify = onVerifyStation,
                        )
                    }
                }

                items(plan.plannedStops, key = { "stop_${it.order}_${it.station.id}" }) { stop ->
                    PlannedStopCard(
                        stop = stop,
                        reliability = state.reliabilities[stop.station.id] ?: stop.reliability,
                        verifying = stop.station.id in state.verifyingStationIds,
                        excludeCommercialHours = state.excludeCommercialHours,
                        onVerify = { onVerifyStation(stop.station.id) },
                        onUseAlternative = { alt -> onReplacePlannedStop(stop.order, alt) },
                        onAvoidCommercialHours = { onToggleExcludeCommercialHours(true, true) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationStayCard(
    destinationLabel: String?,
    stay: DestinationStaySummary,
    reliabilities: Map<String, StationReliability>,
    verifyingIds: Set<String>,
    onVerify: (String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            val shortDest = destinationLabel?.substringBefore(",")?.trim()?.takeIf { it.isNotEmpty() }
            Text(
                text = if (shortDest != null) {
                    "Carga en destino · $shortDest"
                } else {
                    "Carga en destino (visita / fin de semana)"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (stay.resetApplied) {
                Spacer(Modifier.height(6.dp))
                val arrPart = stay.projectedSocAtArrivalPct?.let {
                    String.format(Locale.getDefault(), "Llegas ~%.0f %% → ", it)
                } ?: ""
                val depPart = String.format(Locale.getDefault(), "Sales de vuelta al %.0f %%", stay.departureSocPct ?: 90.0)
                Text(
                    text = "Reseteo activo: $arrPart$depPart",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (stay.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stay.summary,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (stay.chargeTimeHint.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stay.chargeTimeHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (stay.nearestChargers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Cargador en el destino (útil durante la visita):",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                stay.nearestChargers.take(2).forEach { ch ->
                    DestinationChargerRow(
                        charger = ch,
                        reliability = reliabilities[ch.stationId],
                        verifying = ch.stationId in verifyingIds,
                        onVerify = { onVerify(ch.stationId) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            val backup = stay.fastBackupCharger
            if (backup != null) {
                Text(
                    text = String.format(
                        Locale.getDefault(),
                        "Plan B rápido para volver/continuar (<%.0f km):",
                        stay.fastBackupRadiusKm,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                stay.fastBackupMinSocPct?.let { minSoc ->
                    Text(
                        text = String.format(
                            Locale.getDefault(),
                            "Si el cargador de destino falla o está ocupado, con ≥%.0f %% al llegar alcanzas este rápido con reserva.",
                            minSoc,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                DestinationChargerRow(
                    charger = backup,
                    reliability = reliabilities[backup.stationId],
                    verifying = backup.stationId in verifyingIds,
                    onVerify = { onVerify(backup.stationId) },
                )
            } else {
                Text(
                    text = String.format(
                        Locale.getDefault(),
                        "⚠ Sin cargador rápido (≥50 kW) de respaldo en %.0f km alrededor del destino. Llega con margen alto (≥%.0f %%).",
                        stay.fastBackupRadiusKm,
                        stay.recommendedSocPct,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = ElectroColors.Busy,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun DestinationChargerRow(
    charger: DestinationChargerInfo,
    reliability: StationReliability?,
    verifying: Boolean,
    onVerify: () -> Unit,
) {
    val st = charger.toStation()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = charger.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.getDefault(), "%.0f kW · %.1f km", charger.maxPowerKw, charger.distanceKm),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        charger.operator?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        OperationalStatusRow(station = st)
        Spacer(Modifier.height(6.dp))
        ReliabilityBox(
            reliability = reliability,
            verifying = verifying,
            onVerify = onVerify,
        )
        Spacer(Modifier.height(6.dp))
        StationNavButtons(
            lat = charger.lat,
            lon = charger.lon,
            label = charger.label,
            isLowReliability = reliability?.level == ReliabilityLevel.LOW,
        )
    }
}

@Composable
private fun PlannedStopCard(
    stop: PlannedStop,
    reliability: StationReliability?,
    verifying: Boolean,
    excludeCommercialHours: Boolean,
    onVerify: () -> Unit,
    onUseAlternative: (StopAlternative) -> Unit,
    onAvoidCommercialHours: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val legPrefix = when (stop.tripLeg) {
                    "outbound" -> "Ida · "
                    "return" -> "Vuelta · "
                    else -> ""
                }
                Text(
                    text = "${legPrefix}Parada ${stop.order} · ${stop.station.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = String.format(Locale.getDefault(), "%.0f kW", stop.station.maxPowerKw),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            val arrivalMin = stop.cumulativeArrivalMinutes ?: stop.legDrivingMinutes.takeIf { it > 0.0 }
            if (arrivalMin != null && arrivalMin > 0.0) {
                Spacer(Modifier.height(4.dp))
                val legDriveText = if (stop.legDrivingMinutes > 0.0) {
                    " · Tramo ${formatDurationMinutes(stop.legDrivingMinutes)} (${String.format(Locale.getDefault(), "%.0f km", stop.legDistanceKm)})"
                } else {
                    String.format(Locale.getDefault(), " · Tramo %.0f km", stop.legDistanceKm)
                }
                val arrivalText = if (stop.tripLeg == "return") {
                    "Llegada al cargador en ${formatDurationMinutes(arrivalMin)} desde destino$legDriveText"
                } else {
                    "Llegada al cargador en ${formatDurationMinutes(arrivalMin)} (aprox. ${formatClockEtaFromNow(arrivalMin)})$legDriveText"
                }
                Text(
                    text = arrivalText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = String.format(
                    Locale.getDefault(),
                    "Llegas con %.0f %% → Sales con %.0f %% (~%.0f min de carga)",
                    stop.socArrivalPct,
                    stop.socDeparturePct,
                    stop.chargeMinutes,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OperationalStatusRow(station = stop.station)
            stop.station.accessWarning?.let { warning ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "⚠ $warning",
                    style = MaterialTheme.typography.bodySmall,
                    color = ElectroColors.Busy,
                    fontWeight = FontWeight.Medium,
                )
                if (!excludeCommercialHours && (stop.station.isSupermarket || stop.station.restrictedHours)) {
                    TextButton(onClick = onAvoidCommercialHours) {
                        Text("Recalcular ruta evitando horario comercial")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            ReliabilityBox(
                reliability = reliability,
                verifying = verifying,
                onVerify = onVerify,
            )
            Spacer(Modifier.height(10.dp))
            StationNavButtons(
                lat = stop.station.lat,
                lon = stop.station.lon,
                label = stop.station.name,
                isLowReliability = reliability?.level == ReliabilityLevel.LOW,
            )
            if (stop.alternatives.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (stop.station.isSupermarket || stop.station.restrictedHours) {
                        "Plan B cercano si está cerrado o inaccesible:"
                    } else {
                        "Alternativas cercanas (Plan B):"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                stop.alternatives.forEach { alt ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = String.format(
                                    Locale.getDefault(),
                                    "%s · %.0f kW",
                                    alt.station.name,
                                    alt.station.maxPowerKw,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val altTag = alt.station.environmentBadge() ?: "Acceso sin horario comercial"
                            Text(
                                text = String.format(
                                    Locale.getDefault(),
                                    "A %.1f km · %s",
                                    alt.distanceFromStopKm,
                                    altTag,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { onUseAlternative(alt) }) {
                            Text("Usar esta")
                        }
                    }
                }
            }
        }
    }
}

private fun formatDurationMinutes(minutes: Double): String {
    val total = minutes.roundToInt().coerceAtLeast(0)
    val h = total / 60
    val m = total % 60
    return if (h > 0) "${h}h ${String.format(Locale.getDefault(), "%02dm", m)}" else "$m min"
}

private fun formatClockEtaFromNow(minutesFromNow: Double): String {
    val cal = Calendar.getInstance()
    cal.add(Calendar.MINUTE, minutesFromNow.roundToInt().coerceAtLeast(0))
    return String.format(
        Locale.getDefault(),
        "%02d:%02d",
        cal.get(Calendar.HOUR_OF_DAY),
        cal.get(Calendar.MINUTE),
    )
}
