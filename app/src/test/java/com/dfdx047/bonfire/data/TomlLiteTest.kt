// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TomlLiteTest {
    @Test
    fun mergeWrite_deduplicatesRootKeysAndInsertsBeforeSections() {
        val f = File.createTempFile("bonfire-toml-test", ".toml")
        try {
            f.writeText(
                """
                gpu_plugin = "xenos"
                draw_resolution_scale_x = 1
                gpu_plugin = "xenos"
                [custom]
                foo = 1
                foo = 2
                """.trimIndent() + "\n",
            )
            TomlLite.mergeWrite(
                f,
                linkedMapOf(
                    "gpu_plugin" to "xenos",
                    "draw_resolution_scale_x" to 2,
                    "new_root_key" to true,
                ),
            )
            val lines = f.readLines()
            assertEquals(1, lines.count { it.startsWith("gpu_plugin =") })
            assertEquals(1, lines.count { it.startsWith("foo =") })
            val newIdx = lines.indexOfFirst { it.startsWith("new_root_key =") }
            val secIdx = lines.indexOfFirst { it.trim() == "[custom]" }
            assertTrue("new_root_key deve ficar antes da secao [custom]", newIdx in 0 until secIdx)
        } finally {
            f.delete()
        }
    }

    @Test
    fun writeAtomically_neverExposesPartialFileAndLeavesNoTemporaries() {
        val dir = java.nio.file.Files.createTempDirectory("toml").toFile()
        val file = java.io.File(dir, "ds1.toml")
        val sizes = setOf(40_000, 80_000)
        TomlLite.writeAtomically(file, "a".repeat(40_000))
        val writer = Thread {
            repeat(200) { TomlLite.writeAtomically(file, "b".repeat(if (it % 2 == 0) 80_000 else 40_000)) }
        }.apply { start() }
        while (writer.isAlive) org.junit.Assert.assertTrue(file.readText().length in sizes)
        org.junit.Assert.assertEquals(listOf("ds1.toml"), dir.list()!!.toList())
        dir.deleteRecursively()
    }
}
