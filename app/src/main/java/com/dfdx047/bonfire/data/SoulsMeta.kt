// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import java.io.File

/**
 * Ponte JNI leve (libsouls_meta.so) para ler metadados e icones PNG das conquistas
 * diretamente do XDBF do default.xex/Default.xex sem carregar o runtime do jogo.
 */
object SoulsMeta {
    @Volatile
    private var loaded: Boolean? = null

    private fun ensureLoaded(): Boolean {
        loaded?.let { return it }
        return synchronized(this) {
            loaded?.let { return@synchronized it }
            val ok = runCatching {
                System.loadLibrary("souls_meta")
                true
            }.getOrDefault(false)
            loaded = ok
            ok
        }
    }

    @JvmStatic
    private external fun nativeReadAchievements(path: String, langId: Int, iconDir: String?): String?

    @JvmStatic
    private external fun nativeReleaseGpuClock(): Boolean

    /**
     * Devolve o relogio da GPU Adreno ao governador do kernel (R8). O pedido de relogio maximo do motor 360 vale para o
     * aparelho inteiro e sobra ligado se o processo do jogo morre; a GPU entao fica presa no nivel mais baixo.
     */
    fun releaseGpuClock() {
        if (File("/dev/kgsl-3d0").exists() && ensureLoaded()) runCatching { nativeReleaseGpuClock() }
    }

    @JvmStatic
    private external fun nativeXexCodeId(path: String): String?

    /** Identidade do codigo do XEX: igual em dumps da mesma revisao, mesmo que os arquivos sejam diferentes. */
    fun xexCodeId(xex: File): String? {
        if (!xex.isFile || !ensureLoaded()) return null
        return runCatching { nativeXexCodeId(xex.absolutePath) }.getOrNull()
    }

    fun readAchievementsJson(xex: File, langId: Int, iconDir: File?): String? {
        if (!xex.isFile || !ensureLoaded()) return null
        return runCatching {
            nativeReadAchievements(xex.absolutePath, langId, iconDir?.absolutePath)
        }.getOrNull()
    }
}
