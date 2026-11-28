package es.jualas.electrolineras.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import es.jualas.electrolineras.core.domain.model.VehicleProfile
import es.jualas.electrolineras.ui.theme.ElectroColors
import es.jualas.electrolineras.viewmodel.ElectrolinerasUiState
import kotlin.math.roundToInt

@Composable
fun VehicleScreen(
    state: ElectrolinerasUiState,
    onSelectVehiclePreset: (Int) -> Unit,
    onSocChange: (Int) -> Unit,
    onSaveConnection: (String, String?) -> Unit,
) {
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
                text = "Vehículo y coche conectado",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "La configuración se comparte automáticamente con Android Auto y Android Automotive (Kia PV5).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Perfil de coche", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    VehicleProfile.PRESETS.forEachIndexed { idx, preset ->
                        FilterChip(
                            selected = idx == state.vehiclePresetIndex,
                            onClick = { onSelectVehiclePreset(idx) },
                            label = {
                                Text("${preset.name} · ${preset.usableCapacityKwh} kWh · máx ${preset.maxChargePowerKw.toInt()} kW")
                            },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Batería por defecto: ${state.vehicleSocPercent} %")
                    Slider(
                        value = state.vehicleSocPercent.toFloat(),
                        onValueChange = { onSocChange(it.roundToInt()) },
                        valueRange = 10f..100f,
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = ElectroColors.AvailableBg),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Android Auto y Kia PV5 (AAOS) integrados",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = ElectroColors.Available,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "• En Android Auto proyectado aparece automáticamente al conectar el móvil al coche.\n" +
                            "• El módulo :automotive se compila para instalación nativa en sistemas Android Automotive OS (Kia PV5 / Pleos Connect) leyendo batería y autonomía del coche en vivo.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Servidor y telemetría privada", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                                    "Token privado opcional (para enviar telemetría AAOS)"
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
                        Text("Guardar ajustes")
                    }
                    if (savedFeedback) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Ajustes guardados.",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectroColors.Available,
                        )
                    }
                }
            }
        }
    }
}
