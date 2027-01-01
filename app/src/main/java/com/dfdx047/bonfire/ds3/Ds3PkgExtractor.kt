// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import com.dfdx047.bonfire.data.msg
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Extrator nativo de arquivos .PKG de PS4 (fake PKG / fPKG) para Dark Souls III.
 * Executa o binario embutido `libpkgtool.so` (ps4-pkg-tool, shadPS4 PKG/PFS, GPL-2.0)
 * diretamente do `nativeLibraryDir`, relatando progresso em bytes (`Progress-bytes: done total`).
 */
object Ds3PkgExtractor {
    private const val TAG = "ds3_pkg"
    const val PKG_TOOL_BIN = "libpkgtool.so"
    private const val MIB = 1L shl 20
    private const val GIB = 1L shl 30
    private const val MARGIN_BYTES = 512L * MIB
    private val PROGRESS_RE = Regex("""^Progress-bytes:\s+(\d+)\s+(\d+)\s*$""")
    private val LAST_NAMES = setOf("eboot.bin", "sce_sys", "param.sfo")

    /** UPDATE: atualizacao de uma versao sem codigo nativo; OTHER_VERSION: o mesmo para um jogo base. */
    enum class VersionFit { OK, UPDATE, OTHER_VERSION }

    /**
     * D6 (issue #22): o que o pacote faz com a versao do jogo. CATEGORY "gp" e o update, que troca o eboot.bin; "ac" e
     * DLC, que nao mexe nele. So roda a versao que tem codigo nativo no APK; quem importou o proprio AOT sabe de que
     * versao ele e.
     */
    fun versionFit(category: String?, appVer: String?): VersionFit = when {
        category.equals("ac", ignoreCase = true) -> VersionFit.OK
        category.orEmpty().startsWith("gp", ignoreCase = true) ->
            if (appVer in Ds3Runtime.AOT_VERSIONS) VersionFit.OK else VersionFit.UPDATE
        appVer != null && appVer !in Ds3Runtime.AOT_VERSIONS -> VersionFit.OTHER_VERSION
        else -> VersionFit.OK
    }

    data class PkgInfo(
        val file: File,
        val contentId: String,
        val titleId: String?,
        val category: String?,
        val appVer: String?,
        val title: String?,
        val pkgSize: Long,
    ) {
        val isBaseGame: Boolean get() = category.equals("gd", ignoreCase = true)
        val isUpdate: Boolean get() = category.equals("gp", ignoreCase = true)
        val isDlc: Boolean get() = category.equals("ac", ignoreCase = true)
        val isDs3Title: Boolean get() = titleId != null && titleId in Ds3Runtime.TITLES
    }

    data class ProgressUpdate(
        val bytesDone: Long,
        val bytesTotal: Long,
        val phase: String,
    ) {
        val fraction: Float?
            get() = if (bytesTotal > 0L) (bytesDone.toDouble() / bytesTotal.toDouble()).toFloat().coerceIn(0f, 1f) else null
    }

    data class ExtractResult(
        val ok: Boolean,
        val gameDir: File? = null,
        val info: PkgInfo? = null,
        val error: String? = null,
    )

    class PkgProblem(message: String) : Exception(message)

    fun toolFile(ctx: Context): File = File(Ds3Runtime.libDir(ctx), PKG_TOOL_BIN)

    fun isToolPresent(ctx: Context): Boolean = toolFile(ctx).let { it.isFile && it.canExecute() }

    /** Le o cabecalho big-endian do .PKG (magic 0x7F 'C' 'N' 'T') e o param.sfo interno. */
    fun inspectPkg(file: File): PkgInfo {
        if (!file.isFile) throw PkgProblem(msg("Arquivo .PKG não encontrado: ${file.path}", ".PKG not found: ${file.path}"))
        val fileLen = file.length()
        if (fileLen < 0x440L) throw PkgProblem(msg("Arquivo .PKG incompleto ou muito pequeno (${file.name})", "The .PKG is incomplete or too small (${file.name})"))
        RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(0x440)
            raf.readFully(head)
            if (head[0] != 0x7f.toByte() || head[1] != 'C'.code.toByte() ||
                head[2] != 'N'.code.toByte() || head[3] != 'T'.code.toByte()
            ) {
                throw PkgProblem(msg("${file.name} não é um arquivo .PKG de PS4 válido", "${file.name} is not a valid PS4 .PKG"))
            }
            var end = 0x40
            while (end < 0x64 && head[end] != 0.toByte()) end++
            val contentId = String(head, 0x40, end - 0x40, Charsets.ISO_8859_1).trim()
            val pkgSize = be64(head, 0x430)
            if (pkgSize > 0L && pkgSize > fileLen) {
                throw PkgProblem(msg("${file.name} está incompleto (${formatSize(fileLen)} de ${formatSize(pkgSize)}). Baixe ou copie novamente.", "${file.name} is incomplete (${formatSize(fileLen)} of ${formatSize(pkgSize)}). Download or copy it again."))
            }
            val entryCount = be32(head, 0x10).coerceAtMost(4096L).toInt()
            val tableOffset = be32(head, 0x18)
            var sfo: Map<String, Any>? = null
            if (tableOffset > 0L && tableOffset + entryCount.toLong() * 32L <= fileLen) {
                runCatching {
                    raf.seek(tableOffset)
                    val entry = ByteArray(32)
                    for (i in 0 until entryCount) {
                        raf.readFully(entry)
                        val id = be32(entry, 0)
                        val off = be32(entry, 16)
                        val size = be32(entry, 20)
                        if (id == 0x1000L && size in 20L..MIB && off + size <= fileLen) {
                            val data = ByteArray(size.toInt())
                            raf.seek(off)
                            raf.readFully(data)
                            sfo = Sfo.parse(data)
                            break
                        }
                    }
                }
            }
            val titleId = (sfo?.get("TITLE_ID")?.toString()?.takeIf { it.isNotBlank() })
                ?: contentId.takeIf { it.length >= 16 }?.substring(7, 16)
            val category = sfo?.get("CATEGORY")?.toString()?.takeIf { it.isNotBlank() }
            val appVer = sfo?.get("APP_VER")?.toString()?.takeIf { it.isNotBlank() }
                ?: sfo?.get("VERSION")?.toString()?.takeIf { it.isNotBlank() }
            val title = sfo?.get("TITLE")?.toString()?.takeIf { it.isNotBlank() }
            return PkgInfo(
                file = file,
                contentId = contentId,
                titleId = titleId,
                category = category,
                appVer = appVer,
                title = title,
                pkgSize = if (pkgSize > 0L) pkgSize else fileLen,
            )
        }
    }

    /** Procura arquivos .pkg em Download/ e DS3/ para oferecer importacao rapida com 1 toque. */
    fun pkgCandidates(): List<File> {
        val sd = Environment.getExternalStorageDirectory()
        val found = ArrayList<File>()
        val roots = listOf(File(sd, "Download"), File(sd, "DS3"))
        for (root in roots) {
            if (!root.isDirectory) continue
            root.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".pkg", ignoreCase = true) && f.length() >= 0x440L) {
                    found += f
                } else if (f.isDirectory) {
                    f.listFiles()?.forEach { sub ->
                        if (sub.isFile && sub.name.endsWith(".pkg", ignoreCase = true) && sub.length() >= 0x440L) {
                            found += sub
                        }
                    }
                }
            }
        }
        return found.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.path) }
            .sortedByDescending { it.length() }
            .take(6)
    }

    /** Converte um Document URI do seletor SAF (primary:Download/xxx.pkg) para caminho real em disco. */
    fun docUriToPath(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        return docIdToPath(id, Environment.getExternalStorageDirectory().path)
    }

    internal fun docIdToPath(docId: String, primaryRoot: String): String? {
        val raw = docId.removePrefix("raw:")
        if (docId.startsWith("raw:")) return raw
        val colon = docId.indexOf(':')
        if (colon < 0) return null
        val vol = docId.substring(0, colon)
        val rel = docId.substring(colon + 1).trimStart('/')
        return when {
            vol.equals("primary", ignoreCase = true) -> if (rel.isEmpty()) primaryRoot else "$primaryRoot/$rel"
            vol.isNotEmpty() && !vol.equals("home", ignoreCase = true) -> "/storage/$vol/$rel"
            else -> null
        }
    }

    internal fun parseProgressLine(line: String): Pair<Long, Long>? {
        val m = PROGRESS_RE.matchEntire(line.trim()) ?: return null
        val done = m.groupValues[1].toLongOrNull() ?: return null
        val total = m.groupValues[2].toLongOrNull() ?: return null
        return done to total
    }

    /**
     * Extrai um .PKG do Dark Souls III (jogo base `gd`, update `gp` ou DLC `ac`) usando `libpkgtool.so`.
     * - Para jogo base (`gd`), extrai para `<destParent>/<TITLE_ID>` (ex.: `/storage/emulated/0/DS3/CUSA07439`).
     * - Para DLC (`ac`), mescla sobre o `existingGameDir` (se informado e valido) ou `<destParent>/<TITLE_ID>`.
     * - Update (`gp`) nao toca no jogo: fica inteiro em `<jogo>-update` (Ds3Overlay) e pode ser desligado ou removido.
     */
    fun extractPkg(
        ctx: Context,
        pkgFile: File,
        existingGameDir: String = "",
        onProgress: (ProgressUpdate) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ExtractResult {
        val tool = toolFile(ctx)
        if (!tool.isFile || !tool.canExecute()) {
            return ExtractResult(false, error = msg("Extrator de PKG ($PKG_TOOL_BIN) não encontrado neste APK.", "PKG extractor ($PKG_TOOL_BIN) missing from this APK."))
        }
        val info = try {
            inspectPkg(pkgFile)
        } catch (e: PkgProblem) {
            return ExtractResult(false, error = e.message)
        }
        if (!info.isDs3Title) {
            return ExtractResult(
                false,
                info = info,
                error = msg("${pkgFile.name} é de ${info.titleId ?: "outro jogo"}, não Dark Souls III (${Ds3Runtime.TITLES.joinToString()}).", "${pkgFile.name} is ${info.titleId ?: "another game"}, not Dark Souls III (${Ds3Runtime.TITLES.joinToString()})."),
            )
        }
        if (!info.isBaseGame && !info.isUpdate && !info.isDlc) {
            return ExtractResult(
                false,
                info = info,
                error = msg("${pkgFile.name} tem categoria '${info.category ?: "?"}' não suportada (aceitos: jogo base gd, update gp ou DLC ac).", "${pkgFile.name} has unsupported category '${info.category ?: "?"}' (accepted: base game gd, update gp or DLC ac)."),
            )
        }

        val titleId = info.titleId!!
        val targetGameDir = resolveTargetGameDir(titleId, existingGameDir)
        val parentDir = targetGameDir.parentFile ?: File(AppPaths.appDir, "games/ds3")
        if (!parentDir.isDirectory && !parentDir.mkdirs()) {
            return ExtractResult(false, info = info, error = msg("Não foi possível criar pasta de destino: ${parentDir.path}", "Could not create the destination folder: ${parentDir.path}"))
        }

        // Se for update/DLC sem jogo base instalado, avisa claramente.
        if ((info.isUpdate || info.isDlc) && !File(targetGameDir, "eboot.bin").isFile) {
            return ExtractResult(
                false,
                info = info,
                error = "Instale primeiro o .PKG do jogo base ($titleId) antes de aplicar o ${if (info.isUpdate) "update" else "DLC"}.",
            )
        }

        // Remove sobras de staging de extracoes interrompidas
        cleanOldStaging(parentDir)
        val staging = File(parentDir, ".staging-${randomHex()}")
        if (!staging.mkdirs()) {
            return ExtractResult(false, info = info, error = msg("Não foi possível criar pasta temporária em ${parentDir.path}", "Could not create a temporary folder in ${parentDir.path}"))
        }

        AppLog.i(TAG, "Extraindo ${pkgFile.name} (${info.titleId} ${info.category} ${info.appVer ?: ""}) -> ${targetGameDir.path}")
        onProgress(ProgressUpdate(0L, info.pkgSize, "Extraindo ${pkgFile.name}..."))

        try {
            runPkgTool(tool, pkgFile, staging, parentDir, onProgress, isCancelled)

            val extractedRoot = findExtractedRoot(staging)
                ?: throw PkgProblem(msg("A extração terminou sem pasta de saída em ${staging.name}.", "The extraction ended without an output folder in ${staging.name}."))

            onProgress(ProgressUpdate(0L, 0L, "Movendo arquivos para ${targetGameDir.name}..."))
            if (info.isUpdate) {
                installUpdate(extractedRoot, targetGameDir)
                staging.deleteRecursively()
                AppLog.i(TAG, "Update ${info.appVer ?: "?"} instalado ao lado de ${targetGameDir.path}")
                return ExtractResult(true, gameDir = targetGameDir, info = info)
            }
            if (info.isBaseGame && !targetGameDir.exists()) {
                if (!extractedRoot.renameTo(targetGameDir)) {
                    mergeTree(extractedRoot, targetGameDir, isCancelled)
                }
            } else {
                mergeTree(extractedRoot, targetGameDir, isCancelled)
            }
            staging.deleteRecursively()

            val chk = Ds3Runtime.checkGame(targetGameDir.path)
            if (!chk.ok) {
                return ExtractResult(false, gameDir = targetGameDir, info = info, error = chk.problem ?: msg("Dump extraído incompleto.", "The extracted dump is incomplete."))
            }
            AppLog.i(TAG, "PKG extraído com sucesso em ${targetGameDir.path} (${chk.titleId} ${chk.version ?: ""})")
            return ExtractResult(true, gameDir = targetGameDir, info = info)
        } catch (_: CancellationException) {
            staging.deleteRecursively()
            AppLog.i(TAG, "Extração de ${pkgFile.name} cancelada pelo usuário.")
            return ExtractResult(false, info = info, error = msg("Extração cancelada.", "Extraction cancelled."))
        } catch (e: PkgProblem) {
            staging.deleteRecursively()
            AppLog.w(TAG, "Falha ao extrair ${pkgFile.name}: ${e.message}")
            return ExtractResult(false, info = info, error = e.message)
        } catch (t: Throwable) {
            staging.deleteRecursively()
            AppLog.e(TAG, "Erro inesperado ao extrair ${pkgFile.name}", t)
            return ExtractResult(false, info = info, error = t.message ?: t.toString())
        }
    }

    /** Troca o update inteiro de uma vez: o anterior so sai depois que o novo esta no lugar. */
    private fun installUpdate(extracted: File, gameDir: File) {
        val dst = Ds3Overlay.updateDir(gameDir)
        val old = File(dst.parentFile, ".${dst.name}-anterior")
        if (old.exists()) old.deleteRecursively()
        if (dst.exists() && !dst.renameTo(old)) throw PkgProblem(msg("Não foi possível substituir a atualização em ${dst.path}.", "Could not replace the update at ${dst.path}."))
        if (!extracted.renameTo(dst) || Ds3Overlay.installedUpdate(gameDir.path) == null) {
            dst.deleteRecursively()
            old.renameTo(dst)
            throw PkgProblem(msg("A atualização extraída está incompleta.", "The extracted update is incomplete."))
        }
        old.deleteRecursively()
    }

    private fun resolveTargetGameDir(titleId: String, existingGameDir: String): File {
        if (existingGameDir.isNotBlank()) {
            val cur = File(existingGameDir)
            if (cur.isDirectory && (cur.name.equals(titleId, ignoreCase = true) || File(cur, "eboot.bin").isFile)) {
                return cur
            }
        }
        val sd = Environment.getExternalStorageDirectory()
        val ds3Root = File(sd, "DS3")
        return if (ds3Root.isDirectory || ds3Root.mkdirs()) {
            File(ds3Root, titleId)
        } else {
            File(AppPaths.appDir, "games/ds3/$titleId")
        }
    }

    private fun runPkgTool(
        tool: File,
        pkgFile: File,
        staging: File,
        spaceDir: File,
        onProgress: (ProgressUpdate) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val pb = ProcessBuilder(tool.path, pkgFile.path, staging.path).redirectErrorStream(true)
        pb.environment().remove("LD_LIBRARY_PATH")
        pb.environment().remove("LD_PRELOAD")
        val process = try {
            pb.start()
        } catch (e: Exception) {
            throw PkgProblem(msg("Não foi possível iniciar o extrator de PKG: ${e.message}", "Could not start the PKG extractor: ${e.message}"))
        }
        runCatching { process.outputStream.close() }

        val watch = Thread {
            while (process.isAlive) {
                if (isCancelled()) {
                    process.destroy()
                    if (!runCatching { process.waitFor(4, TimeUnit.SECONDS) }.getOrDefault(false)) {
                        process.destroyForcibly()
                    }
                    return@Thread
                }
                try {
                    Thread.sleep(120)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.apply {
            isDaemon = true
            name = "Ds3PkgCancelWatch"
            start()
        }

        val tail = ArrayDeque<String>()
        var spaceChecked = false
        val exitCode: Int
        try {
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val prog = parseProgressLine(line)
                    if (prog != null) {
                        val (done, total) = prog
                        if (!spaceChecked && total > 0L) {
                            spaceChecked = true
                            val free = freeBytes(spaceDir)
                            if (free > 0L && free < total + MARGIN_BYTES) {
                                process.destroyForcibly()
                                throw PkgProblem(
                                    msg("Espaço livre insuficiente: necessário ${formatSize(total + MARGIN_BYTES)}, disponível ${formatSize(free)}.", "Not enough free space: ${formatSize(total + MARGIN_BYTES)} needed, ${formatSize(free)} available.")
                                )
                            }
                        }
                        onProgress(ProgressUpdate(done, total, "Extraindo ${pkgFile.name}..."))
                    } else if (line.isNotBlank()) {
                        if (tail.size >= 12) tail.removeFirst()
                        tail.addLast(line.trim())
                    }
                }
            }
            exitCode = process.waitFor()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException()
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                runCatching { process.waitFor(2, TimeUnit.SECONDS) }
            }
            watch.interrupt()
        }

        if (isCancelled()) throw CancellationException()
        if (exitCode != 0) {
            val free = freeBytes(spaceDir)
            if (free in 1L..(16L * MIB)) {
                throw PkgProblem(msg("Espaço em disco esgotado durante a extração do PKG.", "The storage filled up while extracting the PKG."))
            }
            val msg = tail.joinToString("\n")
            AppLog.w(TAG, "libpkgtool.so exit=$exitCode:\n$msg")
            when {
                msg.contains("file size is different", ignoreCase = true) ||
                    msg.contains("bigger than pkg size", ignoreCase = true) ->
                    throw PkgProblem(msg("Arquivo .PKG corrompido ou incompleto.", "The .PKG is damaged or incomplete."))
                msg.contains("Unsafe file name", ignoreCase = true) ->
                    throw PkgProblem(msg("O arquivo .PKG contém caminhos inválidos.", "The .PKG has invalid paths."))
                else ->
                    throw PkgProblem(msg("Falha ao extrair .PKG (apenas fake PKGs / fPKG de PS4 não criptografados são suportados).", "Could not extract the .PKG (only unencrypted PS4 fPKG files are supported)."))
            }
        }
    }

    private fun findExtractedRoot(staging: File): File? {
        val dirs = staging.listFiles()?.filter { it.isDirectory } ?: return null
        return if (dirs.size == 1) dirs[0] else staging.takeIf { File(it, "eboot.bin").isFile || File(it, "sce_sys").isDirectory }
    }

    private fun mergeTree(src: File, dst: File, isCancelled: () -> Boolean) {
        if (dst.exists() && !dst.isDirectory) dst.delete()
        if (!dst.isDirectory) dst.mkdirs()
        val existing = HashMap<String, String>()
        dst.list()?.forEach { n -> existing.putIfAbsent(n.lowercase(Locale.ROOT), n) }
        val names = (src.list() ?: emptyArray()).sortedWith(
            compareBy<String>({ it.lowercase(Locale.ROOT) in LAST_NAMES }, { it })
        )
        for (name in names) {
            if (isCancelled()) throw CancellationException()
            val srcEntry = File(src, name)
            val realDstName = existing[name.lowercase(Locale.ROOT)] ?: name
            val dstEntry = File(dst, realDstName)
            if (srcEntry.isDirectory) {
                mergeTree(srcEntry, dstEntry, isCancelled)
            } else {
                if (dstEntry.isDirectory) dstEntry.deleteRecursively()
                if (dstEntry.exists()) dstEntry.delete()
                if (!srcEntry.renameTo(dstEntry)) {
                    srcEntry.copyTo(dstEntry, overwrite = true)
                    srcEntry.delete()
                }
            }
        }
    }

    private fun cleanOldStaging(parent: File) {
        parent.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name.startsWith(".staging-")) {
                runCatching { f.deleteRecursively() }
            }
        }
    }

    private fun freeBytes(dir: File): Long = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(0L)

    private fun randomHex(): String {
        val b = ByteArray(4)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= GIB -> String.format(Locale.US, "%.1f GB", bytes.toDouble() / GIB)
        bytes >= MIB -> String.format(Locale.US, "%.0f MB", bytes.toDouble() / MIB)
        else -> "$bytes B"
    }

    private fun be32(d: ByteArray, at: Int): Long =
        ((d[at].toLong() and 0xff) shl 24) or ((d[at + 1].toLong() and 0xff) shl 16) or
            ((d[at + 2].toLong() and 0xff) shl 8) or (d[at + 3].toLong() and 0xff)

    private fun be64(d: ByteArray, at: Int): Long = (be32(d, at) shl 32) or be32(d, at + 4)
}
