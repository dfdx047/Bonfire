// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import java.io.File
import java.io.FileOutputStream

/**
 * A fila de eventos do controle do runtime do DS3 (runtime_pad.c, BB_PAD_QUEUE; padrao android-pad.queue ao lado do
 * android-pad.state). Uma linha por evento, "<seq> press|hold <botoes...> <N>" ou "<seq> wait <N>", com N em leituras
 * do controle pelo jogo (uma por quadro). Ao fim de cada evento o runtime anota "<seq> done" em <fila>.done.
 * Os eventos somam ao estado do arquivo do controle (Ds3Pad).
 */
class Ds3PadQueue(private val file: File) {
    private val done = File(file.path + ".done")
    private var n = 0

    /** Acrescenta os eventos e espera o ultimo terminar (ou timeoutMs). true se terminou. */
    fun run(timeoutMs: Long, vararg events: String): Boolean {
        if (events.isEmpty()) return true
        val tag = "bq${System.currentTimeMillis() % 1_000_000}_${n++}"
        val text = StringBuilder()
        events.forEachIndexed { i, e -> text.append(tag).append('_').append(i).append(' ').append(e).append('\n') }
        val last = "${tag}_${events.size - 1} done"
        runCatching { FileOutputStream(file, true).use { it.write(text.toString().toByteArray(Charsets.US_ASCII)) } }
            .onFailure { return false }
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (runCatching { done.readText().contains(last) }.getOrDefault(false)) return true
            Thread.sleep(50)
        }
        return false
    }
}
