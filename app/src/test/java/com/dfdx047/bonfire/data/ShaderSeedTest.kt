package com.dfdx047.bonfire.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ShaderSeedTest {
    private val code = ByteArray(16) { (it + 1).toByte() }

    private fun deflate(d: ByteArray): ByteArray {
        val z = Deflater().apply { setInput(d); finish() }
        val b = ByteArray(200)
        return b.copyOf(z.deflate(b))
    }

    private fun bnd4(entry: ByteArray): ByteArray {
        val packed = deflate(entry)
        val b = ByteBuffer.allocate(0x40 + 0x24 + packed.size)
        b.put("BND4".toByteArray()).putInt(12, 1)
        b.putInt(0x40 + 12, packed.size).putInt(0x40 + 20, entry.size).putInt(0x40 + 24, 0x64)
        b.position(0x64)
        b.put(packed)
        return b.array()
    }

    private fun recipe(vararg names: String): ByteArray {
        val o = ByteArrayOutputStream()
        fun le(n: Int, f: ByteBuffer.() -> Unit) = o.write(ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(f).array())
        o.write("BSD2".toByteArray())
        le(24) { putInt(names.size); putInt(names.size); putInt(1); putInt(3); putInt(0x30112620); putInt(1) }
        for (n in names) { le(2) { putShort(n.length.toShort()) }; o.write(n.toByteArray()) }
        for (i in names.indices) {
            le(20) { putLong(77L + i); putShort(i.toShort()); put(1); put(0); putInt(4); putShort(2); putShort(1) }
            le(6) { putShort(1); putInt(-1) }
        }
        o.write(byteArrayOf(9, 8, 7))
        return o.toByteArray()
    }

    @Test
    fun montaDoArquivoSoltoEDaEntradaComprimida() {
        val files = mapOf("a.fxo" to code, "b.bnd" to bnd4(code))
        val r = ShaderSeed.assemble(recipe("a.fxo", "b.bnd#0", "falta.fxo")) { path, at, size ->
            files[path]?.let { if (size < 0) it else it.copyOfRange(at.toInt(), at.toInt() + size) }
        }
        assertEquals(2, r.built)
        assertEquals(3, r.total)
        assertEquals(8 + 2 * (12 + 8), r.shaders.size)
        val patched = byteArrayOf(5, 6, 7, 8, -1, -1, -1, -1)
        assertArrayEquals(patched, r.shaders.copyOfRange(20, 28))
        assertArrayEquals(patched, r.shaders.copyOfRange(40, 48))
        assertEquals(2 or (1 shl 31), ByteBuffer.wrap(r.shaders).order(ByteOrder.LITTLE_ENDIAN).getInt(16))
        // Quantos pipelines, do comeco da lista, valem no driver da Arm.
        assertEquals(1, ByteBuffer.wrap(r.pipelines).order(ByteOrder.LITTLE_ENDIAN).getInt(4))
        assertArrayEquals(byteArrayOf(9, 8, 7), r.pipelines.copyOfRange(12, 15))
    }
}
