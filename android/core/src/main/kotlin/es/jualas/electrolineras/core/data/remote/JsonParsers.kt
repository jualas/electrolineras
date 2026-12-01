package es.jualas.electrolineras.core.data.remote

import es.jualas.electrolineras.core.domain.model.CarPairCode
import es.jualas.electrolineras.core.domain.model.ChargingPlan
import es.jualas.electrolineras.core.domain.model.Connector
import es.jualas.electrolineras.core.domain.model.CorridorStop
import es.jualas.electrolineras.core.domain.model.DestinationChargerInfo
import es.jualas.electrolineras.core.domain.model.DestinationStaySummary
import es.jualas.electrolineras.core.domain.model.GeocodePlace
import es.jualas.electrolineras.core.domain.model.GoogleExtraCharger
import es.jualas.electrolineras.core.domain.model.GooglePlacesAreaResult
import es.jualas.electrolineras.core.domain.model.LiveVehicleState
import es.jualas.electrolineras.core.domain.model.PlannedStop
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import es.jualas.electrolineras.core.domain.model.RemoteActiveTrip
import es.jualas.electrolineras.core.domain.model.RoutePoint
import es.jualas.electrolineras.core.domain.model.RoutePreference
import es.jualas.electrolineras.core.domain.model.RouteVariantSummary
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.core.domain.model.StopAlternative
import es.jualas.electrolineras.core.domain.model.TripLegStop
import es.jualas.electrolineras.core.domain.model.TripStopKind
import es.jualas.electrolineras.core.domain.port.DomainError
import org.json.JSONArray
import org.json.JSONObject

object JsonParsers {

    fun parseNearbyStations(rawJson: String): List<Station> = try {
        val root = JSONObject(rawJson)
        val results = root.optJSONArray("results") ?: return emptyList()
        buildList {
            for (i in 0 until results.length()) {
                val entry = results.optJSONObject(i) ?: continue
                val stationObj = entry.optJSONObject("station") ?: continue
                val distanceKm = entry.optNullableDouble("distance_km")
                parseStationObject(stationObj, distanceKm)?.let(::add)
            }
        }
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando estaciones cercanas", exc)
    }

    fun parseNearestLiveStation(rawJson: String): Station? = try {
        val root = JSONObject(rawJson)
        val stationObj = root.optJSONObject("station") ?: return null
        val distanceKm = root.optNullableDouble("distance_km")
        parseStationObject(stationObj, distanceKm)
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando cargador más cercano", exc)
    }

    fun parseStationList(rawJson: String): List<Station> = try {
        val root = JSONObject(rawJson)
        val stations = root.optJSONArray("stations") ?: return emptyList()
        buildList {
            for (i in 0 until stations.length()) {
                val obj = stations.optJSONObject(i) ?: continue
                parseStationObject(obj, distanceKm = null)?.let(::add)
            }
        }
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando lista de estaciones", exc)
    }

    fun parseStationReliability(rawJson: String): StationReliability = try {
        parseReliabilityObject(JSONObject(rawJson))
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando fiabilidad de estación", exc)
    }

    fun parseGooglePlacesArea(rawJson: String): GooglePlacesAreaResult = try {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("results") ?: JSONArray()
        val chargers = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optNullableString("place_id") ?: continue
                add(
                    GoogleExtraCharger(
                        placeId = id,
                        displayName = obj.optNullableString("display_name") ?: "Cargador Google Maps",
                        lat = obj.optDouble("lat", 0.0),
                        lon = obj.optDouble("lon", 0.0),
                        distanceKm = obj.optDouble("distance_km", 0.0),
                        address = obj.optNullableString("address"),
                        businessStatus = obj.optNullableString("business_status"),
                        googleMapsUri = obj.optNullableString("google_maps_uri"),
                        rating = obj.optNullableDouble("rating"),
                        userRatingCount = obj.optNullableInt("user_rating_count"),
                        totalConnectors = obj.optNullableInt("total_connectors"),
                        availableCount = obj.optNullableInt("available_count"),
                        outOfServiceCount = obj.optNullableInt("out_of_service_count"),
                        maxChargeRateKw = obj.optNullableDouble("max_charge_rate_kw"),
                    ),
                )
            }
        }
        GooglePlacesAreaResult(
            configured = root.optBoolean("configured", false),
            totalGoogle = root.optInt("total_google", chargers.size),
            dedupedLocalCount = root.optInt("deduped_local_count", 0),
            chargers = chargers,
        )
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando cargadores extra de Google Maps", exc)
    }

    fun parseLiveVehicleState(rawJson: String): LiveVehicleState = try {
        val obj = JSONObject(rawJson)
        val effKwhPerKm = obj.optNullableDouble("efficiency_kwh_per_km")
        LiveVehicleState(
            displayName = obj.optNullableString("display_name"),
            modelLabel = obj.optNullableString("car_model_label") ?: obj.optNullableString("model"),
            batteryLevelPct = obj.optDouble("battery_level_pct", 0.0),
            estRangeKm = obj.optNullableDouble("est_battery_range_km")
                ?: obj.optNullableDouble("rated_battery_range_km"),
            efficiencyKwhPer100Km = effKwhPerKm?.let { it * 100.0 },
            chargingState = obj.optNullableString("charging_state") ?: obj.optNullableString("state"),
            source = obj.optNullableString("source"),
            lat = obj.optNullableDouble("lat"),
            lon = obj.optNullableDouble("lon"),
        )
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando telemetría en vivo del vehículo", exc)
    }

    fun encodeTripStops(stops: List<TripLegStop>): String {
        val arr = JSONArray()
        stops.forEach { stop ->
            arr.put(
                JSONObject().apply {
                    put("title", stop.title)
                    if (stop.subtitle != null) put("subtitle", stop.subtitle)
                    put("lat", stop.lat)
                    put("lon", stop.lon)
                    put("kind", stop.kind.name)
                    if (stop.stationId != null) put("station_id", stop.stationId)
                    if (stop.maxPowerKw != null) put("max_power_kw", stop.maxPowerKw)
                },
            )
        }
        return arr.toString()
    }

    fun parseTripStops(rawJson: String?): List<TripLegStop> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optNullableString("title") ?: continue
                    val kindName = obj.optString("kind", TripStopKind.WAYPOINT.name).uppercase()
                    val kind = when (kindName) {
                        "CHARGING", "CHARGER" -> TripStopKind.CHARGER
                        "DESTINATION" -> TripStopKind.DESTINATION
                        else -> TripStopKind.WAYPOINT
                    }
                    add(
                        TripLegStop(
                            title = title,
                            subtitle = obj.optNullableString("subtitle"),
                            lat = obj.optDouble("lat", 0.0),
                            lon = obj.optDouble("lon", 0.0),
                            kind = kind,
                            stationId = obj.optNullableString("station_id"),
                            maxPowerKw = obj.optNullableDouble("max_power_kw"),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseRemoteActiveTrip(rawJson: String): RemoteActiveTrip? {
        return try {
            val root = JSONObject(rawJson)
            if (!root.optBoolean("has_trip", false)) return null
            val tripObj = root.optJSONObject("trip") ?: return null
            val title = tripObj.optNullableString("title") ?: "Mi viaje"
            val stopsArr = tripObj.optJSONArray("stops") ?: JSONArray()
            val stops = parseTripStops(stopsArr.toString())
            if (stops.isEmpty()) return null
            RemoteActiveTrip(
                title = title,
                stops = stops,
                updatedAt = tripObj.optNullableString("updated_at"),
            )
        } catch (exc: Exception) {
            throw DomainError.Parse("Error interpretando viaje sincronizado", exc)
        }
    }

    fun parseCarPairStart(rawJson: String): CarPairCode = try {
        val root = JSONObject(rawJson)
        val code = root.optNullableString("code")
            ?: throw DomainError.Parse("Código de vinculación ausente")
        CarPairCode(
            code = code,
            expiresInSeconds = root.optInt("expires_in_seconds", 300),
        )
    } catch (exc: DomainError) {
        throw exc
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando código de vinculación", exc)
    }

    fun parseCarPairClaim(rawJson: String): String = try {
        val root = JSONObject(rawJson)
        root.optNullableString("token")
            ?: throw DomainError.Parse("Token no recibido tras vincular el coche")
    } catch (exc: DomainError) {
        throw exc
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando respuesta de vinculación", exc)
    }

    fun parseGeocodePlaces(rawJson: String): List<GeocodePlace> = try {
        val arr = JSONArray(rawJson)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val label = obj.optNullableString("label") ?: continue
                add(
                    GeocodePlace(
                        lat = obj.optDouble("lat", 0.0),
                        lon = obj.optDouble("lon", 0.0),
                        label = label,
                    ),
                )
            }
        }
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando resultados de búsqueda de lugar", exc)
    }

    fun parseChargingPlan(rawJson: String): ChargingPlan = try {
        val root = JSONObject(rawJson)
        val stopsArr = root.optJSONArray("planned_stops") ?: JSONArray()
        val plannedStops = buildList {
            for (i in 0 until stopsArr.length()) {
                val item = stopsArr.optJSONObject(i) ?: continue
                val stationObj = item.optJSONObject("station") ?: continue
                val station = parseStationObject(stationObj, distanceKm = null) ?: continue
                val relObj = item.optJSONObject("reliability")
                val altsArr = item.optJSONArray("alternatives") ?: JSONArray()
                val alternatives = buildList {
                    for (j in 0 until altsArr.length()) {
                        val altItem = altsArr.optJSONObject(j) ?: continue
                        val altStationObj = altItem.optJSONObject("station") ?: continue
                        val altStation = parseStationObject(altStationObj, distanceKm = null) ?: continue
                        add(
                            StopAlternative(
                                station = altStation,
                                distanceFromStopKm = altItem.optDouble("distance_from_stop_km", 0.0),
                            ),
                        )
                    }
                }
                add(
                    PlannedStop(
                        order = item.optInt("order", i + 1),
                        station = station,
                        legDistanceKm = item.optDouble("leg_distance_km", 0.0),
                        legDrivingMinutes = item.optDouble("leg_driving_minutes", 0.0),
                        cumulativeArrivalMinutes = item.optNullableDouble("cumulative_arrival_minutes"),
                        cumulativeDepartureMinutes = item.optNullableDouble("cumulative_departure_minutes"),
                        tripLeg = item.optNullableString("trip_leg"),
                        socArrivalPct = item.optDouble("soc_arrival_pct", 0.0),
                        socDeparturePct = item.optDouble("soc_departure_pct", 80.0),
                        chargeMinutes = item.optDouble("charge_minutes", 0.0),
                        classification = item.optString("classification", "safe"),
                        reliability = relObj?.let(::parseReliabilityObject),
                        alternatives = alternatives,
                    ),
                )
            }
        }
        val altArr = root.optJSONArray("stops") ?: JSONArray()
        val corridorStops = buildList {
            for (i in 0 until altArr.length()) {
                val item = altArr.optJSONObject(i) ?: continue
                val stationObj = item.optJSONObject("station") ?: continue
                val station = parseStationObject(stationObj, distanceKm = null) ?: continue
                if (station.isInactive) continue
                val cls = item.optString("classification", "safe")
                if (cls.equals("unreachable", ignoreCase = true)) continue
                add(
                    CorridorStop(
                        station = station,
                        deviationKm = item.optDouble("deviation_km", 0.0),
                        routeDistanceKm = item.optDouble("route_distance_km", 0.0),
                        socArrivalPct = item.optDouble("soc_arrival_pct", 0.0),
                        classification = cls,
                    ),
                )
            }
        }
        val warningsArr = root.optJSONArray("warnings") ?: JSONArray()
        val warnings = buildList {
            for (i in 0 until warningsArr.length()) {
                val text = warningsArr.optString(i, "").trim()
                if (text.isNotEmpty()) add(text)
            }
        }
        val activePref = parseRoutePreference(root.optNullableString("route_preference"))
        val mainPoints = parseGeoJsonLineString(
            root.optJSONObject("route_geometry") ?: root.optJSONObject("preview_route_geometry"),
        )
        val variants = buildList {
            addVariantIfPresent(
                this,
                RoutePreference.FASTEST,
                root.optNullableDouble("route_fastest_distance_km"),
                root.optNullableDouble("route_fastest_duration_minutes"),
                parseGeoJsonLineString(root.optJSONObject("route_fastest_geometry")),
            )
            addVariantIfPresent(
                this,
                RoutePreference.ECO,
                root.optNullableDouble("route_eco_distance_km"),
                root.optNullableDouble("route_eco_duration_minutes"),
                parseGeoJsonLineString(root.optJSONObject("route_eco_geometry")),
            )
            addVariantIfPresent(
                this,
                RoutePreference.SHORTEST,
                root.optNullableDouble("route_shortest_distance_km"),
                root.optNullableDouble("route_shortest_duration_minutes"),
                parseGeoJsonLineString(root.optJSONObject("route_shortest_geometry")),
            )
            addVariantIfPresent(
                this,
                RoutePreference.CONVENTIONAL,
                root.optNullableDouble("route_conventional_distance_km"),
                root.optNullableDouble("route_conventional_duration_minutes"),
                parseGeoJsonLineString(root.optJSONObject("route_conventional_geometry")),
            )
        }
        val resolvedMainPoints = mainPoints.ifEmpty {
            variants.firstOrNull { it.preference == activePref }?.points.orEmpty()
        }
        ChargingPlan(
            origin = parseEndpoint(root.optJSONObject("origin")),
            destination = parseEndpoint(root.optJSONObject("destination")),
            activePreference = activePref,
            routeDistanceKm = root.optNullableDouble("route_distance_km"),
            routeDurationMinutes = root.optNullableDouble("route_duration_minutes"),
            rangeKm = root.optDouble("range_km", 0.0),
            reachableWithoutStop = root.optBoolean("reachable_without_stop", false),
            socAtDestinationPct = root.optNullableDouble("soc_at_destination_pct"),
            projectedSocAtDestinationPct = root.optNullableDouble("projected_soc_at_destination_with_plan"),
            routePoints = resolvedMainPoints,
            variants = variants,
            plannedStops = plannedStops,
            corridorStops = corridorStops,
            warnings = warnings,
            destinationStay = parseDestinationStay(root.optJSONObject("destination_stay")),
        )
    } catch (exc: Exception) {
        throw DomainError.Parse("Error interpretando plan de recarga", exc)
    }

    private fun parseDestinationStay(obj: JSONObject?): DestinationStaySummary? {
        if (obj == null) return null
        val bands = obj.optJSONObject("bands")
        val nearestArr = obj.optJSONArray("nearest_chargers") ?: JSONArray()
        val nearest = buildList {
            for (i in 0 until nearestArr.length()) {
                val item = nearestArr.optJSONObject(i) ?: continue
                parseDestinationChargerInfo(item)?.let(::add)
            }
        }
        val warnArr = obj.optJSONArray("warnings") ?: JSONArray()
        val warns = buildList {
            for (i in 0 until warnArr.length()) {
                val text = warnArr.optString(i, "").trim()
                if (text.isNotEmpty()) add(text)
            }
        }
        return DestinationStaySummary(
            infrastructureLevel = obj.optString("infrastructure_level", "unknown"),
            recommendedSocPct = obj.optDouble("recommended_soc_at_arrival_pct", 20.0),
            projectedSocAtArrivalPct = obj.optNullableDouble("projected_soc_at_arrival_pct"),
            summary = obj.optNullableString("summary") ?: "",
            chargeTimeHint = obj.optNullableString("charge_time_hint") ?: "",
            acSlowTotal = bands?.optInt("ac_slow", 0) ?: 0,
            acSlowSurface = bands?.optInt("ac_slow_surface", 0) ?: 0,
            nearestChargers = nearest,
            fastBackupRadiusKm = obj.optDouble("fast_backup_radius_km", 50.0),
            fastBackupMinSocPct = obj.optNullableDouble("fast_backup_min_soc_pct"),
            fastBackupCharger = parseDestinationChargerInfo(obj.optJSONObject("fast_backup_charger")),
            resetApplied = obj.optBoolean("reset_applied", false),
            departureSocPct = obj.optNullableDouble("departure_soc_pct"),
            outboundDistanceKm = obj.optNullableDouble("outbound_distance_km"),
            outboundDurationMinutes = obj.optNullableDouble("outbound_duration_minutes"),
            returnDistanceKm = obj.optNullableDouble("return_distance_km"),
            returnDurationMinutes = obj.optNullableDouble("return_duration_minutes"),
            warnings = warns,
        )
    }

    private fun parseDestinationChargerInfo(obj: JSONObject?): DestinationChargerInfo? {
        if (obj == null) return null
        val id = obj.optNullableString("station_id") ?: return null
        return DestinationChargerInfo(
            stationId = id,
            label = obj.optNullableString("label") ?: id,
            operator = obj.optNullableString("operator"),
            maxPowerKw = obj.optDouble("max_power_kw", 0.0),
            distanceKm = obj.optDouble("distance_km", 0.0),
            lat = obj.optDouble("lat", 0.0),
            lon = obj.optDouble("lon", 0.0),
            powerBand = obj.optString("power_band", "ac_slow"),
            dynamicStatusRaw = obj.optNullableString("dynamic_status"),
            dynamicUpdatedAtIso = obj.optNullableString("dynamic_updated_at"),
            isIndoorParking = obj.optBoolean("is_indoor_parking", false),
            isSupermarket = obj.optBoolean("is_supermarket", false),
            accessWarning = obj.optNullableString("access_warning"),
        )
    }

    private fun addVariantIfPresent(
        target: MutableList<RouteVariantSummary>,
        preference: RoutePreference,
        distanceKm: Double?,
        durationMinutes: Double?,
        points: List<RoutePoint>,
    ) {
        if (distanceKm != null || durationMinutes != null || points.isNotEmpty()) {
            target.add(
                RouteVariantSummary(
                    preference = preference,
                    distanceKm = distanceKm,
                    durationMinutes = durationMinutes,
                    points = points,
                ),
            )
        }
    }

    private fun parseRoutePreference(raw: String?): RoutePreference =
        RoutePreference.entries.firstOrNull { it.apiValue.equals(raw?.trim(), ignoreCase = true) }
            ?: RoutePreference.FASTEST

    private fun parseEndpoint(obj: JSONObject?): RoutePoint? {
        if (obj == null) return null
        val lat = obj.optNullableDouble("lat") ?: return null
        val lon = obj.optNullableDouble("lon") ?: return null
        return RoutePoint(lat = lat, lon = lon)
    }

    private fun parseGeoJsonLineString(obj: JSONObject?): List<RoutePoint> {
        val coords = obj?.optJSONArray("coordinates") ?: return emptyList()
        return buildList(coords.length()) {
            for (i in 0 until coords.length()) {
                val pair = coords.optJSONArray(i) ?: continue
                if (pair.length() < 2) continue
                val lon = pair.optDouble(0, Double.NaN)
                val lat = pair.optDouble(1, Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) {
                    add(RoutePoint(lat = lat, lon = lon))
                }
            }
        }
    }

    private fun parseStationObject(obj: JSONObject, distanceKm: Double?): Station? {
        val id = obj.optNullableString("id") ?: return null
        val loc = obj.optJSONObject("location") ?: return null
        val siteName = obj.optNullableString("site_name")
        val operator = obj.optNullableString("operator")
        val connectorsArr = obj.optJSONArray("connectors") ?: JSONArray()
        val connectors = buildList {
            for (i in 0 until connectorsArr.length()) {
                val c = connectorsArr.optJSONObject(i) ?: continue
                add(
                    Connector(
                        type = c.optNullableString("connector_type") ?: "CCS2",
                        powerKw = c.optDouble("power_kw", 0.0),
                    ),
                )
            }
        }
        return Station(
            id = id,
            name = siteName ?: operator ?: id,
            operator = operator,
            address = loc.optNullableString("address"),
            lat = loc.optDouble("lat", 0.0),
            lon = loc.optDouble("lon", 0.0),
            maxPowerKw = obj.optDouble("max_power_kw", 0.0),
            connectors = connectors,
            dynamicStatusRaw = obj.optNullableString("dynamic_status"),
            dynamicPriceEurKwh = obj.optNullableDouble("dynamic_price_eur_kwh"),
            dynamicUpdatedAtIso = obj.optNullableString("dynamic_updated_at"),
            distanceKm = distanceKm,
            accessClass = obj.optNullableString("access_class"),
            isSupermarket = obj.optBoolean("is_supermarket", false),
            isIndoorParking = obj.optBoolean("is_indoor_parking", false),
            restrictedHours = obj.optBoolean("restricted_hours", false),
            sundayClosed = obj.optBoolean("sunday_closed", false),
            likelyClosedNow = obj.optBoolean("likely_closed_now", false),
            accessWarning = obj.optNullableString("access_warning"),
        )
    }

    private fun parseReliabilityObject(obj: JSONObject): StationReliability {
        val warningsArr = obj.optJSONArray("warnings") ?: JSONArray()
        val warnings = buildList {
            for (i in 0 until warningsArr.length()) {
                val w = warningsArr.optString(i, "").trim()
                if (w.isNotEmpty()) add(w)
            }
        }
        return StationReliability(
            stationId = obj.optString("station_id", ""),
            level = ReliabilityLevel.fromRaw(obj.optNullableString("level")),
            score = obj.optInt("score", 50),
            summary = obj.optNullableString("summary") ?: "Estado no disponible",
            warnings = warnings,
            connectorCount = obj.optInt("connector_count", 0),
            singleConnector = obj.optBoolean("single_connector", false),
            isolatedArea = obj.optBoolean("isolated_area", false),
            isolationRadiusKm = obj.optDouble("isolation_radius_km", 50.0),
            backupStationsInRadius = obj.optInt("backup_stations_in_radius", 0),
            backupStationKm = obj.optNullableDouble("backup_station_km"),
            backupStationLabel = obj.optNullableString("backup_station_label"),
            reveStatus = obj.optNullableString("reve_status"),
            reveAgeMinutes = obj.optNullableDouble("reve_age_minutes"),
            googleChecked = obj.optBoolean("google_checked", false),
            googleMatched = obj.optBoolean("google_matched", false),
            googleStatus = obj.optNullableString("google_status"),
            googleAvailableCount = obj.optNullableInt("google_available_count"),
            googleOutOfServiceCount = obj.optNullableInt("google_out_of_service_count"),
            googleTotalConnectors = obj.optNullableInt("google_total_connectors"),
            googleRating = obj.optNullableDouble("google_rating"),
            googleRatingCount = obj.optNullableInt("google_rating_count"),
            googleMapsUri = obj.optNullableString("google_maps_uri"),
        )
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (isNull(key)) return null
        val value = optString(key, "").trim()
        return value.ifEmpty { null }
    }

    private fun JSONObject.optNullableDouble(key: String): Double? {
        if (isNull(key)) return null
        val value = optDouble(key, Double.NaN)
        return if (value.isNaN()) null else value
    }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (isNull(key)) null else optInt(key)
}
