// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile

/**
 * O som do DS3: o mixer do runtime escreve s16 estereo 48 kHz no FIFO (BB_AUDIO_FIFO) e esta ponte toca num
 * AudioTrack de baixa latencia (AudioBridge.java do DS3 Recomp). O FIFO e aberto em leitura e escrita para que o
 * jogo nunca bloqueie esperando um leitor, e tem 8 KB (~43 ms) de folga.
 */
class Ds3Audio(private val fifo: File) {
    @Volatile private var running = false
    @Volatile private var track: AudioTrack? = null
    @Volatile private var volume = 1f

    fun start() {
        if (running) return
        running = true
        Thread(::run, "Ds3-audio").apply { priority = Thread.MAX_PRIORITY; isDaemon = true; start() }
    }

    fun stop() { running = false; track?.pause() }
    fun pause() { track?.pause() }
    fun resume() { track?.play() }
    fun setVolume(percent: Int) { volume = percent.coerceIn(0, 100) / 100f; track?.setVolume(volume) }

    private fun run() {
        try {
            Ds3Runtime.ensureFifo(fifo)
            RandomAccessFile(fifo, "rw").use { pipe ->
                FileInputStream(pipe.fd).use { input ->
                    runCatching { Os.fcntlInt(pipe.fd, F_SETPIPE_SZ, 8192) }
                    val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                    val t = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build(),
                        )
                        .setAudioFormat(
                            AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                        )
                        .setBufferSizeInBytes(maxOf(min, RATE * FRAME / 20))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
                    t.setVolume(volume)
                    track = t
                    t.play()
                    val buf = ByteArray(4096)
                    var carry = 0
                    while (running) {
                        val n = input.read(buf, carry, buf.size - carry)
                        if (n <= 0) { Thread.sleep(5); continue }
                        val whole = (carry + n) / FRAME * FRAME
                        t.write(buf, 0, whole)
                        carry = carry + n - whole
                        if (carry > 0) System.arraycopy(buf, whole, buf, 0, carry)
                    }
                    t.stop(); t.release(); track = null
                }
            }
        } catch (e: Exception) {
            android.util.Log.e(Ds3Runtime.TAG, "audio: $e")
        }
    }

    private companion object {
        const val RATE = 48000
        const val FRAME = 4
        const val F_SETPIPE_SZ = 1031
    }
}
