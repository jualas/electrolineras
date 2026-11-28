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
}
