package com.dfdx047.bonfire.ds3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class Ds3OverlayTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun put(root: File, path: String, text: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun layers(): Triple<File, File, File> {
        val base = tmp.newFolder("CUSA07439"); val update = tmp.newFolder("CUSA07439-update"); val pt = tmp.newFolder("ptbr")
        put(base, "eboot.bin", "1.00"); put(base, "dvdroot_ps4/msg/engus/item.dcx", "en"); put(base, "dvdroot_ps4/map/m10.bnd", "mapa")
        put(base, "dvdroot_ps4/msg/engus/menu.dcx", "en menu"); put(base, "sce_sys/param.sfo", "base")
        put(update, "eboot.bin", "1.03"); put(update, "DVDROOT_PS4/novo.bnd", "novo"); put(update, "sce_sys/param.sfo", "update")
        put(pt, "dvdroot_ps4/msg/engus/item.dcx", "pt"); put(pt, Ds3Translation.STAMP, "x")
        return Triple(base, update, pt)
    }

    @Test fun camadaDeCimaVenceEOResto_vemDaBase() {
        val (base, update, pt) = layers()
        val out = File(tmp.root, "app0/CUSA07439")
        Ds3Overlay.link(out, listOf(base, update, pt))
        assertEquals("1.03", File(out, "eboot.bin").readText())
        assertEquals("pt", File(out, "dvdroot_ps4/msg/engus/item.dcx").readText())
        assertEquals("en menu", File(out, "dvdroot_ps4/msg/engus/menu.dcx").readText())
        assertEquals("novo", File(out, "dvdroot_ps4/novo.bnd").readText())
        assertTrue("pasta de uma camada so vira um atalho", Files.isSymbolicLink(File(out, "dvdroot_ps4/map").toPath()))
        assertFalse(File(out, Ds3Translation.STAMP).exists())
    }

    @Test fun apagarOsAtalhosNaoTocaNoDump() {
        val (base, update, pt) = layers()
        val out = File(tmp.root, "app0")
        Ds3Overlay.link(File(out, "CUSA07439"), listOf(base, update, pt))
        Ds3Overlay.deleteLinks(out)
        assertFalse(out.exists())
        assertEquals("mapa", File(base, "dvdroot_ps4/map/m10.bnd").readText())
        assertEquals("1.03", File(update, "eboot.bin").readText())
    }

    @Test fun pastaDoJogoIgnoraAAtualizacaoAoLado() {
        layers()
        assertEquals(File(tmp.root, "CUSA07439").path, Ds3Runtime.findGameDir(tmp.root.path + "/"))
        assertEquals(File(tmp.root, "CUSA07439").path, Ds3Runtime.findGameDir(File(tmp.root, "CUSA07439").path))
        assertEquals("/nao/existe", Ds3Runtime.findGameDir("/nao/existe/"))
        assertEquals("", Ds3Runtime.findGameDir("  "))
    }
}
