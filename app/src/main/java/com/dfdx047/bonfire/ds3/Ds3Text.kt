package com.dfdx047.bonfire.ds3

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Le e regrava os textos do DS3 (DCX zlib > BND4 > FMG v2, UTF-16LE). So troca textos: ids, grupos, nomes e cabecalhos ficam
 * como estao no arquivo do jogador.
 */
internal object Ds3Text {
    class Format(message: String) : Exception(message)

    /** Chave de um texto original: FNV-1a de 64 bits sobre as unidades UTF-16. O original nunca vai no APK. */
    fun key(s: String): Long {
        var h = -3750763034362895579L // 0xcbf29ce484222325
        for (c in s) {
            h = (h xor (c.code and 0xff).toLong()) * 0x100000001b3L
            h = (h xor (c.code ushr 8).toLong()) * 0x100000001b3L
        }
        return h
    }

    /** Aplica [translate] a cada texto de um .msgbnd.dcx; devolve o arquivo novo e quantos textos mudaram. */
    fun rewrite(dcx: ByteArray, translate: (String) -> String?): Pair<ByteArray, Int> {
        var changed = 0
        val bnd = undcx(dcx)
        val out = rewriteBnd(bnd) { fmg ->
            rewriteFmg(fmg) { s -> translate(s)?.also { if (it != s) changed++ } }
        }
        return redcx(dcx, out) to changed
    }

    private fun find(b: ByteArray, tag: String, limit: Int = 0x80): Int {
        val t = tag.toByteArray(Charsets.US_ASCII)
        for (i in 0..minOf(limit, b.size - 4)) if ((0 until 4).all { b[i + it] == t.getOrElse(it) { 0 } }) return i
        throw Format("DCX sem $tag")
    }

    private fun dataStart(b: ByteArray): Int {
        val be = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN)
        val dca = find(b, "DCA")
        return dca + be.getInt(dca + 4)
    }

    fun undcx(b: ByteArray): ByteArray {
        if (b.size < 0x50 || String(b, 0, 3, Charsets.US_ASCII) != "DCX") throw Format("nao e DCX")
        if (String(b, find(b, "DCP") + 4, 4, Charsets.US_ASCII) != "DFLT") throw Format("compressao nao suportada")
        val size = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).getInt(find(b, "DCS") + 4)
        if (size !in 1..(256 shl 20)) throw Format("tamanho invalido")
        val start = dataStart(b)
        val out = ByteArray(size)
        val inf = Inflater()
        try {
            inf.setInput(b, start, b.size - start)
            var n = 0
            while (n < size) {
                val got = inf.inflate(out, n, size - n)
                if (got == 0) throw Format("DCX cortado")
                n += got
            }
        } finally {
            inf.end()
        }
        return out
    }

    private fun redcx(original: ByteArray, data: ByteArray): ByteArray {
        val start = dataStart(original)
        val packed = ByteArrayOutputStream(data.size / 4)
        val def = Deflater(Deflater.BEST_COMPRESSION)
        try {
            def.setInput(data); def.finish()
            val buf = ByteArray(1 shl 16)
            while (!def.finished()) packed.write(buf, 0, def.deflate(buf))
        } finally {
            def.end()
        }
        val body = packed.toByteArray()
        val head = original.copyOf(start)
        val dcs = find(original, "DCS")
        ByteBuffer.wrap(head).order(ByteOrder.BIG_ENDIAN).putInt(dcs + 4, data.size).putInt(dcs + 8, body.size)
        return head + body
    }

    private fun rewriteBnd(b: ByteArray, file: (ByteArray) -> ByteArray): ByteArray {
        val le = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        if (b.size < 0x40 || String(b, 0, 4, Charsets.US_ASCII) != "BND4") throw Format("nao e BND4")
        val count = le.getInt(0x0C)
        val entry = le.getLong(0x20).toInt()
        if (count !in 1..4096 || entry != 0x24 || 0x40 + count * entry > b.size) throw Format("BND4 com outro formato")
        val first = (0 until count).minOf { le.getInt(0x40 + it * entry + 24) }
        val out = ByteArrayOutputStream(b.size + b.size / 4)
        out.write(b, 0, first)
        val head = ByteBuffer.allocate(first).order(ByteOrder.LITTLE_ENDIAN).also { it.put(b, 0, first) }
        for (i in 0 until count) {
            val at = 0x40 + i * entry
            val size = le.getLong(at + 8); val raw = le.getLong(at + 16); val offset = le.getInt(at + 24)
            if (size != raw || offset < first || offset + size > b.size) throw Format("arquivo $i do BND4 fora do lugar")
            val data = file(b.copyOfRange(offset, offset + size.toInt()))
            while (out.size() % 16 != 0) out.write(0)
            head.putLong(at + 8, data.size.toLong()).putLong(at + 16, data.size.toLong()).putInt(at + 24, out.size())
            out.write(data)
        }
        val whole = out.toByteArray()
        head.array().copyInto(whole)
        return whole
    }

    fun rewriteFmg(b: ByteArray, translate: (String) -> String?): ByteArray {
        val le = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        if (b.size < 0x28 || b[2].toInt() != 2) throw Format("FMG de outra versao")
        val count = le.getInt(0x10)
        val table = le.getLong(0x18).toInt()
        if (count < 0 || table < 0x28 || table + count.toLong() * 8 > b.size) throw Format("FMG fora do lugar")
        val strings = ByteArrayOutputStream(b.size)
        val offsets = ByteBuffer.allocate(count * 8).order(ByteOrder.LITTLE_ENDIAN)
        val base = table + count * 8
        for (i in 0 until count) {
            val at = le.getLong(table + i * 8).toInt()
            if (at == 0) { offsets.putLong(0L); continue }
            var end = at
            while (true) {
                if (end + 1 >= b.size) throw Format("texto sem fim no FMG")
                if (b[end].toInt() == 0 && b[end + 1].toInt() == 0) break
                end += 2
            }
            val s = String(b, at, end - at, Charsets.UTF_16LE)
            offsets.putLong((base + strings.size()).toLong())
            strings.write((translate(s) ?: s).toByteArray(Charsets.UTF_16LE))
            strings.write(0); strings.write(0)
        }
        while (strings.size() % 4 != 0) strings.write(0)
        val out = b.copyOf(table) + offsets.array() + strings.toByteArray()
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, out.size)
        return out
    }

    /** Todos os textos de um .msgbnd.dcx (testes e diagnostico). */
    fun strings(dcx: ByteArray): List<String> = ArrayList<String>().also { list -> rewrite(dcx) { list += it; null } }
}
