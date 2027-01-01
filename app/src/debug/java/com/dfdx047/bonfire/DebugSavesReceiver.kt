// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.SoulsGame
import java.io.File

/**
 * So no build de debug: copia os saves do DS3 entre o externo (Android/data/.../user_data/ds3/savedata, onde o
 * processo do jogo grava arquivos 0770 que o adb nao le) e files/debug_saves/ds3 (que o run-as le e grava), para
 * backup e restauracao em testes:
 *   adb shell am broadcast -n com.dfdx047.bonfire/.DebugSavesReceiver --es op export   (savedata -> debug_saves/ds3)
 *   adb shell am broadcast -n com.dfdx047.bonfire/.DebugSavesReceiver --es op import   (debug_saves/ds3_in -> savedata)
 * O resultado vai para o logcat (tag BonfireDebugSaves).
 */
class DebugSavesReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AppPaths.init(context)
        val saves = File(AppPaths.userDataDir(SoulsGame.DS3), "savedata")
        val dbg = File(context.filesDir, "debug_saves")
        val r = runCatching {
            when (intent.getStringExtra("op")) {
                "export" -> {
                    val out = File(dbg, "ds3")
                    out.deleteRecursively()
                    saves.copyRecursively(out, overwrite = true)
                    "export ok: ${out.walk().count { it.isFile }} arquivos"
                }
                "import" -> {
                    val src = File(dbg, "ds3_in")
                    require(src.isDirectory) { "sem ${src.path}" }
                    saves.deleteRecursively()
                    src.copyRecursively(saves, overwrite = true)
                    "import ok: ${saves.walk().count { it.isFile }} arquivos"
                }
                else -> "op desconhecida"
            }
        }.getOrElse { "falhou: $it" }
        Log.i("BonfireDebugSaves", r)
        resultData = r
    }
}
