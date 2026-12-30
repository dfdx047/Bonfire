package com.dfdx047.bonfire.data

import java.io.File

/**
 * Captura de quadros dos jogos de Xbox 360. O renderizador procura capture.req a cada 30 swaps (dbz3_capture.h), grava
 * logs/capture/<data>.dfc e apaga o pedido.
 */
object FrameCapture {
    private const val FRAMES = 2

    private val dir: File get() = File(AppPaths.logsDir, "capture")

    fun request() {
        // Uma captura tem dezenas de MB: fica so a ultima, que e a que vai no "Exportar logs".
        dir.listFiles()?.forEach { it.delete() }
        File(AppPaths.appDir, "capture.req").writeText("$FRAMES")
    }

    /** A captura mais recente e os arquivos que a acompanham (tempo de GPU por draw). */
    fun files(): List<File> = dir.listFiles().orEmpty().filter { it.isFile && it.length() > 0 }.sortedBy { it.name }
}
