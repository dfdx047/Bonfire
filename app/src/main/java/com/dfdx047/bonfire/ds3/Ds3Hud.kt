// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Leitor do canal de estado do DS3 (DS3_HUD_FILE: 4096 bytes, seqlock; runtime_hud.c "The publisher" 0307 e o patch
 * do Bonfire patches/ds3/0001 que acrescenta "menu=<nivel>;"). Serve a troca automatica MENU <-> COMBATE dos
 * controles de toque: COMBATE com jogador no mundo (flags & 2) e nivel de menu 3 (nenhuma janela aberta).
 *
 * playControlState(): -1 sem dados (o jogo ainda nao publicou), 0 menu/tela de titulo/carregando, 1 jogando.
 */
class Ds3Hud(private val file: File) {
    private var map: MappedByteBuffer? = null
    private var lastTick = -1
    private var staleReads = 0

    @Volatile var lastBody: String = ""
        private set

    private fun mapped(): MappedByteBuffer? {
        map?.let { return it }
        if (!file.isFile || file.length() < 4096) return null
        return runCatching {
            RandomAccessFile(file, "r").use { f ->
                f.channel.map(FileChannel.MapMode.READ_ONLY, 0, 4096).also { it.order(ByteOrder.LITTLE_ENDIAN) }
            }
        }.getOrNull()?.also { map = it }
    }

    data class Snapshot(val tick: Int, val flags: Int, val body: String)

    fun read(): Snapshot? {
        val m = mapped() ?: return null
        repeat(4) {
            val s1 = m.getInt(8)
            if (s1 and 1 != 0) return@repeat
            if (m.getInt(0) != MAGIC) return null
            val tick = m.getInt(12)
            val flags = m.getInt(16)
            val len = m.getInt(36).coerceIn(0, 4096 - 64)
            val bytes = ByteArray(len)
            for (i in 0 until len) bytes[i] = m.get(64 + i)
            if (m.getInt(8) == s1) return Snapshot(tick, flags, String(bytes, Charsets.UTF_8))
        }
        return null
    }

    /** O nivel de menu do patch do Bonfire (3 = nenhuma janela aberta), ou null sem ele. */
    fun menuLevel(): Int? = read()?.let { field(it.body, "menu") }

    /** O jogador esta no mundo (flags & 2), ou null sem dados. */
    fun inWorld(): Boolean? = read()?.let { it.flags and 2 != 0 }

    fun playControlState(): Int {
        val s = read() ?: return -1
        // O publicador escreve 10x/s com jogador e 4x/s sem: um tick parado por ~2 s e jogo pausado/parado.
        if (s.tick == lastTick) { if (++staleReads > 40) return -1 } else { staleReads = 0; lastTick = s.tick }
        lastBody = s.body
        if (s.flags and 2 == 0) return 0
        val menu = field(s.body, "menu") ?: return 1 // runtime sem o patch do Bonfire: so o estado do jogador
        return if (menu == 3) 1 else 0
    }

    companion object {
        private const val MAGIC = 0x48335344

        fun field(body: String, key: String): Int? {
            val at = body.indexOf("$key=").takeIf { it == 0 || (it > 0 && body[it - 1] == ';') } ?: return null
            val end = body.indexOf(';', at).let { if (it < 0) body.length else it }
            return body.substring(at + key.length + 1, end).toIntOrNull()
        }
    }
}
