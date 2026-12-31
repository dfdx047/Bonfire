package com.dfdx047.bonfire.drivers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimumGpuTest {
    @Test
    fun warnsBelowTheReadmeMinimum() {
        for (gpu in listOf("Mali-G52 MC2", "Mali-G52", "Mali-G76 MC4", "Mali-T860", "Adreno (TM) 512")) {
            assertTrue(gpu, MinimumGpu.below(gpu))
        }
    }

    @Test
    fun staysQuietOnSupportedAndUnknownGpus() {
        for (gpu in listOf(
            "Mali-G57 MC4", "Mali-G68 MC4", "Mali-G77", "Mali-G615 MC6", "Mali-G720-Immortalis MC12", "Mali-G310",
            "Adreno (TM) 610", "Adreno (TM) 650", "Adreno (TM) 830", "Adreno X1-85", "PowerVR B-Series BXM-8-256",
            "Samsung Xclipse 940", "",
        )) {
            assertFalse(gpu, MinimumGpu.below(gpu))
        }
    }

    @Test
    fun warnsAboutDs3OnlyWhereItWasMeasured() {
        for (gpu in listOf("Mali-G57 MC4", "Mali-G57", "Adreno (TM) 610")) assertTrue(gpu, MinimumGpu.tooSlowForDs3(gpu))
        for (gpu in listOf("Mali-G68 MC4", "Mali-G615 MC6", "Adreno (TM) 619", "Adreno (TM) 650", "Adreno (TM) 830", "", "PowerVR B-Series")) {
            assertFalse(gpu, MinimumGpu.tooSlowForDs3(gpu))
        }
    }
}
