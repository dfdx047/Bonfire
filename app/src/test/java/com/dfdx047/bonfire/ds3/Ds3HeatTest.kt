package com.dfdx047.bonfire.ds3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Ds3HeatTest {
    @Test
    fun capStepsDownOnlyToRatesTheScreenShowsEvenly() {
        assertEquals(40, Ds3Heat.fpsCap(1, 60, 120f))
        assertEquals(45, Ds3Heat.fpsCap(1, 60, 90f))
        assertEquals(30, Ds3Heat.fpsCap(1, 60, 60f))
        assertEquals(60, Ds3Heat.fpsCap(1, 0, 60f))
        assertEquals(30, Ds3Heat.fpsCap(1, 40, 120f))
        assertEquals(30, Ds3Heat.fpsCap(2, 0, 120f))
        assertEquals(0, Ds3Heat.fpsCap(3, 30, 60f))
        assertEquals(0, Ds3Heat.fpsCap(0, 60, 120f))
    }

    @Test
    fun fortyIsOfferedOnlyWhereItFits() {
        assertEquals(listOf(30, 60, 0), Ds3Heat.fpsChoices(listOf(60f), 30))
        assertEquals(listOf(30, 40, 60, 0), Ds3Heat.fpsChoices(listOf(60f, 120.00001f), 30))
        assertEquals(listOf(30, 40, 60, 0), Ds3Heat.fpsChoices(listOf(60f), 40))
    }

    @Test
    fun lastStepLowersQualityWithoutRaisingAnything() {
        val cfg = Ds3Config().withQuality(Ds3Config.Q_SSAO, 0)
        assertEquals(cfg, Ds3Heat.quality(2, cfg))
        val hot = Ds3Heat.quality(3, cfg)
        assertEquals(0, hot.q(Ds3Config.Q_SSAO))
        assertEquals(1, hot.q(Ds3Config.Q_SHADOW))
        assertEquals(cfg.scene, hot.scene)
    }

    @Test
    fun loadLogKeepsTheLowestMemory() {
        val free = ArrayDeque(listOf(2000L, 1500L, 300L, 900L))
        val lines = ArrayList<String>()
        val m = Ds3LoadMemory({ free.removeFirst() }, { lines += it })
        m.sample(null, 0)
        m.sample(false, 1000); m.sample(false, 2000); m.sample(false, 3000); m.sample(true, 6000)
        assertEquals("Carregamento: comecou com 2000 MB livres", lines.first())
        assertTrue(lines.any { it == "Carregamento: 300 MB livres" })
        assertEquals("Carregamento: 5 s, livres antes 2000 MB, minimo 300 MB, depois 900 MB", lines.last())
    }
}
