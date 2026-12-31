package com.dfdx047.bonfire.ds3

import android.content.Context
import com.dfdx047.bonfire.data.AppLog
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale

/**
 * A pasta de onde o DS3 roda. O dump do jogador nunca e alterado: update e traducao ficam ao lado, e o jogo abre uma pasta
 * de atalhos (symlinks) em files/ds3/app0 que junta as camadas. Sem update e sem traducao, roda do proprio dump.
 *
 *   jogo base   <pasta>/CUSA07439            (1.00)
 *   update      <pasta>/CUSA07439-update     (so os arquivos do .PKG de atualizacao)
 *   traducao    files/ds3/ptbr/<versao>      (montada no aparelho por Ds3Translation)
 */
object Ds3Overlay {
    private const val TAG = "ds3"
    private const val STAMP = ".bonfire-camadas"

    data class Update(val dir: File, val version: String)

    /** O que vai rodar: [dir] (o dump ou a pasta de atalhos) e a versao do eboot.bin dela. */
    data class Resolved(val dir: File, val version: String?, val update: Update?, val translated: Boolean)

    fun updateDir(gameDir: File): File = File(gameDir.absoluteFile.parentFile, "${gameDir.name}-update")

    /** O update instalado ao lado do jogo, se estiver completo. */
    fun installedUpdate(gameDir: String): Update? {
        if (gameDir.isBlank()) return null
        val dir = updateDir(File(gameDir))
        if (!File(dir, "eboot.bin").isFile) return null
        val sfo = runCatching { Sfo.parse(File(dir, "sce_sys/param.sfo").readBytes()) }.getOrNull() ?: return null
        val version = sfo["APP_VER"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val base = runCatching { Sfo.parse(File(gameDir, "sce_sys/param.sfo").readBytes())["TITLE_ID"]?.toString() }.getOrNull()
        if (base != null && sfo["TITLE_ID"]?.toString() != base) return null
        return Update(dir, version)
    }

    /** Update instalado, ligado na launcher e com codigo nativo neste APK. */
    fun activeUpdate(cfg: Ds3Config): Update? =
        if (!cfg.useUpdate) null else installedUpdate(cfg.gameDir)?.takeIf { it.version in Ds3Runtime.AOT_VERSIONS }

    fun gameVersion(cfg: Ds3Config): String? =
        activeUpdate(cfg)?.version ?: Ds3Runtime.checkGame(cfg.gameDir).version

    private fun root(ctx: Context) = File(Ds3Runtime.files(ctx), "app0")

    /** Monta (ou reaproveita) a pasta de onde o jogo roda. */
    fun resolve(ctx: Context, cfg: Ds3Config): Resolved {
        val base = File(cfg.gameDir)
        val update = activeUpdate(cfg)
        val version = update?.version ?: Ds3Runtime.checkGame(cfg.gameDir).version
        val layers = ArrayList<File>()
        layers += base
        update?.let { layers += it.dir }
        val translation = if (cfg.usesBundledTranslation(base)) {
            runCatching { Ds3Translation.ensureBuilt(ctx, layers.toList(), version) }
                .onFailure { AppLog.e(TAG, "Traducao PT-BR do DS3 nao foi montada; o jogo abre em ingles", it) }.getOrNull()
        } else null
        translation?.let { layers += it }
        if (layers.size == 1) {
            root(ctx).takeIf { it.exists() }?.let(::deleteLinks)
            return Resolved(base, version, null, false)
        }
        val out = File(root(ctx), base.name)
        val key = stampFor(layers)
        val stamp = File(root(ctx), STAMP)
        if (!out.isDirectory || runCatching { stamp.readText() }.getOrNull() != key) {
            root(ctx).takeIf { it.exists() }?.let(::deleteLinks)
            link(out, layers)
            stamp.writeText(key)
            AppLog.i(TAG, "Pasta de execucao do DS3 montada: ${layers.joinToString(" + ") { it.path }}")
        }
        return Resolved(out, version, update, translation != null)
    }

    /** Muda quando uma camada muda de lugar, de conteudo principal ou de lista de arquivos. */
    private fun stampFor(layers: List<File>): String = "2\n" + layers.joinToString("\n") { dir ->
        val marks = listOf("eboot.bin", "sce_sys/param.sfo", "dvdroot_ps4", "dvdroot_ps4/msg", Ds3Translation.STAMP)
            .map { File(dir, it) }.joinToString(",") { "${it.length()}:${it.lastModified()}" }
        "${dir.path}|$marks"
    }

    /**
     * Junta [layers] (da base para a de cima) em [out] so com atalhos. Pasta que existe numa camada so vira um atalho para ela;
     * pasta em mais de uma camada e criada e juntada. Nomes sao comparados sem diferenciar maiusculas, como no cartao do
     * Android, e vale a grafia da camada mais de baixo.
     */
    internal fun link(out: File, layers: List<File>) {
        if (!out.isDirectory && !out.mkdirs()) throw IOException("nao foi possivel criar ${out.path}")
        val names = LinkedHashMap<String, String>()
        val found = HashMap<String, ArrayList<File>>()
        for (layer in layers) {
            for (entry in layer.listFiles() ?: throw IOException("sem acesso a ${layer.path}")) {
                val id = entry.name.lowercase(Locale.ROOT)
                if (id == STAMP || id == Ds3Translation.STAMP) continue
                names.putIfAbsent(id, entry.name)
                found.getOrPut(id) { ArrayList() } += entry
            }
        }
        for ((id, name) in names) {
            val entries = found.getValue(id)
            val top = entries.last()
            // um arquivo por cima de uma pasta (ou o contrario) esconde o que ha embaixo
            val dirs = if (top.isDirectory) entries.takeLastWhile { it.isDirectory } else emptyList()
            val dst = File(out, name)
            if (dirs.size > 1) link(dst, dirs) else Files.createSymbolicLink(dst.toPath(), top.absoluteFile.toPath())
        }
    }

    /** Apaga a pasta de atalhos sem seguir nenhum deles: os arquivos do jogador nao sao tocados. */
    internal fun deleteLinks(dir: File) {
        val path = dir.toPath()
        if (!Files.isSymbolicLink(path) && dir.isDirectory) dir.listFiles()?.forEach(::deleteLinks)
        Files.deleteIfExists(path)
    }

    fun removeUpdate(gameDir: String): Boolean {
        val update = installedUpdate(gameDir) ?: return false
        // renomeia antes: se apagar parar no meio, nao fica um update pela metade
        val gone = File(update.dir.parentFile, ".${update.dir.name}-apagando")
        if (gone.exists()) gone.deleteRecursively()
        val target = if (update.dir.renameTo(gone)) gone else update.dir
        return target.deleteRecursively()
    }
}
