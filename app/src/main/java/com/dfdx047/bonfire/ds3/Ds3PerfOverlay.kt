// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * Contador de desempenho do DS3, desenhado pelo app (um TextView, nenhuma passada de GPU no jogo: o show_fps do
 * runtime e um passe ImGui e fica desligado). Fontes, todas lidas fora da thread de UI a cada 500 ms:
 *   quadros       instantes de chegada no libbbpresent (BbPresent.frameTimes): FPS, tempo de quadro medio, 1% pior
 *   GPU           kgsl: gpu_busy_percentage, gpuclk, temp (Adreno; no Mali, so o que existir)
 *   CPU           /proc/<pid>/stat do processo do jogo (utime+stime) e a frequencia do nucleo mais rapido
 *   memoria       VmRSS do jogo, MemAvailable do sistema
 *   imagem        cena e upscaler em vigor (Ds3Config), o tempo de GPU estimado como ocupacao x tempo de quadro
 * Niveis: 0 desligado, 1 FPS, 2 FPS + tempos + cargas, 3 tudo.
 */
class Ds3PerfOverlay(private val view: TextView, private val pid: () -> Int, private val describe: () -> String) {
    private val thread = HandlerThread("Ds3-perf").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    @Volatile var level = 0
        set(v) { field = v; main.post { view.visibility = if (v > 0) TextView.VISIBLE else TextView.GONE } }
    private val times = LongArray(256)
    private var lastCpuTicks = -1L
    private var lastCpuNs = 0L
    private val nCpu = Runtime.getRuntime().availableProcessors()
    private val topCpu: File? = (nCpu - 1 downTo 0).map { File("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }
        .firstOrNull { it.canRead() }
    private val kgsl = File("/sys/class/kgsl/kgsl-3d0")
    private val maliUtil = listOf("/sys/kernel/gpu/gpu_busy", "/sys/class/misc/mali0/device/utilization", "/sys/kernel/ged/hal/gpu_utilization")
        .map(::File).firstOrNull { it.canRead() }

    init {
        view.setTextColor(Color.rgb(236, 230, 214))
        view.setShadowLayer(3f, 0f, 1f, Color.BLACK)
        view.typeface = Typeface.MONOSPACE
        view.textSize = 11f
        view.setBackgroundColor(Color.argb(96, 0, 0, 0))
        view.setPadding(12, 6, 12, 6)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (level > 0) {
                val text = runCatching { sample() }.getOrDefault("")
                main.post { view.text = text }
            }
            worker.postDelayed(this, 500)
        }
    }

    fun start() { worker.post(tick) }
    fun stop() { worker.removeCallbacksAndMessages(null); thread.quitSafely() }

    private fun read(f: File): String? = runCatching { f.bufferedReader().use { it.readLine() }?.trim() }.getOrNull()

    private fun sample(): String {
        val n = BbPresent.frameTimes(times)
        val now = System.nanoTime()
        var fps = 0.0; var avgMs = 0.0; var worstMs = 0.0
        if (n >= 2) {
            // Quadros do ultimo segundo (ou dos que houver)
            var first = n - 1
            while (first > 0 && now - times[first - 1] <= 1_000_000_000L) first--
            val count = n - 1 - first
            if (count > 0 && now - times[n - 1] < 1_000_000_000L) {
                val span = (times[n - 1] - times[first]) / 1e6
                fps = count * 1000.0 / maxOf(span, 1.0)
                avgMs = span / count
            }
            val deltas = (1 until n).map { (times[it] - times[it - 1]) / 1e6 }.sortedDescending()
            if (deltas.isNotEmpty() && fps > 0) worstMs = deltas[(deltas.size / 100).coerceAtMost(deltas.size - 1)]
        }
        val sb = StringBuilder()
        sb.append(String.format(Locale.ROOT, "%3.0f FPS", fps))
        if (level >= 2) {
            sb.append(String.format(Locale.ROOT, "  %5.1f ms  1%% %5.1f ms", avgMs, worstMs))
            // Com o Turnip o kgsl nao conta a ocupacao (fica em 0 com o jogo a 60 FPS): 0 com quadros saindo = sem medida.
            val busy = gpuBusy()?.takeIf { it > 0 || fps < 1.0 }
            val cpu = cpuLoad()
            sb.append('\n')
            sb.append("GPU ").append(busy?.let { "$it%" } ?: read(File(kgsl, "gpuclk"))?.trim()?.toLongOrNull()?.let { "${it / 1_000_000} MHz" } ?: "n/d")
            if (busy != null && avgMs > 0) sb.append(String.format(Locale.ROOT, " (~%.1f ms)", avgMs * busy / 100.0))
            sb.append("  CPU ").append(cpu?.let { String.format(Locale.ROOT, "%.0f%%", it) } ?: "--")
        }
        if (level >= 3) {
            sb.append('\n')
            read(File(kgsl, "gpuclk"))?.toLongOrNull()?.let { sb.append("GPU ").append(it / 1_000_000).append(" MHz ") }
            read(File(kgsl, "temp"))?.toLongOrNull()?.let { sb.append(String.format(Locale.ROOT, "%.0f°C ", if (it > 1000) it / 1000.0 else it.toDouble())) }
            topCpu?.let { f -> read(f)?.toLongOrNull()?.let { sb.append(" CPU ").append(it / 1000).append(" MHz") } }
            sb.append('\n')
            val rss = runCatching {
                File("/proc/${pid()}/status").useLines { l -> l.firstOrNull { it.startsWith("VmRSS:") } }
                    ?.filter { it.isDigit() }?.toLong()?.div(1024)
            }.getOrNull()
            val avail = runCatching {
                File("/proc/meminfo").useLines { l -> l.firstOrNull { it.startsWith("MemAvailable:") } }
                    ?.filter { it.isDigit() }?.toLong()?.div(1024)
            }.getOrNull()
            sb.append("RAM jogo ").append(rss?.let { "$it MB" } ?: "--").append("  livre ").append(avail?.let { "$it MB" } ?: "--")
            sb.append('\n').append(describe())
        }
        return sb.toString()
    }

    private fun gpuBusy(): Int? {
        // Com o Turnip o contador do kgsl (gpu_busy_percentage/gpubusy) pode ficar em 0; o devfreq ainda mede.
        val busy = read(File(kgsl, "gpu_busy_percentage"))?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()
        val load = read(File(kgsl, "devfreq/gpu_load"))?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()
        if (busy != null || load != null) return maxOf(busy ?: 0, load ?: 0)
        val m = maliUtil ?: return null
        return read(m)?.takeWhile { it.isDigit() }?.toIntOrNull()
    }

    /** CPU do processo do jogo em % de um nucleo (100% = um nucleo inteiro). */
    private fun cpuLoad(): Double? {
        val p = pid()
        if (p <= 0) return null
        val stat = read(File("/proc/$p/stat")) ?: return null
        val f = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
        val ticks = (f.getOrNull(11)?.toLongOrNull() ?: return null) + (f.getOrNull(12)?.toLongOrNull() ?: 0)
        val now = System.nanoTime()
        val prev = lastCpuTicks; val prevNs = lastCpuNs
        lastCpuTicks = ticks; lastCpuNs = now
        if (prev < 0 || now <= prevNs) return null
        return (ticks - prev) * 10.0 / ((now - prevNs) / 1e6) * 100.0 // 100 Hz: 1 tick = 10 ms de CPU
    }
}
