// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Backup e restauracao de saves por jogo (DS1 e DS2 independentes). */
object SaveManager {
    private fun marker(game: SoulsGame) = "darksouls_${game.id}_saves.txt"
    private fun autoDir(game: SoulsGame) = File(AppPaths.internalDir, "save_backups/${game.id}")
    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    fun saveRoot(game: SoulsGame): File = when (game) {
        // ReXGlue grava saves de DS1 e DS2 em <appDir>/ds1 e <appDir>/ds2 (runtimeUserDataDir).
        SoulsGame.DS1, SoulsGame.DS2 -> AppPaths.runtimeUserDataDir(game)
        // DS1 PC (SHGetFolderPathW) grava em <pcGameRoot>/saves/NBGI/DarkSouls/DRAKS0005.sl2.
        SoulsGame.DS1_PC -> File(AppPaths.pcGameRootDir(SoulsGame.DS1_PC), "saves")
        // DS3 grava em <appDir>/user_data/ds3/savedata.
        SoulsGame.DS3 -> AppPaths.userDataDir(SoulsGame.DS3)
    }

    private val EXCLUDED_DIRS = setOf("cache", "dxvk_cache", "dlc", "00000002", "achievements")

    fun saveFiles(game: SoulsGame): List<File> {
        val dir = saveRoot(game)
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown()
            .onEnter { it == dir || it.name !in EXCLUDED_DIRS }
            .filter { it.isFile && !it.name.startsWith(".") }
            .toList()
    }

    fun suggestedName(game: SoulsGame): String = "Bonfire-${game.id.uppercase(Locale.US)}-saves-${stamp()}.zip"

    fun exportTo(ctx: Context, game: SoulsGame, dstUri: Uri): Int {
        val root = saveRoot(game)
        val files = saveFiles(game)
        if (files.isEmpty()) error("Nenhum arquivo de save encontrado.")
        ctx.contentResolver.openOutputStream(dstUri)?.use { out ->
            ZipOutputStream(out.buffered()).use { z ->
                z.putNextEntry(ZipEntry(marker(game)))
                z.write("Bonfire ${game.id} saves ${stamp()}\n".toByteArray())
                z.closeEntry()
                for (f in files) {
                    val rel = f.relativeTo(root).path
                    z.putNextEntry(ZipEntry(rel).apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        } ?: error("Não foi possível gravar o arquivo.")
        AppLog.i("saves", "Exportados ${files.size} arquivos de ${game.id}")
        return files.size
    }

    private fun autoBackup(game: SoulsGame) {
        val root = saveRoot(game)
        val files = saveFiles(game)
        if (files.isEmpty()) return
        val dir = autoDir(game).apply { mkdirs() }
        val dst = File(dir, "auto-${stamp()}.zip")
        ZipOutputStream(dst.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry(marker(game)))
            z.write("auto ${stamp()}\n".toByteArray())
            z.closeEntry()
            for (f in files) {
                z.putNextEntry(ZipEntry(f.relativeTo(root).path))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
    }

    fun restoreFrom(ctx: Context, game: SoulsGame, srcUri: Uri): Int {
        autoBackup(game)
        val root = saveRoot(game).apply { mkdirs() }
        var count = 0
        val expectedMarker = marker(game)
        var hasMarker = false
        ctx.contentResolver.openInputStream(srcUri)?.use { input ->
            ZipInputStream(input.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name == expectedMarker) hasMarker = true
                }
            }
        } ?: error("Não foi possível abrir o arquivo.")
        if (!hasMarker) error("Este .zip não é um backup de saves de ${game.displayName}.")

        ctx.contentResolver.openInputStream(srcUri)?.use { input ->
            ZipInputStream(input.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory || e.name == expectedMarker) continue
                    val target = File(root, e.name)
                    if (!target.canonicalPath.startsWith(root.canonicalPath + File.separator)) continue
                    target.parentFile?.mkdirs()
                    target.outputStream().use { z.copyTo(it) }
                    count++
                }
            }
        }
        AppLog.i("saves", "Restaurados $count arquivos de ${game.id}")
        return count
    }
}
