package es.jualas.electrolineras.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import es.jualas.electrolineras.core.domain.model.PowerPreset

/**
 * Selector de tipo de cargador por potencia, superficie y exclusión de horario comercial
 * para Android Auto y Android Automotive OS.
 */
class PowerFilterScreen(
    carContext: CarContext,
    private val currentPreset: PowerPreset,
    private val excludeCommercialHours: Boolean,
    private val onSelectPreset: (PowerPreset) -> Unit,
    private val onToggleCommercialHours: (Boolean) -> Unit,
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()
        PowerPreset.entries.forEach { preset ->
            val selectedTag = if (preset == currentPreset) " · Activo" else ""
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("${preset.carTitle()}$selectedTag")
                    .addText(preset.carSubtitle())
                    .setOnClickListener {
                        onSelectPreset(preset)
                        screenManager.pop()
                    }
                    .build(),
            )
        }
        val toggleLabel = if (excludeCommercialHours) {
            "Evitar horario comercial · Activado"
        } else {
            "Evitar horario comercial · Desactivado"
        }
        listBuilder.addItem(
            Row.Builder()
                .setTitle(toggleLabel)
                .addText("Oculta supermercados y comercios (deja autovía, gasolineras y calle)")
                .setOnClickListener {
                    onToggleCommercialHours(!excludeCommercialHours)
                    screenManager.pop()
                }
                .build(),
        )
        return ListTemplate.Builder()
            .setTitle("Potencia y acceso")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

private fun PowerPreset.carTitle(): String = when (this) {
    PowerPreset.ALL -> "Todos los cargadores"
    PowerPreset.TRIP_150 -> "Viaje carretera (≥150 kW)"
    PowerPreset.BACKUP_100 -> "Alternativos / emergencia (≥100 kW)"
    PowerPreset.FAST_50 -> "Rápidos DC (≥50 kW)"
    PowerPreset.SLOW_SURFACE -> "Lentos superficie (≤22 kW)"
    PowerPreset.SLOW_AC -> "Lentos con parking (≤22 kW)"
}

private fun PowerPreset.carSubtitle(): String = when (this) {
    PowerPreset.ALL -> "Sin filtro de potencia · incluye parkings y centros comerciales"
    PowerPreset.TRIP_150 -> "Carga ultrarrápida recomendada para viajes largos"
    PowerPreset.BACKUP_100 -> "Plan alternativo o emergencia en carretera"
    PowerPreset.FAST_50 -> "Carga media DC en ciudad o zonas sin ultrarrápidos"
    PowerPreset.SLOW_SURFACE -> "Solo calle/exterior · sin parking cerrado ni hotel"
    PowerPreset.SLOW_AC -> "Incluye parkings subterráneos y hoteles"
}
