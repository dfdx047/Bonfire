// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Leitor/escritor simples de TOML plano (chave = valor), compativel com rex::cvar::LoadConfig.
 * Preserva comentarios e chaves desconhecidas ja presentes no arquivo.
 */
object TomlLite {
    fun read(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val out = LinkedHashMap<String, String>()
        runCatching {
            file.forEachLine { raw ->
                val line = stripComment(raw).trim()
                if (line.isEmpty() || line.startsWith("[")) return@forEachLine
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEachLine
                val k = line.substring(0, eq).trim()
                val v = unquote(line.substring(eq + 1).trim())
                if (k.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    fun mergeWrite(file: File, updates: Map<String, Any>) {
        file.parentFile?.mkdirs()
        val remaining = LinkedHashMap(updates)
        val lines = ArrayList<String>()
        val seenTopLevel = HashSet<String>()
        val seenInSection = HashSet<String>()
        var inSection = false
        if (file.isFile) {
            runCatching {
                file.forEachLine { raw ->
                    val clean = stripComment(raw).trim()
                    if (clean.startsWith("[")) {
                        inSection = true
                        seenInSection.clear()
                        lines += raw
                        return@forEachLine
                    }
                    val eq = clean.indexOf('=')
                    if (eq > 0) {
                        val key = clean.substring(0, eq).trim()
                        if (!inSection) {
                            if (!seenTopLevel.add(key)) {
                                // Remove chave duplicada no nivel raiz (evita "cannot redefine existing string" no toml++).
                                return@forEachLine
                            }
                            val v = remaining.remove(key)
                            if (v != null) {
                                lines += "$key = ${formatValue(v)}"
                                return@forEachLine
                            }
                        } else if (!seenInSection.add(key)) {
                            return@forEachLine
                        }
                    }
                    lines += raw
                }
            }
        }
        val extraTop = remaining.entries.map { (k, v) -> "$k = ${formatValue(v)}" }
        if (extraTop.isNotEmpty()) {
            // Garante que novas chaves de nivel raiz fiquem ANTES de qualquer [secao] TOML.
            val firstSecIdx = lines.indexOfFirst { stripComment(it).trim().startsWith("[") }
            if (firstSecIdx >= 0) {
                lines.addAll(firstSecIdx, extraTop)
            } else {
                lines.addAll(extraTop)
            }
        }
        writeAtomically(file, lines.joinToString("\n") + "\n")
    }

    /**
     * Troca o arquivo inteiro de uma vez (temporario na mesma pasta, fsync e rename): quem le nunca ve um arquivo pela
     * metade, e uma queda no meio da gravacao deixa a versao anterior. O jogo e o launcher sao processos diferentes, por
     * isso o pid no nome.
     */
    fun writeAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.${ProcessHandleCompat.pid}.tmp")
        val replaced = runCatching {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray())
                out.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.isSuccess
        if (!replaced) {
            tmp.delete()
            // Pasta que nao aceita arquivo novo: grava por cima, como antes (e deixa o erro subir se tambem falhar).
            file.writeText(text)
        }
    }

    private object ProcessHandleCompat {
        // android.os.Process nao existe nos testes de JVM.
        val pid: Int = runCatching { android.os.Process.myPid() }.getOrDefault(0)
    }

    private fun formatValue(v: Any): String = when (v) {
        is Boolean -> if (v) "true" else "false"
        is Int, is Long -> v.toString()
        is Double -> "%.3f".format(java.util.Locale.US, v).trimEnd('0').let {
            if (it.endsWith(".")) "${it}0" else it
        }
        is Float -> formatValue(v.toDouble())
        else -> "\"" + v.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    private fun stripComment(line: String): String {
        var inQuotes = false
        var escape = false
        for (i in line.indices) {
            val c = line[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\' && inQuotes) {
                escape = true
            } else if (c == '"') {
                inQuotes = !inQuotes
            } else if (c == '#' && !inQuotes) {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun unquote(v: String): String {
        if (v.length >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            return v.substring(1, v.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        }
        return v
    }
}
