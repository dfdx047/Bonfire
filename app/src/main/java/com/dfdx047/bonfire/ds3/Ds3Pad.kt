// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.os.Handler
import android.os.HandlerThread
import android.view.KeyEvent
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * O controle do DS3: toque (GameOverlay via SoulsPad.PcSink) e controle fisico juntos num estado DualShock 4,
 * publicado no arquivo que o runtime le (BB_PAD_FILE, formato do PadBridge.java do DS3 Recomp):
 *   "cross circle ... lx=128 ly=128 rx=128 ry=128 l2=0 r2=0\n", eixos 0..255, escrito inteiro e renomeado.
 * Toque e controle fisico sao fontes separadas: um botao vale se qualquer uma o segura; nos eixos vence o que
 * estiver fora do centro (o toque primeiro).
 */
class Ds3Pad(private val state: File) {
    private val thread = HandlerThread("Ds3-pad").apply { start() }
    private val handler = Handler(thread.looper)
    private val touchKeys = HashSet<String>()
    private val padKeys = HashSet<String>()
    private val touchAxes = FloatArray(6)
    private val padAxes = FloatArray(6)
    /** Botoes apertados ha pouco: um toque rapido (aperta e solta antes da proxima escrita) ainda vale por
     *  MIN_PRESS_MS, senao o jogo, que le o arquivo uma vez por quadro, nunca o veria. */
    private val latched = HashMap<String, Long>()
    private var padHatX = 0
    private var padHatY = 0
    @Volatile private var scheduled = false
    private var last = ""

    init {
        touchAxes[4] = -1f; touchAxes[5] = -1f
        padAxes[4] = -1f; padAxes[5] = -1f
        publish()
    }

    // ---- toque (SoulsPad: keycodes do Android e eixos SDL 0..5, gatilhos -1..1)
    @Synchronized fun touchButton(keycode: Int, down: Boolean) {
        name(keycode)?.let { if (down) { touchKeys += it; latch(it) } else touchKeys -= it }
        schedule()
    }

    private fun latch(key: String) {
        latched[key] = android.os.SystemClock.uptimeMillis()
        handler.postDelayed({ publish() }, MIN_PRESS_MS + 5)
    }
    @Synchronized fun touchAxis(axis: Int, value: Float) { if (axis in 0..5) touchAxes[axis] = value; schedule() }

    // ---- controle fisico
    @Synchronized fun padButton(keycode: Int, down: Boolean): Boolean {
        val n = name(keycode) ?: return false
        if (down) { padKeys += n; latch(n) } else padKeys -= n
        schedule()
        return true
    }

    @Synchronized fun padMotion(lx: Float, ly: Float, rx: Float, ry: Float, lt: Float, rt: Float, hatX: Float, hatY: Float) {
        padAxes[0] = lx; padAxes[1] = ly; padAxes[2] = rx; padAxes[3] = ry
        padAxes[4] = lt * 2f - 1f; padAxes[5] = rt * 2f - 1f
        padHatX = if (hatX < -0.5f) -1 else if (hatX > 0.5f) 1 else 0
        padHatY = if (hatY < -0.5f) -1 else if (hatY > 0.5f) 1 else 0
        schedule()
    }

    @Synchronized fun reset() {
        touchKeys.clear(); padKeys.clear(); latched.clear()
        touchAxes.fill(0f); padAxes.fill(0f)
        touchAxes[4] = -1f; touchAxes[5] = -1f; padAxes[4] = -1f; padAxes[5] = -1f
        padHatX = 0; padHatY = 0
        schedule()
    }

    fun quit() { thread.quitSafely() }

    private fun schedule() {
        if (scheduled) return
        scheduled = true
        handler.post { scheduled = false; publish() }
    }

    private fun stick(i: Int): Int {
        val t = touchAxes[i]
        val p = padAxes[i]
        val v = if (abs(t) > 0.02f) t else if (abs(p) > DEAD) p else 0f
        return ((v.coerceIn(-1f, 1f) + 1f) * 127.5f).roundToInt().coerceIn(0, 255)
    }

    private fun trigger(i: Int): Int {
        val v = maxOf(touchAxes[i], padAxes[i])
        return (((v + 1f) * 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
    }

    private fun publish() {
        val text: String
        synchronized(this) {
            val keys = LinkedHashSet<String>()
            keys += touchKeys; keys += padKeys
            val now = android.os.SystemClock.uptimeMillis()
            latched.entries.removeAll { now - it.value >= MIN_PRESS_MS }
            keys += latched.keys
            if (padHatX < 0) keys += "left"; if (padHatX > 0) keys += "right"
            if (padHatY < 0) keys += "up"; if (padHatY > 0) keys += "down"
            val l2 = maxOf(trigger(4), if ("l2" in keys) 255 else 0)
            val r2 = maxOf(trigger(5), if ("r2" in keys) 255 else 0)
            keys -= "l2"; keys -= "r2"
            val sb = StringBuilder()
            for (k in keys) sb.append(k).append(' ')
            sb.append("lx=").append(stick(0)).append(" ly=").append(stick(1))
                .append(" rx=").append(stick(2)).append(" ry=").append(stick(3))
                .append(" l2=").append(l2).append(" r2=").append(r2).append('\n')
            text = sb.toString()
        }
        if (text == last) return
        last = text
        runCatching {
            state.parentFile?.mkdirs()
            val tmp = File(state.path + ".tmp")
            FileOutputStream(tmp).use { it.write(text.toByteArray(Charsets.US_ASCII)) }
            tmp.renameTo(state)
        }
    }

    companion object {
        private const val DEAD = 0.08f
        private const val MIN_PRESS_MS = 50L

        /** Keycode do Android -> botao do DualShock 4 (Xbox A=cruz, B=circulo, X=quadrado, Y=triangulo;
         *  BACK/SELECT = touchpad, START = options). */
        fun name(keycode: Int): String? = when (keycode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> "cross"
            KeyEvent.KEYCODE_BUTTON_B -> "circle"
            KeyEvent.KEYCODE_BUTTON_X -> "square"
            KeyEvent.KEYCODE_BUTTON_Y -> "triangle"
            KeyEvent.KEYCODE_BUTTON_L1 -> "l1"
            KeyEvent.KEYCODE_BUTTON_R1 -> "r1"
            KeyEvent.KEYCODE_BUTTON_L2 -> "l2"
            KeyEvent.KEYCODE_BUTTON_R2 -> "r2"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "l3"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "r3"
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> "options"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "touchpad"
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            else -> null
        }
    }
}
