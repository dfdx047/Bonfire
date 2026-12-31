// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.io.FileInputStream

/**
 * Fonte ISO por jogo (Dark Souls 1 ou Dark Souls II), lida diretamente via SAF/mmap sem duplicar GBs no disco.
 */
object IsoSource {
    private lateinit var context: Context

    fun init(ctx: Context) {
        context = ctx.applicationContext
    }

    private fun marker(game: SoulsGame): File = File(AppPaths.gameDir(game), ".souls-iso")

    fun current(game: SoulsGame): Pair<Uri, Long>? = try {
        val lines = marker(game).readLines()
        Uri.parse(lines[0]) to lines[1].toLong()
    } catch (_: Exception) {
        null
    }

    fun save(game: SoulsGame, uri: Uri, size: Long): Boolean {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            AppLog.w("import", "ISO sem permissao persistente (${game.id}): $uri", e)
            return false
        }
        val m = marker(game)
        m.parentFile?.mkdirs()
        m.writeText("$uri\n$size\n")
        return true
    }

    fun clear(game: SoulsGame) {
        marker(game).delete()
    }

    fun files(game: SoulsGame): List<String>? {
        val (uri, size) = current(game) ?: return null
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                if (pfd.statSize != size) return null
                FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                    Xdvdfs.open(ch)?.files?.map { it.path.lowercase() }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun openFd(ctx: Context, gameId: String): Int {
        val game = SoulsGame.byId(gameId)
        val (uri, size) = current(game) ?: return -1
        return try {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return -1
            if (pfd.statSize != size) {
                pfd.close()
                return -1
            }
            pfd.detachFd()
        } catch (_: Exception) {
            -1
        }
    }
}
