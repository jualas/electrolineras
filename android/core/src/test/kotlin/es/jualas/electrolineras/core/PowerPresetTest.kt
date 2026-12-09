package es.jualas.electrolineras.core

import es.jualas.electrolineras.core.data.remote.ElectrolinerasApiClient
import es.jualas.electrolineras.core.domain.model.PowerPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPresetTest {

    @Test
    fun allPresetHasNoPowerLimitsAndIsDefault() {
        assertNull(PowerPreset.ALL.minKw)
        assertNull(PowerPreset.ALL.maxKw)
        assertEquals(PowerPreset.ALL, PowerPreset.fromId(null))
        assertEquals(PowerPreset.ALL, PowerPreset.fromId("desconocido"))
        assertEquals(PowerPreset.SLOW_AC, PowerPreset.fromId("slow"))
    }

    @Test
    fun allPresetDoesNotRestrictToPublicOpenAccess() {
        val all = PowerPreset.ALL
        assertFalse(ElectrolinerasApiClient.publicOpenOnlyFor(all.minKw, all.maxKw, all.excludeParking))
        val fast = PowerPreset.FAST_50
        assertTrue(ElectrolinerasApiClient.publicOpenOnlyFor(fast.minKw, fast.maxKw, fast.excludeParking))
        val slow = PowerPreset.SLOW_AC
        assertFalse(ElectrolinerasApiClient.publicOpenOnlyFor(slow.minKw, slow.maxKw, slow.excludeParking))
    }

    @Test
    fun carCycleVisitsEveryPreset() {
        val seen = generateSequence(PowerPreset.ALL) { it.nextForCar() }.take(PowerPreset.entries.size).toSet()
        assertEquals(PowerPreset.entries.toSet(), seen)
    }
}
