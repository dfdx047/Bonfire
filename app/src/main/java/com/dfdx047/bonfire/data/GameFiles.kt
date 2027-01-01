// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import com.dfdx047.bonfire.R

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.ZipInputStream

enum class InstallStatus { MISSING, READY, PARTIAL, WRONG_GAME }

data class GameInstallInfo(
    val game: SoulsGame,
    val status: InstallStatus,
    val fromIso: Boolean,
    val xexFound: Boolean,
    val xexTitleId: String? = null,
    val xexMediaId: String? = null,
    val xexSha1Short: String? = null,
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
    /** XEX do jogo certo, mas versao/regiao diferente da que foi recompilada (pode fechar ao abrir). */
    val versionMismatch: Boolean = false,
    /** Outra revisao do disco: o codigo dela nao foi recompilado e o jogo nunca passa da tela preta. */
    val otherRevision: Boolean = false,
    /** Os dvdbnd do disco foram trocados por um pacote feito sobre outra revisao: parametros e eventos nao combinam. */
    val swappedArchives: Boolean = false,
) {
    val ready: Boolean get() = status == InstallStatus.READY
}

data class Ds2DlcInfo(
    val pendingCount: Int,
    val installedCount: Int,
    val packageCount: Int,
    val totalBytes: Long,
) {
    val ready: Boolean get() = pendingCount > 0 || installedCount > 0
}

data class PtbrPackInfo(
    val fileCount: Int,
    val totalBytes: Long,
    /** O pacote traz os dvdbnd inteiros; o jogo so aproveita deles os textos e as vozes. */
    val wholeArchives: Boolean = false,
) {
    val installed: Boolean get() = fileCount > 0
}

/**
 * Gerencia importacao (ISO direta ou pasta extraida) e verificacao de Dark Souls 1 e Dark Souls II.
 */
object GameFiles {

    /** Le Title ID e Media ID do cabecalho XEX2 (execution info 0x00040006). */
    fun xexIds(header: ByteArray): Pair<Long, Long>? {
        if (header.size < 0x18 || String(header, 0, 4, Charsets.US_ASCII) != "XEX2") return null
        val b = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val count = b.getInt(0x14)
        if (count < 0 || count > 64) return null
        for (i in 0 until count) {
            val at = 0x18 + i * 8
            if (at + 8 > header.size) return null
            val key = b.getInt(at)
            val value = b.getInt(at + 4)
            if (key == 0x00040006) {
                if (value < 0 || value + 16 > header.size) return null
                val media = b.getInt(value).toLong() and 0xFFFFFFFFL
                val title = b.getInt(value + 12).toLong() and 0xFFFFFFFFL
                return title to media
            }
        }
        return null
    }

    /**
     * Ponto de entrada (cabecalho 0x00010100). Se nao for o do executavel recompilado, o runtime procura uma funcao que nao
     * existe ("No function registered at 826725E8") e o jogo nao comeca: visto em relatos de DS1 e DS2.
     */
    fun xexEntryPoint(header: ByteArray): Long? {
        if (header.size < 0x18 || String(header, 0, 4, Charsets.US_ASCII) != "XEX2") return null
        val b = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val count = b.getInt(0x14)
        if (count !in 0..64 || 0x18 + count * 8 > header.size) return null
        for (i in 0 until count) {
            if (b.getInt(0x18 + i * 8) == 0x00010100) return b.getInt(0x1C + i * 8).toLong() and 0xFFFFFFFFL
        }
        return null
    }

    fun inspect(game: SoulsGame): GameInstallInfo {
        if (game.isPc) return inspectPc(game)
        if (game.isPs4) return com.dfdx047.bonfire.ds3.Ds3Runtime.inspectInstall()
        val dir = AppPaths.gameDir(game)
        val xex = AppPaths.xexFile(game)
        val iso = IsoSource.current(game)
        if (!xex.isFile) {
            return GameInstallInfo(game, InstallStatus.MISSING, fromIso = iso != null, xexFound = false)
        }
        val header = ByteArray(minOf(xex.length(), 65536L).toInt())
        runCatching { xex.inputStream().use { it.read(header) } }
        val ids = xexIds(header)
        val titleHex = ids?.first?.let { "%08X".format(it) }
        val mediaHex = ids?.second?.let { "%08X".format(it) }
        val shaFull = runCatching { sha1File(xex) }.getOrNull()
        val sha = shaFull?.take(12)

        val isoFiles = if (iso != null) IsoSource.files(game) else null
        val diskFiles = dir.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
        val count = isoFiles?.size ?: diskFiles.size
        val bytes = if (iso != null) iso.second else diskFiles.sumOf { it.length() }

        val validXex = ids != null
        val hasContent = if (iso != null) isoFiles != null && isoFiles.isNotEmpty() else diskFiles.size >= 2
        val wrongTitle = ids != null && ids.first.toLong() and 0xFFFFFFFFL != game.titleId
        val status = when {
            wrongTitle -> InstallStatus.WRONG_GAME
            validXex && hasContent -> InstallStatus.READY
            else -> InstallStatus.PARTIAL
        }
        val known = game.knownXexSha1
        val versionMismatch = !wrongTitle && validXex && known != null && shaFull != null &&
            !shaFull.equals(known, ignoreCase = true) && !sameXexCode(game, xex, shaFull)
        val entry = xexEntryPoint(header)
        val otherRevision = versionMismatch &&
            (mediaHex in game.brokenMediaIds || entry != null && game.xexEntryPoint != null && entry != game.xexEntryPoint)
        val swapped = iso == null && !wrongTitle && !versionMismatch && archivesSwapped(game, dir)
        if (swapped) AppLog.w("import", "${game.id} os dvdbnd nao sao os do disco (pacote de outra revisao colado por cima)")
        if (otherRevision) AppLog.w("import", "${game.id} outra revisao do disco: Media ID $mediaHex, ponto de entrada %08X".format(entry ?: 0L))
        return GameInstallInfo(
            game = game,
            otherRevision = otherRevision,
            swappedArchives = swapped,
            status = status,
            fromIso = iso != null,
            xexFound = true,
            xexTitleId = titleHex,
            xexMediaId = mediaHex,
            xexSha1Short = sha,
            fileCount = count,
            totalBytes = bytes,
            versionMismatch = versionMismatch,
        )
    }

    /** Tamanho dos indices do disco suportado. Um pacote feito sobre outra revisao tem mais entradas e muda esses tamanhos. */
    fun archivesSwapped(game: SoulsGame, dir: File): Boolean =
        game == SoulsGame.DS1 && mapOf("dvdbnd0.bhd5" to 94416L, "dvdbnd1.bhd5" to 1856L).any { (name, size) ->
            File(dir, name).let { it.isFile && it.length() != size }
        }

    private val xexCodeIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * O arquivo e diferente, mas o codigo pode ser o mesmo (outra compressao ou outro cabecalho). So o codigo importa para
     * o jogo recompilado. O resultado fica guardado pelo SHA-1, porque descomprimir leva perto de um segundo.
     */
    private fun sameXexCode(game: SoulsGame, xex: File, sha1: String): Boolean {
        val known = game.knownXexCodeId ?: return false
        val id = xexCodeIds.getOrPut(sha1) {
            (SoulsMeta.xexCodeId(xex) ?: "").also {
                AppLog.i("import", "${game.id} codigo do executavel ${it.ifEmpty { "ilegivel" }}, esperado $known")
            }
        }
        return id == known
    }

    private fun logIfVersionMismatch(game: SoulsGame, info: GameInstallInfo) {
        if (info.versionMismatch) {
            AppLog.w(
                "import",
                "${game.id} executavel difere da revisao suportada (Media ID=${info.xexMediaId ?: "?"}, " +
                    "esperado=${game.supportedMediaIdHex ?: "-"}, SHA-1=${info.xexSha1Short ?: "?"}...)",
            )
        }
    }

    /**
     * Confere se o XEX pertence ao jogo do slot. O codigo recompilado so existe para um XEX especifico:
     * outro jogo (ou o Disco 2 do DS2) no slot faz o jogo fechar no boot ("No function registered").
     */
    private fun checkXexTitle(context: Context, game: SoulsGame, titleId: Long) {
        val title = titleId and 0xFFFFFFFFL
        if (title == game.titleId) return
        val hex = "%08X".format(title)
        if (game == SoulsGame.DS2 && title == DS2_DISC2_TITLE_ID) {
            error(context.getString(R.string.games_err_ds2_disc2))
        }
        val other = SoulsGame.entries.firstOrNull { !it.isPc && !it.isPs4 && it.titleId == title }
        if (other != null) {
            error(context.getString(R.string.games_err_other_souls, other.displayName, game.displayName))
        }
        error(context.getString(R.string.games_err_wrong_title, hex, game.displayName, game.titleIdHex))
    }

    /** TitleID do default.xex do Disco 2 do Dark Souls II (instalador do conteudo extra). */
    private const val DS2_DISC2_TITLE_ID = 0xFFED2000L

    /** Importa direto de uma imagem ISO Xbox 360 (XISO/Redump), extraindo apenas default.xex ou tudo se SAF nao persistir. */
    fun importIso(
        context: Context,
        game: SoulsGame,
        uri: Uri,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): GameInstallInfo {
        onProgress(context.getString(R.string.games_step_iso_header), null)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error(context.getString(R.string.games_err_open_iso))
        val totalSize = pfd.statSize
        pfd.use {
            FileInputStream(it.fileDescriptor).channel.use { ch ->
                val headBuf = ByteBuffer.allocate(16)
                val headN = ch.read(headBuf, 0L)
                if (headN > 0) {
                    when (ImportValidator.detectNonIsoFormat(headBuf.array().copyOf(headN))) {
                        NonIsoFormat.ZIP -> error(context.getString(R.string.games_err_iso_zip))
                        NonIsoFormat.SEVEN_Z -> error(context.getString(R.string.games_err_iso_archive, "7z"))
                        NonIsoFormat.RAR -> error(context.getString(R.string.games_err_iso_archive, "RAR"))
                        NonIsoFormat.PS4_PKG -> error(context.getString(R.string.games_err_iso_pkg))
                        NonIsoFormat.WIN_EXE -> error(context.getString(R.string.games_err_iso_exe))
                        NonIsoFormat.XBOX_STFS -> error(context.getString(R.string.games_err_iso_stfs))
                        null -> Unit
                    }
                }
                val disc = Xdvdfs.open(ch) ?: run {
                    val probe = ByteBuffer.allocate(20)
                    val n = Xdvdfs.readFully(ch, probe, 0x10000L)
                    val hex = probe.array().joinToString("") { b -> "%02X".format(b) }
                    AppLog.w("import", "ISO sem volume XDVDFS: ${ch.size()} B, lidos $n em 0x10000: $hex")
                    error(context.getString(R.string.games_err_not_xbox_iso))
                }
                val xexEntry = disc.files.firstOrNull { f -> f.path.equals("default.xex", ignoreCase = true) }
                    ?: error(context.getString(R.string.games_err_no_xex_in_iso))

                val dir = AppPaths.gameDir(game).apply { mkdirs() }
                val tmpXex = File(dir, ".tmp_default.xex")
                onProgress("default.xex", 0.15f)
                copyRange(ch, xexEntry.offset, xexEntry.size, tmpXex)

                val header = ByteArray(minOf(tmpXex.length(), 65536L).toInt())
                tmpXex.inputStream().use { s -> s.read(header) }
                val ids = xexIds(header) ?: run {
                    tmpXex.delete()
                    error(context.getString(R.string.games_err_invalid_xex))
                }
                runCatching { checkXexTitle(context, game, ids.first) }.onFailure {
                    tmpXex.delete()
                    throw it
                }
                File(dir, "default.xex").delete()
                File(dir, "Default.xex").delete()
                val xexDst = File(dir, "default.xex")
                check(tmpXex.renameTo(xexDst)) { "Falha ao gravar default.xex" }
                AppLog.i("import", "${game.id} ISO XEX2 TitleID=%08X MediaID=%08X".format(ids.first, ids.second))

                if (IsoSource.save(game, uri, totalSize)) {
                    onProgress("ISO", 1f)
                } else {
                    // Fallback: copia todos os arquivos se o provedor nao deu permissao persistente
                    val totalBytes = disc.files.sumOf { f -> f.size }.coerceAtLeast(1L)
                    var done = 0L
                    for (entry in disc.files) {
                        val dst = File(dir, entry.path)
                        dst.parentFile?.mkdirs()
                        copyRange(ch, entry.offset, entry.size, dst)
                        done += entry.size
                        onProgress(entry.path, (done.toFloat() / totalBytes).coerceIn(0f, 1f))
                    }
                }
            }
        }
        val info = inspect(game)
        logIfVersionMismatch(game, info)
        return info
    }

    private fun mapFolderPrefixError(context: Context, code: String): Nothing = when (code) {
        "REMASTERED_NOT_SUPPORTED" -> error(context.getString(R.string.pc_err_remastered))
        "PC_NO_EXE" -> error(context.getString(R.string.pc_err_no_exe))
        "PC_NO_BDT" -> error(context.getString(R.string.pc_err_no_bdt))
        "XBOX_NO_XEX" -> error(context.getString(R.string.games_err_no_xex))
        "XBOX_INCOMPLETE" -> error(context.getString(R.string.games_err_incomplete_folder))
        else -> error(code)
    }

    /** Importa a partir de uma pasta ja extraida (contendo default.xex ou DARKSOULS.exe e os arquivos de dados). */
    fun importFolder(
        context: Context,
        game: SoulsGame,
        treeUri: Uri,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): GameInstallInfo {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: error(context.getString(R.string.games_err_bad_folder))
        val files = ArrayList<Pair<DocumentFile, String>>()
        fun walk(doc: DocumentFile, prefix: String) {
            for (child in doc.listFiles()) {
                val name = child.name ?: continue
                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                if (child.isDirectory) walk(child, rel) else files += child to rel
            }
        }
        onProgress(context.getString(R.string.games_step_listing), null)
        walk(root, "")
        val allRels = files.map { it.second }
        val basePrefix = if (game.isPc) {
            runCatching { ImportValidator.resolvePcRootPrefix(allRels) }.getOrElse {
                mapFolderPrefixError(context, it.message ?: "PC_NO_EXE")
            }
        } else {
            val prefix = runCatching { ImportValidator.resolveXboxRootPrefix(allRels) }.getOrElse {
                mapFolderPrefixError(context, it.message ?: "XBOX_NO_XEX")
            }
            val xexDoc = files.first {
                it.second.startsWith(prefix) &&
                    it.second.substring(prefix.length).equals("default.xex", ignoreCase = true)
            }.first
            val header = ByteArray(65536)
            val n = context.contentResolver.openInputStream(xexDoc.uri)?.use { it.read(header) } ?: -1
            val ids = if (n > 0) xexIds(header.copyOf(n)) else null
            if (ids == null) error(context.getString(R.string.games_err_invalid_xex))
            checkXexTitle(context, game, ids.first)
            prefix
        }

        val filtered = files.mapNotNull { (doc, rel) ->
            if (!rel.startsWith(basePrefix)) null
            else doc to rel.substring(basePrefix.length)
        }.sortedBy { it.second.equals("default.xex", ignoreCase = true) } // por ultimo: uma copia interrompida nao parece pronta

        IsoSource.clear(game)
        val dstRoot = AppPaths.gameDir(game).apply { mkdirs() }
        if (!game.isPc) {
            File(dstRoot, "default.xex").delete()
            File(dstRoot, "Default.xex").delete()
        }
        if (game.isPc) PcSaves.migrate(AppPaths.pcGameRootDir(game))
        val total = filtered.sumOf { it.first.length().coerceAtLeast(1L) }.coerceAtLeast(1L)
        var done = 0L
        val buf = ByteArray(1 shl 20)
        for ((doc, rel) in filtered) {
            if (game.isPc && PcSaves.skipOnImport(AppPaths.pcGameRootDir(game), rel)) continue
            val outFile = File(dstRoot, rel)
            outFile.parentFile?.mkdirs()
            (context.contentResolver.openInputStream(doc.uri) ?: error(context.getString(R.string.games_err_open_file, rel))).use { input ->
                FileOutputStream(outFile).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        onProgress(rel, (done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        val info = inspect(game)
        logIfVersionMismatch(game, info)
        return info
    }

    fun inspectDs2Dlc(): Ds2DlcInfo {
        val pendingDirs = listOf(AppPaths.ds2DlcDir(), AppPaths.legacyDs2DlcDir())
        val installedDirs = listOf(AppPaths.ds2InstalledDlcDir(), AppPaths.legacyDs2InstalledDlcDir())
        val pending = pendingDirs.flatMap { dir ->
            dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }.orEmpty()
        }
        val installed = installedDirs.flatMap { dir ->
            dir.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        }
        val names = LinkedHashSet<String>()
        pending.forEach { names += it.name }
        installed.forEach { names += it.name }
        val bytes = pending.sumOf { it.length() } + installed.sumOf { entry ->
            if (entry.isDirectory) {
                entry.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            } else {
                entry.length()
            }
        }
        return Ds2DlcInfo(
            pendingCount = pending.size,
            installedCount = installed.size,
            packageCount = names.size,
            totalBytes = bytes,
        )
    }

    fun isStfsMagic(b: ByteArray, offset: Int = 0): Boolean {
        if (offset < 0 || offset + 4 > b.size) return false
        val tag = String(b, offset, 4, Charsets.US_ASCII)
        return tag == "CON " || tag == "LIVE" || tag == "PIRS"
    }

    /**
     * Importa pacotes STFS (Compatibility Pack / DLCs) do Disco 2 do Dark Souls II:
     * aceita tanto um pacote STFS avulso quanto a ISO inteira do Disco 2 (XISO/Redump).
     */
    fun importDs2Dlc(
        context: Context,
        uri: Uri,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): Ds2DlcInfo {
        onProgress(context.getString(R.string.games_step_iso_header), null)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error(context.getString(R.string.games_err_open_iso))
        val dlcDir = AppPaths.ds2DlcDir().apply { mkdirs() }
        pfd.use {
            FileInputStream(it.fileDescriptor).channel.use { ch ->
                val headBuf = ByteBuffer.allocate(0x364)
                val headN = ch.read(headBuf, 0L)
                val headArr = if (headN > 0) headBuf.array().copyOf(headN) else ByteArray(0)
                when (ImportValidator.detectNonIsoFormat(headArr)) {
                    NonIsoFormat.ZIP -> error(context.getString(R.string.games_err_iso_zip))
                    NonIsoFormat.SEVEN_Z -> error(context.getString(R.string.games_err_iso_archive, "7z"))
                    NonIsoFormat.RAR -> error(context.getString(R.string.games_err_iso_archive, "RAR"))
                    NonIsoFormat.PS4_PKG -> error(context.getString(R.string.games_err_iso_pkg))
                    NonIsoFormat.WIN_EXE -> error(context.getString(R.string.games_err_iso_exe))
                    NonIsoFormat.XBOX_STFS -> {
                        val stfsTid = ImportValidator.inspectStfsTitleId(headArr)
                        if (stfsTid != null && stfsTid != SoulsGame.DS2.titleId) {
                            error(
                                context.getString(
                                    R.string.games_err_stfs_wrong_title,
                                    "%08X".format(stfsTid),
                                    SoulsGame.DS2.titleIdHex,
                                ),
                            )
                        }
                        val rawName = DocumentFile.fromSingleUri(context, uri)?.name
                            ?.substringAfterLast('/')
                            ?.substringAfterLast('\\')
                            ?.trim()
                            .orEmpty()
                        val safeName = if (rawName.isBlank() || rawName == "." || rawName == "..") {
                            "ds2_dlc_${System.currentTimeMillis()}"
                        } else {
                            rawName
                        }
                        val totalSize = ch.size().coerceAtLeast(1L)
                        val dst = File(dlcDir, safeName)
                        onProgress(safeName, 0f)
                        copyRange(ch, 0L, ch.size(), dst) { copied ->
                            onProgress(safeName, (copied.toFloat() / totalSize).coerceIn(0f, 1f))
                        }
                        AppLog.i("import", "DS2 DLC STFS copiado: $safeName (${dst.length()} B)")
                        return inspectDs2Dlc()
                    }
                    null -> Unit
                }

                val disc = Xdvdfs.open(ch)
                    ?: error(context.getString(R.string.games_err_not_stfs))
                val stfsHeader = ByteBuffer.allocate(0x364)
                val packages = disc.files.filter { entry ->
                    if (entry.size < 0x364 ||
                        entry.path.startsWith("\$SystemUpdate", ignoreCase = true) ||
                        entry.path.equals("default.xex", ignoreCase = true)
                    ) {
                        return@filter false
                    }
                    stfsHeader.clear()
                    val n = ch.read(stfsHeader, entry.offset)
                    if (n < 4 || !isStfsMagic(stfsHeader.array(), 0)) return@filter false
                    val tid = ImportValidator.inspectStfsTitleId(stfsHeader.array().copyOf(n))
                    tid == null || tid == SoulsGame.DS2.titleId
                }
                if (packages.isEmpty()) {
                    error(context.getString(R.string.games_err_no_stfs_in_iso))
                }

                val totalBytes = packages.sumOf { p -> p.size }.coerceAtLeast(1L)
                var done = 0L
                for (pkg in packages) {
                    val base = pkg.path.substringAfterLast('/').substringAfterLast('\\').trim()
                    val safeName = if (base.isBlank() || base == "." || base == "..") {
                        "ds2_dlc_${System.currentTimeMillis()}"
                    } else {
                        base
                    }
                    val dst = File(dlcDir, safeName)
                    onProgress(safeName, (done.toFloat() / totalBytes).coerceIn(0f, 1f))
                    copyRange(ch, pkg.offset, pkg.size, dst) { copied ->
                        onProgress(safeName, ((done + copied).toFloat() / totalBytes).coerceIn(0f, 1f))
                    }
                    done += pkg.size
                    AppLog.i("import", "DS2 Disco 2 extraído: ${pkg.path} -> $safeName (${pkg.size} B)")
                }
            }
        }
        return inspectDs2Dlc()
    }

    private fun backupPcSaves(game: SoulsGame): File? {
        if (!game.isPc) return null
        return PcSaves.hold(
            AppPaths.pcGameRootDir(game),
            File(AppPaths.appDir, "games/.pc_saves_hold_${System.currentTimeMillis()}"),
        )
    }

    private fun restorePcSaves(game: SoulsGame, hold: File?) {
        if (hold != null) PcSaves.restore(hold, AppPaths.pcGameRootDir(game))
    }

    private fun checkZipFileOrThrow(ctx: Context, uri: Uri) {
        val head = ByteArray(16)
        val n = ctx.contentResolver.openInputStream(uri)?.use { it.read(head) } ?: -1
        val slice = if (n > 0) head.copyOf(n) else ByteArray(0)
        if (ImportValidator.isZipHeader(slice)) return
        when (ImportValidator.detectNonIsoFormat(slice)) {
            NonIsoFormat.SEVEN_Z -> error(ctx.getString(R.string.games_err_zip_not_zip, "7z"))
            NonIsoFormat.RAR -> error(ctx.getString(R.string.games_err_zip_not_zip, "RAR"))
            NonIsoFormat.WIN_EXE -> error(ctx.getString(R.string.games_err_zip_not_zip, "EXE"))
            NonIsoFormat.PS4_PKG -> error(ctx.getString(R.string.games_err_zip_not_zip, "PKG"))
            NonIsoFormat.XBOX_STFS -> error(ctx.getString(R.string.games_err_zip_not_zip, "STFS"))
            else -> error(ctx.getString(R.string.games_err_zip_not_zip, "?"))
        }
    }

    fun clearFiles(game: SoulsGame) {
        IsoSource.clear(game)
        val savesHold = backupPcSaves(game)
        try {
            AppPaths.gameDir(game).deleteRecursively()
        } finally {
            restorePcSaves(game, savesHold)
        }
        AppLog.i("import", "Arquivos removidos para ${game.id} (saves preservados)")
    }

    fun inspectPtbrPack(game: SoulsGame): PtbrPackInfo {
        val dir = AppPaths.ptbrPackDir(game)
        if (!dir.isDirectory) return PtbrPackInfo(0, 0L)
        var count = 0
        var bytes = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile && !f.name.startsWith(".")) {
                count++
                bytes += f.length()
            }
        }
        val whole = game == SoulsGame.DS1 && dir.listFiles().orEmpty().any {
            it.isFile && it.name.lowercase().let { n -> n.startsWith("dvdbnd") && n.endsWith(".bhd5") }
        }
        return PtbrPackInfo(count, bytes, whole)
    }

    fun clearPtbrPack(game: SoulsGame) {
        AppPaths.ptbrPackDir(game).deleteRecursively()
        AppLog.i("import", "Pacote PT-BR/dublagem removido para ${game.id}")
    }

    private fun validatePtbrOrThrow(ctx: Context, game: SoulsGame, staging: File) {
        val res = ImportValidator.validatePtbrPackDirectory(game, staging)
        if (res.ok) return
        when (res.error) {
            PtbrValidationError.EMPTY -> error(ctx.getString(R.string.games_ptbr_err_empty))
            PtbrValidationError.INSTALLER_EXE -> error(ctx.getString(R.string.games_ptbr_err_exe, res.detail))
            PtbrValidationError.NESTED_ARCHIVE -> error(ctx.getString(R.string.games_ptbr_err_archive, res.detail))
            PtbrValidationError.REMASTERED_UNSUPPORTED -> error(ctx.getString(R.string.games_ptbr_err_remastered))
            PtbrValidationError.XBOX_PACK_ON_PC -> error(ctx.getString(R.string.games_ptbr_err_xbox_on_pc, res.detail))
            PtbrValidationError.PC_PACK_ON_XBOX -> error(ctx.getString(R.string.games_ptbr_err_pc_on_xbox, res.detail))
            PtbrValidationError.WRONG_GAME_ON_DS2 -> error(ctx.getString(R.string.games_ptbr_err_wrong_ds2, res.detail))
            PtbrValidationError.NO_RECOGNIZED_FILES, null -> error(ctx.getString(R.string.games_ptbr_err_unrecognized))
        }
    }

    private fun promoteStagingToDir(staging: File, dstRoot: File) {
        dstRoot.deleteRecursively()
        dstRoot.parentFile?.mkdirs()
        if (!staging.renameTo(dstRoot)) {
            dstRoot.mkdirs()
            staging.copyRecursively(dstRoot, overwrite = true)
            staging.deleteRecursively()
        }
    }

    fun importPtbrPackZip(
        ctx: Context,
        game: SoulsGame,
        uri: Uri,
        onProgress: (detail: String, progress: Float?) -> Unit = { _, _ -> },
    ): PtbrPackInfo {
        val finalRoot = AppPaths.ptbrPackDir(game)
        checkZipFileOrThrow(ctx, uri)
        val staging = File(finalRoot.parentFile, ".ptbr_staging_${System.currentTimeMillis()}").apply {
            deleteRecursively()
            mkdirs()
        }
        val buf = ByteArray(128 * 1024)
        var imported = 0
        try {
            ctx.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zin ->
                    while (true) {
                        val entry = zin.nextEntry ?: break
                        val norm = entry.name.replace('\\', '/').trimStart('/')
                        if (entry.isDirectory || norm.isEmpty() || norm.contains("..") ||
                            norm.startsWith("__MACOSX/")
                        ) {
                            zin.closeEntry()
                            continue
                        }
                        val baseName = norm.substringAfterLast('/')
                        // Protege o executavel original compilado estaticamente (nunca sobrescrever default.xex).
                        if (baseName.equals("default.xex", ignoreCase = true)) {
                            zin.closeEntry()
                            continue
                        }
                        val out = File(staging, norm)
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos ->
                            while (true) {
                                val n = zin.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                            }
                        }
                        zin.closeEntry()
                        imported++
                        if (imported % 8 == 1) onProgress("PT-BR: $baseName", null)
                    }
                }
            } ?: error(ctx.getString(R.string.games_err_open_iso))
            normalizePtbrPackRoot(staging)
            validatePtbrOrThrow(ctx, game, staging)
            promoteStagingToDir(staging, finalRoot)
            AppLog.i("import", "Pacote PT-BR/dublagem ZIP importado para ${game.id}: $imported arquivos")
            return inspectPtbrPack(game)
        } finally {
            staging.deleteRecursively()
        }
    }

    fun importPtbrPackFolder(
        ctx: Context,
        game: SoulsGame,
        treeUri: Uri,
        onProgress: (detail: String, progress: Float?) -> Unit = { _, _ -> },
    ): PtbrPackInfo {
        val src = DocumentFile.fromTreeUri(ctx, treeUri)
            ?: error(ctx.getString(R.string.games_err_bad_folder))
        val finalRoot = AppPaths.ptbrPackDir(game)
        val staging = File(finalRoot.parentFile, ".ptbr_staging_${System.currentTimeMillis()}").apply {
            deleteRecursively()
            mkdirs()
        }
        val buf = ByteArray(128 * 1024)
        var imported = 0
        fun copyTree(doc: DocumentFile, target: File) {
            for (child in doc.listFiles()) {
                val name = child.name ?: continue
                if (child.isDirectory) {
                    val sub = File(target, name).apply { mkdirs() }
                    copyTree(child, sub)
                } else {
                    if (name.equals("default.xex", ignoreCase = true)) continue
                    val out = File(target, name)
                    out.parentFile?.mkdirs()
                    ctx.contentResolver.openInputStream(child.uri)?.use { input ->
                        FileOutputStream(out).use { fos ->
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                    imported++
                    if (imported % 8 == 1) onProgress("PT-BR: $name", null)
                }
            }
        }
        try {
            copyTree(src, staging)
            normalizePtbrPackRoot(staging)
            validatePtbrOrThrow(ctx, game, staging)
            promoteStagingToDir(staging, finalRoot)
            AppLog.i("import", "Pacote PT-BR/dublagem (pasta) importado para ${game.id}: $imported arquivos")
            return inspectPtbrPack(game)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Promove automaticamente pastas wrapper de pacotes da comunidade (ex.: Central de Traducoes,
     * onde ha 1 ou 2 subpastas externas junto com Leia-me.txt / SENHA.txt / .url) para a raiz
     * do overlay `mods/<jogo>/ptbr/`, para que `dvdbnd0.bdt`, `moveu/`, `movna/`, `sound/`,
     * `movie/`, `msg/`, etc. fiquem alinhados com `game:\`.
     */
    private fun normalizePtbrPackRoot(dstRoot: File) {
        val knownPayloadDirs = setOf(
            "sound", "movie", "moveu", "movna", "movjp", "menu", "msg",
            "font", "param", "map", "event", "chr", "obj", "parts", "sfx"
        )
        fun hasDirectPayload(dir: File): Boolean {
            val entries = dir.listFiles() ?: return false
            return entries.any { f ->
                val n = f.name.lowercase()
                (f.isDirectory && n in knownPayloadDirs) ||
                    (f.isFile && (n.endsWith(".bdt") || n.endsWith(".bhd5") ||
                        n.endsWith(".bhd") || n.endsWith(".fsb") || n.endsWith(".fev") ||
                        n.endsWith(".fmg") || n.endsWith(".bnd") || n.endsWith(".dcx") ||
                        n.endsWith(".msgbnd") || n.endsWith(".wmv")))
            }
        }
        if (hasDirectPayload(dstRoot)) return

        fun findPayloadDir(dir: File, depth: Int): File? {
            if (depth > 4) return null
            val subdirs = dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
            for (sub in subdirs) {
                if (hasDirectPayload(sub)) return sub
            }
            for (sub in subdirs) {
                findPayloadDir(sub, depth + 1)?.let { return it }
            }
            return null
        }

        val payloadDir = findPayloadDir(dstRoot, 0) ?: return
        val staging = File(dstRoot.parentFile, "${dstRoot.name}._promote_${System.currentTimeMillis()}")
        if (!payloadDir.renameTo(staging)) return
        dstRoot.listFiles()?.forEach { it.deleteRecursively() }
        staging.listFiles()?.forEach { child ->
            child.renameTo(File(dstRoot, child.name))
        }
        staging.deleteRecursively()
    }

    private fun copyRange(
        src: FileChannel,
        offset: Long,
        length: Long,
        dst: File,
        onBytesCopied: (Long) -> Unit = {},
    ) {
        dst.parentFile?.mkdirs()
        var left = length
        FileOutputStream(dst).channel.use { out ->
            var pos = offset
            var copied = 0L
            val buf = ByteBuffer.allocateDirect(4 shl 20)
            while (left > 0) {
                buf.clear()
                buf.limit(minOf(left, buf.capacity().toLong()).toInt())
                val n = src.read(buf, pos)
                if (n <= 0) break
                buf.flip()
                while (buf.hasRemaining()) out.write(buf)
                pos += n
                left -= n
                copied += n
                onBytesCopied(copied)
            }
        }
        if (left > 0) { // imagem cortada: antes o pedaco que faltava passava em silencio
            dst.delete()
            error("${dst.name}: ${length - left} / $length B")
        }
    }

    // SHA-1 do DARKSOULS.exe (17 MB) so e recalculado quando o arquivo muda (tamanho/data).
    private data class ExeStamp(val path: String, val size: Long, val mtime: Long)
    private var pcExeShaCache: Pair<ExeStamp, String?>? = null

    @Synchronized
    private fun pcExeSha1Short(exe: File): String? {
        val stamp = ExeStamp(exe.absolutePath, exe.length(), exe.lastModified())
        pcExeShaCache?.let { (k, v) -> if (k == stamp) return v }
        val sha = runCatching { sha1File(exe).take(12) }.getOrNull()
        pcExeShaCache = stamp to sha
        return sha
    }

    fun inspectPc(game: SoulsGame): GameInstallInfo {
        val dir = AppPaths.gameDir(game)
        val exe = AppPaths.pcExeFile(game)
        if (!exe.isFile) {
            return GameInstallInfo(game, InstallStatus.MISSING, fromIso = false, xexFound = false)
        }
        val pcRoot = AppPaths.pcGameRootDir(game)
        val diskFiles = dir.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
        val hasBdt = pcRoot.listFiles()?.any { it.isFile && it.name.equals("dvdbnd0.bdt", ignoreCase = true) } == true
        val sha = pcExeSha1Short(exe)
        val known = game.knownXexSha1
        val versionMismatch = known != null && sha != null && !known.startsWith(sha, ignoreCase = true)
        val status = if (hasBdt) InstallStatus.READY else InstallStatus.PARTIAL
        return GameInstallInfo(
            game = game,
            status = status,
            fromIso = false,
            xexFound = true,
            xexTitleId = "PC-211420",
            xexSha1Short = sha,
            fileCount = diskFiles.size,
            totalBytes = diskFiles.sumOf { it.length() },
            versionMismatch = versionMismatch,
        )
    }

    /** Importa a pasta DATA do Dark Souls PC a partir de um arquivo .ZIP (valida DARKSOULS.exe + dvdbnd0.bdt). */
    fun importPcZip(
        context: Context,
        game: SoulsGame,
        uri: Uri,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): GameInstallInfo {
        val finalDir = AppPaths.gameDir(game)
        checkZipFileOrThrow(context, uri)
        val staging = File(finalDir.parentFile, ".staging_${game.id}_${System.currentTimeMillis()}").apply {
            deleteRecursively()
            mkdirs()
        }
        onProgress(context.getString(R.string.pc_zip_opening), null)
        try {
            val extractedRels = ArrayList<String>()
            try {
                context.contentResolver.openInputStream(uri)?.use { raw ->
                    ZipInputStream(raw.buffered(256 * 1024)).use { zis ->
                        val buf = ByteArray(256 * 1024)
                        var count = 0
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            val norm = entry.name.replace('\\', '/').trimStart('/')
                            if (norm.contains("..") || entry.isDirectory || norm.isEmpty() || norm.startsWith("__MACOSX/")) {
                                zis.closeEntry()
                                continue
                            }
                            val dst = File(staging, norm)
                            dst.parentFile?.mkdirs()
                            FileOutputStream(dst).use { out ->
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                            extractedRels += norm
                            zis.closeEntry()
                            count++
                            if (count == 1 || count % 5 == 0) {
                                onProgress(context.getString(R.string.pc_zip_extracting, norm, count), null)
                            }
                        }
                    }
                } ?: error(context.getString(R.string.pc_zip_open_fail))
            } catch (e: java.util.zip.ZipException) {
                val msg = e.message.orEmpty()
                if (msg.contains("compression method", ignoreCase = true)) {
                    error(context.getString(R.string.pc_zip_unsupported_method))
                }
                throw e
            }

            val prefix = runCatching { ImportValidator.resolvePcRootPrefix(extractedRels) }.getOrElse {
                mapFolderPrefixError(context, it.message ?: "PC_NO_EXE")
            }
            val sourceRoot = if (prefix.isEmpty()) staging else File(staging, prefix.trimEnd('/'))
            val savesHold = backupPcSaves(game)
            try {
                promoteStagingToDir(sourceRoot, finalDir)
            } finally {
                restorePcSaves(game, savesHold)
            }
            return inspectPc(game)
        } finally {
            staging.deleteRecursively()
        }
    }

    fun sha1File(f: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        val buf = ByteArray(512 * 1024)
        f.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
