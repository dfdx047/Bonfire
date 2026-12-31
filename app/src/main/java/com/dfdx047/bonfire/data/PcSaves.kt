package com.dfdx047.bonfire.data

import java.io.File
import java.io.IOException

/**
 * Save do DS1 PC. Ate a v0.6.2 o jogo gravava `DRAKS0005.sl2` ao lado do executavel, enquanto exportar, restaurar, remover,
 * reimportar e a nuvem so olhavam `saves/`. O runtime agora usa `saves/NBGI/DarkSouls/`; aqui o save antigo muda de lugar.
 */
object PcSaves {
    private const val SAVES = "saves"
    private const val COPIES = "saves_copias"
    private const val GAME_SUBDIR = "$SAVES/NBGI/DarkSouls"

    private fun isSave(name: String) = name.endsWith(".sl2", ignoreCase = true)

    fun dir(gameRoot: File) = File(gameRoot, GAME_SUBDIR)

    private fun looseSaves(gameRoot: File): List<File> =
        gameRoot.listFiles { f -> f.isFile && isSave(f.name) }.orEmpty().toList()

    /**
     * Leva o save da raiz do jogo para `saves/`. O da raiz vence, porque e o que o jogo usava; o que estiver em `saves/` vai para
     * `saves_copias/`. Se algo falhar, o arquivo fica na raiz e o runtime continua a usa-lo de la.
     */
    fun migrate(gameRoot: File): Int {
        var moved = 0
        for (old in looseSaves(gameRoot)) {
            val dst = File(dir(gameRoot), old.name)
            dst.parentFile?.mkdirs()
            if (dst.isFile) {
                val copies = File(gameRoot, COPIES).apply { mkdirs() }
                var kept = File(copies, "${old.name}.pasta-saves")
                var n = 1
                while (kept.exists()) kept = File(copies, "${old.name}.pasta-saves-${n++}")
                if (!dst.renameTo(kept)) continue
                if (!old.renameTo(dst)) {
                    kept.renameTo(dst)
                    continue
                }
            } else if (!old.renameTo(dst)) {
                continue
            }
            moved++
        }
        return moved
    }

    /** Um save que veio junto do pacote importado nao substitui o do jogador. */
    fun dropImported(gameRoot: File) {
        for (f in looseSaves(gameRoot)) if (File(dir(gameRoot), f.name).isFile) f.delete()
    }

    fun skipOnImport(gameRoot: File, rel: String): Boolean =
        !rel.contains('/') && isSave(rel) && File(dir(gameRoot), rel).isFile

    /** Tira os saves da pasta do jogo antes de apaga-la. Lanca excecao se nao conseguir: sem isso guardado, nada se apaga. */
    fun hold(gameRoot: File, hold: File): File? {
        migrate(gameRoot)
        if (looseSaves(gameRoot).isNotEmpty()) throw IOException("Não foi possível guardar o save do jogo.")
        var any = false
        for (name in listOf(SAVES, COPIES)) {
            val src = File(gameRoot, name)
            if (!src.isDirectory) continue
            hold.mkdirs()
            val dst = File(hold, name)
            if (!src.renameTo(dst) && !src.copyRecursively(dst, overwrite = true)) {
                throw IOException("Não foi possível guardar o save do jogo.")
            }
            any = true
        }
        return hold.takeIf { any }
    }

    fun restore(hold: File, gameRoot: File) {
        for (name in listOf(SAVES, COPIES)) {
            val src = File(hold, name)
            if (!src.isDirectory) continue
            val dst = File(gameRoot, name)
            gameRoot.mkdirs()
            if (!dst.exists() && src.renameTo(dst)) continue
            src.copyRecursively(dst, overwrite = true)
        }
        hold.deleteRecursively()
        dropImported(gameRoot)
    }
}
