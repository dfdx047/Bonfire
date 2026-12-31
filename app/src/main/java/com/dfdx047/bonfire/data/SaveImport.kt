package com.dfdx047.bonfire.data

import java.io.File
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.zip.ZipInputStream

/** Reconhece o que veio num arquivo de saves e diz onde cada parte entra na pasta de saves do jogo. */
object SaveImport {
    class NotASave(message: String) : Exception(message)

    fun marker(game: SoulsGame) = "darksouls_${game.id}_saves.txt"

    private const val MAX_BYTES = 512L shl 20
    private const val MAX_FILES = 5000
    private val DS3_SLOT = Regex("""DS3\d{4}(\.sce_sys)?""")
    private val DS3_FILE = Regex("""(userdata|backup)\d{4}""")
    private val PROFILE = Regex("""[0-9A-F]{16}""", RegexOption.IGNORE_CASE)

    /** Extrai o .zip (ou copia o arquivo solto) em [dir]; devolve caminho relativo -> arquivo. */
    fun unpack(input: InputStream, name: String, dir: File): Map<String, File> {
        val src = PushbackInputStream(input.buffered(), 4)
        val head = ByteArray(4)
        var n = 0
        while (n < 4) { val r = src.read(head, n, 4 - n); if (r < 0) break; n += r }
        src.unread(head, 0, n)
        val out = LinkedHashMap<String, File>()
        val zip = n == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        var total = 0L
        fun store(rel: String, from: InputStream) {
            val target = File(dir, rel)
            if (!target.canonicalPath.startsWith(dir.canonicalPath + File.separator)) return
            if (out.size >= MAX_FILES) throw NotASave(msg("Este arquivo tem coisas demais para ser um backup de saves.", "This file has too many entries to be a save backup."))
            target.parentFile?.mkdirs()
            target.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val r = from.read(buf)
                    if (r < 0) break
                    total += r
                    if (total > MAX_BYTES) throw NotASave(msg("Este arquivo é grande demais para ser um backup de saves.", "This file is too large to be a save backup."))
                    o.write(buf, 0, r)
                }
            }
            out[rel] = target
        }
        if (!zip) {
            store(name.substringAfterLast('/').ifBlank { "save" }, src)
            return out
        }
        ZipInputStream(src).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val rel = e.name.replace('\\', '/').trimStart('/')
                if (e.isDirectory || rel.isBlank() || rel.startsWith("__MACOSX/")) continue
                store(rel, z)
            }
        }
        return out
    }

    /** Caminho na pasta de saves -> arquivo extraido. [current]: os saves que o jogo ja tem (o perfil e a regiao em uso). */
    fun plan(game: SoulsGame, files: Map<String, File>, current: List<String>): Map<String, File> {
        val other = SoulsGame.entries.firstOrNull { it != game && files.containsKey(marker(it)) }
        if (other != null && !files.containsKey(marker(game))) {
            throw NotASave(msg("Este backup é de ${other.displayName}, e não de ${game.displayName}.", "This backup is from ${other.displayName}, not ${game.displayName}."))
        }
        val body = files.filterKeys { it != marker(game) }
        val out = if (files.containsKey(marker(game))) body else when (game) {
            SoulsGame.DS1, SoulsGame.DS2 -> xbox(game, body, current)
            SoulsGame.DS1_PC -> pc(body, current)
            SoulsGame.DS3 -> ds3(body, current)
        }
        if (out.isEmpty()) throw NotASave(msg("Não há saves de ${game.displayName} neste arquivo.", "There are no ${game.displayName} saves in this file."))
        return out
    }

    /** <perfil>/<title id>/...: aproveita o que vier a partir do title id e usa o perfil que o jogo ja tem. */
    private fun xbox(game: SoulsGame, files: Map<String, File>, current: List<String>): Map<String, File> {
        val title = game.titleIdHex
        val profile = current.map { it.substringBefore('/') }.firstOrNull { PROFILE.matches(it) }
        val out = LinkedHashMap<String, File>()
        for ((rel, f) in files) {
            val parts = rel.split('/')
            val at = parts.indexOfFirst { it.equals(title, ignoreCase = true) }
            if (at < 0 || at == parts.lastIndex) continue
            val from = parts.getOrNull(at - 1)?.takeIf { PROFILE.matches(it) }
            val to = profile ?: from ?: throw NotASave(msg("Abra ${game.displayName} uma vez antes de importar este save, para o perfil existir.", "Open ${game.displayName} once before importing this save, so its profile exists."))
            out["$to/$title/" + parts.drop(at + 1).joinToString("/")] = f
        }
        return out
    }

    private fun pc(files: Map<String, File>, current: List<String>): Map<String, File> {
        val saves = files.filterKeys { it.endsWith(".sl2", ignoreCase = true) }
        if (saves.isEmpty()) return emptyMap()
        if (saves.values.any { f -> f.inputStream().use { i -> ByteArray(4).also { i.read(it) } }.decodeToString() != "BND4" }) {
            throw NotASave(msg("Este .sl2 não é um save do Dark Souls de PC.", "This .sl2 is not a Dark Souls PC save."))
        }
        val dir = current.firstOrNull { it.endsWith(".sl2", ignoreCase = true) }?.substringBeforeLast('/', "") ?: "NBGI/DarkSouls"
        val file = saves.entries.firstOrNull { it.key.substringAfterLast('/').equals("DRAKS0005.sl2", ignoreCase = true) } ?: saves.entries.first()
        return mapOf("$dir/DRAKS0005.sl2".trimStart('/') to file.value)
    }

    /** savedata/1/<title id>/DS3nnnn/userdataNNNN: aceita a pasta inteira, so o slot ou os arquivos dele. */
    private fun ds3(files: Map<String, File>, current: List<String>): Map<String, File> {
        val mine = current.firstOrNull { p -> p.split('/').any { DS3_SLOT.matches(it) } }
        val base = mine?.split('/')?.let { p -> p.take(p.indexOfFirst { DS3_SLOT.matches(it) }).joinToString("/") }
        val out = LinkedHashMap<String, File>()
        for ((rel, f) in files) {
            val parts = rel.split('/')
            val at = parts.indexOfFirst { DS3_SLOT.matches(it) }
            val loose = at < 0 && DS3_FILE.matches(parts.last())
            if ((at < 0 || at == parts.lastIndex) && !loose) continue
            val title = parts.firstOrNull { it.matches(Regex("""CUSA\d{5}""")) }
            val dir = base ?: title?.let { "savedata/1/$it" }
                ?: throw NotASave(msg("Abra Dark Souls III uma vez antes de importar este save, para a pasta dele existir.", "Open Dark Souls III once before importing this save, so its folder exists."))
            out[dir + "/" + if (loose) "DS30000/${parts.last()}" else parts.drop(at).joinToString("/")] = f
        }
        return out
    }
}
