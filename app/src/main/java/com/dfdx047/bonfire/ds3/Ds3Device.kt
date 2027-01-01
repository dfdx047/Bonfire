// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.os.Build
import java.io.File

/**
 * A GPU como o runtime do DS3 a classifica (run-bionic.sh 0416/0463, CtrlSettings.Device do DS3 Recomp): o numero
 * do Adreno pelo kgsl gpu_model, senao pela tabela de SoCs; Mali por /dev/mali0 sem kgsl. A classe decide o perfil
 * grafico padrao do Bonfire (Ds3Config.forDevice) e o preset do runtime (low/medium/high).
 */
data class Ds3Device(
    val name: String,
    /** Numero do Adreno (830, 740, 650...), 0 quando nao e Adreno ou nao foi identificado. */
    val adreno: Int,
    val mali: Boolean,
    val memTotalMb: Int,
) {
    enum class GpuClass { ADRENO8, ADRENO7, ADRENO6, MALI, OTHER }

    val gpuClass: GpuClass
        get() = when {
            adreno in 800..899 -> GpuClass.ADRENO8
            adreno in 700..799 -> GpuClass.ADRENO7
            adreno in 600..699 -> GpuClass.ADRENO6
            mali -> GpuClass.MALI
            else -> GpuClass.OTHER
        }

    /** O preset que o run-bionic.sh escolhe no Auto (ctrl_perf_preset_auto). */
    val runtimePresetAuto: String
        get() = when {
            adreno in 600..699 -> "low"
            adreno in 700..722 -> "low"
            adreno in 700..799 -> "medium"
            adreno in 800..899 -> "high"
            mali -> "low"
            else -> "other"
        }

    /** Turnip em sysmem (sem GMEM) por padrao no runtime: Adreno 8xx e 650/660/710/720/722 (0460, 0463). */
    val turnipSysmemByDefault: Boolean
        get() = adreno in 800..899 || adreno in setOf(650, 660, 710, 720, 722)

    /** Adreno 610/618/619: o GSR 2 custa mais do que devolve (88 ms no 610, reports/12). */
    val entryAdreno: Boolean
        get() = adreno in 610..619

    /** Ate 4 GB (o Mi A3 informa 3,6): a memoria do jogo precisa de um arquivo, senao o lmkd mata no carregamento. */
    val lowRam: Boolean
        get() = memTotalMb in 1..4300

    /** Mali-G57 (Unisoc T820/T760): desativa cluster cull por padrao quando em Auto. */
    val isMaliG57: Boolean
        get() = mali && (
            name.contains("T820", ignoreCase = true) ||
                name.contains("T760", ignoreCase = true) ||
                name.contains("G57", ignoreCase = true) ||
                Build.HARDWARE.contains("ums9620", ignoreCase = true)
            )

    companion object {
        @Volatile private var cached: Ds3Device? = null

        fun get(): Ds3Device = cached ?: detect().also { cached = it }

        private fun readLine(path: String): String =
            runCatching { File(path).bufferedReader().use { it.readLine() ?: "" }.trim() }.getOrDefault("")

        fun detect(): Ds3Device {
            val model = readLine("/sys/class/kgsl/kgsl-3d0/gpu_model")
            val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL ?: "" else ""
            val num = adrenoNumber(model, soc)
            val noKgsl = !File("/dev/kgsl-3d0").exists()
            val mali = num == 0 && noKgsl && File("/dev/mali0").exists()
            val name = when {
                num > 0 -> "Adreno $num" + if (soc.isNotEmpty()) " ($soc)" else ""
                mali -> "Mali" + if (soc.isNotEmpty()) " ($soc)" else ""
                soc.isNotEmpty() -> "SoC $soc"
                else -> "GPU"
            }
            val mem = runCatching {
                File("/proc/meminfo").useLines { lines ->
                    lines.firstOrNull { it.startsWith("MemTotal:") }
                        ?.filter { it.isDigit() }?.toLongOrNull()?.div(1024)?.toInt() ?: 0
                }
            }.getOrDefault(0)
            return Ds3Device(name, num, mali, mem)
        }

        /** O numero do Adreno pelo kgsl ("Adreno830v2": 830), senao pelo SoC (a tabela do run-bionic.sh 0463). */
        fun adrenoNumber(model: String, soc: String): Int {
            Regex("^Adreno(\\d{3})").find(model)?.let { return it.groupValues[1].toInt() }
            val table = listOf(
                "SM8850" to 840, "SM8750" to 830, "SM8735" to 825, "SM8650" to 750, "SM8635" to 735, "SG6275P" to 735,
                "SM8550" to 740, "SM8475" to 730, "SM8450" to 730, "SM7675" to 732, "SM7475" to 725, "SM7550" to 720,
                "SM7435" to 710, "SM6450" to 710, "SM8350" to 660, "SM8250" to 650, "SM7450" to 644, "SM7325" to 642,
                "SM7350" to 642, "SM8150" to 640, "SM7250" to 620, "SM7225" to 619, "SM6375" to 619, "SM7150" to 618,
                "SM6225" to 610, "SM6115" to 610, "SM6125" to 610,
            )
            return table.firstOrNull { soc.startsWith(it.first) }?.second ?: 0
        }
    }
}
