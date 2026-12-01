package es.jualas.electrolineras

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import es.jualas.electrolineras.ui.screens.MapScreen
import es.jualas.electrolineras.ui.screens.NearbyScreen
import es.jualas.electrolineras.ui.screens.PlanScreen
import es.jualas.electrolineras.ui.screens.VehicleScreen
import es.jualas.electrolineras.ui.theme.ElectrolinerasTheme
import es.jualas.electrolineras.viewmodel.ElectrolinerasViewModel

private enum class MobileTab(val label: String, val icon: ImageVector) {
    NEARBY("Cercano", Icons.Default.EvStation),
    MAP("Mapa", Icons.Default.Map),
    PLAN("Planificar", Icons.Default.Route),
    VEHICLE("Vehículo", Icons.Default.DirectionsCar),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ElectrolinerasTheme {
                ElectrolinerasNativeApp()
            }
        }
    }
}

@Composable
private fun ElectrolinerasNativeApp(vm: ElectrolinerasViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    var activeTab by rememberSaveable { mutableStateOf(MobileTab.NEARBY) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        vm.onLocationPermissionResult(ok)
    }

    LaunchedEffect(Unit) {
        if (!state.hasLocationPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                MobileTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (activeTab) {
                MobileTab.NEARBY -> NearbyScreen(
                    state = state,
                    onRequestLocationPermission = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ),
                        )
                    },
                    onRefresh = vm::refreshLocationAndNearby,
                    onSelectPower = vm::selectPowerPreset,
                    onToggleExcludeCommercialHours = { vm.setExcludeCommercialHours(it) },
                    onVerifyStation = vm::verifyStation,
                    onSearchGoogleExtra = {
                        state.location?.let { vm.searchGoogleExtraAt(it.lat, it.lon, 15_000) }
                    },
                    onClearGoogleExtra = vm::clearGoogleExtra,
                )

                MobileTab.MAP -> MapScreen(
                    state = state,
                    onSelectPower = vm::selectPowerPreset,
                    onBoundsChanged = vm::loadStationsInBounds,
                    onToggleTraffic = vm::toggleTraffic,
                    onSearchGoogleExtra = vm::searchGoogleExtraAt,
                    onClearGoogleExtra = vm::clearGoogleExtra,
                    onClearPlan = vm::clearChargingPlan,
                    onVerifyStation = vm::verifyStation,
                )

                MobileTab.PLAN -> PlanScreen(
                    state = state,
                    onSelectVehiclePreset = vm::applyVehiclePreset,
                    onDestinationQueryChange = vm::updateDestinationQuery,
                    onSearchDestination = vm::searchDestinationPlaces,
                    onSelectDestination = vm::selectDestination,
                    onWaypointQueryChange = vm::updateWaypointQuery,
                    onSearchWaypoint = vm::searchWaypointPlaces,
                    onAddWaypoint = vm::addWaypoint,
                    onRemoveWaypoint = vm::removeWaypointAt,
                    onMoveWaypoint = vm::moveWaypoint,
                    onToggleRoundTrip = vm::setRoundTrip,
                    onToggleExcludeCommercialHours = vm::setExcludeCommercialHours,
                    onToggleDestinationStay = vm::setIncludeDestinationStay,
                    onSelectPreference = vm::selectRoutePreference,
                    onSelectTripCondition = vm::selectTripCondition,
                    onSocChange = vm::updateVehicleSoc,
                    onComputePlan = vm::computeChargingPlan,
                    onViewRouteOnMap = {
                        vm.requestFocusPlanOnMap()
                        activeTab = MobileTab.MAP
                    },
                    onSendToCar = vm::sendActiveTripToCar,
                    onReplacePlannedStop = vm::replacePlannedStop,
                    onClearPlan = vm::clearChargingPlan,
                    onVerifyStation = vm::verifyStation,
                )

                MobileTab.VEHICLE -> VehicleScreen(
                    state = state,
                    onApplyPreset = { vm.applyVehiclePreset(it) },
                    onSaveManualParams = vm::saveManualVehicleParams,
                    onSocChange = vm::updateVehicleSoc,
                    onSyncLiveTelemetry = vm::syncLiveVehicleTelemetry,
                    onSaveConnection = vm::saveConnectionSettings,
                    onGenerateCarPairCode = vm::generateCarPairCode,
                )
            }
        }
    }
}
