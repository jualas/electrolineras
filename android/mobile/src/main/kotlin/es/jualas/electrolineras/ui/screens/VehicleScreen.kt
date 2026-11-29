package es.jualas.electrolineras.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import es.jualas.electrolineras.core.domain.model.VehicleProfile
import es.jualas.electrolineras.ui.theme.ElectroColors
import es.jualas.electrolineras.viewmodel.ElectrolinerasUiState
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VehicleScreen(
    state: ElectrolinerasUiState,
    onApplyPreset: (VehicleProfile) -> Unit,
    onSaveManualParams: (String, Double, Double, Double) -> Unit,
    onSocChange: (Int) -> Unit,
    onSyncLiveTelemetry: () -> Unit,
    onSaveConnection: (String, String?) -> Unit,
    onGenerateCarPairCode: () -> Unit,
) {
    val profile = state.vehicleProfile
    var nameText by remember(profile.name, profile.presetId) { mutableStateOf(profile.name) }
    var capacityText by remember(profile.usableCapacityKwh) {
        mutableStateOf(String.format(Locale.US, "%.1f", profile.usableCapacityKwh))
    }
    var consumptionText by remember(profile.consumptionWhPerKm) {
        mutableStateOf(String.format(Locale.US, "%.1f", profile.consumptionKwhPer100Km))
    }
    var maxChargeText by remember(profile.maxChargePowerKw) {
        mutableStateOf(String.format(Locale.US, "%.0f", profile.maxChargePowerKw))
    }
    var paramsError by remember { mutableStateOf<String?>(null) }
    var paramsSaved by remember { mutableStateOf(false) }

    var apiUrlText by remember(state.apiBaseUrl) { mutableStateOf(state.apiBaseUrl) }
    var tokenText by remember { mutableStateOf("") }
    var savedFeedback by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "Vehículo y telemetría",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Conecta telemetría real del coche cuando esté disponible o ajusta manualmente los 3 parámetros para cualquier vehículo eléctrico.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 1. Telemetría en vivo (TeslaMate / AAOS Kia PV5 / Push)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = ElectroColors.AvailableBg),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Telemetría del coche (en vivo)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ElectroColors.Available,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Lee automáticamente el % de batería y consumo real si tu coche envía telemetría (TeslaMate, Android Automotive OS en Kia PV5 o OBD2).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onSyncLiveTelemetry,
                        enabled = !state.liveTelemetryLoading,
                    ) {
                        if (state.liveTelemetryLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.size(6.dp))
                        Text(if (state.liveTelemetryLoading) "Sincronizando…" else "Sincronizar telemetría ahora")
                    }

                    state.liveVehicleState?.let { live ->
                        Spacer(Modifier.height(8.dp))
                        val lines = buildList {
                            (live.modelLabel ?: live.displayName)?.let(::add)
                            add(String.format(Locale.getDefault(), "Batería %.0f %%", live.batteryLevelPct))
                            live.estRangeKm?.let { add(String.format(Locale.getDefault(), "~%.0f km", it)) }
                            live.efficiencyKwhPer100Km?.let {
                                add(String.format(Locale.getDefault(), "%.1f kWh/100 km", it))
                            }
                            live.source?.let { add("fuente: $it") }
                        }
                        Text(
                            text = lines.joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = ElectroColors.Available,
                        )
                    }

                    state.liveTelemetryError?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = ElectroColors.Inactive,
                        )
                    }
                }
            }
        }

        // 2. Configuración manual de los 3 parámetros (+ atajos rápidos Model 3 / Kia PV5)
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Configuración manual del vehículo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Relleno rápido opcional:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VehicleProfile.PRESETS.forEach { preset ->
                            FilterChip(
                                selected = profile.presetId == preset.presetId,
                                onClick = {
                                    onApplyPreset(preset)
                                    paramsError = null
                                    paramsSaved = true
                                },
                                label = { Text(preset.name) },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = nameText,
                        onValueChange = {
                            nameText = it
                            paramsSaved = false
                        },
                        label = { Text("Nombre del coche (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = capacityText,
                            onValueChange = {
                                capacityText = it
                                paramsSaved = false
                            },
                            label = { Text("Batería útil (kWh)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = consumptionText,
                            onValueChange = {
                                consumptionText = it
                                paramsSaved = false
                            },
                            label = { Text("Consumo (kWh/100)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = maxChargeText,
                        onValueChange = {
                            maxChargeText = it
                            paramsSaved = false
                        },
                        label = { Text("Potencia máx. carga rápida DC (kW)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Batería actual: ${profile.socPercent} % · autonomía útil estimada ~${profile.estimatedUsableRangeKm()} km",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Slider(
                        value = profile.socPercent.toFloat(),
                        onValueChange = { onSocChange(it.roundToInt()) },
                        valueRange = 10f..100f,
                    )

                    paramsError?.let { err ->
                        Text(text = err, color = ElectroColors.Inactive, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                    }

                    Button(
                        onClick = {
                            val cap = capacityText.replace(',', '.').toDoubleOrNull()
                            val cons = consumptionText.replace(',', '.').toDoubleOrNull()
                            val maxKw = maxChargeText.replace(',', '.').toDoubleOrNull()
                            if (cap == null || cap !in 15.0..150.0) {
                                paramsError = "Indica una batería útil entre 15 y 150 kWh."
                                return@Button
                            }
                            if (cons == null || cons !in 9.0..40.0) {
                                paramsError = "Indica un consumo medio entre 9 y 40 kWh/100 km."
                                return@Button
                            }
                            if (maxKw == null || maxKw !in 22.0..350.0) {
                                paramsError = "Indica una potencia DC entre 22 y 350 kW."
                                return@Button
                            }
                            paramsError = null
                            onSaveManualParams(nameText, cap, cons, maxKw)
                            paramsSaved = true
                        },
                    ) {
                        Text("Guardar parámetros del coche")
                    }

                    if (paramsSaved) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Parámetros guardados y activos en el planificador.",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectroColors.Available,
                        )
                    }
                }
            }
        }

        // 3. Conexión servidor y token privado
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Servidor y telemetría privada",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = apiUrlText,
                        onValueChange = {
                            apiUrlText = it
                            savedFeedback = false
                        },
                        label = { Text("URL API Electrolineras") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = {
                            tokenText = it
                            savedFeedback = false
                        },
                        label = {
                            Text(
                                if (state.hasPrivateToken) {
                                    "Token privado (configurado — escribe para cambiar)"
                                } else {
                                    "Token privado (para sincronizar telemetría en vivo)"
                                },
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            onSaveConnection(apiUrlText, tokenText.takeIf { it.isNotBlank() })
                            tokenText = ""
                            savedFeedback = true
                        },
                    ) {
                        Text("Guardar conexión")
                    }
                    if (savedFeedback) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Conexión guardada.",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectroColors.Available,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onGenerateCarPairCode,
                        enabled = !state.carPairLoading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (state.carPairLoading) {
                                "Generando código…"
                            } else {
                                "Vincular coche (código de 6 dígitos)"
                            },
                        )
                    }
                    state.carPairCode?.let { code ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Código para el coche: $code",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = ElectroColors.Available,
                        )
                        Text(
                            text = "En el Kia PV5 / AAOS abre Electrolineras → pulsa «Ruta» → escribe este código (válido 5 min).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    state.carPairError?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = ElectroColors.Busy,
                        )
                    }
                }
            }
        }
    }
}
