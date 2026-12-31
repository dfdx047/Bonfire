package com.dfdx047.bonfire.ds3

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * D5 (issue #23): o que o DS3 larga, sem reiniciar, quando o Android avisa que o aparelho esquentou. O jogo segue o
 * ctrl-live.state: BONFIRE_FPS_CAP (patches/ds3/0005) e os niveis de qualidade do proprio jogo. A resolucao da cena
 * so muda no proximo inicio, entao fica como o jogador escolheu.
 */
object Ds3Heat {
    /** Os degraus so descem depois de o aparelho ficar mais frio por este tempo, para nao ficar indo e voltando. */
    const val COOL_DOWN_MS = 60_000L

    /** 0 normal | 1 um limite de FPS abaixo | 2 30 FPS | 3 30 FPS e sombra, luz, reflexo e efeitos no nivel 1. */
    fun stepFor(thermalStatus: Int): Int = when {
        thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> 3
        thermalStatus == PowerManager.THERMAL_STATUS_SEVERE -> 2
        thermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> 1
        else -> 0
    }

    /** A tela mostra este limite sem tremer: cada quadro fica o mesmo numero inteiro de atualizacoes. */
    fun fits(fps: Int, displayHz: Float): Boolean {
        val times = displayHz / fps
        return times >= 0.98f && abs(times - times.roundToInt()) < 0.03f
    }

    /** O limite de FPS do degrau; 0 = nao mexe. Nunca passa do que o jogador escolheu, nem desce de 30. */
    fun fpsCap(step: Int, fpsLimit: Int, displayHz: Float): Int {
        if (step <= 0 || fpsLimit in 1..30) return 0
        if (step >= 2) return 30
        val current = if (fpsLimit == 0) 1000 else fpsLimit
        return listOf(60, 45, 40).firstOrNull { it < current && fits(it, displayHz) } ?: 30
    }

    fun quality(step: Int, cfg: Ds3Config): Ds3Config {
        if (step < 3) return cfg
        val q = cfg.quality.toMutableList()
        for (i in listOf(Ds3Config.Q_SSAO, Ds3Config.Q_SHADOW, Ds3Config.Q_LIGHTING, Ds3Config.Q_EFFECT, Ds3Config.Q_REFLECTION)) {
            if (q[i] > 1) q[i] = 1
        }
        return cfg.copy(quality = q)
    }

    fun displayModesHz(ctx: Context): List<Float> =
        ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes?.map { it.refreshRate }.orEmpty()

    /** Os limites oferecidos no menu: 40 so onde algum modo da tela o comporta (80, 120 Hz...), ou se ja era a escolha. */
    fun fpsChoices(displayModesHz: List<Float>, current: Int): List<Int> =
        listOf(30, 40, 60, 0).filter { it != 40 || current == 40 || displayModesHz.any { hz -> fits(40, hz) } }
}

/**
 * Memoria livre do sistema durante cada carregamento (viagem entre fogueiras, morte, entrada no mundo), no app.log: o
 * Android fechou o jogo numa viagem na issue #23 e o log nao dizia quanta memoria restava.
 */
class Ds3LoadMemory(private val availableMb: () -> Long?, private val log: (String) -> Unit) {
    private var loading = false
    private var before = 0L
    private var lowest = 0L
    private var startedAt = 0L

    /** A cada segundo. inWorld null = o jogo ainda nao publicou o estado. */
    fun sample(inWorld: Boolean?, nowMs: Long) {
        if (inWorld == null) return
        val now = availableMb() ?: return
        if (!inWorld && !loading) {
            loading = true; before = now; lowest = now; startedAt = nowMs
            // Ja no comeco: se o Android fechar o jogo no meio, esta e a linha que sobra.
            log("Carregamento: comecou com $now MB livres")
        } else if (loading) {
            if (now < lowest) {
                if (lowest - now >= 256 || (now < 400 && lowest >= 400)) log("Carregamento: $now MB livres")
                lowest = now
            }
            if (inWorld) {
                loading = false
                log("Carregamento: ${(nowMs - startedAt) / 1000} s, livres antes $before MB, minimo $lowest MB, depois $now MB")
            }
        }
    }
}
