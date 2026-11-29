package es.jualas.electrolineras.core

import es.jualas.electrolineras.core.data.remote.JsonParsers
import es.jualas.electrolineras.core.domain.model.OperationalStatus
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonParsersTest {

    @Test
    fun parsesNearbyStationsAndOperationalStatus() {
        val json = """
            {
              "results": [
                {
                  "distance_km": 2.8,
                  "station": {
                    "id": "es-ionity-1",
                    "site_name": "Ionity Guadix",
                    "operator": "IONITY",
                    "max_power_kw": 350.0,
                    "dynamic_status": "AVAILABLE",
                    "dynamic_price_eur_kwh": 0.59,
                    "location": { "lat": 37.30, "lon": -3.13, "address": "A-92 km 292" },
                    "connectors": [{ "connector_type": "CCS2", "power_kw": 350.0 }]
                  }
                }
              ]
            }
        """.trimIndent()

        val list = JsonParsers.parseNearbyStations(json)
        assertEquals(1, list.size)
        val first = list.first()
        assertEquals("Ionity Guadix", first.name)
        assertEquals(OperationalStatus.AVAILABLE, first.operationalStatus)
        assertFalse(first.isInactive)
        assertEquals(2.8, first.distanceKm ?: 0.0, 0.01)
    }

    @Test
    fun classifiesInactiveAndUnconfirmedStatuses() {
        assertEquals(OperationalStatus.INACTIVE, OperationalStatus.fromRaw("OUTOFORDER"))
        assertEquals(OperationalStatus.INACTIVE, OperationalStatus.fromRaw("INOPERATIVE"))
        assertEquals(OperationalStatus.INACTIVE, OperationalStatus.fromRaw("REMOVED"))
        assertEquals(OperationalStatus.BUSY, OperationalStatus.fromRaw("CHARGING"))
        assertEquals(OperationalStatus.UNCONFIRMED, OperationalStatus.fromRaw(null))
    }

    @Test
    fun parsesReliabilityAndGoogleExtraArea() {
        val reliabilityJson = """
            {
              "station_id": "es-sierra-1",
              "level": "low",
              "score": 20,
              "summary": "No fiable: Google Maps reporta cierre.",
              "warnings": ["Cerrada"],
              "connector_count": 1,
              "single_connector": true,
              "isolated_area": true,
              "isolation_radius_km": 50.0,
              "backup_stations_in_radius": 0,
              "google_checked": true,
              "google_matched": true,
              "google_status": "CLOSED_TEMPORARILY"
            }
        """.trimIndent()

        val rel = JsonParsers.parseStationReliability(reliabilityJson)
        assertEquals(ReliabilityLevel.LOW, rel.level)
        assertTrue(rel.isolatedArea)
        assertTrue(rel.isGoogleClosed)

        val areaJson = """
            {
              "configured": true,
              "total_google": 4,
              "deduped_local_count": 3,
              "results": [
                {
                  "place_id": "ChIJ-1",
                  "display_name": "Supercharger Extra",
                  "lat": 37.2,
                  "lon": -3.6,
                  "distance_km": 1.2,
                  "business_status": "OPERATIONAL",
                  "total_connectors": 8,
                  "available_count": 6,
                  "out_of_service_count": 0,
                  "max_charge_rate_kw": 250.0
                }
              ]
            }
        """.trimIndent()

        val area = JsonParsers.parseGooglePlacesArea(areaJson)
        assertTrue(area.configured)
        assertEquals(3, area.dedupedLocalCount)
        assertEquals(1, area.chargers.size)
        assertFalse(area.chargers.first().isUnavailable)
    }

    @Test
    fun parsesChargingPlanGeometryAndRouteVariants() {
        val planJson = """
            {
              "origin": { "lat": 37.18, "lon": -3.60 },
              "destination": { "lat": 40.41, "lon": -3.70 },
              "route_preference": "eco",
              "route_distance_km": 418.5,
              "route_duration_minutes": 252.0,
              "range_km": 320.0,
              "reachable_without_stop": false,
              "soc_at_destination_pct": 0.0,
              "projected_soc_at_destination_with_plan": 24.0,
              "route_geometry": {
                "type": "LineString",
                "coordinates": [[-3.60, 37.18], [-3.65, 38.80], [-3.70, 40.41]]
              },
              "route_fastest_distance_km": 422.0,
              "route_fastest_duration_minutes": 244.0,
              "route_fastest_geometry": {
                "type": "LineString",
                "coordinates": [[-3.60, 37.18], [-3.50, 38.90], [-3.70, 40.41]]
              },
              "route_eco_distance_km": 418.5,
              "route_eco_duration_minutes": 252.0,
              "route_eco_geometry": {
                "type": "LineString",
                "coordinates": [[-3.60, 37.18], [-3.65, 38.80], [-3.70, 40.41]]
              },
              "route_shortest_distance_km": 409.2,
              "route_shortest_duration_minutes": 278.0,
              "stops": [
                {
                  "station": {
                    "id": "es-alt-1",
                    "site_name": "Alternativo Bailén",
                    "operator": "IONITY",
                    "max_power_kw": 350.0,
                    "dynamic_status": "AVAILABLE",
                    "location": { "lat": 38.09, "lon": -3.77 }
                  },
                  "deviation_km": 0.4,
                  "route_distance_km": 115.0,
                  "soc_arrival_pct": 42.0,
                  "classification": "safe"
                },
                {
                  "station": {
                    "id": "es-alt-broken",
                    "site_name": "Roto",
                    "max_power_kw": 150.0,
                    "dynamic_status": "OUTOFORDER",
                    "location": { "lat": 38.10, "lon": -3.76 }
                  },
                  "deviation_km": 0.2,
                  "route_distance_km": 116.0,
                  "soc_arrival_pct": 41.0,
                  "classification": "safe"
                }
              ],
              "planned_stops": [],
              "warnings": []
            }
        """.trimIndent()

        val plan = JsonParsers.parseChargingPlan(planJson)
        assertEquals(3, plan.routePoints.size)
        assertEquals(37.18, plan.routePoints.first().lat, 0.001)
        assertEquals(-3.60, plan.routePoints.first().lon, 0.001)
        assertEquals(3, plan.variants.size)
        assertEquals(418.5, plan.routeDistanceKm ?: 0.0, 0.01)
        assertEquals(1, plan.corridorStops.size)
        assertEquals("es-alt-1", plan.corridorStops.first().station.id)
    }

    @Test
    fun parsesLiveVehicleTelemetry() {
        val json = """
            {
              "display_name": "Kia PV5",
              "car_model_label": "Kia PV5 Long Range",
              "battery_level_pct": 64.0,
              "est_battery_range_km": 212.5,
              "efficiency_kwh_per_km": 0.205,
              "charging_state": "Disconnected",
              "source": "android_car",
              "lat": 37.18,
              "lon": -3.60
            }
        """.trimIndent()
        val live = JsonParsers.parseLiveVehicleState(json)
        assertEquals("Kia PV5", live.displayName)
        assertEquals(64.0, live.batteryLevelPct, 0.01)
        assertEquals(20.5, live.efficiencyKwhPer100Km ?: 0.0, 0.01)
        assertEquals("android_car", live.source)
    }

    @Test
    fun parsesSupermarketAndParkingAccessMetadata() {
        val raw = """
            {
              "results": [
                {
                  "distance_km": 0.9,
                  "station": {
                    "id": "consum-100",
                    "site_name": "Consum Villajoyosa",
                    "operator": "CHARGING TOGETHER",
                    "max_power_kw": 100.0,
                    "access_class": "commercial_parking",
                    "is_supermarket": true,
                    "is_indoor_parking": false,
                    "restricted_hours": true,
                    "sunday_closed": true,
                    "likely_closed_now": true,
                    "access_warning": "Supermercado · puede estar cerrado ahora",
                    "location": { "lat": 38.5, "lon": -0.23, "address": "Calle 1" }
                  }
                }
              ]
            }
        """.trimIndent()
        val stations = JsonParsers.parseNearbyStations(raw)
        assertEquals(1, stations.size)
        val st = stations.first()
        assertTrue(st.isSupermarket)
        assertFalse(st.isIndoorParking)
        assertTrue(st.sundayClosed)
        assertTrue(st.likelyClosedNow)
        assertEquals("Supermercado · posible cerrado", st.environmentBadge())
    }
}
