package com.dfdx047.bonfire.drivers

import org.junit.Assert.assertEquals
import org.junit.Test

class PanvkEnvTest {
    @Test fun `so as Mali v9 desligam o AFBC do PanVK`() {
        for (gpu in listOf("Mali-G57", "Mali-G57 MC4", "Mali-G68", "Mali-G77 MC9", "Mali-G78")) {
            assertEquals(gpu, mapOf("PANVK_DEBUG" to "noafbc"), DriverRepository.panvkEnv(gpu))
        }
        for (gpu in listOf("Mali-G52 MC2", "Mali-G610", "Mali-G615 MC6", "Mali-G715", "Mali-G720", "Adreno (TM) 650", "")) {
            assertEquals(gpu, emptyMap<String, String>(), DriverRepository.panvkEnv(gpu))
        }
    }
}
