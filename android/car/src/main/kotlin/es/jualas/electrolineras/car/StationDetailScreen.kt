package es.jualas.electrolineras.car

import android.content.Intent
import android.net.Uri
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import es.jualas.electrolineras.core.domain.model.ReliabilityLevel
import es.jualas.electrolineras.core.domain.model.Station
import es.jualas.electrolineras.core.domain.model.StationReliability
import es.jualas.electrolineras.core.domain.port.ElectrolinerasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToLong

class StationDetailScreen(
    carContext: CarContext,
    private val repository: ElectrolinerasRepository,
    private val station: Station,
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var loading = true
    private var reliability: StationReliability? = null
    private var errorText: String? = null

    init {
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    scope.cancel()
                }
            },
        )
        loadReliability()
    }

    override fun onGetTemplate(): Template {
        val pane = Pane.Builder()
        if (loading) {
            pane.setLoading(true)
        } else {
            val subtitle = buildString {
                append(String.format(Locale.getDefault(), "%.0f kW", station.maxPowerKw))
                station.distanceKm?.let { append(String.format(Locale.getDefault(), " · %.1f km", it)) }
                station.operator?.let { append(" · ").append(it) }
            }
            val infoRow = Row.Builder().setTitle(subtitle)
            station.address?.let { infoRow.addText(it) }
            station.accessWarning?.let { infoRow.addText("Aviso acceso: $it") }
            pane.addRow(infoRow.build())

            val rel = reliability
            if (rel != null) {
                val heading = when (rel.level) {
                    ReliabilityLevel.HIGH -> "Alta fiabilidad"
                    ReliabilityLevel.LOW -> "No fiable · Evitar"
                    ReliabilityLevel.MEDIUM -> "Precaución"
                }
                pane.addRow(
                    Row.Builder()
                        .setTitle(heading)
                        .addText(rel.summary)
                        .addText(buildLiveStatusLine(rel))
                        .build(),
                )
                if (rel.isolatedArea) {
                    pane.addRow(
                        Row.Builder()
                            .setTitle("Zona aislada (sin Plan B)")
                            .addText(
                                String.format(
                                    Locale.getDefault(),
                                    "Sin otro cargador rápido en %.0f km",
                                    rel.isolationRadiusKm,
                                ),
                            )
                            .build(),
                    )
                } else if (rel.backupStationKm != null) {
                    pane.addRow(
                        Row.Builder()
                            .setTitle("Plan B cercano")
                            .addText(
                                String.format(
                                    Locale.getDefault(),
                                    "%s a %.1f km",
                                    rel.backupStationLabel ?: "Alternativa",
                                    rel.backupStationKm,
                                ),
                            )
                            .build(),
                    )
                }
            } else if (errorText != null) {
                pane.addRow(
                    Row.Builder()
                        .setTitle("Verificación en vivo no disponible")
                        .addText(errorText!!)
                        .build(),
                )
            }

            val low = rel?.level == ReliabilityLevel.LOW
            pane.addAction(
                Action.Builder()
                    .setTitle(if (low) "Navegar (no fiable)" else "Navegar")
                    .setFlags(Action.FLAG_PRIMARY)
                    .setBackgroundColor(if (low) CarColor.RED else CarColor.BLUE)
                    .setOnClickListener { launchCarNavigation() }
                    .build(),
            )
            pane.addAction(
                Action.Builder()
                    .setTitle("Re-verificar")
                    .setOnClickListener { loadReliability() }
                    .build(),
            )
        }

        return PaneTemplate.Builder(pane.build())
            .setTitle(station.name)
            .setHeaderAction(Action.BACK)
            .build()
    }

    private fun loadReliability() {
        loading = true
        errorText = null
        invalidate()
        scope.launch {
            try {
                reliability = withContext(Dispatchers.IO) {
                    repository.fetchStationReliability(station.id, verifyGoogle = true)
                }
            } catch (_: Exception) {
                errorText = "Sin respuesta del servidor; comprueba antes de apurar batería."
            } finally {
                loading = false
                invalidate()
            }
        }
    }

    private fun launchCarNavigation() {
        val uri = String.format(
            Locale.US,
            "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
            station.lat,
            station.lon,
            station.lat,
            station.lon,
            Uri.encode(station.name),
        )
        val navIntent = Intent(CarContext.ACTION_NAVIGATE, Uri.parse(uri))
        try {
            carContext.startCarApp(navIntent)
        } catch (_: Exception) {
            CarToast.makeText(carContext, "No se pudo abrir la navegación", CarToast.LENGTH_SHORT).show()
        }
    }

    private fun buildLiveStatusLine(rel: StationReliability): String = buildString {
        val mins = rel.reveAgeMinutes?.roundToLong()
        if (mins != null) {
            append(if (mins <= 60) "REVE hace $mins min" else "REVE antiguo ($mins min)")
        } else {
            append("Sin telemetría REVE")
        }
        if (rel.googleMatched) {
            append(" · Google: ")
            when {
                rel.isGoogleClosed -> append("CERRADA")
                rel.googleAvailableCount != null ->
                    append("${rel.googleAvailableCount}/${rel.googleTotalConnectors ?: "?"} libres")
                rel.googleTotalConnectors != null -> append("${rel.googleTotalConnectors} conectores")
                else -> append("operativa")
            }
            if ((rel.googleOutOfServiceCount ?: 0) > 0) {
                append(" (${rel.googleOutOfServiceCount} aver.)")
            }
        }
    }
}
