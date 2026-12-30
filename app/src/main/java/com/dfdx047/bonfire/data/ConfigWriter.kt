package com.dfdx047.bonfire.data

import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Fila unica das configuracoes de um processo (X1). Antes cada mudanca disparava uma gravacao em Dispatchers.IO, sem
 * ordem garantida: a penultima podia ser gravada por ultimo. As leituras passam pela mesma fila, entao veem tudo o que
 * ja foi pedido.
 */
object ConfigWriter {
    private val queue = Executors.newSingleThreadExecutor { r -> Thread(r, "config-writer") }

    fun submit(block: () -> Unit): Future<*> = queue.submit {
        runCatching(block).onFailure { AppLog.w("config", "Falha na fila de configuracao: ${it.message}") }
    }
}
