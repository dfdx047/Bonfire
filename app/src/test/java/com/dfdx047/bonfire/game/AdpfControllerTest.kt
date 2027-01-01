// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdpfControllerTest {
    @Test
    fun computesTargetBudgetForStandardFpsLimits() {
        assertEquals(33_333_333L, AdpfController.targetBudgetNs(30))
        assertEquals(25_000_000L, AdpfController.targetBudgetNs(40))
        assertEquals(16_666_666L, AdpfController.targetBudgetNs(60))
        // Unlimited (0) defaults to 60fps target budget
        assertEquals(16_666_666L, AdpfController.targetBudgetNs(0))
        // Clamped within [20, 120]
        assertEquals(50_000_000L, AdpfController.targetBudgetNs(10))
        assertEquals(8_333_333L, AdpfController.targetBudgetNs(240))
    }

    @Test
    fun identifiesPriorityEngineThreads() {
        assertTrue(AdpfController.isPriorityThreadName("SDLThread"))
        assertTrue(AdpfController.isPriorityThreadName("GPU Commands"))
        assertTrue(AdpfController.isPriorityThreadName("ds1-pc-main"))
        assertTrue(AdpfController.isPriorityThreadName("bbpresent"))
        assertTrue(AdpfController.isPriorityThreadName("dxvk-submit"))
        assertFalse(AdpfController.isPriorityThreadName("Binder:1234_2"))
        assertFalse(AdpfController.isPriorityThreadName("HeapTaskDaemon"))
    }

    @Test
    fun ranksFrameThreadsFirstAndExcludesPipelineCompilers() {
        assertEquals(0, AdpfController.threadRank("GPU Commands"))
        assertEquals(0, AdpfController.threadRank("HighGraphics"))
        assertEquals(0, AdpfController.threadRank("Main XThread"))
        assertEquals(0, AdpfController.threadRank("libbbprobe.so"))
        assertEquals(0, AdpfController.threadRank("shadPS4:GpuComm"))
        assertEquals(0, AdpfController.threadRank("bb:VkRecorder1"))
        assertEquals(1, AdpfController.threadRank("Audio Worker"))
        assertEquals(-1, AdpfController.threadRank("Vulkan Pipeline"))
        assertEquals(-1, AdpfController.threadRank("dxvk-shader-0"))
        assertEquals(null, AdpfController.threadRank("HeapTaskDaemon"))
        assertFalse(AdpfController.isPriorityThreadName("Vulkan Pipeline"))
    }
}
