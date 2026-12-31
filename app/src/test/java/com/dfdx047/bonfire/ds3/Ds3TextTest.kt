package com.dfdx047.bonfire.ds3

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Ds3TextTest {
    private fun fmg(vararg texts: String?): ByteArray {
        val table = 0x38
        val body = java.io.ByteArrayOutputStream()
        val offs = texts.map { t -> if (t == null) 0L else (table + texts.size * 8L + body.size()).also { body.write((t + "\u0000").toByteArray(Charsets.UTF_16LE)) } }
        while (body.size() % 4 != 0) body.write(0)
        val b = ByteBuffer.allocate(table + texts.size * 8 + body.size()).order(ByteOrder.LITTLE_ENDIAN)
        b.put(2, 2).putInt(4, b.capacity()).putInt(8, 1).putInt(0xC, 1).putInt(0x10, texts.size).putInt(0x14, 0xFF).putLong(0x18, table.toLong())
        b.putInt(0x28, 0).putInt(0x2C, 100).putInt(0x30, 100 + texts.size - 1)
        offs.forEachIndexed { i, o -> b.putLong(table + i * 8, o) }
        b.position(table + texts.size * 8); b.put(body.toByteArray())
        return b.array()
    }

    @Test fun textsWithoutTranslationKeepTheFileIdentical() {
        val f = fmg("Estus Flask", null, "", "Ring")
        assertArrayEquals(f, Ds3Text.rewriteFmg(f) { null })
    }

    @Test fun translatedTextIsReadBackAndEmptySlotsStayEmpty() {
        val f = Ds3Text.rewriteFmg(fmg("Estus Flask", null, "Ring")) { if (it == "Ring") "Anel do coração" else null }
        val seen = ArrayList<String>()
        Ds3Text.rewriteFmg(f) { seen += it; null }
        assertEquals(listOf("Estus Flask", "Anel do coração"), seen)
        assertEquals(f.size, ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(4))
    }

    @Test fun brokenFilesAreRefused() {
        assertThrows(Ds3Text.Format::class.java) { Ds3Text.rewriteFmg(ByteArray(8)) { null } }
        assertThrows(Ds3Text.Format::class.java) { Ds3Text.undcx(ByteArray(0x60)) }
    }

    /** Com o dump no computador: o arquivo real passa pela ida e volta sem perder nenhum texto. */
    @Test fun realFilesSurviveTheRoundTrip() {
        val dir = File(System.getProperty("user.dir"), "../build/lab/ds3/pkg/base/CUSA07439/dvdroot_ps4/msg/engus")
        for (name in listOf("menu_dlc2.msgbnd.dcx", "item_dlc2.msgbnd.dcx")) {
            val f = File(dir, name)
            assumeTrue(f.isFile)
            val before = Ds3Text.strings(f.readBytes())
            val (out, n) = Ds3Text.rewrite(f.readBytes()) { if (it.isBlank()) null else "$it ção" }
            val after = Ds3Text.strings(out)
            assertEquals(before.size, after.size)
            assertEquals(before.count { it.isNotBlank() }, n)
            assertEquals(before.map { if (it.isBlank()) it else "$it ção" }, after)
        }
    }
}
