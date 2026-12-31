package com.dfdx047.bonfire.ds3

import android.content.Context
import com.dfdx047.bonfire.BuildConfig
import com.dfdx047.bonfire.data.AppLog
import java.io.File
import java.io.InputStream
import java.util.zip.InflaterInputStream

/**
 * Traducao PT-BR do DS3 feita para o Bonfire. O APK leva so os textos em portugues, cada um com a chave do original
 * ([Ds3Text.key]); os arquivos de texto sao montados no aparelho a partir do dump do jogador e servem a 1.00 e a 1.03.
 */
object Ds3Translation {
    const val STAMP = ".bonfire-ptbr"
    private const val ASSET = "ds3/ptbr.bin"
    private const val DIR = "dvdroot_ps4/msg/engus"
    private val FILES = listOf("item_dlc2.msgbnd.dcx", "menu_dlc2.msgbnd.dcx")

    fun root(ctx: Context) = File(Ds3Runtime.files(ctx), "ptbr")

    fun isBundled(ctx: Context): Boolean = runCatching { ctx.assets.open(ASSET).close() }.isSuccess

    /** O dump ja traz o portugues oficial (edicoes americana e brasileira)? */
    fun hasOfficial(gameDir: File): Boolean = File(gameDir, "dvdroot_ps4/msg/porbr").isDirectory

    fun read(input: InputStream): Map<Long, String> {
        val map = HashMap<Long, String>(40000)
        InflaterInputStream(input).bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.length < 18 || line[16] != ' ') continue
                map[java.lang.Long.parseUnsignedLong(line.substring(0, 16), 16)] =
                    line.substring(17).replace("\\n", "\n").replace("\\r", "\r")
            }
        }
        return map
    }

    /** Monta a camada da traducao para os textos que [layers] (base e update) mostram; so refaz quando eles mudam. */
    fun ensureBuilt(ctx: Context, layers: List<File>, version: String?): File? {
        val sources = FILES.map { name -> layers.map { File(it, "$DIR/$name") }.lastOrNull { it.isFile } ?: return null }
        val out = File(root(ctx), version ?: "jogo")
        val key = "${BuildConfig.VERSION_CODE}:${BuildConfig.VERSION_NAME}:${assetSize(ctx)}|" +
            sources.joinToString("|") { "${it.path}:${it.length()}:${it.lastModified()}" }
        val stamp = File(out, STAMP)
        if (runCatching { stamp.readText() }.getOrNull() == key && FILES.all { File(out, "$DIR/$it").isFile }) return out
        val map = ctx.assets.open(ASSET).use(::read)
        val tmp = File(root(ctx), "${out.name}.novo").apply { deleteRecursively() }
        var changed = 0
        for (src in sources) {
            val (data, n) = Ds3Text.rewrite(src.readBytes()) { map[Ds3Text.key(it)] }
            changed += n
            File(tmp, "$DIR/${src.name}").apply { parentFile?.mkdirs() }.writeBytes(data)
        }
        if (changed == 0) { tmp.deleteRecursively(); return null }
        File(tmp, STAMP).writeText(key)
        out.deleteRecursively()
        if (!tmp.renameTo(out)) return null
        AppLog.i("ds3", "Traducao PT-BR montada para ${version ?: "?"}: $changed textos")
        return out
    }

    private fun assetSize(ctx: Context): Int = runCatching { ctx.assets.open(ASSET).use { it.available() } }.getOrDefault(0)
}
