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
import es.jualas.electrolineras.core.domain.model.LiveVehicleState
import es.jualas.electrolineras.core.domain.model.PowerPreset
import es.jualas.electrolineras.core.domain.model.RoutePoint
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.core.domain.model.StopAlternative
import es.jualas.electrolineras.core.domain.model.TripCondition
import es.jualas.electrolineras.core.domain.model.TripExport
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
    val powerPreset: PowerPreset = PowerPreset.TRIP_150,
    val excludeCommercialHours: Boolean = false,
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
    val waypointQuery: String = "",
    val waypointSuggestions: List<GeocodePlace> = emptyList(),
    val waypoints: List<GeocodePlace> = emptyList(),
    val roundTrip: Boolean = false,
    val includeDestinationStay: Boolean = true,
    val routePreference: RoutePreference = RoutePreference.ECO,
    val tripCondition: TripCondition = TripCondition.NORMAL,
    val chargingPlan: ChargingPlan? = null,
    val planFocusNonce: Int = 0,
    val planLoading: Boolean = false,
    val planError: String? = null,
    val vehicleProfile: VehicleProfile = VehicleProfile.TESLA_MODEL_3_RWD,
    val liveVehicleState: LiveVehicleState? = null,
    val liveTelemetryLoading: Boolean = false,
    val liveTelemetryError: String? = null,
    val apiBaseUrl: String = BuildConfig.DEFAULT_API_BASE_URL,
    val hasPrivateToken: Boolean = false,
    val sendToCarLoading: Boolean = false,
    val sendToCarNotice: String? = null,
    val carPairCode: String? = null,
    val carPairLoading: Boolean = false,
    val carPairError: String? = null,
) {
    val currentVehicle: VehicleProfile
        get() = vehicleProfile

    val vehicleSocPercent: Int
        get() = vehicleProfile.socPercent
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
            excludeCommercialHours = settings.excludeCommercialHours,
            vehicleProfile = settings.currentVehicleProfile(),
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

    fun setExcludeCommercialHours(enabled: Boolean, recomputePlanIfReady: Boolean = false) {
        settings.excludeCommercialHours = enabled
        _uiState.update { it.copy(excludeCommercialHours = enabled) }
        _uiState.value.location?.let { loadNearbyFor(it) }
        if (recomputePlanIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    private fun loadNearbyFor(coords: DeviceCoords) {
        val state = _uiState.value
        val preset = state.powerPreset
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
                    excludeParking = preset.excludeParking,
                    excludeRestrictedHours = state.excludeCommercialHours,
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
        val state = _uiState.value
        val preset = state.powerPreset
        viewModelScope.launch {
            _uiState.update { it.copy(mapLoading = true) }
            try {
                val list = repository.fetchStationsInBounds(
                    bounds = bounds,
                    minKw = preset.minKw,
                    maxKw = preset.maxKw,
                    excludeParking = preset.excludeParking,
                    excludeCommercial = state.excludeCommercialHours,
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

    fun updateWaypointQuery(query: String) {
        _uiState.update { it.copy(waypointQuery = query) }
    }

    fun searchWaypointPlaces() {
        val query = _uiState.value.waypointQuery.trim()
        if (query.length < 2) return
        viewModelScope.launch {
            try {
                val places = repository.geocodePlace(query, limit = 5)
                _uiState.update { it.copy(waypointSuggestions = places, planError = null) }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(planError = err.message ?: "No se pudo buscar el punto intermedio")
                }
            }
        }
    }

    fun addWaypoint(place: GeocodePlace) {
        _uiState.update { cur ->
            if (cur.waypoints.size >= 6) {
                cur.copy(planError = "Máximo 6 puntos intermedios por ruta.", waypointSuggestions = emptyList())
            } else {
                cur.copy(
                    waypoints = cur.waypoints + place,
                    waypointQuery = "",
                    waypointSuggestions = emptyList(),
                    planError = null,
                )
            }
        }
    }

    fun removeWaypointAt(index: Int) {
        _uiState.update { cur ->
            if (index !in cur.waypoints.indices) cur
            else cur.copy(waypoints = cur.waypoints.toMutableList().apply { removeAt(index) })
        }
    }

    fun moveWaypoint(index: Int, delta: Int) {
        _uiState.update { cur ->
            val target = index + delta
            if (index !in cur.waypoints.indices || target !in cur.waypoints.indices) return@update cur
            val list = cur.waypoints.toMutableList()
            val item = list.removeAt(index)
            list.add(target, item)
            cur.copy(waypoints = list)
        }
    }

    fun setRoundTrip(enabled: Boolean, recomputeIfReady: Boolean = false) {
        _uiState.update { it.copy(roundTrip = enabled) }
        if (recomputeIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    fun setIncludeDestinationStay(enabled: Boolean, recomputeIfReady: Boolean = false) {
        _uiState.update { it.copy(includeDestinationStay = enabled) }
        if (recomputeIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    fun selectRoutePreference(pref: RoutePreference, recomputeIfReady: Boolean = false) {
        _uiState.update { it.copy(routePreference = pref) }
        if (recomputeIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    fun selectTripCondition(condition: TripCondition, recomputeIfReady: Boolean = false) {
        _uiState.update { it.copy(tripCondition = condition) }
        if (recomputeIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    fun clearChargingPlan() {
        settings.clearActiveTrip()
        _uiState.update { it.copy(chargingPlan = null, planError = null, sendToCarNotice = null) }
    }

    fun replacePlannedStop(stopOrder: Int, alternative: StopAlternative) {
        val currentPlan = _uiState.value.chargingPlan ?: return
        val destLabel = _uiState.value.selectedDestination?.label
        val updatedStops = currentPlan.plannedStops.map { stop ->
            if (stop.order != stopOrder) {
                stop
            } else {
                val previousAsAlt = StopAlternative(
                    station = stop.station,
                    distanceFromStopKm = alternative.distanceFromStopKm,
                )
                val remainingAlts = stop.alternatives.filterNot { it.station.id == alternative.station.id }
                stop.copy(
                    station = alternative.station,
                    reliability = null,
                    alternatives = listOf(previousAsAlt) + remainingAlts,
                )
            }
        }
        val updatedPlan = currentPlan.copy(plannedStops = updatedStops)
        val orderedTripStops = TripExport.buildOrderedTripStops(updatedPlan, destLabel)
        val tripTitle = if (updatedPlan.isRoundTrip) {
            "Ida y vuelta · ${destLabel ?: "Destino"}"
        } else {
            "Viaje a ${destLabel ?: "Destino"}"
        }
        settings.saveActiveTrip(tripTitle, orderedTripStops)
        _uiState.update {
            it.copy(
                chargingPlan = updatedPlan,
                sendToCarNotice = null,
            )
        }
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
        val effectiveWaypoints: List<GeocodePlace> = if (state.roundTrip) {
            state.waypoints + dest
        } else {
            state.waypoints
        }
        val effectiveDestLat = if (state.roundTrip) origin.lat else dest.lat
        val effectiveDestLon = if (state.roundTrip) origin.lon else dest.lon

        viewModelScope.launch {
            _uiState.update { it.copy(planLoading = true, planError = null) }
            try {
                val rawPlan = repository.fetchChargingPlan(
                    originLat = origin.lat,
                    originLon = origin.lon,
                    destinationLat = effectiveDestLat,
                    destinationLon = effectiveDestLon,
                    vehicle = state.currentVehicle,
                    waypoints = effectiveWaypoints.map { RoutePoint(it.lat, it.lon) },
                    preference = state.routePreference,
                    terrainFactor = state.tripCondition.factor,
                    minKw = state.powerPreset.minKw ?: 150.0,
                    excludeCommercialHours = state.excludeCommercialHours,
                    includeDestinationStay = state.includeDestinationStay,
                )
                val plan = rawPlan.copy(
                    waypoints = effectiveWaypoints,
                    isRoundTrip = state.roundTrip,
                )
                val orderedTripStops = TripExport.buildOrderedTripStops(plan, dest.label)
                val tripTitle = if (state.roundTrip) "Ida y vuelta · ${dest.label}" else "Viaje a ${dest.label}"
                settings.saveActiveTrip(tripTitle, orderedTripStops)
                val relMap = plan.plannedStops
                    .mapNotNull { stop -> stop.reliability?.let { stop.station.id to it } }
                    .toMap()
                _uiState.update {
                    it.copy(
                        chargingPlan = plan,
                        planFocusNonce = it.planFocusNonce + 1,
                        planLoading = false,
                        planError = null,
                        sendToCarNotice = null,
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

    fun applyVehiclePreset(preset: VehicleProfile, recomputePlanIfReady: Boolean = false) {
        val next = preset.copy(socPercent = _uiState.value.vehicleSocPercent)
        settings.saveVehicleProfile(next)
        _uiState.update { it.copy(vehicleProfile = next) }
        if (recomputePlanIfReady && _uiState.value.selectedDestination != null && _uiState.value.location != null) {
            computeChargingPlan()
        }
    }

    fun saveManualVehicleParams(
        name: String,
        capacityKwh: Double,
        consumptionKwhPer100Km: Double,
        maxChargeKw: Double,
    ) {
        val next = _uiState.value.vehicleProfile.copy(
            name = name.trim().ifEmpty { "Mi coche" },
            presetId = null,
            usableCapacityKwh = capacityKwh.coerceIn(15.0, 150.0),
            consumptionWhPerKm = (consumptionKwhPer100Km * 10.0).coerceIn(90.0, 400.0),
            maxChargePowerKw = maxChargeKw.coerceIn(22.0, 350.0),
        )
        settings.saveVehicleProfile(next)
        _uiState.update { it.copy(vehicleProfile = next) }
    }

    fun updateVehicleSoc(soc: Int) {
        val clamped = soc.coerceIn(5, 100)
        settings.vehicleSocPercent = clamped
        _uiState.update { it.copy(vehicleProfile = it.vehicleProfile.copy(socPercent = clamped)) }
    }

    fun syncLiveVehicleTelemetry() {
        viewModelScope.launch {
            _uiState.update { it.copy(liveTelemetryLoading = true, liveTelemetryError = null) }
            try {
                val live = repository.fetchLiveVehicleState()
                val liveSoc = live.batteryLevelPct.toInt().coerceIn(5, 100)
                val updatedProfile = _uiState.value.vehicleProfile.let { cur ->
                    val withSoc = cur.copy(socPercent = liveSoc)
                    val eff = live.efficiencyKwhPer100Km
                    if (eff != null && eff in 9.0..40.0) {
                        withSoc.copy(consumptionWhPerKm = eff * 10.0)
                    } else {
                        withSoc
                    }
                }
                settings.saveVehicleProfile(updatedProfile)
                _uiState.update {
                    it.copy(
                        liveVehicleState = live,
                        vehicleProfile = updatedProfile,
                        liveTelemetryLoading = false,
                        liveTelemetryError = null,
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        liveTelemetryLoading = false,
                        liveTelemetryError = if (!it.hasPrivateToken) {
                            "Añade tu token privado abajo para leer la telemetría en vivo del servidor."
                        } else {
                            err.message ?: "No se pudo leer la telemetría en vivo del vehículo."
                        },
                    )
                }
            }
        }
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

    fun sendActiveTripToCar() {
        val stops = settings.loadActiveTripStops()
        if (stops.isEmpty()) {
            _uiState.update { it.copy(sendToCarNotice = "Calcula primero una ruta para enviarla al coche.") }
            return
        }
        if (!_uiState.value.hasPrivateToken) {
            _uiState.update {
                it.copy(
                    sendToCarNotice = "Configura tu token privado en la pestaña Vehículo para enviar viajes al coche.",
                )
            }
            return
        }
        val title = settings.activeTripTitle()
        viewModelScope.launch {
            _uiState.update { it.copy(sendToCarLoading = true, sendToCarNotice = null) }
            try {
                repository.pushActiveTrip(title, stops)
                _uiState.update {
                    it.copy(
                        sendToCarLoading = false,
                        sendToCarNotice = "Viaje enviado al coche ✓ Aparecerá en «Mi viaje» en tu Kia PV5 / AAOS.",
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        sendToCarLoading = false,
                        sendToCarNotice = err.message ?: "No se pudo enviar el viaje al coche.",
                    )
                }
            }
        }
    }

    fun generateCarPairCode() {
        if (!_uiState.value.hasPrivateToken) {
            _uiState.update {
                it.copy(
                    carPairError = "Guarda primero tu token privado arriba para generar el código de vinculación.",
                    carPairCode = null,
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(carPairLoading = true, carPairError = null, carPairCode = null) }
            try {
                val res = repository.startCarPairing()
                _uiState.update {
                    it.copy(
                        carPairLoading = false,
                        carPairCode = res.code,
                        carPairError = null,
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        carPairLoading = false,
                        carPairError = err.message ?: "No se pudo generar el código de vinculación.",
                    )
                }
            }
        }
    }
}
