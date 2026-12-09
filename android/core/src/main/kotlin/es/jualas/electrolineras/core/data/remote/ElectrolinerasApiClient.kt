package es.jualas.electrolineras.core.data.remote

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
import es.jualas.electrolineras.core.domain.model.TripStopKind
import es.jualas.electrolineras.core.domain.model.VehicleProfile
import es.jualas.electrolineras.core.domain.port.BoundingBox
import es.jualas.electrolineras.core.domain.port.DomainError
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

class ElectrolinerasApiClient(
    private val baseUrlProvider: () -> String,
    private val privateTokenProvider: () -> String? = { null },
    private val client: OkHttpClient = defaultHttpClient(),
) : ElectrolinerasRepository {

    override suspend fun fetchNearbyStations(
        lat: Double,
        lon: Double,
        radiusMeters: Int,
        minKw: Double?,
        maxKw: Double?,
        excludeInactive: Boolean,
        excludeParking: Boolean,
        excludeRestrictedHours: Boolean,
        limit: Int,
    ): List<Station> {
        // /stations/nearby admite hasta 10 000 m; si no devuelve resultados en carretera/sierra,
        // hacemos fallback a /stations/nearest-live (hasta 50 km).
        val clampedRadius = radiusMeters.coerceIn(500, MAX_NEARBY_RADIUS_M)
        val publicOpenOnly = publicOpenOnlyFor(minKw, maxKw, excludeParking)
        val url = baseUrl("/api/v1/stations/nearby").newBuilder()
            .addQueryParameter("lat", lat.format6())
            .addQueryParameter("lon", lon.format6())
            .addQueryParameter("radius_m", clampedRadius.toString())
            .addQueryParameter("public_open_only", publicOpenOnly.toString())
            .addQueryParameter("exclude_inactive", excludeInactive.toString())
            .addQueryParameter("limit", limit.toString())
            .apply {
                if (minKw != null && minKw > 0.0) addQueryParameter("min_kw", minKw.format1())
                if (maxKw != null && maxKw > 0.0) addQueryParameter("max_kw", maxKw.format1())
                if (excludeParking) addQueryParameter("exclude_parking", "true")
                if (excludeRestrictedHours) addQueryParameter("exclude_restricted_hours", "true")
            }
            .build()
        val nearby = JsonParsers.parseNearbyStations(executeGet(url.toString()))
        if (nearby.isNotEmpty() || radiusMeters <= MAX_NEARBY_RADIUS_M) {
            return nearby
        }
        return fetchNearestLiveFallback(
            lat = lat,
            lon = lon,
            radiusMeters = radiusMeters.coerceIn(MAX_NEARBY_RADIUS_M, MAX_LIVE_RADIUS_M),
            minKw = minKw,
            maxKw = maxKw,
            excludeInactive = excludeInactive,
            excludeParking = excludeParking,
            excludeRestrictedHours = excludeRestrictedHours,
        )
    }

    private suspend fun fetchNearestLiveFallback(
        lat: Double,
        lon: Double,
        radiusMeters: Int,
        minKw: Double?,
        maxKw: Double?,
        excludeInactive: Boolean,
        excludeParking: Boolean,
        excludeRestrictedHours: Boolean,
    ): List<Station> {
        val publicOpenOnly = publicOpenOnlyFor(minKw, maxKw, excludeParking)
        val url = baseUrl("/api/v1/stations/nearest-live").newBuilder()
            .addQueryParameter("lat", lat.format6())
            .addQueryParameter("lon", lon.format6())
            .addQueryParameter("radius_m", radiusMeters.toString())
            .addQueryParameter("public_open_only", publicOpenOnly.toString())
            .addQueryParameter("exclude_inactive", excludeInactive.toString())
            .apply {
                if (minKw != null) addQueryParameter("min_kw", minKw.format1())
                if (maxKw != null && maxKw > 0.0) addQueryParameter("max_kw", maxKw.format1())
                if (excludeParking) addQueryParameter("exclude_parking", "true")
                if (excludeRestrictedHours) addQueryParameter("exclude_restricted_hours", "true")
            }
            .build()
        return JsonParsers.parseNearestLiveStation(executeGet(url.toString()))?.let(::listOf) ?: emptyList()
    }

    override suspend fun fetchStationsInBounds(
        bounds: BoundingBox,
        minKw: Double?,
        maxKw: Double?,
        availableOnly: Boolean,
        excludeParking: Boolean,
        excludeCommercial: Boolean,
        limit: Int,
    ): List<Station> {
        val bbox = String.format(
            Locale.US,
            "%.5f,%.5f,%.5f,%.5f",
            bounds.west,
            bounds.south,
            bounds.east,
            bounds.north,
        )
        val publicOpenOnly = publicOpenOnlyFor(minKw, maxKw, excludeParking)
        val url = baseUrl("/api/v1/stations").newBuilder()
            .addQueryParameter("format", "json")
            .addQueryParameter("bbox", bbox)
            .addQueryParameter("public_open_only", publicOpenOnly.toString())
            .addQueryParameter("limit", limit.toString())
            .apply {
                if (minKw != null && minKw > 0.0) addQueryParameter("min_kw", minKw.format1())
                if (maxKw != null && maxKw > 0.0) addQueryParameter("max_kw", maxKw.format1())
                if (availableOnly) addQueryParameter("available_only", "true")
                if (excludeParking) addQueryParameter("exclude_parking", "true")
                if (excludeCommercial) addQueryParameter("exclude_commercial", "true")
            }
            .build()
        return JsonParsers.parseStationList(executeGet(url.toString()))
    }

    override suspend fun fetchStationReliability(
        stationId: String,
        verifyGoogle: Boolean,
    ): StationReliability {
        val url = baseUrl("/api/v1/stations").newBuilder()
            .addPathSegment(stationId)
            .addPathSegment("reliability")
            .addQueryParameter("verify_google", verifyGoogle.toString())
            .build()
        return JsonParsers.parseStationReliability(executeGet(url.toString()))
    }

    override suspend fun fetchGooglePlacesExtra(
        lat: Double,
        lon: Double,
        radiusMeters: Int,
        minKw: Double?,
    ): GooglePlacesAreaResult {
        val url = baseUrl("/api/v1/stations/google-places").newBuilder()
            .addQueryParameter("lat", lat.format6())
            .addQueryParameter("lon", lon.format6())
            .addQueryParameter("radius_m", radiusMeters.coerceIn(500, 50_000).toString())
            .addQueryParameter("only_missing_local", "true")
            .addQueryParameter("exclude_closed", "true")
            .apply {
                if (minKw != null && minKw > 0.0) addQueryParameter("min_kw", minKw.format1())
            }
            .build()
        return JsonParsers.parseGooglePlacesArea(executeGet(url.toString()))
    }

    override suspend fun geocodePlace(query: String, limit: Int): List<GeocodePlace> {
        val url = baseUrl("/api/v1/meta/geocode").newBuilder()
            .addQueryParameter("q", query.trim())
            .addQueryParameter("limit", limit.toString())
            .build()
        return JsonParsers.parseGeocodePlaces(executeGet(url.toString()))
    }

    override suspend fun fetchChargingPlan(
        originLat: Double,
        originLon: Double,
        destinationLat: Double,
        destinationLon: Double,
        vehicle: VehicleProfile,
        waypoints: List<RoutePoint>,
        preference: RoutePreference,
        terrainFactor: Double,
        minKw: Double?,
        excludeCommercialHours: Boolean,
        includeDestinationStay: Boolean,
    ): ChargingPlan {
        val url = baseUrl("/api/v1/stations/charging-plan").newBuilder()
            .addQueryParameter("origin_lat", originLat.format6())
            .addQueryParameter("origin_lon", originLon.format6())
            .addQueryParameter("dest_lat", destinationLat.format6())
            .addQueryParameter("dest_lon", destinationLon.format6())
            .addQueryParameter("soc_percent", vehicle.socPercent.toString())
            .addQueryParameter("usable_capacity_kwh", vehicle.usableCapacityKwh.format1())
            .addQueryParameter("consumption_wh_per_km", vehicle.consumptionWhPerKm.format1())
            .addQueryParameter("terrain_factor", terrainFactor.coerceIn(0.8, 1.8).format2())
            .addQueryParameter("max_charge_power_kw", vehicle.maxChargePowerKw.format1())
            .addQueryParameter("reserve_soc_percent", vehicle.reserveSocPercent.toString())
            .addQueryParameter("route_preference", preference.apiValue)
            .addQueryParameter("include_route", "true")
            .apply {
                waypoints.forEach { wp ->
                    addQueryParameter("via_lat", wp.lat.format6())
                    addQueryParameter("via_lon", wp.lon.format6())
                }
                vehicle.presetId?.takeIf { it.isNotBlank() }?.let {
                    addQueryParameter("vehicle_preset_id", it)
                }
                if (minKw != null && minKw > 0.0) addQueryParameter("min_kw", minKw.format1())
                if (excludeCommercialHours) addQueryParameter("exclude_commercial_hours", "true")
                if (!includeDestinationStay) addQueryParameter("include_destination_stay", "false")
            }
            .build()
        return JsonParsers.parseChargingPlan(executeGet(url.toString()))
    }

    override suspend fun fetchLiveVehicleState(): LiveVehicleState {
        val url = baseUrl("/api/v1/private/vehicle/state").toString()
        return JsonParsers.parseLiveVehicleState(executeGet(url))
    }

    override suspend fun pushVehicleTelemetry(
        lat: Double,
        lon: Double,
        snapshot: CarTelemetrySnapshot,
    ): Boolean {
        val token = privateTokenProvider()?.trim().orEmpty()
        val battery = snapshot.batteryPercent ?: return false
        if (token.isEmpty()) return false

        val bodyJson = JSONObject().apply {
            put("lat", lat)
            put("lon", lon)
            put("battery_level_pct", battery.toDouble())
            snapshot.rangeRemainingKm?.takeIf { it > 0f }?.let {
                put("est_battery_range_km", it.toDouble())
            }
            snapshot.modelLabel?.takeIf { it.isNotBlank() }?.let {
                put("car_model_label", it.trim())
                put("display_name", it.trim())
            }
            put("source", snapshot.source)
        }

        return withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(baseUrl("/api/v1/private/telemetry/ingest"))
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("X-Private-Token", token)
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    response.isSuccessful
                }
            } catch (_: IOException) {
                false
            }
        }
    }

    override suspend fun pushActiveTrip(title: String, stops: List<TripLegStop>): RemoteActiveTrip {
        val stopsArr = JSONArray()
        stops.take(25).forEach { stop ->
            val apiKind = when (stop.kind) {
                TripStopKind.CHARGER -> "CHARGING"
                TripStopKind.WAYPOINT -> "WAYPOINT"
                TripStopKind.DESTINATION -> "DESTINATION"
            }
            stopsArr.put(
                JSONObject().apply {
                    put("kind", apiKind)
                    put("title", stop.title.take(120))
                    stop.subtitle?.takeIf { it.isNotBlank() }?.let { put("subtitle", it.take(180)) }
                    put("lat", stop.lat)
                    put("lon", stop.lon)
                    stop.stationId?.takeIf { it.isNotBlank() }?.let { put("station_id", it.take(120)) }
                },
            )
        }
        val payload = JSONObject().apply {
            put("title", title.trim().ifEmpty { "Mi viaje" }.take(120))
            put("stops", stopsArr)
        }
        val raw = executeJsonRequest("PUT", "/api/v1/private/active-trip", payload.toString(), includeAuth = true)
        return JsonParsers.parseRemoteActiveTrip(raw)
            ?: throw DomainError.Parse("Respuesta vacía al guardar viaje en el servidor")
    }

    override suspend fun fetchActiveTrip(): RemoteActiveTrip? {
        val raw = executeGet(baseUrl("/api/v1/private/active-trip").toString())
        return JsonParsers.parseRemoteActiveTrip(raw)
    }

    override suspend fun clearRemoteActiveTrip() {
        executeJsonRequest("DELETE", "/api/v1/private/active-trip", bodyJson = null, includeAuth = true)
    }

    override suspend fun startCarPairing(): CarPairCode {
        val raw = executeJsonRequest("POST", "/api/v1/private/car-pair/start", bodyJson = "{}", includeAuth = true)
        return JsonParsers.parseCarPairStart(raw)
    }

    override suspend fun claimCarPairing(code: String): String {
        val payload = JSONObject().apply { put("code", code.trim()) }
        val raw = executeJsonRequest("POST", "/api/v1/auth/car-pair/claim", payload.toString(), includeAuth = false)
        return JsonParsers.parseCarPairClaim(raw)
    }

    private suspend fun executeJsonRequest(
        method: String,
        path: String,
        bodyJson: String?,
        includeAuth: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(baseUrl(path))
            .header("Accept", "application/json")
        if (includeAuth) {
            privateTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
                builder.header("X-Private-Token", token)
            }
        }
        when (method) {
            "POST" -> builder.post((bodyJson ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> builder.put((bodyJson ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "DELETE" -> builder.delete()
            else -> builder.get()
        }
        try {
            client.newCall(builder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw DomainError.Api(
                        response.code,
                        "El servidor respondió con error HTTP ${response.code}",
                    )
                }
                body
            }
        } catch (err: DomainError) {
            throw err
        } catch (exc: IOException) {
            throw DomainError.Network("Sin conexión con el servidor de Electrolineras", exc)
        }
    }

    private suspend fun executeGet(url: String): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
        privateTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
            builder.header("X-Private-Token", token)
        }
        try {
            client.newCall(builder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw DomainError.Api(
                        response.code,
                        "El servidor respondió con error HTTP ${response.code}",
                    )
                }
                body
            }
        } catch (err: DomainError) {
            throw err
        } catch (exc: IOException) {
            throw DomainError.Network("Sin conexión con el servidor de Electrolineras", exc)
        }
    }

    private fun baseUrl(path: String) =
        (baseUrlProvider().trimEnd('/') + path).toHttpUrl()

    private fun Double.format6(): String = String.format(Locale.US, "%.6f", this)
    private fun Double.format2(): String = String.format(Locale.US, "%.2f", this)
    private fun Double.format1(): String = String.format(Locale.US, "%.1f", this)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_NEARBY_RADIUS_M = 10_000
        private const val MAX_LIVE_RADIUS_M = 100_000

        /**
         * Solo acceso público abierto para los filtros de carga rápida (≥50/100/150 kW).
         * Sin filtro de potencia («Todos») o con los lentos (≤22 kW) se piden todos.
         */
        internal fun publicOpenOnlyFor(minKw: Double?, maxKw: Double?, excludeParking: Boolean): Boolean =
            !excludeParking && minKw != null && (maxKw == null || maxKw > 22.0)

        fun create(
            baseUrlProvider: () -> String,
            privateTokenProvider: () -> String? = { null },
        ): ElectrolinerasRepository = ElectrolinerasApiClient(
            baseUrlProvider = baseUrlProvider,
            privateTokenProvider = privateTokenProvider,
        )

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
