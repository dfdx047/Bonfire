package com.dfdx047.darksouls.data

import java.io.File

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
        if (file.isFile) {
            runCatching {
                file.forEachLine { raw ->
                    val clean = stripComment(raw).trim()
                    val eq = clean.indexOf('=')
                    if (eq > 0 && !clean.startsWith("[")) {
                        val key = clean.substring(0, eq).trim()
                        val v = remaining.remove(key)
                        if (v != null) {
                            lines += "$key = ${formatValue(v)}"
                            return@forEachLine
                        }
                    }
                    lines += raw
                }
            }
        }
        for ((k, v) in remaining) {
            lines += "$k = ${formatValue(v)}"
        }
        file.writeText(lines.joinToString("\n") + "\n")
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
