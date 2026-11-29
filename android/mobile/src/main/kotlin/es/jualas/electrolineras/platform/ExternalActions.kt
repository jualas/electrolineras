package es.jualas.electrolineras.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.util.Locale

object ExternalActions {

    fun openInGoogleMaps(context: Context, lat: Double, lon: Double, label: String) {
        val navUri = Uri.parse(
            String.format(Locale.US, "google.navigation:q=%.6f,%.6f", lat, lon),
        )
        val mapsIntent = Intent(Intent.ACTION_VIEW, navUri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            context.startActivity(mapsIntent)
            return
        } catch (_: Exception) {
            // Fallback a geo URI genérico
        }
        val geoUri = Uri.parse(
            String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", lat, lon, lat, lon, Uri.encode(label)),
        )
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, geoUri))
        } catch (_: Exception) {
            Toast.makeText(context, "No se encontró una app de mapas", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareToTeslaOrApps(context: Context, lat: Double, lon: Double, label: String) {
        val mapsLink = String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lon)
        val shareText = "$label\n$mapsLink"

        val baseIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, label)
            putExtra(Intent.EXTRA_TEXT, shareText)
        }

        val teslaIntent = Intent(baseIntent).apply {
            setPackage("com.teslamotors.tesla")
        }
        if (teslaIntent.resolveActivity(context.packageManager) != null) {
            try {
                context.startActivity(teslaIntent)
                return
            } catch (_: Exception) {
                // Caer al selector estándar
            }
        }
        context.startActivity(Intent.createChooser(baseIntent, "Enviar destino al coche"))
    }

    fun openFullRouteInGoogleMaps(context: Context, directionsUrl: String?) {
        val cleaned = directionsUrl?.trim().orEmpty()
        if (!cleaned.startsWith("https://")) return
        val uri = Uri.parse(cleaned)
        val mapsIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            context.startActivity(mapsIntent)
            return
        } catch (_: Exception) {
            // Fallback al navegador si Google Maps no está instalada
        }
        openHttpsUrl(context, cleaned)
    }

    fun openHttpsUrl(context: Context, rawUrl: String?) {
        val cleaned = rawUrl?.trim().orEmpty()
        if (!cleaned.startsWith("https://")) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cleaned)))
        } catch (_: Exception) {
            Toast.makeText(context, "No se pudo abrir el enlace", Toast.LENGTH_SHORT).show()
        }
    }
}
