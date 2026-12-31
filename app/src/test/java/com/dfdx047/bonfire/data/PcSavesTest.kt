package com.dfdx047.bonfire.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PcSavesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val name = "DRAKS0005.sl2"
    private fun put(root: File, rel: String, text: String) = File(root, rel).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun rootSaveMovesOnce() {
        val r = tmp.newFolder("ds1_pc")
        put(r, name, "jogador")
        assertEquals(1, PcSaves.migrate(r))
        assertEquals("jogador", File(PcSaves.dir(r), name).readText())
        assertFalse(File(r, name).exists())
        assertEquals(0, PcSaves.migrate(r))
    }

    @Test fun rootSaveWinsAndTheOtherIsKept() {
        val r = tmp.newFolder("ds1_pc")
        put(r, name, "jogador")
        put(r, "saves/NBGI/DarkSouls/$name", "importado")
        put(r, "saves_copias/$name.pasta-saves", "mais antigo")
        PcSaves.migrate(r)
        assertEquals("jogador", File(PcSaves.dir(r), name).readText())
        assertEquals("mais antigo", File(r, "saves_copias/$name.pasta-saves").readText())
        assertEquals("importado", File(r, "saves_copias/$name.pasta-saves-1").readText())
    }

    @Test fun removingTheGameKeepsSaveAndCopies() {
        val r = tmp.newFolder("ds1_pc")
        put(r, "DARKSOULS.exe", "exe")
        put(r, name, "jogador")
        put(r, "saves_copias/$name.ultimo", "copia")
        val hold = PcSaves.hold(r, File(tmp.root, "hold"))!!
        r.deleteRecursively()
        PcSaves.restore(hold, r)
        assertEquals("jogador", File(PcSaves.dir(r), name).readText())
        assertEquals("copia", File(r, "saves_copias/$name.ultimo").readText())
        assertFalse(File(r, "DARKSOULS.exe").exists())
        assertFalse(hold.exists())
    }

    @Test fun importedPackageDoesNotReplaceTheSave() {
        val r = tmp.newFolder("ds1_pc")
        put(r, name, "jogador")
        val hold = PcSaves.hold(r, File(tmp.root, "hold"))!!
        r.deleteRecursively()
        put(r, name, "do pacote")
        put(r, "saves/NBGI/DarkSouls/$name", "do pacote")
        PcSaves.restore(hold, r)
        PcSaves.migrate(r)
        assertEquals("jogador", File(PcSaves.dir(r), name).readText())
        assertTrue(PcSaves.skipOnImport(r, name))
        assertFalse(PcSaves.skipOnImport(r, "dvdbnd0.bdt"))
    }

    @Test fun nothingToHold() {
        val r = tmp.newFolder("ds1_pc")
        assertNull(PcSaves.hold(r, File(tmp.root, "hold")))
        assertFalse(PcSaves.skipOnImport(r, name))
    }
}
