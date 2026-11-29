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
 * Selector de tipo de cargador por potencia para Android Auto y Android Automotive OS.
 */
class PowerFilterScreen(
    carContext: CarContext,
    private val currentPreset: PowerPreset,
    private val onSelect: (PowerPreset) -> Unit,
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
                        onSelect(preset)
                        screenManager.pop()
                    }
                    .build(),
            )
        }
        return ListTemplate.Builder()
            .setTitle("Tipo de cargador (potencia)")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

private fun PowerPreset.carTitle(): String = when (this) {
    PowerPreset.TRIP_100 -> "Ultrarrápidos (≥100 kW)"
    PowerPreset.FAST_50 -> "Rápidos DC (≥50 kW)"
    PowerPreset.ALL -> "Todos los cargadores"
    PowerPreset.SLOW_AC -> "Lentos AC (≤22 kW)"
}

private fun PowerPreset.carSubtitle(): String = when (this) {
    PowerPreset.TRIP_100 -> "Recomendado para viaje y autovía"
    PowerPreset.FAST_50 -> "Carga rápida en ruta o ciudad"
    PowerPreset.ALL -> "Muestra carga rápida DC y lenta AC"
    PowerPreset.SLOW_AC -> "Carga en destino, hotel o parking"
}
