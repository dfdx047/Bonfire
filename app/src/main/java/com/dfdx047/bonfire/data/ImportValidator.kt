// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

enum class NonIsoFormat {
    ZIP,
    SEVEN_Z,
    RAR,
    PS4_PKG,
    WIN_EXE,
    XBOX_STFS,
}

enum class PtbrValidationError {
    EMPTY,
    INSTALLER_EXE,
    NESTED_ARCHIVE,
    REMASTERED_UNSUPPORTED,
    XBOX_PACK_ON_PC,
    PC_PACK_ON_XBOX,
    WRONG_GAME_ON_DS2,
    NO_RECOGNIZED_FILES,
}

data class PtbrValidationResult(
    val ok: Boolean,
    val error: PtbrValidationError? = null,
    val detail: String = "",
)

/**
 * Validacoes puras de arquivos importados (ISOs, pastas de PC/Xbox e pacotes PT-BR).
 * Sem dependencia de Android Context para facilitar testes unitarios na JVM.
 */
object ImportValidator {

    fun detectNonIsoFormat(head: ByteArray): NonIsoFormat? {
        if (head.size >= 4) {
            if (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() &&
                ((head[2] == 3.toByte() && head[3] == 4.toByte()) || (head[2] == 5.toByte() && head[3] == 6.toByte()))
            ) {
                return NonIsoFormat.ZIP
            }
            if (head[0] == 'R'.code.toByte() && head[1] == 'a'.code.toByte() &&
                head[2] == 'r'.code.toByte() && head[3] == '!'.code.toByte()
            ) {
                return NonIsoFormat.RAR
            }
            if (head[0] == 0x7F.toByte() && head[1] == 'C'.code.toByte() &&
                head[2] == 'N'.code.toByte() && head[3] == 'T'.code.toByte()
            ) {
                return NonIsoFormat.PS4_PKG
            }
            val tag = String(head, 0, 4, Charsets.US_ASCII)
            if (tag == "CON " || tag == "LIVE" || tag == "PIRS") {
                return NonIsoFormat.XBOX_STFS
            }
        }
        if (head.size >= 6 &&
            head[0] == '7'.code.toByte() && head[1] == 'z'.code.toByte() &&
            head[2] == 0xBC.toByte() && head[3] == 0xAF.toByte() &&
            head[4] == 0x27.toByte() && head[5] == 0x1C.toByte()
        ) {
            return NonIsoFormat.SEVEN_Z
        }
        if (head.size >= 2 && head[0] == 'M'.code.toByte() && head[1] == 'Z'.code.toByte()) {
            return NonIsoFormat.WIN_EXE
        }
        return null
    }

    fun isZipHeader(head: ByteArray): Boolean = detectNonIsoFormat(head) == NonIsoFormat.ZIP

    /**
     * Le o Title ID (big-endian em 0x360) de um cabecalho STFS Xbox 360 (CON/LIVE/PIRS).
     * Retorna null se nao for STFS ou cabecalho curto demais.
     */
    fun inspectStfsTitleId(header: ByteArray): Long? {
        if (header.size < 0x364) return null
        val tag = String(header, 0, 4, Charsets.US_ASCII)
        if (tag != "CON " && tag != "LIVE" && tag != "PIRS") return null
        val bb = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val tid = bb.getInt(0x360).toLong() and 0xFFFFFFFFL
        return if (tid != 0L) tid else null
    }

    /**
     * Encontra o prefixo da pasta que contem DARKSOULS.exe + dvdbnd0.bdt.
     * Lanca IllegalStateException com chave de erro descritiva em caso de dump errado/incompleto.
     */
    fun resolvePcRootPrefix(relativePaths: List<String>): String {
        val norm = relativePaths.map { it.replace('\\', '/').trimStart('/') }
        if (norm.any { it.substringAfterLast('/').equals("DarkSoulsRemastered.exe", ignoreCase = true) }) {
            throw IllegalStateException("REMASTERED_NOT_SUPPORTED")
        }
        val exeMatches = norm.filter { it.substringAfterLast('/').equals("DARKSOULS.exe", ignoreCase = true) }
            .sortedBy { it.count { ch -> ch == '/' } }
        if (exeMatches.isEmpty()) {
            throw IllegalStateException("PC_NO_EXE")
        }
        for (exeRel in exeMatches) {
            val prefix = if ('/' in exeRel) exeRel.substringBeforeLast('/') + "/" else ""
            val hasBdt = norm.any { p ->
                p.startsWith(prefix) && p.substring(prefix.length).equals("dvdbnd0.bdt", ignoreCase = true)
            }
            if (hasBdt) return prefix
        }
        throw IllegalStateException("PC_NO_BDT")
    }

    /**
     * Encontra o prefixo da pasta que contem default.xex (Xbox 360) + arquivos de dados.
     */
    fun resolveXboxRootPrefix(relativePaths: List<String>): String {
        val norm = relativePaths.map { it.replace('\\', '/').trimStart('/') }
        val xexMatches = norm.filter { it.substringAfterLast('/').equals("default.xex", ignoreCase = true) }
            .sortedBy { it.count { ch -> ch == '/' } }
        if (xexMatches.isEmpty()) {
            throw IllegalStateException("XBOX_NO_XEX")
        }
        for (xexRel in xexMatches) {
            val depth = xexRel.count { it == '/' }
            if (depth > 2) continue
            val prefix = if ('/' in xexRel) xexRel.substringBeforeLast('/') + "/" else ""
            val under = norm.filter { it.startsWith(prefix) }
            if (under.size >= 2) return prefix
        }
        throw IllegalStateException("XBOX_INCOMPLETE")
    }

    /** Retorna 'B' (Xbox 360 big-endian), 'L' (PC little-endian), ou null se nao for BHD5. */
    fun inspectBhd5Endian(bytes: ByteArray): Char? {
        if (bytes.size < 24) return null
        if (bytes[0] != 'B'.code.toByte() || bytes[1] != 'H'.code.toByte() ||
            bytes[2] != 'D'.code.toByte() || bytes[3] != '5'.code.toByte()
        ) {
            return null
        }
        return when (bytes[4].toInt() and 0xFF) {
            0x00 -> 'B'
            0xFF -> 'L'
            else -> null
        }
    }

    /**
     * Descomprime DCX (se aplicavel) e verifica o cabecalho BND3.
     * Retorna 'B' (Xbox big-endian), 'L' (PC little-endian), ou null.
     */
    fun inspectMsgbndEndian(bytes: ByteArray): Char? {
        val raw = maybeDecompressDcx(bytes) ?: return null
        if (raw.size < 0x18) return null
        if (raw[0] != 'B'.code.toByte() || raw[1] != 'N'.code.toByte() ||
            raw[2] != 'D'.code.toByte() || raw[3] != '3'.code.toByte()
        ) {
            return null
        }
        return if (raw[0x0D] != 0.toByte()) 'B' else 'L'
    }

    fun maybeDecompressDcx(bytes: ByteArray): ByteArray? {
        if (bytes.size < 4) return null
        if (bytes[0] == 'B'.code.toByte() && bytes[1] == 'N'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == '3'.code.toByte()
        ) {
            return bytes
        }
        if (bytes.size < 0x50) return null
        if (bytes[0] != 'D'.code.toByte() || bytes[1] != 'C'.code.toByte() ||
            bytes[2] != 'X'.code.toByte() || bytes[3] != 0.toByte()
        ) {
            return null
        }
        val dflt = String(bytes, 0x28, 4, Charsets.US_ASCII)
        if (dflt != "DFLT") return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val usize = bb.getInt(0x1C)
        val csize = bb.getInt(0x20)
        if (usize <= 0 || usize > 64 * 1024 * 1024 || csize <= 0 || 0x4C + csize > bytes.size) return null
        return runCatching {
            val inf = Inflater()
            try {
                inf.setInput(bytes, 0x4C, csize)
                val out = ByteArray(usize)
                val n = inf.inflate(out)
                if (n == usize) out else null
            } finally {
                inf.end()
            }
        }.getOrNull()
    }

    fun validatePtbrPackDirectory(game: SoulsGame, root: File): PtbrValidationResult {
        if (!root.isDirectory) return PtbrValidationResult(false, PtbrValidationError.EMPTY)
        val files = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList()
        if (files.isEmpty()) return PtbrValidationResult(false, PtbrValidationError.EMPTY)

        val rels = files.map { it.relativeTo(root).path.replace('\\', '/') }
        val lowerRels = rels.map { it.lowercase() }

        val nestedArchive = rels.firstOrNull {
            val l = it.lowercase()
            l.endsWith(".rar") || l.endsWith(".7z")
        }
        if (nestedArchive != null) {
            return PtbrValidationResult(false, PtbrValidationError.NESTED_ARCHIVE, nestedArchive)
        }

        if (lowerRels.any { it.contains("darksoulsremastered") || it.endsWith("remastered.exe") }) {
            return PtbrValidationResult(false, PtbrValidationError.REMASTERED_UNSUPPORTED)
        }

        val exeFile = rels.firstOrNull { it.lowercase().endsWith(".exe") }
        val hasPayload = hasAnyKnownPayload(lowerRels)
        if (exeFile != null && !hasPayload) {
            return PtbrValidationResult(false, PtbrValidationError.INSTALLER_EXE, exeFile)
        }

        // Leitura seletiva de cabecalhos para detectar Xbox vs PC
        for ((idx, f) in files.withIndex()) {
            val l = lowerRels[idx]
            if (l.endsWith(".bhd5") && f.length() in 24L..(64L shl 20)) {
                val head = readHead(f, 32)
                when (inspectBhd5Endian(head)) {
                    'B' -> if (game == SoulsGame.DS1_PC) {
                        return PtbrValidationResult(false, PtbrValidationError.XBOX_PACK_ON_PC, rels[idx])
                    }
                    'L' -> if (game == SoulsGame.DS1) {
                        return PtbrValidationResult(false, PtbrValidationError.PC_PACK_ON_XBOX, rels[idx])
                    }
                }
            }
            if ((l.endsWith(".msgbnd") || l.endsWith(".msgbnd.dcx")) && f.length() in 24L..(16L shl 20)) {
                val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
                when (inspectMsgbndEndian(bytes)) {
                    'B' -> if (game == SoulsGame.DS1_PC) {
                        return PtbrValidationResult(false, PtbrValidationError.XBOX_PACK_ON_PC, rels[idx])
                    }
                    'L' -> if (game == SoulsGame.DS1) {
                        return PtbrValidationResult(false, PtbrValidationError.PC_PACK_ON_XBOX, rels[idx])
                    }
                }
            }
        }

        return when (game) {
            SoulsGame.DS1_PC -> {
                val xboxMarker = rels.firstOrNull { r ->
                    val l = r.lowercase()
                    l.endsWith(".bdt") || l.endsWith(".bhd5") ||
                        l.startsWith("moveu/") || l.startsWith("movna/") || l.startsWith("movjp/")
                }
                if (xboxMarker != null) {
                    return PtbrValidationResult(false, PtbrValidationError.XBOX_PACK_ON_PC, xboxMarker)
                }
                val validPc = lowerRels.any { l ->
                    l.startsWith("msg/") || l.endsWith(".msgbnd") || l.endsWith(".msgbnd.dcx") ||
                        l.startsWith("font/") || l.startsWith("sound/") || l.startsWith("movie/") ||
                        l.startsWith("menu/") || l.startsWith("param/")
                }
                if (!validPc) PtbrValidationResult(false, PtbrValidationError.NO_RECOGNIZED_FILES)
                else PtbrValidationResult(true)
            }
            SoulsGame.DS1 -> {
                if (lowerRels.any { it.endsWith("darksouls.exe") || it.endsWith("dsfix.ini") || it.endsWith("darksoulsii.exe") }) {
                    return PtbrValidationResult(false, PtbrValidationError.PC_PACK_ON_XBOX)
                }
                if (!hasPayload) PtbrValidationResult(false, PtbrValidationError.NO_RECOGNIZED_FILES)
                else PtbrValidationResult(true)
            }
            SoulsGame.DS2 -> {
                val ds1OrPc = rels.firstOrNull { r ->
                    val l = r.lowercase()
                    l.startsWith("moveu/") || l.startsWith("movna/") ||
                        l.endsWith("darksouls.exe") || l.endsWith("darksoulsii.exe")
                }
                if (ds1OrPc != null) {
                    return PtbrValidationResult(false, PtbrValidationError.WRONG_GAME_ON_DS2, ds1OrPc)
                }
                if (!hasPayload) PtbrValidationResult(false, PtbrValidationError.NO_RECOGNIZED_FILES)
                else PtbrValidationResult(true)
            }
            SoulsGame.DS3 -> PtbrValidationResult(false, PtbrValidationError.NO_RECOGNIZED_FILES)
        }
    }

    private fun hasAnyKnownPayload(lowerRels: List<String>): Boolean = lowerRels.any { l ->
        l.endsWith(".bdt") || l.endsWith(".bhd5") || l.endsWith(".bhd") ||
            l.endsWith(".fsb") || l.endsWith(".fev") || l.endsWith(".fmg") ||
            l.endsWith(".bnd") || l.endsWith(".dcx") || l.endsWith(".msgbnd") ||
            l.endsWith(".wmv") || l.startsWith("msg/") || l.startsWith("sound/") ||
            l.startsWith("movie/") || l.startsWith("moveu/") || l.startsWith("movna/") ||
            l.startsWith("menu/") || l.startsWith("font/") || l.startsWith("param/")
    }

    private fun readHead(file: File, maxBytes: Int): ByteArray = runCatching {
        file.inputStream().use { inp ->
            val buf = ByteArray(maxBytes)
            val n = inp.read(buf)
            if (n > 0) buf.copyOf(n) else ByteArray(0)
        }
    }.getOrDefault(ByteArray(0))
}
