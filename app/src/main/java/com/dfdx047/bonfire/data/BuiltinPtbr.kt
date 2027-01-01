// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import com.dfdx047.bonfire.BuildConfig
import java.io.File
import java.io.FileOutputStream

/**
 * Extrai a traducao PT-BR embutida no APK (`assets/ptbr/<gameId>/...`) para
 * `filesDir/builtin_ptbr/<gameId>` de forma idempotente (marcada pelo VERSION_CODE).
 */
object BuiltinPtbr {
    @JvmStatic
    fun hasBuiltin(game: SoulsGame): Boolean = game == SoulsGame.DS1 || game == SoulsGame.DS1_PC

    @JvmStatic
    fun ensureExtracted(ctx: Context, game: SoulsGame): File? {
        if (!hasBuiltin(game)) return null
        val assetRoot = "ptbr/${game.id}"
        val dstRoot = File(ctx.filesDir, "builtin_ptbr/${game.id}")
        val stamp = File(dstRoot, ".stamp")
        val wantStamp = "${BuildConfig.VERSION_CODE}:${BuildConfig.VERSION_NAME}"
        val checkFile = File(dstRoot, "msg/ENGLISH/menu.msgbnd.dcx")
        if (stamp.isFile && checkFile.isFile && runCatching { stamp.readText().trim() == wantStamp }.getOrDefault(false)) {
            return dstRoot
        }
        return runCatching {
            dstRoot.deleteRecursively()
            copyAssetTree(ctx, assetRoot, dstRoot)
            stamp.writeText(wantStamp)
            dstRoot
        }.onFailure {
            AppLog.e("ptbr", "Falha ao extrair traducao PT-BR embutida (${game.id})", it)
        }.getOrNull()
    }

    private fun copyAssetTree(ctx: Context, assetPath: String, dst: File) {
        val children = ctx.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            dst.parentFile?.mkdirs()
            ctx.assets.open(assetPath).use { input ->
                FileOutputStream(dst).use { out -> input.copyTo(out) }
            }
            return
        }
        dst.mkdirs()
        for (name in children) {
            copyAssetTree(ctx, "$assetPath/$name", File(dst, name))
        }
    }
}
