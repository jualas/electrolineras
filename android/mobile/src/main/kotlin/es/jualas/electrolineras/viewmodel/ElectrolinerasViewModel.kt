package es.jualas.electrolineras.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import es.jualas.electrolineras.BuildConfig
import es.jualas.electrolineras.car.CarSettingsStore
import es.jualas.electrolineras.core.data.remote.ElectrolinerasApiClient
import es.jualas.electrolineras.core.domain.model.ChargingPlan
import es.jualas.electrolineras.core.domain.model.GeocodePlace
import es.jualas.electrolineras.core.domain.model.GoogleExtraCharger
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.core.domain.model.VehicleProfile
import es.jualas.electrolineras.core.domain.port.BoundingBox
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import es.jualas.electrolineras.platform.DeviceCoords
import es.jualas.electrolineras.platform.DeviceLocationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ElectrolinerasUiState(
    val hasLocationPermission: Boolean = false,
    val location: DeviceCoords? = null,
    val locating: Boolean = false,
    val powerPreset: PowerPreset = PowerPreset.TRIP_100,
    val nearbyStations: List<Station> = emptyList(),
    val nearbyLoading: Boolean = false,
    val nearbyError: String? = null,
    val mapStations: List<Station> = emptyList(),
    val mapLoading: Boolean = false,
    val mapTrafficEnabled: Boolean = false,
    val googleExtraChargers: List<GoogleExtraCharger> = emptyList(),
    val googleExtraLoading: Boolean = false,
    val googleExtraNotice: String? = null,
    val reliabilities: Map<String, StationReliability> = emptyMap(),
    val verifyingStationIds: Set<String> = emptySet(),
    val destinationQuery: String = "",
    val geocodeSuggestions: List<GeocodePlace> = emptyList(),
    val selectedDestination: GeocodePlace? = null,
    val routePreference: RoutePreference = RoutePreference.ECO,
    val chargingPlan: ChargingPlan? = null,
    val planFocusNonce: Int = 0,
    val planLoading: Boolean = false,
    val planError: String? = null,
    val vehiclePresetIndex: Int = 0,
    val vehicleSocPercent: Int = 75,
    val apiBaseUrl: String = BuildConfig.DEFAULT_API_BASE_URL,
    val hasPrivateToken: Boolean = false,
) {
    val currentVehicle: VehicleProfile
        get() = VehicleProfile.PRESETS[vehiclePresetIndex.coerceIn(0, VehicleProfile.PRESETS.lastIndex)]
            .copy(socPercent = vehicleSocPercent)
}

class ElectrolinerasViewModel(application: Application) : AndroidViewModel(application) {

    private val settings = CarSettingsStore(application)
    private val locationProvider = DeviceLocationProvider(application)
    private val repository: ElectrolinerasRepository = ElectrolinerasApiClient.create(
        baseUrlProvider = { settings.apiBaseUrl },
        privateTokenProvider = { settings.privateToken },
    )

    private val _uiState = MutableStateFlow(
        ElectrolinerasUiState(
            hasLocationPermission = locationProvider.hasLocationPermission(),
            powerPreset = settings.powerPreset,
            vehiclePresetIndex = settings.vehiclePresetIndex,
            vehicleSocPercent = settings.vehicleSocPercent,
            apiBaseUrl = settings.apiBaseUrl,
            hasPrivateToken = !settings.privateToken.isNullOrBlank(),
        ),
    )
    val uiState: StateFlow<ElectrolinerasUiState> = _uiState.asStateFlow()

    init {
        if (locationProvider.hasLocationPermission()) {
            refreshLocationAndNearby()
        }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(hasLocationPermission = granted) }
        if (granted) {
            refreshLocationAndNearby()
        }
    }

    fun refreshLocationAndNearby() {
        viewModelScope.launch {
            _uiState.update { it.copy(locating = true, nearbyError = null) }
            val coords = locationProvider.fetchCurrentLocation()
            _uiState.update { it.copy(locating = false, location = coords) }
            if (coords == null) {
                _uiState.update {
                    it.copy(
                        nearbyError = "No se pudo obtener tu posición GPS. Comprueba que la ubicación esté activa.",
                    )
                }
                return@launch
            }
            loadNearbyFor(coords)
        }
    }

    fun selectPowerPreset(preset: PowerPreset) {
        settings.powerPreset = preset
        _uiState.update { it.copy(powerPreset = preset) }
        _uiState.value.location?.let { loadNearbyFor(it) }
    }

    private fun loadNearbyFor(coords: DeviceCoords) {
        val preset = _uiState.value.powerPreset
        viewModelScope.launch {
            _uiState.update { it.copy(nearbyLoading = true, nearbyError = null) }
            try {
                val stations = repository.fetchNearbyStations(
                    lat = coords.lat,
                    lon = coords.lon,
                    radiusMeters = 50_000,
                    minKw = preset.minKw,
                    maxKw = preset.maxKw,
                    excludeInactive = true,
                    limit = 25,
                )
                _uiState.update {
                    it.copy(nearbyStations = stations, nearbyLoading = false, nearbyError = null)
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        nearbyLoading = false,
                        nearbyError = err.message ?: "Error consultando electrolineras cercanas",
                    )
                }
            }
        }
    }

    fun loadStationsInBounds(bounds: BoundingBox) {
        val preset = _uiState.value.powerPreset
        viewModelScope.launch {
            _uiState.update { it.copy(mapLoading = true) }
            try {
                val list = repository.fetchStationsInBounds(
                    bounds = bounds,
                    minKw = preset.minKw,
                    maxKw = preset.maxKw,
                    limit = 350,
                )
                _uiState.update { it.copy(mapStations = list, mapLoading = false) }
            } catch (_: Exception) {
                _uiState.update { it.copy(mapLoading = false) }
            }
        }
    }

    fun toggleTraffic() {
        _uiState.update { it.copy(mapTrafficEnabled = !it.mapTrafficEnabled) }
    }

    fun searchGoogleExtraAt(lat: Double, lon: Double, radiusMeters: Int = 12_000) {
        val preset = _uiState.value.powerPreset
        viewModelScope.launch {
            _uiState.update { it.copy(googleExtraLoading = true, googleExtraNotice = null) }
            try {
                val res = repository.fetchGooglePlacesExtra(
                    lat = lat,
                    lon = lon,
                    radiusMeters = radiusMeters,
                    minKw = preset.minKw,
                )
                val notice = when {
                    !res.configured -> "Google Places no configurado en el servidor"
                    res.chargers.isNotEmpty() -> "+${res.chargers.size} cargadores extra de Google Maps"
                    res.dedupedLocalCount > 0 -> "Todos los cargadores de Google ya estaban en la app"
                    else -> "Sin cargadores extra en Google Maps en esta zona"
                }
                _uiState.update {
                    it.copy(
                        googleExtraChargers = res.chargers,
                        googleExtraLoading = false,
                        googleExtraNotice = notice,
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        googleExtraLoading = false,
                        googleExtraNotice = err.message ?: "No se pudo consultar Google Maps",
                    )
                }
            }
        }
    }

    fun clearGoogleExtra() {
        _uiState.update { it.copy(googleExtraChargers = emptyList(), googleExtraNotice = null) }
    }

    fun verifyStation(stationId: String) {
        if (stationId in _uiState.value.verifyingStationIds) return
        viewModelScope.launch {
            _uiState.update { it.copy(verifyingStationIds = it.verifyingStationIds + stationId) }
            try {
                val report = repository.fetchStationReliability(stationId, verifyGoogle = true)
                _uiState.update {
                    it.copy(
                        reliabilities = it.reliabilities + (stationId to report),
                        verifyingStationIds = it.verifyingStationIds - stationId,
                    )
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(verifyingStationIds = it.verifyingStationIds - stationId)
                }
            }
        }
    }

    fun updateDestinationQuery(query: String) {
        _uiState.update { it.copy(destinationQuery = query, selectedDestination = null) }
    }

    fun searchDestinationPlaces() {
        val query = _uiState.value.destinationQuery.trim()
        if (query.length < 2) return
        viewModelScope.launch {
            try {
                val places = repository.geocodePlace(query, limit = 5)
                _uiState.update { it.copy(geocodeSuggestions = places, planError = null) }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(planError = err.message ?: "No se pudo buscar el destino")
                }
            }
        }
    }

    fun selectDestination(place: GeocodePlace) {
        _uiState.update {
            it.copy(
                selectedDestination = place,
                destinationQuery = place.label,
                geocodeSuggestions = emptyList(),
            )
        }
    }

    fun selectRoutePreference(pref: RoutePreference, recomputeIfReady: Boolean = false) {
        _uiState.update { it.copy(routePreference = pref) }
        if (recomputeIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    fun clearChargingPlan() {
        _uiState.update { it.copy(chargingPlan = null, planError = null) }
    }

    fun requestFocusPlanOnMap() {
        _uiState.update { it.copy(planFocusNonce = it.planFocusNonce + 1) }
    }

    fun computeChargingPlan() {
        val origin = _uiState.value.location
        val dest = _uiState.value.selectedDestination
        if (origin == null) {
            _uiState.update { it.copy(planError = "Necesitamos tu posición GPS actual como origen.") }
            return
        }
        if (dest == null) {
            _uiState.update { it.copy(planError = "Busca y selecciona primero un destino de la lista.") }
            return
        }
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(planLoading = true, planError = null) }
            try {
                val plan = repository.fetchChargingPlan(
                    originLat = origin.lat,
                    originLon = origin.lon,
                    destinationLat = dest.lat,
                    destinationLon = dest.lon,
                    vehicle = state.currentVehicle,
                    preference = state.routePreference,
                    minKw = state.powerPreset.minKw ?: 100.0,
                )
                val relMap = plan.plannedStops
                    .mapNotNull { stop -> stop.reliability?.let { stop.station.id to it } }
                    .toMap()
                _uiState.update {
                    it.copy(
                        chargingPlan = plan,
                        planFocusNonce = it.planFocusNonce + 1,
                        planLoading = false,
                        planError = null,
                        reliabilities = it.reliabilities + relMap,
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        planLoading = false,
                        planError = err.message ?: "No se pudo calcular el plan de viaje",
                    )
                }
            }
        }
    }

    fun selectVehiclePreset(index: Int) {
        settings.vehiclePresetIndex = index
        _uiState.update { it.copy(vehiclePresetIndex = index) }
    }

    fun updateVehicleSoc(soc: Int) {
        val clamped = soc.coerceIn(5, 100)
        settings.vehicleSocPercent = clamped
        _uiState.update { it.copy(vehicleSocPercent = clamped) }
    }

    fun saveConnectionSettings(baseUrl: String, privateToken: String?) {
        settings.apiBaseUrl = baseUrl
        if (privateToken != null) {
            settings.privateToken = privateToken
        }
        _uiState.update {
            it.copy(
                apiBaseUrl = settings.apiBaseUrl,
                hasPrivateToken = !settings.privateToken.isNullOrBlank(),
            )
        }
    }
}
