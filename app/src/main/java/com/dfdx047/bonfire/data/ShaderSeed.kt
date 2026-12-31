package com.dfdx047.bonfire.data

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * X10: monta, a partir dos arquivos do jogo do usuario, os shaders que a receita `assets/shader_seed/<jogo>.bin` aponta, para o
 * renderizador compilar os pipelines antes de o jogo precisar deles. O APK nao leva codigo do jogo: a receita so tem arquivo,
 * posicao e as palavras de formato de vertice que o D3D preenche. Gerada por tools/shader_seed/build.py (formato descrito la).
 *
 * Quem confere o hash de cada shader e o renderizador; um jogo de outra regiao ou versao so perde os shaders que diferem.
 */
object ShaderSeed {
    /** Le um trecho de um arquivo do jogo; null quando ele nao existe ou e curto. */
    fun interface Source {
        fun read(path: String, offset: Long, size: Int): ByteArray?
    }

    class Result(val shaders: ByteArray, val pipelines: ByteArray, val built: Int, val total: Int)

    private const val MAX_ENTRY = 64 * 1024 * 1024
    private val TITLE = mapOf("ds1" to "4E4D083A", "ds2" to "465307E4")

    /** Prepara os arquivos se a receita ou o jogo mudou. Chamar fora da thread principal. */
    @JvmStatic
    fun prepare(context: Context, game: SoulsGame) {
        val title = TITLE[game.id] ?: return
        try {
            val recipe = context.assets.open("shader_seed/${game.id}.bin").use { it.readBytes() }
            val dir = File(AppPaths.appDir, "${game.id}/cache/shaders/shareable")
            val stamp = File(dir, "$title.seed.id")
            val iso = IsoSource.current(game)
            val origin = iso?.toString() ?: gameRoot(game).let { r -> File(r, "Default.xex").takeIf { it.isFile } ?: File(r, "default.xex") }.let { "${it.length()} ${it.lastModified()}" }
            val id = "${CRC32().apply { update(recipe) }.value} $origin"
            val shaders = File(dir, "$title.seed.xsh")
            val pipelines = File(dir, "$title.seed.vk.xpso")
            if (shaders.isFile && pipelines.isFile && runCatching { stamp.readText() }.getOrNull() == id) return
            val start = System.nanoTime()
            val result = withSource(context, game) { assemble(recipe, it) } ?: return
            dir.mkdirs()
            stamp.delete()
            if (result.built == 0) {
                // Sem carimbo: a proxima abertura tenta de novo.
                shaders.delete()
                pipelines.delete()
                AppLog.w("game", "X10: nenhum shader da receita foi achado em ${iso?.toString() ?: gameRoot(game).path}", null)
                return
            }
            shaders.writeBytes(result.shaders)
            pipelines.writeBytes(result.pipelines)
            stamp.writeText(id)
            AppLog.i("game", "X10: ${result.built} de ${result.total} shaders montados do jogo em ${(System.nanoTime() - start) / 1_000_000} ms")
        } catch (e: Exception) {
            AppLog.w("game", "X10: a lista de shaders nao foi montada; o jogo segue compilando conforme precisa", e)
        }
    }

    /** A pasta que o renderizador vai usar: a do app, ou a que o cvars.txt do usuario indicar. */
    private fun gameRoot(game: SoulsGame): File =
        System.getenv("REX_GAME_DATA_ROOT")?.takeIf { it.isNotBlank() }?.let(::File) ?: AppPaths.gameDir(game)

    private fun <T> withSource(context: Context, game: SoulsGame, use: (Source) -> T): T? {
        val iso = IsoSource.current(game)
        if (iso == null) {
            val root = gameRoot(game)
            return use(Source { path, offset, size ->
                val file = File(root, path)
                if (!file.isFile) null else RandomAccessFile(file, "r").use { read(it.channel, offset, size, file.length()) }
            })
        }
        return context.contentResolver.openFileDescriptor(iso.first, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                val files = Xdvdfs.open(ch)?.files?.associateBy { it.path.replace('\\', '/').trim('/').lowercase() } ?: return null
                use(Source { path, offset, size -> files[path.lowercase()]?.let { read(ch, it.offset + offset, size, it.offset + it.size) } })
            }
        }
    }

    /** `size` negativo le ate o fim do arquivo. */
    private fun read(ch: FileChannel, at: Long, size: Int, end: Long): ByteArray? {
        val n = if (size < 0) end - at else size.toLong()
        if (at < 0 || n < 0 || n > MAX_ENTRY || at + n > end) return null
        val b = ByteBuffer.allocate(n.toInt())
        while (b.hasRemaining()) if (ch.read(b, at + b.position()) <= 0) return null
        return b.array()
    }

    fun assemble(recipe: ByteArray, source: Source): Result {
        val r = ByteBuffer.wrap(recipe).order(ByteOrder.LITTLE_ENDIAN)
        require(r.int == 0x32445342) { "receita desconhecida" }
        val sourceCount = r.int
        val shaderCount = r.int
        val pipelineCount = r.int
        val recordSize = r.int
        val version = r.int
        val armCount = r.int
        val names = List(sourceCount) { ByteArray(r.short.toInt() and 0xFFFF).also(r::get).toString(Charsets.UTF_8) }
        val open = Opener(source)
        val out = ByteArrayOutputStream()
        out.write(le(8).putInt(0x48534558).putInt(Integer.reverseBytes(0x20201219)).array())
        var built = 0
        repeat(shaderCount) {
            val hash = r.long
            val name = names[r.short.toInt() and 0xFFFF]
            val type = r.get().toInt()
            r.get()
            val at = r.int
            val words = r.short.toInt() and 0xFFFF
            val patches = r.short.toInt() and 0xFFFF
            val data = open.entry(name)
            val code = if (data != null && at >= 0 && at.toLong() + words * 4L <= data.size) data.copyOfRange(at, at + words * 4) else null
            repeat(patches) {
                val word = r.short.toInt() and 0xFFFF
                val value = ByteArray(4).also(r::get)
                if (code != null && word < words) value.copyInto(code, word * 4)
            }
            if (code != null) {
                out.write(le(12).putLong(hash).putInt(words or (type shl 31)).array())
                out.write(code)
                built++
            }
        }
        val list = le(12 + pipelineCount * recordSize).putInt(0x53504558).putInt(armCount).putInt(version)
        list.put(recipe, r.position(), pipelineCount * recordSize)
        return Result(out.toByteArray(), list.array(), built, shaderCount)
    }

    private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    /** Abre "shader/x.bnd#3" (entrada 3 de um BND4), "dvdbnd1:HASH" (entrada do .bhd5/.bdt) ou um arquivo solto. */
    private class Opener(private val source: Source) {
        private val files = HashMap<String, ByteArray?>()
        private var lastName: String? = null
        private var last: ByteArray? = null

        fun entry(name: String): ByteArray? {
            if (name != lastName) {
                last = runCatching { load(name) }.getOrNull()
                lastName = name
            }
            return last
        }

        private fun whole(path: String): ByteBuffer? = files.getOrPut(path) { source.read(path, 0, -1) }?.let { ByteBuffer.wrap(it) }

        private fun load(name: String): ByteArray? {
            val bnd = name.lastIndexOf('#')
            if (bnd > 0) {
                val b = whole(name.substring(0, bnd)) ?: return null
                val e = 0x40 + 0x24 * name.substring(bnd + 1).toInt()
                val packed = b.getInt(e + 12)
                val full = b.getInt(e + 20)
                val at = b.getInt(e + 24)
                return if (packed == full) b.array().copyOfRange(at, at + full) else inflate(b.array(), at, packed, full)
            }
            val bhd = name.indexOf(':')
            if (bhd < 0) return whole(name)?.array()
            val archive = name.substring(0, bhd)
            val hash = name.substring(bhd + 1).toLong(16).toInt()
            val h = whole("$archive.bhd5") ?: return null
            val buckets = h.getInt(0x10)
            val table = h.getInt(0x14)
            for (i in 0 until buckets) {
                val entries = h.getInt(table + 8 * i + 4)
                for (k in 0 until h.getInt(table + 8 * i)) {
                    val e = entries + 16 * k
                    if (h.getInt(e) != hash) continue
                    val d = source.read("$archive.bdt", h.getLong(e + 8), h.getInt(e + 4)) ?: return null
                    val b = ByteBuffer.wrap(d)
                    if (b.getInt(0) != 0x44435800) return d  // "DCX\0"
                    var dca = 4
                    while (b.getInt(dca) != 0x44434100) dca++  // "DCA\0"
                    val at = dca + b.getInt(dca + 4)
                    return inflate(d, at, d.size - at, b.getInt(0x1C))
                }
            }
            return null
        }

        private fun inflate(d: ByteArray, at: Int, size: Int, full: Int): ByteArray? {
            if (full !in 1..MAX_ENTRY) return null
            val out = ByteArray(full)
            val z = Inflater()
            try {
                z.setInput(d, at, size)
                var n = 0
                while (n < full) {
                    val k = z.inflate(out, n, full - n)
                    if (k <= 0) return null
                    n += k
                }
                return out
            } finally {
                z.end()
            }
        }
    }
}
