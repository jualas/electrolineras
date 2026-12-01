package es.jualas.electrolineras.core.domain.port

import es.jualas.electrolineras.core.domain.model.CarPairCode
import es.jualas.electrolineras.core.domain.model.CarTelemetrySnapshot
import es.jualas.electrolineras.core.domain.model.ChargingPlan
import es.jualas.electrolineras.core.domain.model.GeocodePlace
import es.jualas.electrolineras.core.domain.model.GooglePlacesAreaResult
import es.jualas.electrolineras.core.domain.model.LiveVehicleState
import es.jualas.electrolineras.core.domain.model.RemoteActiveTrip
import es.jualas.electrolineras.core.domain.model.RoutePoint
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.core.domain.model.TripLegStop
import es.jualas.electrolineras.core.domain.model.VehicleProfile

sealed class DomainError(override val message: String, override val cause: Throwable? = null) :
    Exception(message, cause) {
    class Network(message: String, cause: Throwable? = null) : DomainError(message, cause)
    class Api(val statusCode: Int, message: String) : DomainError(message)
    class Parse(message: String, cause: Throwable? = null) : DomainError(message, cause)
}

data class BoundingBox(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
)

interface ElectrolinerasRepository {
    suspend fun fetchNearbyStations(
        lat: Double,
        lon: Double,
        radiusMeters: Int = 50_000,
        minKw: Double? = 150.0,
        maxKw: Double? = null,
        excludeInactive: Boolean = true,
        excludeParking: Boolean = false,
        excludeRestrictedHours: Boolean = false,
        limit: Int = 20,
    ): List<Station>

    suspend fun fetchStationsInBounds(
        bounds: BoundingBox,
        minKw: Double? = null,
        maxKw: Double? = null,
        availableOnly: Boolean = false,
        excludeParking: Boolean = false,
        excludeCommercial: Boolean = false,
        limit: Int = 400,
    ): List<Station>

    suspend fun fetchStationReliability(
        stationId: String,
        verifyGoogle: Boolean = true,
    ): StationReliability

    suspend fun fetchGooglePlacesExtra(
        lat: Double,
        lon: Double,
        radiusMeters: Int = 10_000,
        minKw: Double? = null,
    ): GooglePlacesAreaResult

    suspend fun geocodePlace(query: String, limit: Int = 5): List<GeocodePlace>

    suspend fun fetchChargingPlan(
        originLat: Double,
        originLon: Double,
        destinationLat: Double,
        destinationLon: Double,
        vehicle: VehicleProfile,
        waypoints: List<RoutePoint> = emptyList(),
        preference: RoutePreference = RoutePreference.FASTEST,
        terrainFactor: Double = 1.0,
        minKw: Double? = 150.0,
        excludeCommercialHours: Boolean = false,
        includeDestinationStay: Boolean = true,
    ): ChargingPlan

    suspend fun fetchLiveVehicleState(): LiveVehicleState

    suspend fun pushVehicleTelemetry(
        lat: Double,
        lon: Double,
        snapshot: CarTelemetrySnapshot,
    ): Boolean

    suspend fun pushActiveTrip(title: String, stops: List<TripLegStop>): RemoteActiveTrip

    suspend fun fetchActiveTrip(): RemoteActiveTrip?

    suspend fun clearRemoteActiveTrip()

    suspend fun startCarPairing(): CarPairCode

    suspend fun claimCarPairing(code: String): String
}
