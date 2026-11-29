package es.jualas.electrolineras.core

import es.jualas.electrolineras.core.data.remote.JsonParsers
import es.jualas.electrolineras.core.domain.model.ChargingPlan
import es.jualas.electrolineras.core.domain.model.GeocodePlace
import es.jualas.electrolineras.core.domain.model.PlannedStop
import es.jualas.electrolineras.core.domain.model.RoutePoint
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.TripExport
import es.jualas.electrolineras.core.domain.model.TripStopKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripExportTest {

    @Test
    fun ordersRoundTripChargersBeforeAndAfterTurnaroundAndBuildsGoogleMapsUrl() {
        val origin = RoutePoint(37.18, -3.60)
        val turnaround = GeocodePlace(40.41, -3.70, "Madrid")
        val outboundCharger = Station(
            id = "es-ida",
            name = "Ionity Bailén",
            operator = "IONITY",
            address = "A-4",
            lat = 38.10,
            lon = -3.77,
            maxPowerKw = 350.0,
        )
        val returnCharger = Station(
            id = "es-vuelta",
            name = "Zunder Manzanares",
            operator = "Zunder",
            address = "A-4",
            lat = 38.99,
            lon = -3.37,
            maxPowerKw = 180.0,
        )
        val polyline = listOf(
            RoutePoint(37.18, -3.60),
            RoutePoint(38.10, -3.77),
            RoutePoint(39.00, -3.40),
            RoutePoint(40.41, -3.70), // punto de giro (mitad)
            RoutePoint(39.00, -3.37),
            RoutePoint(38.10, -3.77),
            RoutePoint(37.18, -3.60),
        )
        val plan = ChargingPlan(
            origin = origin,
            destination = origin,
            waypoints = listOf(turnaround),
            isRoundTrip = true,
            routeDistanceKm = 840.0,
            routeDurationMinutes = 510.0,
            rangeKm = 320.0,
            reachableWithoutStop = false,
            socAtDestinationPct = 0.0,
            projectedSocAtDestinationPct = 20.0,
            routePoints = polyline,
            plannedStops = listOf(
                PlannedStop(1, outboundCharger, 110.0, 45.0, 80.0, 18.0, "safe", null),
                PlannedStop(2, returnCharger, 180.0, 30.0, 80.0, 22.0, "safe", null),
            ),
            warnings = emptyList(),
        )

        val ordered = TripExport.buildOrderedTripStops(plan, "Madrid")
        assertEquals(4, ordered.size)
        assertEquals(TripStopKind.CHARGER, ordered[0].kind)
        assertEquals("es-ida", ordered[0].stationId)
        assertEquals(TripStopKind.WAYPOINT, ordered[1].kind)
        assertTrue(ordered[1].title.contains("Madrid"))
        assertEquals(TripStopKind.CHARGER, ordered[2].kind)
        assertEquals("es-vuelta", ordered[2].stationId)
        assertEquals(TripStopKind.DESTINATION, ordered[3].kind)

        val url = TripExport.buildGoogleMapsDirectionsUrl(plan, "Madrid")
        assertNotNull(url)
        assertTrue(url!!.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(url.contains("&origin=37.180000,-3.600000"))
        assertTrue(url.contains("&destination=37.180000,-3.600000"))
        assertTrue(url.contains("&waypoints=38.100000,-3.770000%7C40.410000,-3.700000%7C38.990000,-3.370000"))

        val roundTripped = JsonParsers.parseTripStops(JsonParsers.encodeTripStops(ordered))
        assertEquals(ordered.size, roundTripped.size)
        assertEquals(ordered[0].stationId, roundTripped[0].stationId)
    }
}
