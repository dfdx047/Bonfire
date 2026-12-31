package com.dfdx047.bonfire.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ReadableByteChannel
import java.nio.channels.WritableByteChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XdvdfsTest {
    /** Canal que devolve no maximo [chunk] bytes por leitura e finge arquivo vazio nas primeiras [failFirst] consultas de tamanho. */
    private class Flaky(val ch: FileChannel, val chunk: Int, var failFirst: Int = 0) : FileChannel() {
        override fun read(dst: ByteBuffer, position: Long): Int {
            val part = ByteBuffer.allocate(minOf(chunk, dst.remaining()))
            val n = ch.read(part, position)
            part.flip()
            if (n > 0) dst.put(part)
            return n
        }
        override fun size(): Long = if (failFirst-- > 0) 0L else ch.size()
        override fun implCloseChannel() = ch.close()
        override fun read(dst: ByteBuffer): Int = error("nao usado")
        override fun read(d: Array<out ByteBuffer>, o: Int, l: Int): Long = error("nao usado")
        override fun write(src: ByteBuffer): Int = error("nao usado")
        override fun write(s: Array<out ByteBuffer>, o: Int, l: Int): Long = error("nao usado")
        override fun write(src: ByteBuffer, position: Long): Int = error("nao usado")
        override fun position(): Long = error("nao usado")
        override fun position(newPosition: Long): FileChannel = error("nao usado")
        override fun truncate(size: Long): FileChannel = error("nao usado")
        override fun force(metaData: Boolean) = Unit
        override fun transferTo(p: Long, c: Long, t: WritableByteChannel): Long = error("nao usado")
        override fun transferFrom(s: ReadableByteChannel, p: Long, c: Long): Long = error("nao usado")
        override fun map(m: MapMode, p: Long, s: Long): MappedByteBuffer = error("nao usado")
        override fun lock(p: Long, s: Long, shared: Boolean): FileLock = error("nao usado")
        override fun tryLock(p: Long, s: Long, shared: Boolean): FileLock = error("nao usado")
    }

    private fun image(): FileChannel {
        val f = File.createTempFile("xiso", ".iso").apply { deleteOnExit() }
        val data = ByteBuffer.allocate(40 * 2048).order(ByteOrder.LITTLE_ENDIAN)
        data.position(32 * 2048); data.put("MICROSOFT*XBOX*MEDIA".toByteArray()); data.putInt(33); data.putInt(2048)
        data.position(33 * 2048)
        data.putShort(0); data.putShort(0); data.putInt(34); data.putInt(100); data.put(0); data.put(11)
        data.put("default.xex".toByteArray())
        f.writeBytes(data.array())
        return RandomAccessFile(f, "r").channel
    }

    private fun check(d: Xdvdfs?) = assertEquals(listOf(Xdvdfs.Entry("default.xex", 34 * 2048L, 100)), d?.files)

    @Test fun abreImagemLimpa() = image().use { check(Xdvdfs.open(it)) }
    @Test fun leituraCurtaNaoRecusa() = Flaky(image(), 700).use { check(Xdvdfs.open(it)) }
    @Test fun falhaPassageiraTentaDeNovo() = Flaky(image(), 4096, failFirst = 2).use { check(Xdvdfs.open(it)) }

    @Test fun arquivoQualquerContinuaRecusado() {
        val f = File.createTempFile("nada", ".iso").apply { deleteOnExit(); writeBytes(ByteArray(100_000)) }
        RandomAccessFile(f, "r").channel.use { assertNull(Xdvdfs.open(it)) }
    }
}
