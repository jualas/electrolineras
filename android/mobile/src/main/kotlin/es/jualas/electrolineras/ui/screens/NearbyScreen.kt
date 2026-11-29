package es.jualas.electrolineras.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import es.jualas.electrolineras.core.domain.model.GoogleExtraCharger
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.platform.ExternalActions
import es.jualas.electrolineras.ui.components.OperationalStatusRow
import es.jualas.electrolineras.ui.components.PowerFilterChips
import es.jualas.electrolineras.ui.components.ReliabilityBox
import es.jualas.electrolineras.ui.components.StationNavButtons
import es.jualas.electrolineras.ui.theme.ElectroColors
import es.jualas.electrolineras.viewmodel.ElectrolinerasUiState
import java.util.Locale

@Composable
fun NearbyScreen(
    state: ElectrolinerasUiState,
    onRequestLocationPermission: () -> Unit,
    onRefresh: () -> Unit,
    onSelectPower: (PowerPreset) -> Unit,
    onToggleExcludeCommercialHours: (Boolean) -> Unit,
    onVerifyStation: (String) -> Unit,
    onSearchGoogleExtra: () -> Unit,
    onClearGoogleExtra: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "Cargadores cercanos",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = when {
                                state.locating -> "Obteniendo señal GPS…"
                                state.location != null -> "Activos cercanos (10 km, respaldo 50 km) · sin averiados"
                                else -> "GPS necesario para ordenar por distancia"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onRefresh, enabled = !state.locating && !state.nearbyLoading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Actualizar")
                    }
                }
                Spacer(Modifier.height(8.dp))
                PowerFilterChips(selected = state.powerPreset, onSelect = onSelectPower)
                FilterChip(
                    selected = state.excludeCommercialHours,
                    onClick = { onToggleExcludeCommercialHours(!state.excludeCommercialHours) },
                    label = { Text("Evitar horario comercial (supermercados)") },
                )

                if (state.location != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onSearchGoogleExtra,
                            enabled = !state.googleExtraLoading,
                        ) {
                            Icon(
                                Icons.Default.TravelExplore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = ElectroColors.GoogleExtra,
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(
                                text = if (state.googleExtraLoading) "Buscando…" else "+ Buscar en Google Maps",
                                color = ElectroColors.GoogleExtra,
                            )
                        }
                        if (state.googleExtraChargers.isNotEmpty()) {
                            TextButton(onClick = onClearGoogleExtra) {
                                Text("Ocultar extra")
                            }
                        }
                    }
                    state.googleExtraNotice?.let { notice ->
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectroColors.GoogleExtra,
                        )
                    }
                }
            }
        }

        if (!state.hasLocationPermission) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.Default.MyLocation,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Concede permiso de ubicación (GPS)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Lo usamos en el teléfono y en Android Auto / Kia PV5 para localizar los cargadores rápidos más cercanos.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRequestLocationPermission) {
                    Text("Permitir ubicación")
                }
            }
            return
        }

        if (state.nearbyLoading && state.nearbyStations.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Buscando cargadores activos…")
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.nearbyError != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = ElectroColors.InactiveBg),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = state.nearbyError,
                            color = ElectroColors.Inactive,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            if (state.googleExtraChargers.isNotEmpty()) {
                item {
                    Text(
                        text = "Extra encontrados en Google Maps (${state.googleExtraChargers.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = ElectroColors.GoogleExtra,
                    )
                }
                itemsIndexed(state.googleExtraChargers, key = { _, item -> "g_${item.placeId}" }) { _, extra ->
                    GoogleExtraChargerCard(extra = extra)
                }
            }

            if (state.nearbyStations.isEmpty() && state.nearbyError == null) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "No hay cargadores activos con filtro ${state.powerPreset.label} en 50 km.",
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Prueba a bajar el filtro a ≥50 kW o Todos, o pulsa «+ Buscar en Google Maps».",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(state.nearbyStations, key = { _, st -> st.id }) { index, station ->
                    NearbyStationCard(
                        station = station,
                        highlighted = index == 0,
                        reliability = state.reliabilities[station.id],
                        verifying = station.id in state.verifyingStationIds,
                        onVerify = { onVerifyStation(station.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NearbyStationCard(
    station: Station,
    highlighted: Boolean,
    reliability: StationReliability?,
    verifying: Boolean,
    onVerify: () -> Unit,
) {
    val containerColor = if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (highlighted) 3.dp else 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (highlighted) {
                Text(
                    text = "MÁS CERCANO ACTIVO",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.ExtraBold,
                )
                Spacer(Modifier.height(4.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = station.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!station.operator.isNullOrBlank()) {
                        Text(
                            text = station.operator!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale.getDefault(), "%.0f kW", station.maxPowerKw),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    station.distanceKm?.let { km ->
                        Text(
                            text = if (km < 1.0) "${(km * 1000).toInt()} m" else String.format(Locale.getDefault(), "%.1f km", km),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            OperationalStatusRow(station = station)

            val priceText = station.dynamicPriceEurKwh?.let {
                String.format(Locale.getDefault(), "%.2f €/kWh sin IVA", it)
            }
            val metaParts = listOfNotNull(
                if (station.connectors.isNotEmpty()) "${station.connectors.size} conector(es)" else null,
                priceText,
            )
            if (metaParts.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!station.address.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = station.address!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))
            ReliabilityBox(
                reliability = reliability,
                verifying = verifying,
                onVerify = onVerify,
            )
            Spacer(Modifier.height(10.dp))
            StationNavButtons(
                lat = station.lat,
                lon = station.lon,
                label = station.name,
                isLowReliability = reliability?.level == ReliabilityLevel.LOW,
            )
        }
    }
}

@Composable
private fun GoogleExtraChargerCard(extra: GoogleExtraCharger) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = ElectroColors.GoogleExtraBg),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "GOOGLE MAPS (EXTRA)",
                style = MaterialTheme.typography.labelSmall,
                color = ElectroColors.GoogleExtra,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = extra.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = String.format(Locale.getDefault(), "%.1f km", extra.distanceKm),
                    style = MaterialTheme.typography.labelLarge,
                    color = ElectroColors.GoogleExtra,
                    fontWeight = FontWeight.Bold,
                )
            }
            val meta = buildList {
                extra.maxChargeRateKw?.let { add("${it.toInt()} kW") }
                if (extra.availableCount != null) {
                    add("${extra.availableCount}/${extra.totalConnectors ?: "?"} libres")
                } else if (extra.totalConnectors != null) {
                    add("${extra.totalConnectors} conectores")
                }
                if ((extra.outOfServiceCount ?: 0) > 0) add("${extra.outOfServiceCount} averiado(s)")
                extra.rating?.let { add(String.format(Locale.getDefault(), "%.1f/5 (%d)", it, extra.userRatingCount ?: 0)) }
            }
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF334155),
                )
            }
            if (!extra.address.isNullOrBlank()) {
                Text(
                    text = extra.address!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF475569),
                )
            }
            if (!extra.googleMapsUri.isNullOrBlank()) {
                TextButton(onClick = { ExternalActions.openHttpsUrl(context, extra.googleMapsUri) }) {
                    Text("Ver reseñas en Google Maps ↗")
                }
            }
            Spacer(Modifier.height(6.dp))
            StationNavButtons(
                lat = extra.lat,
                lon = extra.lon,
                label = extra.displayName,
                isLowReliability = extra.isUnavailable,
            )
        }
    }
}
