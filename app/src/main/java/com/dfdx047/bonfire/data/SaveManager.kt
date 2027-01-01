// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exportar, importar e copiar os saves de cada jogo, com uma pasta escolhida pela pessoa para cada um. */
object SaveManager {
    private fun marker(game: SoulsGame) = SaveImport.marker(game)
    private fun autoDir(game: SoulsGame) = File(AppPaths.internalDir, "save_backups/${game.id}")
    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    fun saveRoot(game: SoulsGame): File = when (game) {
        // ReXGlue grava saves de DS1 e DS2 em <appDir>/ds1 e <appDir>/ds2 (runtimeUserDataDir).
        SoulsGame.DS1, SoulsGame.DS2 -> AppPaths.runtimeUserDataDir(game)
        // O runtime do DS1 PC grava em <pcGameRoot>/saves/NBGI/DarkSouls/DRAKS0005.sl2; ate a v0.6.2 era na raiz (PcSaves).
        SoulsGame.DS1_PC -> AppPaths.pcGameRootDir(SoulsGame.DS1_PC).let {
            PcSaves.migrate(it)
            File(it, "saves")
        }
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

    private fun writeZip(game: SoulsGame, root: File, files: List<File>, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { z ->
            z.putNextEntry(ZipEntry(marker(game)))
            z.write("Bonfire ${game.id} saves ${stamp()}\n".toByteArray())
            z.closeEntry()
            for (f in files) {
                z.putNextEntry(ZipEntry(f.relativeTo(root).invariantSeparatorsPath).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    fun exportTo(ctx: Context, game: SoulsGame, dstUri: Uri): Int {
        val files = saveFiles(game)
        if (files.isEmpty()) error(msg("Nenhum arquivo de save encontrado.", "No save files found."))
        // "wt": por cima de um arquivo maior, o resto do antigo estragaria o .zip.
        val out = runCatching { ctx.contentResolver.openOutputStream(dstUri, "wt") }.getOrNull()
            ?: ctx.contentResolver.openOutputStream(dstUri) ?: error(msg("Não foi possível gravar o arquivo.", "Could not write the file."))
        out.use { writeZip(game, saveRoot(game), files, it) }
        AppLog.i("saves", "Exportados ${files.size} arquivos de ${game.id}")
        return files.size
    }

    // ------------------------------------------------------------------ pasta escolhida para cada jogo

    /** A pasta de saves do jogo, se ainda existe e o Bonfire ainda pode gravar nela. */
    fun folder(ctx: Context, game: SoulsGame): DocumentFile? {
        val uri = LauncherPrefs(ctx).saveFolder(game) ?: return null
        return runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(uri))?.takeIf { it.isDirectory && it.canWrite() } }.getOrNull()
    }

    fun folderName(ctx: Context, game: SoulsGame): String? {
        val uri = LauncherPrefs(ctx).saveFolder(game) ?: return null
        val id = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(uri)) }.getOrNull() ?: return uri
        return id.replaceFirst("primary:", "").ifBlank { id }
    }

    fun setFolder(ctx: Context, game: SoulsGame, tree: Uri?) {
        val prefs = LauncherPrefs(ctx)
        val old = prefs.saveFolder(game)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (tree != null) ctx.contentResolver.takePersistableUriPermission(tree, flags)
        prefs.setSaveFolder(game, tree?.toString())
        if (tree == null) prefs.setSaveFolderAuto(game, false)
        // A permissao antiga so sai se nenhum outro jogo usa a mesma pasta.
        if (old != null && old != tree?.toString() && SoulsGame.entries.none { prefs.saveFolder(it) == old }) {
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) }
        }
    }

    /** Grava um .zip novo na pasta do jogo. O arquivo so ganha o nome final depois de completo. */
    fun exportToFolder(ctx: Context, game: SoulsGame): String {
        val dir = folder(ctx, game) ?: error(msg("A pasta escolhida não está mais disponível. Escolha outra.", "The chosen folder is no longer available. Choose another one."))
        val name = suggestedName(game)
        val doc = dir.createFile("application/zip", name) ?: error(msg("Não foi possível criar o arquivo na pasta escolhida.", "Could not create the file in the chosen folder."))
        try {
            exportTo(ctx, game, doc.uri)
        } catch (e: Exception) {
            doc.delete()
            throw e
        }
        return doc.name ?: name
    }

    /** Copia automatica ao sair do jogo: so quando algum save mudou desde a ultima, e guarda as [AUTO_KEEP] mais novas. */
    fun autoExport(ctx: Context, game: SoulsGame): Boolean {
        val prefs = LauncherPrefs(ctx)
        if (!prefs.saveFolderAuto(game)) return false
        val files = saveFiles(game)
        if (files.isEmpty()) return false
        val print = files.joinToString("|") { "${it.path}:${it.length()}:${it.lastModified()}" }.hashCode().toString()
        if (prefs.saveFolderPrint(game) == print) return false
        val dir = folder(ctx, game) ?: return false
        val prefix = "Bonfire-${game.id.uppercase(Locale.US)}-auto-"
        val doc = dir.createFile("application/zip", "$prefix${stamp()}.zip") ?: return false
        try {
            exportTo(ctx, game, doc.uri)
        } catch (e: Exception) {
            doc.delete()
            throw e
        }
        prefs.setSaveFolderPrint(game, print)
        dir.listFiles().filter { it.isFile && it.name.orEmpty().startsWith(prefix) }
            .sortedByDescending { it.name }.drop(AUTO_KEEP).forEach { it.delete() }
        return true
    }

    data class Backup(val uri: Uri, val name: String, val size: Long, val time: Long)

    /** Os arquivos da pasta do jogo que o importador aceita, do mais novo ao mais antigo. */
    fun listFolder(ctx: Context, game: SoulsGame): List<Backup> =
        folder(ctx, game)?.listFiles().orEmpty()
            .filter { it.isFile && (it.name.orEmpty().endsWith(".zip", true) || it.name.orEmpty().endsWith(".sl2", true)) }
            .map { Backup(it.uri, it.name.orEmpty(), it.length(), it.lastModified()) }
            .sortedByDescending { it.time }

    // ------------------------------------------------------------------ importar

    private fun autoBackup(game: SoulsGame) {
        val files = saveFiles(game)
        if (files.isEmpty()) return
        val dir = autoDir(game).apply { mkdirs() }
        val tmp = File(dir, ".novo")
        tmp.outputStream().use { writeZip(game, saveRoot(game), files, it) }
        if (!tmp.renameTo(File(dir, "auto-${stamp()}.zip"))) error(msg("Não foi possível guardar os saves atuais.", "Could not back up the current saves."))
        dir.listFiles { f -> f.name.startsWith("auto-") }?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
    }

    /**
     * Importa saves: o .zip do Bonfire, um .zip qualquer com os arquivos do jogo dentro, ou o arquivo de save solto (DS1 PC).
     * Tudo e lido e conferido numa pasta separada antes; os saves atuais viram copia automatica e so entao sao trocados.
     */
    fun restoreFrom(ctx: Context, game: SoulsGame, srcUri: Uri): Int {
        val name = DocumentFile.fromSingleUri(ctx, srcUri)?.name.orEmpty()
        val staging = File(AppPaths.internalDir, "save_import/${game.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val input = ctx.contentResolver.openInputStream(srcUri) ?: error(msg("Não foi possível abrir o arquivo.", "Could not open the file."))
            val files = input.use { SaveImport.unpack(it, name, staging) }
            val plan = SaveImport.plan(game, files, saveFiles(game).map { it.relativeTo(saveRoot(game)).invariantSeparatorsPath })
            autoBackup(game)
            val root = saveRoot(game).apply { mkdirs() }
            for ((rel, src) in plan) {
                val target = File(root, rel)
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.novo")
                src.copyTo(tmp, overwrite = true)
                if (!tmp.renameTo(target)) { tmp.delete(); error(msg("Não foi possível gravar $rel.", "Could not write $rel.")) }
            }
            AppLog.i("saves", "Importados ${plan.size} arquivos de ${game.id}")
            return plan.size
        } finally {
            staging.deleteRecursively()
        }
    }

    private const val AUTO_KEEP = 10
}
