// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Ds3PkgExtractorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun buildMinimalSfo(entries: Map<String, String>): ByteArray {
        val keys = ByteArrayOutputStream()
        val data = ByteArrayOutputStream()
        val keyOffsets = IntArray(entries.size)
        val dataOffsets = IntArray(entries.size)
        val dataLens = IntArray(entries.size)
        var idx = 0
        for ((k, v) in entries) {
            keyOffsets[idx] = keys.size()
            keys.write(k.toByteArray(Charsets.US_ASCII))
            keys.write(0)
            dataOffsets[idx] = data.size()
            val vb = v.toByteArray(Charsets.UTF_8)
            data.write(vb)
            data.write(0)
            dataLens[idx] = vb.size + 1
            idx++
        }
        val keyTableStart = 20 + entries.size * 16
        val keyBytes = keys.toByteArray()
        val dataTableStart = ((keyTableStart + keyBytes.size + 3) / 4) * 4
        val dataBytes = data.toByteArray()
        val out = ByteBuffer.allocate(dataTableStart + dataBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        out.put(0); out.put('P'.code.toByte()); out.put('S'.code.toByte()); out.put('F'.code.toByte())
        out.putInt(0x00000101)
        out.putInt(keyTableStart)
        out.putInt(dataTableStart)
        out.putInt(entries.size)
        for (i in 0 until entries.size) {
            out.putShort(keyOffsets[i].toShort())
            out.putShort(0x0204.toShort()) // UTF-8
            out.putInt(dataLens[i])
            out.putInt(dataLens[i])
            out.putInt(dataOffsets[i])
        }
        out.position(keyTableStart)
        out.put(keyBytes)
        out.position(dataTableStart)
        out.put(dataBytes)
        return out.array()
    }

    private fun buildSyntheticPkg(
        contentId: String,
        sfoEntries: Map<String, String>,
        declaredSizeOverride: Long? = null,
    ): File {
        val sfo = buildMinimalSfo(sfoEntries)
        val tableOffset = 0x500
        val sfoOffset = 0x600
        val totalSize = sfoOffset + sfo.size
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
        buf.put(0x7f.toByte()); buf.put('C'.code.toByte()); buf.put('N'.code.toByte()); buf.put('T'.code.toByte())
        buf.putInt(0x10, 1) // entry_count = 1
        buf.putInt(0x18, tableOffset)
        val cidBytes = contentId.toByteArray(Charsets.ISO_8859_1)
        buf.position(0x40)
        buf.put(cidBytes, 0, minOf(cidBytes.size, 0x24))
        buf.putLong(0x430, declaredSizeOverride ?: totalSize.toLong())
        // Entry table: param.sfo (id=0x1000)
        buf.putInt(tableOffset, 0x1000)
        buf.putInt(tableOffset + 16, sfoOffset)
        buf.putInt(tableOffset + 20, sfo.size)
        buf.position(sfoOffset)
        buf.put(sfo)
        val f = tmp.newFile("ds3_test.pkg")
        f.writeBytes(buf.array())
        return f
    }

    @Test
    fun inspectPkgParsesValidDs3BasePkg() {
        val pkg = buildSyntheticPkg(
            contentId = "EP0700-CUSA07439_00-DARKSOULS3BST000",
            sfoEntries = mapOf(
                "TITLE_ID" to "CUSA07439",
                "CATEGORY" to "gd",
                "APP_VER" to "01.00",
                "TITLE" to "DARK SOULS III",
            ),
        )
        val info = Ds3PkgExtractor.inspectPkg(pkg)
        assertEquals("CUSA07439", info.titleId)
        assertEquals("gd", info.category)
        assertEquals("01.00", info.appVer)
        assertTrue(info.isBaseGame)
        assertTrue(info.isDs3Title)
        assertFalse(info.isUpdate)
    }

    @Test
    fun inspectPkgRejectsNonPkgFile() {
        val f = tmp.newFile("not_a_pkg.bin")
        f.writeBytes(ByteArray(0x500) { 0x41 })
        var failed = false
        try {
            Ds3PkgExtractor.inspectPkg(f)
        } catch (_: Ds3PkgExtractor.PkgProblem) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun inspectPkgRejectsTruncatedPkg() {
        val pkg = buildSyntheticPkg(
            contentId = "EP0700-CUSA07439_00-DARKSOULS3BST000",
            sfoEntries = mapOf("TITLE_ID" to "CUSA07439", "CATEGORY" to "gd"),
            declaredSizeOverride = 10_000_000L,
        )
        var failed = false
        try {
            Ds3PkgExtractor.inspectPkg(pkg)
        } catch (e: Ds3PkgExtractor.PkgProblem) {
            failed = e.message?.contains("incompleto", ignoreCase = true) == true
        }
        assertTrue(failed)
    }

    @Test
    fun parseProgressLineExtractsBytesDoneAndTotal() {
        assertEquals(1024L to 4096L, Ds3PkgExtractor.parseProgressLine("Progress-bytes: 1024 4096"))
        assertNull(Ds3PkgExtractor.parseProgressLine("Extracting something else"))
    }

    @Test
    fun docIdToPathMapsPrimaryAndExternalStorage() {
        assertEquals(
            "/storage/emulated/0/Download/ds3.pkg",
            Ds3PkgExtractor.docIdToPath("primary:Download/ds3.pkg", "/storage/emulated/0"),
        )
        assertEquals(
            "/storage/ABCD-1234/DS3/game.pkg",
            Ds3PkgExtractor.docIdToPath("ABCD-1234:DS3/game.pkg", "/storage/emulated/0"),
        )
        assertNotNull(Ds3PkgExtractor.docIdToPath("raw:/sdcard/ds3.pkg", "/storage/emulated/0"))
    }

    @Test
    fun onlyVersionsWithNativeCodeAndDlcPassTheVersionCheck() {
        val ok = Ds3PkgExtractor.VersionFit.OK
        assertEquals(ok, Ds3PkgExtractor.versionFit("gd", "01.00"))
        assertEquals(ok, Ds3PkgExtractor.versionFit("ac", "01.05"))
        assertEquals(ok, Ds3PkgExtractor.versionFit(null, null))
        assertEquals(ok, Ds3PkgExtractor.versionFit("gp", "01.03"))
        assertEquals(Ds3PkgExtractor.VersionFit.UPDATE, Ds3PkgExtractor.versionFit("gp", "01.15"))
        assertEquals(Ds3PkgExtractor.VersionFit.UPDATE, Ds3PkgExtractor.versionFit("gp", null))
        assertEquals(Ds3PkgExtractor.VersionFit.OTHER_VERSION, Ds3PkgExtractor.versionFit("gd", "01.15"))
    }
}
