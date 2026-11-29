package es.jualas.electrolineras.core.domain.model

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class TripStopKind {
    CHARGER,
    WAYPOINT,
    DESTINATION,
}

data class TripLegStop(
    val title: String,
    val subtitle: String?,
    val lat: Double,
    val lon: Double,
    val kind: TripStopKind,
    val stationId: String? = null,
    val maxPowerKw: Double? = null,
)

data class RemoteActiveTrip(
    val title: String,
    val stops: List<TripLegStop>,
    val updatedAt: String? = null,
)

data class CarPairCode(
    val code: String,
    val expiresInSeconds: Int,
)

object TripExport {
    private const val MAX_GOOGLE_MAPS_WAYPOINTS = 9

    /**
     * Ordena paradas de recarga y puntos intermedios a lo largo de la polilínea real del viaje
     * (incluidos viajes de ida y vuelta, colocando las recargas de ida antes del punto de giro
     * y las de vuelta después).
     */
    fun buildOrderedTripStops(
        plan: ChargingPlan,
        destinationLabel: String? = null,
    ): List<TripLegStop> {
        val polyline = plan.routePoints
        val cumulativeKm = buildCumulativeKm(polyline)
        val totalIndices = polyline.size

        data class IndexedCandidate(val progressKm: Double, val tieOrder: Int, val stop: TripLegStop)

        val intermediates = mutableListOf<IndexedCandidate>()

        // En ida y vuelta, cada punto intermedio aparece secuencialmente; usamos ventanas progresivas
        // sobre la polilínea para no confundir el tramo de ida con el de vuelta cuando pasan por la misma autovía.
        var minWpIdx = 0
        plan.waypoints.forEachIndexed { idx, wp ->
            val isTurnaround = plan.isRoundTrip && idx == plan.waypoints.lastIndex
            val searchStart = if (isTurnaround && totalIndices > 4) totalIndices / 4 else minWpIdx
            val searchEnd = if (isTurnaround && totalIndices > 4) (totalIndices * 3) / 4 else (totalIndices - 1)
            val bestIdx = closestPolylineIndex(polyline, wp.lat, wp.lon, searchStart, searchEnd)
            val progress = cumulativeKm.getOrElse(bestIdx) { (idx + 1).toDouble() * 100.0 }
            if (bestIdx > minWpIdx) minWpIdx = bestIdx

            intermediates.add(
                IndexedCandidate(
                    progressKm = progress,
                    tieOrder = idx,
                    stop = TripLegStop(
                        title = if (isTurnaround) wp.label else "Paso ${idx + 1} · ${wp.label}",
                        subtitle = if (isTurnaround) "Destino (punto de giro)" else "Punto intermedio",
                        lat = wp.lat,
                        lon = wp.lon,
                        kind = TripStopKind.WAYPOINT,
                    ),
                ),
            )
        }

        // Las paradas de recarga ya vienen ordenadas cronológicamente por el planificador.
        var minChargeIdx = 0
        plan.plannedStops.forEachIndexed { idx, stop ->
            val bestIdx = closestPolylineIndex(
                polyline,
                stop.station.lat,
                stop.station.lon,
                minChargeIdx,
                totalIndices - 1,
            )
            val progress = cumulativeKm.getOrElse(bestIdx) { (idx + 1).toDouble() * 150.0 }
            if (bestIdx > minChargeIdx) minChargeIdx = bestIdx

            intermediates.add(
                IndexedCandidate(
                    progressKm = progress,
                    tieOrder = 100 + idx,
                    stop = TripLegStop(
                        title = "Parada ${stop.order} · ${stop.station.name}",
                        subtitle = String.format(
                            Locale.getDefault(),
                            "%.0f kW · llegada %.0f%% → salida %.0f%% (~%.0f min)",
                            stop.station.maxPowerKw,
                            stop.socArrivalPct,
                            stop.socDeparturePct,
                            stop.chargeMinutes,
                        ),
                        lat = stop.station.lat,
                        lon = stop.station.lon,
                        kind = TripStopKind.CHARGER,
                        stationId = stop.station.id,
                        maxPowerKw = stop.station.maxPowerKw,
                    ),
                ),
            )
        }

        val ordered = intermediates
            .sortedWith(compareBy<IndexedCandidate> { it.progressKm }.thenBy { it.tieOrder })
            .map { it.stop }
            .toMutableList()

        plan.destination?.let { dest ->
            ordered.add(
                TripLegStop(
                    title = if (plan.isRoundTrip) "Regreso al origen" else (destinationLabel ?: "Destino"),
                    subtitle = if (plan.isRoundTrip) "Fin de ida y vuelta" else "Destino final",
                    lat = dest.lat,
                    lon = dest.lon,
                    kind = TripStopKind.DESTINATION,
                ),
            )
        }
        return ordered
    }

    /**
     * Genera la URL oficial de Google Maps Directions con origen, destino y hasta 9 paradas
     * intermedias en el orden exacto del viaje.
     */
    fun buildGoogleMapsDirectionsUrl(
        plan: ChargingPlan,
        destinationLabel: String? = null,
    ): String? {
        val origin = plan.origin ?: return null
        val destination = plan.destination ?: return null
        val stops = buildOrderedTripStops(plan, destinationLabel)
            .filter { it.kind != TripStopKind.DESTINATION }
            .take(MAX_GOOGLE_MAPS_WAYPOINTS)

        val originParam = formatLatLon(origin.lat, origin.lon)
        val destParam = formatLatLon(destination.lat, destination.lon)
        val sb = StringBuilder("https://www.google.com/maps/dir/?api=1")
            .append("&origin=").append(originParam)
            .append("&destination=").append(destParam)
            .append("&travelmode=driving")
        if (stops.isNotEmpty()) {
            val waypointsParam = stops.joinToString("%7C") { formatLatLon(it.lat, it.lon) }
            sb.append("&waypoints=").append(waypointsParam)
        }
        return sb.toString()
    }

    private fun formatLatLon(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.6f,%.6f", lat, lon)

    private fun buildCumulativeKm(points: List<RoutePoint>): DoubleArray {
        if (points.isEmpty()) return DoubleArray(0)
        val out = DoubleArray(points.size)
        var total = 0.0
        for (i in 1 until points.size) {
            total += haversineKm(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
            out[i] = total
        }
        return out
    }

    private fun closestPolylineIndex(
        points: List<RoutePoint>,
        lat: Double,
        lon: Double,
        startIdx: Int,
        endIdx: Int,
    ): Int {
        if (points.isEmpty()) return 0
        val from = startIdx.coerceIn(0, points.lastIndex)
        val to = endIdx.coerceIn(from, points.lastIndex)
        var bestIdx = from
        var bestDist = Double.MAX_VALUE
        for (i in from..to) {
            val d = haversineKm(lat, lon, points[i].lat, points[i].lon)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
