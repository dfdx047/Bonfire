package com.dfdx047.bonfire.ds3

import org.junit.Assert.assertEquals
import org.junit.Test

class Ds3FrameSizeTest {
    @Test fun maliComTelaMaiorEntrega1080p() {
        assertEquals(1920 to 1080, Ds3Runtime.frameSize(2712, 1220, mali = true))
        assertEquals(1920 to 1080, Ds3Runtime.frameSize(2400, 1080, mali = true))
        assertEquals(1920 to 1080, Ds3Runtime.frameSize(1920, 1080, mali = true))
    }

    @Test fun telaMenorEAdrenoFicamComoEstavam() {
        assertEquals(1600 to 720, Ds3Runtime.frameSize(1600, 720, mali = true))
        assertEquals(720 to 720, Ds3Runtime.frameSize(720, 720, mali = true))
        assertEquals(1560 to 1080, Ds3Runtime.frameSize(1560, 1080, mali = true))
        assertEquals(2712 to 1220, Ds3Runtime.frameSize(2712, 1220, mali = false))
    }
}
