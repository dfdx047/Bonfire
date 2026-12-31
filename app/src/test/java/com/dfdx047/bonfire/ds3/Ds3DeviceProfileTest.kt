package com.dfdx047.bonfire.ds3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ds3DeviceProfileTest {
    private fun adreno(n: Int, mem: Int) = Ds3Device("t", n, false, mem)

    @Test
    fun miA3IsRecognizedAndGetsItsOwnProfile() {
        assertEquals(610, Ds3Device.adrenoNumber("", "SM6125"))
        assertEquals(610, Ds3Device.adrenoNumber("Adreno610v1", ""))
        val d = adreno(610, 3601)
        assertEquals(Ds3Profile.ENTRY, Ds3Profile.forDevice(d))
        val c = Ds3Profile.ENTRY.apply(Ds3Config())
        assertEquals("off", c.upscalerInEffect(d))
        assertEquals(12, c.quality.size)
        val sh = c.bionicLocal(d, null, "/data/x/gmem")
        assertTrue(sh.contains("export BB_GUEST_MEMORY_DIR='/data/x/gmem'"))
        assertTrue(sh.contains("export BB_GC_BUDGET_MB=1024"))
    }

    @Test
    fun otherDevicesKeepTheirProfiles() {
        assertEquals(Ds3Profile.ENTRY, Ds3Profile.forDevice(adreno(619, 7500)))
        assertEquals(Ds3Profile.LOW, Ds3Profile.forDevice(adreno(650, 7500)))
        assertEquals(Ds3Profile.A8_1080P60, Ds3Profile.forDevice(adreno(830, 15000)))
        assertFalse(Ds3Config().bionicLocal(adreno(650, 7500), null, "/x").contains("BB_GUEST_MEMORY_DIR"))
    }

    @Test
    fun maliGuardOnlyGoesWithTheMaliLayer() {
        val d = adreno(650, 7500)
        assertFalse(Ds3Config().bionicLocal(d, null, null, "/g").contains("BONFIRE_MALI_GUARD_DIR"))
        assertTrue(Ds3Config().bionicLocal(d, "/l.so", null, "/g").contains("export BONFIRE_MALI_GUARD_DIR='/g'"))
    }
}
