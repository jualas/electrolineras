package es.jualas.electrolineras.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import es.jualas.electrolineras.core.domain.model.OperationalStatus
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.platform.ExternalActions
import es.jualas.electrolineras.ui.theme.ElectroColors
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PowerFilterChips(
    selected: PowerPreset,
    onSelect: (PowerPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PowerPreset.entries.forEach { preset ->
            FilterChip(
                selected = preset == selected,
                onClick = { onSelect(preset) },
                label = { Text(preset.label) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OperationalStatusRow(station: Station, modifier: Modifier = Modifier) {
    val (bg, fg, label) = when (station.operationalStatus) {
        OperationalStatus.AVAILABLE -> Triple(ElectroColors.AvailableBg, ElectroColors.Available, "Disponible")
        OperationalStatus.BUSY -> Triple(ElectroColors.BusyBg, ElectroColors.Busy, "Ocupado / Reservado")
        OperationalStatus.INACTIVE -> Triple(ElectroColors.InactiveBg, ElectroColors.Inactive, "Fuera de servicio")
        OperationalStatus.UNCONFIRMED -> Triple(ElectroColors.UnknownBg, ElectroColors.Unknown, "Sin confirmación en vivo")
    }
    val ageLabel = station.formatAgeLabel()
    val stale = station.isTelemetryStale()
    val envBadge = station.environmentBadge()

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(bg)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        if (envBadge != null) {
            val badgeBg = if (station.likelyClosedNow || station.isSupermarket) {
                ElectroColors.BusyBg
            } else {
                ElectroColors.UnknownBg
            }
            val badgeFg = if (station.likelyClosedNow || station.isSupermarket) {
                ElectroColors.Busy
            } else {
                ElectroColors.Unknown
            }
            Text(
                text = envBadge,
                color = badgeFg,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(badgeBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (ageLabel != null) {
            Text(
                text = if (stale) "$ageLabel (antiguo)" else ageLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (stale) ElectroColors.Busy else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (stale) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
    }
}

@Composable
fun ReliabilityBox(
    reliability: StationReliability?,
    verifying: Boolean,
    onVerify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val (bg, fg, title) = when (reliability?.level) {
        ReliabilityLevel.HIGH -> Triple(ElectroColors.AvailableBg, ElectroColors.Available, "Alta fiabilidad")
        ReliabilityLevel.LOW -> Triple(ElectroColors.InactiveBg, ElectroColors.Inactive, "No fiable · Evitar")
        ReliabilityLevel.MEDIUM -> Triple(ElectroColors.BusyBg, ElectroColors.Busy, "Precaución")
        null -> Triple(ElectroColors.UnknownBg, ElectroColors.Unknown, "Sin cruzar con Google")
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = bg,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    color = fg,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(
                    onClick = onVerify,
                    enabled = !verifying,
                ) {
                    if (verifying) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = when {
                            verifying -> "Comprobando…"
                            reliability?.googleChecked == true -> "Re-verificar"
                            else -> "Verificar Google"
                        },
                    )
                }
            }

            if (reliability != null) {
                Text(
                    text = reliability.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF0F172A),
                )
                if (reliability.googleMatched) {
                    val gParts = buildList {
                        when {
                            reliability.isGoogleClosed -> add("CERRADA en Google Maps")
                            reliability.googleAvailableCount != null -> add(
                                "${reliability.googleAvailableCount}/${reliability.googleTotalConnectors ?: "?"} libres",
                            )
                            reliability.googleTotalConnectors != null -> add("${reliability.googleTotalConnectors} conectores")
                        }
                        if ((reliability.googleOutOfServiceCount ?: 0) > 0) {
                            add("${reliability.googleOutOfServiceCount} averiado(s)")
                        }
                        if (reliability.googleRating != null) {
                            add(
                                String.format(
                                    Locale.getDefault(),
                                    "%.1f/5 (%d)",
                                    reliability.googleRating,
                                    reliability.googleRatingCount ?: 0,
                                ),
                            )
                        }
                    }
                    if (gParts.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Google: ${gParts.joinToString(" · ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF334155),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                when {
                    reliability.isolatedArea -> Text(
                        text = String.format(
                            Locale.getDefault(),
                            "Zona aislada: sin otro cargador rápido en %.0f km",
                            reliability.isolationRadiusKm,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectroColors.Busy,
                        fontWeight = FontWeight.SemiBold,
                    )
                    reliability.backupStationKm != null -> Text(
                        text = String.format(
                            Locale.getDefault(),
                            "Plan B cercano: %s a %.1f km",
                            reliability.backupStationLabel ?: "Alternativa",
                            reliability.backupStationKm,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF475569),
                    )
                }
                if (!reliability.googleMapsUri.isNullOrBlank()) {
                    TextButton(onClick = { ExternalActions.openHttpsUrl(context, reliability.googleMapsUri) }) {
                        Text("Ver reseñas en Google Maps ↗")
                    }
                }
            }
        }
    }
}

@Composable
fun StationNavButtons(
    lat: Double,
    lon: Double,
    label: String,
    isLowReliability: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = { ExternalActions.openInGoogleMaps(context, lat, lon, label) },
            colors = if (isLowReliability) {
                ButtonDefaults.buttonColors(containerColor = ElectroColors.Inactive)
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text(if (isLowReliability) "Ir (no fiable)" else "Google Maps")
        }
        OutlinedButton(
            onClick = { ExternalActions.shareToTeslaOrApps(context, lat, lon, label) },
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Enviar al Tesla")
        }
    }
}
