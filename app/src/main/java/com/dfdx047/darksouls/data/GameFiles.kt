package com.dfdx047.darksouls.data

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

enum class InstallStatus { MISSING, READY, PARTIAL }

data class GameInstallInfo(
    val game: SoulsGame,
    val status: InstallStatus,
    val fromIso: Boolean,
    val xexFound: Boolean,
    val xexTitleId: String? = null,
    val xexSha1Short: String? = null,
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
) {
    val ready: Boolean get() = status == InstallStatus.READY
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

    fun inspect(game: SoulsGame): GameInstallInfo {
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
        val sha = runCatching { sha1File(xex).take(12) }.getOrNull()

        val isoFiles = if (iso != null) IsoSource.files(game) else null
        val diskFiles = dir.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
        val count = isoFiles?.size ?: diskFiles.size
        val bytes = if (iso != null) iso.second else diskFiles.sumOf { it.length() }

        val validXex = ids != null
        val hasContent = if (iso != null) isoFiles != null && isoFiles.isNotEmpty() else diskFiles.size >= 2
        val status = when {
            validXex && hasContent -> InstallStatus.READY
            else -> InstallStatus.PARTIAL
        }
        return GameInstallInfo(
            game = game,
            status = status,
            fromIso = iso != null,
            xexFound = true,
            xexTitleId = titleHex,
            xexSha1Short = sha,
            fileCount = count,
            totalBytes = bytes,
        )
    }

    /** Importa direto de uma imagem ISO Xbox 360 (XISO/Redump), extraindo apenas default.xex ou tudo se SAF nao persistir. */
    fun importIso(
        context: Context,
        game: SoulsGame,
        uri: Uri,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): GameInstallInfo {
        onProgress("Lendo cabeçalho da ISO…", null)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Não foi possível abrir o arquivo ISO.")
        val totalSize = pfd.statSize
        pfd.use {
            FileInputStream(it.fileDescriptor).channel.use { ch ->
                val disc = Xdvdfs.open(ch) ?: error("Imagem não reconhecida como disco Xbox 360 (XISO/Redump).")
                val xexEntry = disc.files.firstOrNull { f -> f.path.equals("default.xex", ignoreCase = true) }
                    ?: error("default.xex não encontrado na raiz do disco.")

                val dir = AppPaths.gameDir(game).apply { mkdirs() }
                val xexDst = AppPaths.xexFile(game)
                onProgress("Extraindo default.xex…", 0.15f)
                copyRange(ch, xexEntry.offset, xexEntry.size, xexDst)

                val header = ByteArray(minOf(xexDst.length(), 65536L).toInt())
                xexDst.inputStream().use { s -> s.read(header) }
                val ids = xexIds(header) ?: error("default.xex inválido (não é XEX2).")
                AppLog.i("import", "${game.id} ISO XEX2 TitleID=%08X MediaID=%08X".format(ids.first, ids.second))

                if (IsoSource.save(game, uri, totalSize)) {
                    onProgress("ISO vinculada!", 1f)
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
        return inspect(game)
    }

    /** Importa a partir de uma pasta ja extraida (contendo default.xex e os arquivos de dados). */
    fun importFolder(
        context: Context,
        game: SoulsGame,
        treeUri: Uri,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): GameInstallInfo {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: error("Pasta inválida.")
        val files = ArrayList<Pair<DocumentFile, String>>()
        fun walk(doc: DocumentFile, prefix: String) {
            for (child in doc.listFiles()) {
                val name = child.name ?: continue
                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                if (child.isDirectory) walk(child, rel) else files += child to rel
            }
        }
        onProgress("Listando arquivos…", null)
        walk(root, "")
        val hasXex = files.any { it.second.equals("default.xex", ignoreCase = true) }
        if (!hasXex) error("default.xex não encontrado na pasta selecionada.")

        IsoSource.clear(game)
        val dstRoot = AppPaths.gameDir(game).apply { mkdirs() }
        val total = files.sumOf { it.first.length().coerceAtLeast(1L) }.coerceAtLeast(1L)
        var done = 0L
        val buf = ByteArray(1 shl 20)
        for ((doc, rel) in files) {
            val outFile = File(dstRoot, rel)
            outFile.parentFile?.mkdirs()
            context.contentResolver.openInputStream(doc.uri)?.use { input ->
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
        return inspect(game)
    }

    fun clearFiles(game: SoulsGame) {
        IsoSource.clear(game)
        AppPaths.gameDir(game).deleteRecursively()
        AppLog.i("import", "Arquivos removidos para ${game.id}")
    }

    private fun copyRange(src: FileChannel, offset: Long, length: Long, dst: File) {
        dst.parentFile?.mkdirs()
        FileOutputStream(dst).channel.use { out ->
            var pos = offset
            var left = length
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
            }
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
