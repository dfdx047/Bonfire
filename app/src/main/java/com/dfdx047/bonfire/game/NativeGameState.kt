// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

object NativeGameState {
    @JvmStatic
    private external fun nativeSetPaused(paused: Boolean)

    @JvmStatic
    private external fun nativeFrames(): Long

    @JvmStatic
    private external fun nativeSetCvar(name: String, value: String): Boolean

    @JvmStatic
    private external fun nativeSetVolume(percent: Int)

    @JvmStatic
    private external fun nativeSetDisplayRefreshRate(hz: Float)

    @JvmStatic
    private external fun nativeInvokeCommand(name: String, args: String): Boolean

    @JvmStatic
    private external fun nativeBenchStart()

    @JvmStatic
    private external fun nativeBenchStop(path: String): Int

    @JvmStatic
    private external fun nativePinThreads(mask: Long, prefixes: String): Int

    @JvmStatic
    private external fun nativePlayControlState(gameId: Int): Int

    @JvmStatic
    private external fun nativeDebugGameState(gameId: Int): String

    @JvmStatic
    private external fun nativeDumpGuestMem(addr: Long, size: Int, path: String): Int

    @JvmStatic
    private external fun nativeRegisterAchievementBridge()

    data class UnlockedAchievement(
        val id: Int,
        val imageId: Int,
        val gamerscore: Int,
        val label: String,
        val description: String,
    )

    @Volatile
    private var achievementListener: ((UnlockedAchievement) -> Unit)? = null

    fun setAchievementListener(listener: ((UnlockedAchievement) -> Unit)?) {
        achievementListener = listener
        if (listener != null) {
            runCatching { nativeRegisterAchievementBridge() }
        }
    }

    @JvmStatic
    fun onNativeAchievementUnlocked(
        id: Int,
        imageId: Int,
        gamerscore: Int,
        label: String,
        description: String,
    ) {
        achievementListener?.invoke(UnlockedAchievement(id, imageId, gamerscore, label, description))
    }

    /** Disparo auxiliar (testes / AutoPilot) para validar o banner e som in-game. */
    fun emitTestAchievement(item: UnlockedAchievement) {
        achievementListener?.invoke(item)
    }

    /**
     * Estado de controle do personagem em tempo real (0 = menu/sem controle, 1 = controlando player,
     * -1 = desconhecido/boot).
     */
    fun playControlState(gameId: Int): Int =
        runCatching { nativePlayControlState(gameId) }.getOrDefault(-1)

    fun debugGameState(gameId: Int): String =
        runCatching { nativeDebugGameState(gameId) }.getOrDefault("err")

    fun dumpGuestMem(addr: Long, size: Int, path: String): Int =
        runCatching { nativeDumpGuestMem(addr, size, path) }.getOrDefault(-1)

    /** Fixa as threads cujo nome comeca por um dos [prefixes] (virgulas; "*" = todas) nos CPUs de [mask]. */
    fun pinThreads(mask: Long, prefixes: String): Int =
        runCatching { nativePinThreads(mask, prefixes) }.getOrDefault(-1)

    /** Medicao de frames (AutoPilot, tools/bench.sh): grava o instante de cada VdSwap. */
    fun benchStart() {
        runCatching { nativeBenchStart() }
    }

    /** Para a medicao e grava os intervalos entre frames (ms, um por linha) em [path]. */
    fun benchStop(path: String): Int = runCatching { nativeBenchStop(path) }.getOrDefault(-1)

    fun setPaused(paused: Boolean) {
        runCatching { nativeSetPaused(paused) }
    }

    fun frames(): Long = runCatching { nativeFrames() }.getOrDefault(0L)

    fun setCvar(name: String, value: String): Boolean =
        runCatching { nativeSetCvar(name, value) }.getOrDefault(false)

    fun setVolume(percent: Int) {
        runCatching { nativeSetVolume(percent) }
    }

    fun setDisplayRefreshRate(hz: Float) {
        runCatching { nativeSetDisplayRefreshRate(hz) }
    }

    fun invokeCommand(name: String, args: String = ""): Boolean =
        runCatching { nativeInvokeCommand(name, args) }.getOrDefault(false)
}
