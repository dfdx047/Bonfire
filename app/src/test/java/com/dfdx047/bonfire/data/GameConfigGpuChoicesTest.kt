package com.dfdx047.bonfire.data

import com.dfdx047.bonfire.data.GameConfig.GpuChoices
import org.junit.Assert.assertEquals
import org.junit.Test

class GameConfigGpuChoicesTest {
    private val stuck = mapOf(
        "dbz3_direct_resolve_texture" to "0",
        "dbz3_direct_resolve_skip_memory" to "false",
        "dbz3_rt_direct" to "false",
        "dbz3_spec_texture_signs" to "false",
        "dbz3_clear_to_1x" to "false",
    )

    @Test
    fun pcFramesWaitInLineUnlessTheCapIsAboveTheDisplay() {
        val c = GameConfig(pcVsync = false, pcUnlockFps = true, pcFpsCap = 60)
        assertEquals(true, c.pcQueuedPresent(60.0f))
        assertEquals(true, c.pcQueuedPresent(59.94f))
        assertEquals(true, c.copy(pcFpsCap = 120).pcQueuedPresent(120f))
        assertEquals(false, c.copy(pcFpsCap = 120).pcQueuedPresent(60f))
        assertEquals(false, c.copy(pcFpsCap = 0).pcQueuedPresent(60f))
        assertEquals(true, c.copy(pcFpsCap = 120, pcVsync = true).pcQueuedPresent(60f))
        assertEquals(true, c.copy(pcFpsCap = 120, pcUnlockFps = false).pcQueuedPresent(60f))
    }

    @Test
    fun recoversUserLeftWithEverythingOffBySafeMode() {
        assertEquals(GpuChoices(), GpuChoices.from(stuck + ("souls_safe_gpu" to "false")))
        assertEquals(GpuChoices(), GpuChoices.from(stuck + ("souls_safe_gpu" to "true")))
    }

    @Test
    fun keepsSingleOptionTurnedOffInOldFile() {
        val m = mapOf("souls_safe_gpu" to "false", "dbz3_rt_direct" to "false")
        assertEquals(GpuChoices(rtDirect = false), GpuChoices.from(m))
    }

    @Test
    fun deviceForcedValuesInOldFileAreNotUserChoices() {
        val m = mapOf("dbz3_render_into_texture" to "true", "dbz3_resolve_dedupe" to "true")
        assertEquals(GpuChoices(), GpuChoices.from(m))
    }

    @Test
    fun userKeysWinOverEffectiveValues() {
        val m = stuck + mapOf(
            "souls_safe_gpu" to "true",
            GameConfig.KEY_USER_PREFS to "1",
            "souls_user_direct_resolve" to "1",
            "souls_user_spec_shaders" to "false",
            "souls_user_post_lite" to "true",
        )
        assertEquals(GpuChoices(specShaders = false, postLite = true), GpuChoices.from(m))
    }

    @Test
    fun safeSessionChangesOnlyTheEffectiveValues() {
        val now = mapOf("dbz3_rt_direct" to true, "souls_user_rt_direct" to true, "souls_safe_gpu" to false, "souls_volume" to 80)
        val safe = mapOf("dbz3_rt_direct" to false, "souls_user_rt_direct" to true, "souls_safe_gpu" to true, "souls_volume" to 80)
        assertEquals(mapOf("dbz3_rt_direct" to "false"), GameConfig.safeModeDiff(now, safe))
    }
}
