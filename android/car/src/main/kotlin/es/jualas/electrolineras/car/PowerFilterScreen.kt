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
 * Selector de tipo de cargador por potencia, superficie y horario 24/7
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
            "Solo 24/7 (sin supermercados) · Activado"
        } else {
            "Solo 24/7 (sin supermercados) · Desactivado"
        }
        listBuilder.addItem(
            Row.Builder()
                .setTitle(toggleLabel)
                .addText("Útil en domingos, festivos o de noche (evita Consum, Lidl, Mercadona…)")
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
    PowerPreset.TRIP_100 -> "Ultrarrápidos (≥100 kW)"
    PowerPreset.FAST_50 -> "Rápidos DC (≥50 kW)"
    PowerPreset.ALL -> "Todos los cargadores"
    PowerPreset.SLOW_SURFACE -> "Lentos superficie (≤22 kW)"
    PowerPreset.SLOW_AC -> "Lentos con parking (≤22 kW)"
}

private fun PowerPreset.carSubtitle(): String = when (this) {
    PowerPreset.TRIP_100 -> "Recomendado para viaje y autovía"
    PowerPreset.FAST_50 -> "Carga rápida en ruta o ciudad"
    PowerPreset.ALL -> "Muestra carga rápida DC y lenta AC"
    PowerPreset.SLOW_SURFACE -> "Solo calle/exterior · sin parking cerrado ni hotel"
    PowerPreset.SLOW_AC -> "Incluye parkings subterráneos y hoteles"
}
