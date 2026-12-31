package com.dfdx047.bonfire.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SaveImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, t) in files) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun plan(game: SoulsGame, data: ByteArray, name: String = "x.zip", current: List<String> = emptyList()): Map<String, String> =
        SaveImport.plan(game, SaveImport.unpack(ByteArrayInputStream(data), name, tmp.newFolder()), current).mapValues { it.value.readText() }

    private val me = "B13EBABEBABEBABE"

    @Test fun ownBackupGoesBackAsItWas() = assertEquals(
        mapOf("$me/4E4D083A/00000001/DS/save" to "a"),
        plan(SoulsGame.DS1, zip(SaveImport.marker(SoulsGame.DS1) to "m", "$me/4E4D083A/00000001/DS/save" to "a")),
    )

    @Test fun backupOfAnotherGameIsRefused() {
        val e = assertThrows(SaveImport.NotASave::class.java) { plan(SoulsGame.DS1, zip(SaveImport.marker(SoulsGame.DS2) to "m", "a" to "a")) }
        assertTrue(e.message!!.contains("DARK SOULS", ignoreCase = true))
    }

    @Test fun foreignXboxSaveUsesTheProfileInUse() = assertEquals(
        mapOf("$me/465307E4/00000001/S/f" to "a"),
        plan(SoulsGame.DS2, zip("Content/E0000000000000AA/465307E4/00000001/S/f" to "a", "leia.txt" to "x"), current = listOf("$me/465307E4/00000001/S/f")),
    )

    @Test fun foreignXboxSaveWithoutAnyProfileAsksToOpenTheGame() {
        assertThrows(SaveImport.NotASave::class.java) { plan(SoulsGame.DS1, zip("4E4D083A/00000001/f" to "a")) }
    }

    @Test fun loosePcSaveIsAccepted() = assertEquals(
        mapOf("NBGI/DarkSouls/DRAKS0005.sl2" to "BND4xx"), plan(SoulsGame.DS1_PC, "BND4xx".toByteArray(), "DRAKS0005.sl2"),
    )

    @Test fun pcFileThatIsNotASaveIsRefused() {
        assertThrows(SaveImport.NotASave::class.java) { plan(SoulsGame.DS1_PC, "nada".toByteArray(), "DRAKS0005.sl2") }
        assertThrows(SaveImport.NotASave::class.java) { plan(SoulsGame.DS1_PC, zip("foto.png" to "x")) }
    }

    @Test fun ds3SaveOfAnotherRegionGoesToTheOneInUse() = assertEquals(
        mapOf("savedata/1/CUSA03388/DS30000/userdata0001" to "a", "savedata/1/CUSA03388/DS30000.sce_sys/param.bin" to "p"),
        plan(SoulsGame.DS3, zip("CUSA07439/DS30000/userdata0001" to "a", "CUSA07439/DS30000.sce_sys/param.bin" to "p"),
            current = listOf("savedata/1/CUSA03388/DS30000/userdata0000")),
    )

    @Test fun looseDs3FilesFillTheFirstSlot() = assertEquals(
        mapOf("savedata/1/CUSA03388/DS30000/userdata0002" to "a"),
        plan(SoulsGame.DS3, zip("userdata0002" to "a"), current = listOf("savedata/1/CUSA03388/DS30000/userdata0000")),
    )

    @Test fun pathsThatLeaveTheFolderAreDropped() {
        val dir = tmp.newFolder("alvo")
        val files = SaveImport.unpack(ByteArrayInputStream(zip("../fora" to "x", "a/b" to "y")), "x.zip", dir)
        assertEquals(setOf("a/b"), files.keys)
        assertTrue(!java.io.File(dir.parentFile, "fora").exists())
    }
}
