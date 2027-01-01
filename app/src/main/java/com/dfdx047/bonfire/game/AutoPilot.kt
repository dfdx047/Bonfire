// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.dfdx047.bonfire.controls.PadInput
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import org.libsdl.app.SoulsPad
import java.io.File

/**
 * Controle do jogo pelo PC, so nos builds de debug (tools/bench.sh), para medir sempre nos
 * mesmos pontos sem ninguem a mexer no aparelho.
 *
 * Comando: adb shell am broadcast -a com.dfdx047.bonfire.CMD -p com.dfdx047.bonfire --es cmd "<cmd>"
 *  - "press BOTAO [ms]": carrega um botao do comando virtual durante ms (padrao 150).
 *    BOTAO: A B X Y LB RB LT RT BACK START L3 R3 UP DOWN LEFT RIGHT.
 *  - "axis N V MS": eixo N (0 LX, 1 LY, 2 RX, 3 RY; -1..1) em V durante MS ms, depois 0.
 *  - "cvar nome=valor": muda uma cvar ao vivo (nao grava no .toml).
 *  - "bench-start" / "bench-stop NOME": mede o intervalo entre frames; o resultado vai para
 *    logs/bench_NOME.txt (ms por frame, um por linha).
 */
class AutoPilot(
    private val activity: Activity,
    private val overlay: GameOverlay? = null,
) {
    private val main = Handler(Looper.getMainLooper())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val cmd = intent.getStringExtra("cmd")?.trim() ?: return
            AppLog.i("autopilot", "comando: $cmd")
            val parts = cmd.split(Regex("\\s+"))
            when (parts[0]) {
                "press" -> {
                    val input = parts.getOrNull(1)?.let { runCatching { PadInput.valueOf(it.uppercase()) }.getOrNull() }
                        ?: return
                    val ms = parts.getOrNull(2)?.toLongOrNull() ?: 150L
                    if (!SoulsPad.isAttached()) SoulsPad.attach()
                    send(input, true)
                    main.postDelayed({ send(input, false) }, ms)
                }
                "axis" -> {
                    val n = parts.getOrNull(1)?.toIntOrNull() ?: return
                    val v = parts.getOrNull(2)?.toFloatOrNull() ?: return
                    val ms = parts.getOrNull(3)?.toLongOrNull() ?: return
                    if (n !in 0..3) return
                    if (!SoulsPad.isAttached()) SoulsPad.attach()
                    SoulsPad.axis(n, v)
                    main.postDelayed({ SoulsPad.axis(n, 0f) }, ms)
                }
                "cvar" -> {
                    val kv = cmd.substringAfter(' ').split('=', limit = 2)
                    if (kv.size == 2) {
                        val ok = NativeGameState.setCvar(kv[0].trim(), kv[1].trim())
                        AppLog.i("autopilot", "cvar ${kv[0].trim()} = ${kv[1].trim()}: $ok")
                    }
                }
                // "pin MASCARA_HEX prefixo,prefixo": afinidade de threads (ex.: pin f0 GPU Commands,HighGraphics).
                "pin" -> {
                    val mask = parts.getOrNull(1)?.toLongOrNull(16) ?: return
                    val prefixes = cmd.substringAfter(' ').substringAfter(' ').trim()
                    val n = NativeGameState.pinThreads(mask, prefixes)
                    AppLog.i("autopilot", "pin ${parts[1]} [$prefixes]: $n threads")
                }
                "bench-start" -> NativeGameState.benchStart()
                "bench-stop" -> {
                    val name = parts.getOrNull(1) ?: "run"
                    val out = File(AppPaths.logsDir, "bench_$name.txt")
                    val n = NativeGameState.benchStop(out.absolutePath)
                    AppLog.i("autopilot", "bench $name: $n frames em ${out.name}")
                }
                // "memdump HEX_ADDR HEX_SIZE NOME": despeja trecho da memoria virtual do Xbox 360 em logs/mem_NOME.bin
                "memdump" -> {
                    val addr = parts.getOrNull(1)?.removePrefix("0x")?.toLongOrNull(16) ?: return
                    val size = parts.getOrNull(2)?.removePrefix("0x")?.toIntOrNull(16) ?: return
                    val name = parts.getOrNull(3) ?: "dump"
                    val out = File(AppPaths.logsDir, "mem_$name.bin")
                    val n = NativeGameState.dumpGuestMem(addr, size, out.absolutePath)
                    AppLog.i("autopilot", "memdump 0x${addr.toString(16)}+$size -> ${out.name}: $n bytes")
                }
                // "gstate [1|2]": grava o estado nativo detectado (COMB/MENU + ponteiros) no log
                "gstate" -> {
                    val gid = parts.getOrNull(1)?.toIntOrNull() ?: 1
                    val info = NativeGameState.debugGameState(gid)
                    AppLog.i("autopilot", "gstate: $info")
                }
                // "menu [open|close|graphics|controls|session]": abre/fecha o menu lateral in-game
                "menu" -> {
                    val arg = parts.getOrNull(1)?.lowercase()
                    main.post {
                        when (arg) {
                            "open" -> overlay?.openSideMenu(fromGamepad = true)
                            "close" -> overlay?.closeSideMenu()
                            "graphics", "gfx" -> overlay?.selectMenuTab(InGameTab.GRAPHICS)
                            "controls", "ctl" -> overlay?.selectMenuTab(InGameTab.CONTROLS)
                            "session", "ses" -> overlay?.selectMenuTab(InGameTab.SESSION)
                            else -> overlay?.toggleMenu(fromGamepad = true)
                        }
                    }
                }
                // "ach [id]": dispara notificacao flutuante + som de conquista in-game
                "ach" -> {
                    val id = parts.getOrNull(1)?.toIntOrNull()
                    main.post { overlay?.triggerTestAchievement(id) }
                }
            }
        }
    }

    private fun send(input: PadInput, down: Boolean) {
        when (input) {
            PadInput.LT -> SoulsPad.axis(4, if (down) 1f else -1f)
            PadInput.RT -> SoulsPad.axis(5, if (down) 1f else -1f)
            PadInput.A -> SoulsPad.button(SoulsPad.KEY_A, down)
            PadInput.B -> SoulsPad.button(SoulsPad.KEY_B, down)
            PadInput.X -> SoulsPad.button(SoulsPad.KEY_X, down)
            PadInput.Y -> SoulsPad.button(SoulsPad.KEY_Y, down)
            PadInput.LB -> SoulsPad.button(SoulsPad.KEY_LB, down)
            PadInput.RB -> SoulsPad.button(SoulsPad.KEY_RB, down)
            PadInput.BACK -> SoulsPad.button(SoulsPad.KEY_BACK, down)
            PadInput.START -> SoulsPad.button(SoulsPad.KEY_START, down)
            PadInput.L3 -> SoulsPad.button(SoulsPad.KEY_L3, down)
            PadInput.R3 -> SoulsPad.button(SoulsPad.KEY_R3, down)
            PadInput.UP -> SoulsPad.button(SoulsPad.KEY_UP, down)
            PadInput.DOWN -> SoulsPad.button(SoulsPad.KEY_DOWN, down)
            PadInput.LEFT -> SoulsPad.button(SoulsPad.KEY_LEFT, down)
            PadInput.RIGHT -> SoulsPad.button(SoulsPad.KEY_RIGHT, down)
        }
    }

    fun register() {
        ContextCompat.registerReceiver(activity, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_EXPORTED)
    }

    fun unregister() {
        runCatching { activity.unregisterReceiver(receiver) }
        main.removeCallbacksAndMessages(null)
    }

    companion object {
        const val ACTION = "com.dfdx047.bonfire.CMD"
    }
}
