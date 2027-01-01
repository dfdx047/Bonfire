// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Leitor de imagens XDVDFS / XISO (Xbox 360: XISO limpo, Redump XGD2 e Redump XGD3).
 */
class Xdvdfs private constructor(
    val partitionOffset: Long,
    val files: List<Entry>,
) {
    data class Entry(val path: String, val offset: Long, val size: Long)

    companion object {
        private const val SECTOR = 2048L
        private const val MAGIC = "MICROSOFT*XBOX*MEDIA"
        private val CANDIDATE_OFFSETS = longArrayOf(
            0L,            // XISO puro
            0x0FD90000L,   // Redump XGD2
            0x02080000L,   // Redump XGD3
            0x18300000L,   // Xbox Original Redump
        )

        /** Uma ISO boa ja foi recusada com o armazenamento ocupado por outra copia: tenta de novo antes de recusar. */
        fun open(ch: FileChannel): Xdvdfs? {
            repeat(3) { attempt ->
                openOnce(ch)?.let { return it }
                if (attempt < 2) Thread.sleep(400)
            }
            return null
        }

        /** Le ate encher [buf] ou acabar o arquivo; uma leitura so pode devolver menos do que foi pedido. */
        internal fun readFully(ch: FileChannel, buf: ByteBuffer, offset: Long): Int {
            var total = 0
            while (buf.hasRemaining()) {
                val n = ch.read(buf, offset + total)
                if (n <= 0) break
                total += n
            }
            return total
        }

        private fun openOnce(ch: FileChannel): Xdvdfs? {
            val fileSize = ch.size()
            val header = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
            for (base in CANDIDATE_OFFSETS) {
                val volOffset = base + 32L * SECTOR
                if (volOffset + 2048 > fileSize) continue
                header.clear()
                if (readFully(ch, header, volOffset) < 2048) continue
                val magic = String(header.array(), 0, MAGIC.length, Charsets.US_ASCII)
                if (magic != MAGIC) continue
                val rootSector = header.getInt(20).toLong() and 0xFFFFFFFFL
                val rootSize = header.getInt(24).toLong() and 0xFFFFFFFFL
                val out = ArrayList<Entry>()
                readDir(ch, base, rootSector, rootSize, "", out, 0)
                return Xdvdfs(base, out)
            }
            return null
        }

        private fun readDir(
            ch: FileChannel,
            base: Long,
            sector: Long,
            size: Long,
            prefix: String,
            out: MutableList<Entry>,
            depth: Int,
        ) {
            if (depth > 32 || size <= 0 || size > 64L * 1024L * 1024L) return
            val dirOffset = base + sector * SECTOR
            val buf = ByteBuffer.allocate(size.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            if (readFully(ch, buf, dirOffset) < size) return
            val data = buf.array()
            val stack = ArrayDeque<Int>()
            stack.add(0)
            val visited = HashSet<Int>()
            while (stack.isNotEmpty()) {
                val off = stack.removeLast()
                if (off < 0 || off + 14 > data.size || !visited.add(off)) continue
                val left = ((data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)) * 4
                val right = ((data[off + 2].toInt() and 0xFF) or ((data[off + 3].toInt() and 0xFF) shl 8)) * 4
                val entrySector = buf.getInt(off + 4).toLong() and 0xFFFFFFFFL
                val entrySize = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL
                val attrs = data[off + 12].toInt() and 0xFF
                val nameLen = data[off + 13].toInt() and 0xFF
                if (off + 14 + nameLen <= data.size) {
                    val name = String(data, off + 14, nameLen, Charsets.ISO_8859_1)
                    val path = if (prefix.isEmpty()) name else "$prefix/$name"
                    val isDir = (attrs and 0x10) != 0
                    if (isDir) {
                        readDir(ch, base, entrySector, entrySize, path, out, depth + 1)
                    } else {
                        out += Entry(path, base + entrySector * SECTOR, entrySize)
                    }
                }
                if (right > 0) stack.add(right)
                if (left > 0) stack.add(left)
            }
        }
    }
}
