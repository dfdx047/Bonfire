// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

class ImportValidationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun readsTheXexEntryPoint() {
        val b = ByteBuffer.allocate(0x40).order(ByteOrder.BIG_ENDIAN)
        b.put("XEX2".toByteArray()).putInt(0x14, 2)
        b.putInt(0x18, 0x00010201).putInt(0x1C, 0x82000000.toInt()).putInt(0x20, 0x00010100).putInt(0x24, 0x826725E8.toInt())
        assertEquals(0x826725E8L, GameFiles.xexEntryPoint(b.array()))
        b.putInt(0x14, 1)
        assertNull(GameFiles.xexEntryPoint(b.array()))
        b.putInt(0x14, 60)
        assertNull(GameFiles.xexEntryPoint(b.array()))
        assertNull(GameFiles.xexEntryPoint(ByteArray(4)))
    }

    @Test
    fun detectsNonIsoFormats() {
        assertEquals(NonIsoFormat.ZIP, ImportValidator.detectNonIsoFormat(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertEquals(NonIsoFormat.SEVEN_Z, ImportValidator.detectNonIsoFormat(byteArrayOf('7'.code.toByte(), 'z'.code.toByte(), 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)))
        assertEquals(NonIsoFormat.RAR, ImportValidator.detectNonIsoFormat("Rar!\u001a\u0007".toByteArray()))
        assertEquals(NonIsoFormat.PS4_PKG, ImportValidator.detectNonIsoFormat(byteArrayOf(0x7F, 'C'.code.toByte(), 'N'.code.toByte(), 'T'.code.toByte())))
        assertEquals(NonIsoFormat.WIN_EXE, ImportValidator.detectNonIsoFormat("MZ\u0090\u0000".toByteArray()))
        assertEquals(NonIsoFormat.XBOX_STFS, ImportValidator.detectNonIsoFormat("CON \u0000\u0000".toByteArray()))
        assertNull(ImportValidator.detectNonIsoFormat(ByteArray(16)))
    }

    @Test
    fun resolvesPcRootPrefixAndRejectsRemastered() {
        assertEquals(
            "Dark Souls/DATA/",
            ImportValidator.resolvePcRootPrefix(
                listOf("Dark Souls/DATA/DARKSOULS.exe", "Dark Souls/DATA/dvdbnd0.bdt"),
            ),
        )
        assertEquals(
            "",
            ImportValidator.resolvePcRootPrefix(listOf("DARKSOULS.exe", "dvdbnd0.bdt")),
        )
        val remErr = runCatching {
            ImportValidator.resolvePcRootPrefix(listOf("DarkSoulsRemastered.exe", "dvdbnd0.bdt"))
        }.exceptionOrNull()
        assertEquals("REMASTERED_NOT_SUPPORTED", remErr?.message)

        val noBdtErr = runCatching {
            ImportValidator.resolvePcRootPrefix(listOf("DATA/DARKSOULS.exe"))
        }.exceptionOrNull()
        assertEquals("PC_NO_BDT", noBdtErr?.message)
    }

    @Test
    fun resolvesXboxRootPrefix() {
        assertEquals(
            "DS1/",
            ImportValidator.resolveXboxRootPrefix(listOf("DS1/default.xex", "DS1/dvdbnd0.bdt")),
        )
        val err = runCatching {
            ImportValidator.resolveXboxRootPrefix(listOf("default.xex"))
        }.exceptionOrNull()
        assertEquals("XBOX_INCOMPLETE", err?.message)
    }

    @Test
    fun flagsDs1ArchivesFromAnotherRevision() {
        val dir = tmp.newFolder("ds1swap")
        assertFalse(GameFiles.archivesSwapped(SoulsGame.DS1, dir))
        File(dir, "dvdbnd0.bhd5").writeBytes(ByteArray(94416))
        File(dir, "dvdbnd1.bhd5").writeBytes(ByteArray(1856))
        assertFalse(GameFiles.archivesSwapped(SoulsGame.DS1, dir))
        File(dir, "dvdbnd1.bhd5").writeBytes(ByteArray(1936))
        assertTrue(GameFiles.archivesSwapped(SoulsGame.DS1, dir))
        assertFalse(GameFiles.archivesSwapped(SoulsGame.DS2, dir))
    }

    @Test
    fun validatesPtbrPlatformEndiannessAndRejectsInstallers() {
        // 1. Instalador .exe
        val exeDir = tmp.newFolder("exe_pack")
        File(exeDir, "Traducao_Setup.exe").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
        val exeRes = ImportValidator.validatePtbrPackDirectory(SoulsGame.DS1_PC, exeDir)
        assertFalse(exeRes.ok)
        assertEquals(PtbrValidationError.INSTALLER_EXE, exeRes.error)

        // 2. Pacote Xbox (BHD5 big-endian / BND3 big-endian) no DS1 PC -> bloqueado
        val xboxDir = tmp.newFolder("xbox_pack")
        File(xboxDir, "msg/ENGLISH").mkdirs()
        File(xboxDir, "msg/ENGLISH/menu.msgbnd.dcx").writeBytes(makeFakeDcxBnd3(bigEndian = true))
        val xboxOnPc = ImportValidator.validatePtbrPackDirectory(SoulsGame.DS1_PC, xboxDir)
        assertFalse(xboxOnPc.ok)
        assertEquals(PtbrValidationError.XBOX_PACK_ON_PC, xboxOnPc.error)

        // Mesmo pacote Xbox no DS1 Xbox -> aceito
        val xboxOnXbox = ImportValidator.validatePtbrPackDirectory(SoulsGame.DS1, xboxDir)
        assertTrue(xboxOnXbox.ok)

        // 3. Pacote PC (BND3 little-endian) no DS1 Xbox -> bloqueado
        val pcDir = tmp.newFolder("pc_pack")
        File(pcDir, "msg/ENGLISH").mkdirs()
        File(pcDir, "msg/ENGLISH/menu.msgbnd.dcx").writeBytes(makeFakeDcxBnd3(bigEndian = false))
        val pcOnXbox = ImportValidator.validatePtbrPackDirectory(SoulsGame.DS1, pcDir)
        assertFalse(pcOnXbox.ok)
        assertEquals(PtbrValidationError.PC_PACK_ON_XBOX, pcOnXbox.error)

        // Mesmo pacote PC no DS1 PC -> aceito
        val pcOnPc = ImportValidator.validatePtbrPackDirectory(SoulsGame.DS1_PC, pcDir)
        assertTrue(pcOnPc.ok)

        // 4. Remastered no DS1 PC -> bloqueado
        val remDir = tmp.newFolder("rem_pack")
        File(remDir, "DarkSoulsRemastered_PTBR.txt").writeText("test")
        val remRes = ImportValidator.validatePtbrPackDirectory(SoulsGame.DS1_PC, remDir)
        assertFalse(remRes.ok)
        assertEquals(PtbrValidationError.REMASTERED_UNSUPPORTED, remRes.error)
    }

    @Test
    fun inspectsStfsTitleIdAndZipHeader() {
        val stfs = ByteArray(0x364)
        "PIRS".toByteArray(Charsets.US_ASCII).copyInto(stfs, 0)
        ByteBuffer.wrap(stfs, 0x360, 4).order(ByteOrder.BIG_ENDIAN).putInt(0x465307E4)
        assertEquals(0x465307E4L, ImportValidator.inspectStfsTitleId(stfs))
        assertFalse(ImportValidator.isZipHeader(stfs))
        assertTrue(ImportValidator.isZipHeader(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertNull(ImportValidator.inspectStfsTitleId(ByteArray(16)))
    }

    private fun makeFakeDcxBnd3(bigEndian: Boolean): ByteArray {
        val raw = ByteArray(0x30)
        raw[0] = 'B'.code.toByte(); raw[1] = 'N'.code.toByte(); raw[2] = 'D'.code.toByte(); raw[3] = '3'.code.toByte()
        raw[0x0D] = if (bigEndian) 1 else 0
        val def = Deflater(9)
        def.setInput(raw)
        def.finish()
        val zout = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!def.finished()) {
            val n = def.deflate(buf)
            if (n > 0) zout.write(buf, 0, n)
        }
        def.end()
        val z = zout.toByteArray()
        val hdr = ByteBuffer.allocate(0x4C).order(ByteOrder.BIG_ENDIAN)
        hdr.put("DCX\u0000".toByteArray(Charsets.US_ASCII))
        hdr.putInt(0x10000); hdr.putInt(0x18); hdr.putInt(0x24); hdr.putInt(0x24); hdr.putInt(0x2C)
        hdr.put("DCS\u0000".toByteArray(Charsets.US_ASCII))
        hdr.putInt(raw.size); hdr.putInt(z.size)
        hdr.put("DCP\u0000DFLT".toByteArray(Charsets.US_ASCII))
        hdr.putInt(0x20); hdr.putInt(0x09000000); hdr.putInt(0); hdr.putInt(0); hdr.putInt(0); hdr.putInt(0x00010100)
        hdr.put("DCA\u0000".toByteArray(Charsets.US_ASCII))
        hdr.putInt(8)
        return hdr.array() + z
    }
}
