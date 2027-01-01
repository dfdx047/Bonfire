// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.os.WorkDuration
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.SoulsGame
import java.io.File
import java.util.Locale

/**
 * Controlador ADPF (Android Dynamic Performance Framework) unificado para todos os jogos do Bonfire
 * (DS1 Xbox, DS2 Xbox, DS1 PC e DS3):
 * - PerformanceHintManager.Session (Android 12+ / API 31+): informa as threads de CPU/GPU e o tempo
 *   real de quadro ao escalonador do Android (schedutil/power HAL) para manter frametimes estaveis.
 * - GameManager.setGameState (Android 13+ / API 33+): sinaliza LOADING durante boot/shaders e
 *   GAMEPLAY_UNINTERRUPTIBLE durante o jogo.
 * - PowerManager Thermal API (Android 11+ / API 30+): monitora status termico e headroom.
 */
class AdpfController @JvmOverloads constructor(
    context: Context,
    private val game: SoulsGame,
    initialTargetFps: Int,
    private val frameCountProvider: () -> Long,
    private val childPidProvider: () -> Int = { 0 },
    private val gpuBound: Boolean = false,
    private val onThermalStatus: (Int) -> Unit = {},
) {
    private val appCtx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var hintSession: PerformanceHintManager.Session? = null
    private var powerManager: PowerManager? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var started = false
    private var resumed = false
    private var targetFps = normalizeTargetFps(initialTargetFps)
    private var targetNs = targetBudgetNs(targetFps)
    private var lastFrames = 0L
    private var lastSampleNs = 0L
    private var activeTids: IntArray = intArrayOf()
    private var tidRefreshCount = 0
    private var loadingMode = true
    @Volatile var thermalStatus: Int = PowerManager.THERMAL_STATUS_NONE
        private set

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!started || !resumed) return
            sampleAndReport()
            main.postDelayed(this, SAMPLE_INTERVAL_MS)
        }
    }

    fun start() {
        if (started) return
        started = true
        resumed = true
        lastFrames = runCatching { frameCountProvider() }.getOrDefault(0L)
        lastSampleNs = System.nanoTime()
        loadingMode = lastFrames <= 0L

        registerThermalListener()
        updateGameState(isLoading = loadingMode, mode = GAME_STATE_PLAY)
        ensureHintSession(forceRecreate = true)

        val thermalName = thermalStatusName(thermalStatus)
        val headroom = queryThermalHeadroom()
        val headroomTxt = if (headroom.isNaN()) "n/a" else String.format(Locale.ROOT, "%.2f", headroom)
        AppLog.i(
            "adpf",
            "ADPF ativo (${game.id}): api=${Build.VERSION.SDK_INT} hint=${hintSession != null} " +
                "tids=${activeTids.size} target=${targetFps}fps (${targetNs / 1_000_000}ms) " +
                "thermal=$thermalName headroom=$headroomTxt",
        )
        main.removeCallbacks(tickRunnable)
        main.postDelayed(tickRunnable, SAMPLE_INTERVAL_MS)
    }

    fun onResume() {
        if (!started) {
            start()
            return
        }
        resumed = true
        lastFrames = runCatching { frameCountProvider() }.getOrDefault(0L)
        lastSampleNs = System.nanoTime()
        updateGameState(isLoading = loadingMode, mode = GAME_STATE_PLAY)
        if (hintSession == null) ensureHintSession(forceRecreate = true)
        main.removeCallbacks(tickRunnable)
        main.postDelayed(tickRunnable, SAMPLE_INTERVAL_MS)
    }

    fun onPause() {
        if (!started) return
        resumed = false
        main.removeCallbacks(tickRunnable)
        updateGameState(isLoading = false, mode = GAME_STATE_NONE)
    }

    fun updateTargetFps(fps: Int) {
        val next = normalizeTargetFps(fps)
        if (next == targetFps) return
        targetFps = next
        targetNs = targetBudgetNs(next)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { hintSession?.updateTargetWorkDuration(targetNs) }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        resumed = false
        main.removeCallbacks(tickRunnable)
        updateGameState(isLoading = false, mode = GAME_STATE_NONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { hintSession?.close() }
        }
        hintSession = null
        activeTids = intArrayOf()
        thermalListener?.let { l ->
            runCatching { powerManager?.removeThermalStatusListener(l) }
        }
        thermalListener = null
    }

    private fun registerThermalListener() {
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        powerManager = pm
        thermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            if (status != thermalStatus) {
                thermalStatus = status
                val hr = queryThermalHeadroom()
                val hrTxt = if (hr.isNaN()) "n/a" else String.format(Locale.ROOT, "%.2f", hr)
                AppLog.i("adpf", "ADPF thermal (${game.id}): ${thermalStatusName(status)} headroom=$hrTxt")
                onThermalStatus(status)
            }
        }
        thermalListener = listener
        runCatching { pm.addThermalStatusListener(appCtx.mainExecutor, listener) }
        if (thermalStatus != PowerManager.THERMAL_STATUS_NONE) onThermalStatus(thermalStatus)
    }

    private fun queryThermalHeadroom(): Float {
        val pm = powerManager ?: return Float.NaN
        return runCatching { pm.getThermalHeadroom(10) }.getOrDefault(Float.NaN)
    }

    private fun updateGameState(isLoading: Boolean, mode: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        runCatching {
            val gm = appCtx.getSystemService(GameManager::class.java) ?: return
            val gmMode = when (mode) {
                GAME_STATE_PLAY -> GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE
                else -> GameState.MODE_NONE
            }
            gm.setGameState(GameState(isLoading, gmMode))
        }
    }

    private fun sampleAndReport() {
        val nowNs = System.nanoTime()
        val frames = runCatching { frameCountProvider() }.getOrDefault(lastFrames)
        val dtNs = nowNs - lastSampleNs
        val df = frames - lastFrames
        lastSampleNs = nowNs
        lastFrames = frames

        if (loadingMode && frames > 0L) {
            loadingMode = false
            updateGameState(isLoading = false, mode = GAME_STATE_PLAY)
        }

        // Atualiza a lista de threads worker durante os primeiros segundos do boot (quando SDL/DXVK/bb-probe sobem)
        if (tidRefreshCount < 8) {
            tidRefreshCount++
            if (tidRefreshCount == 2 || tidRefreshCount == 5 || tidRefreshCount == 8) {
                ensureHintSession(forceRecreate = false)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val session = hintSession ?: return
            val workNs = when {
                df > 0L && dtNs > 0L -> (dtNs / df).coerceIn(MIN_WORK_NS, targetNs * 4L)
                loadingMode -> (targetNs * 3L) / 2L // durante boot/compilacao de shaders pede boost limpo
                else -> return
            }
            report(session, workNs, nowNs)
        }
    }

    /**
     * Android 15+: diz tambem quanto do quadro e da GPU. So com o tempo total o sistema entende que falta CPU, sobe a
     * CPU e deixa a GPU no relogio em que ela esta (visto no Dimensity 8300: 593 de 1400 MHz a 15 quadros).
     */
    private fun report(session: PerformanceHintManager.Session, workNs: Long, nowNs: Long) {
        if (gpuBound && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val ok = runCatching {
                session.reportActualWorkDuration(WorkDuration().apply {
                    setWorkPeriodStartTimestampNanos(nowNs - workNs)
                    setActualTotalDurationNanos(workNs)
                    setActualCpuDurationNanos(workNs / 4)
                    setActualGpuDurationNanos(workNs)
                })
            }.isSuccess
            if (ok) return
        }
        runCatching { session.reportActualWorkDuration(workNs) }
    }

    private fun ensureHintSession(forceRecreate: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val phm = appCtx.getSystemService(PerformanceHintManager::class.java) ?: return
        val selfTids = discoverThreadIds(Process.myPid())
        val childPid = runCatching { childPidProvider() }.getOrDefault(0)
        // O jogo em outro processo (DS3) vem primeiro: as 12 vagas eram todas da launcher, e o sistema, vendo threads
        // quase paradas, deixava CPU e GPU em relogio baixo.
        val combinedTids = if (childPid > 0 && childPid != Process.myPid()) {
            (discoverThreadIds(childPid) + selfTids).distinct().take(MAX_HINT_TIDS).toIntArray()
        } else {
            selfTids
        }
        if (combinedTids.isEmpty()) return
        if (!forceRecreate && combinedTids.contentEquals(activeTids) && hintSession != null) return

        val existing = hintSession
        if (existing != null && !forceRecreate && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val ok = runCatching { existing.setThreads(combinedTids) }.isSuccess
            if (ok) {
                activeTids = combinedTids
                AppLog.i("adpf", "ADPF threads (${game.id}): ${describeThreads(combinedTids)}")
                return
            }
            if (childPid > 0 && selfTids.isNotEmpty()) {
                if (runCatching { existing.setThreads(selfTids) }.isSuccess) {
                    activeTids = selfTids
                    return
                }
            }
        }

        runCatching { existing?.close() }
        hintSession = null
        val created = createSession(phm, combinedTids)?.let { it to combinedTids }
            ?: if (childPid > 0 && selfTids.isNotEmpty()) createSession(phm, selfTids)?.let { it to selfTids } else null
        if (created != null) {
            hintSession = created.first
            activeTids = created.second
        }
    }

    private var lastFailure: String? = null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun createSession(phm: PerformanceHintManager, tids: IntArray): PerformanceHintManager.Session? {
        val result = runCatching { phm.createHintSession(tids, targetNs) }
        val session = result.getOrNull()
        if (session != null) {
            AppLog.i("adpf", "ADPF sessao (${game.id}): ${describeThreads(tids)}")
        } else {
            // null sem excecao = o aparelho nao tem PowerHAL com hint session.
            val why = result.exceptionOrNull()?.toString() ?: "sem suporte no aparelho"
            // As threads mudam o tempo todo no carregamento; o motivo nao.
            if (why != lastFailure) AppLog.w("adpf", "ADPF sem sessao (${game.id}): $why; ${describeThreads(tids)}")
            lastFailure = why
        }
        return session
    }

    private fun describeThreads(tids: IntArray): String = tids.joinToString(", ") { tid ->
        val name = sequenceOf(Process.myPid(), runCatching { childPidProvider() }.getOrDefault(0))
            .filter { it > 0 }
            .map { File("/proc/$it/task/$tid/comm") }
            .firstNotNullOfOrNull { f -> runCatching { f.readText().trim() }.getOrNull() }
        "${name ?: "?"}($tid)"
    }

    companion object {
        private const val SAMPLE_INTERVAL_MS = 250L
        private const val MIN_WORK_NS = 1_000_000L // 1 ms
        private const val MAX_HINT_TIDS = 12
        private const val GAME_STATE_NONE = 0
        private const val GAME_STATE_PLAY = 1

        // Na ordem: as vagas sao poucas (12), e as primeiras linhas sao as threads que seguram o quadro. O comm do
        // Linux tem 15 letras ("HighGraphics..." e "Main XThread..." chegam cortados).
        private val THREAD_RANKS = listOf(
            listOf(
                "gpu commands", "highgraphics", "main xthread", "ds1-pc", "bbgpu", "bb-probe",
                // DS3: a thread principal do jogo leva o nome do executavel.
                "libbbprobe", "gxrenderthread", "shadps4:gpucomm", "bb:drawrec", "bb:vkrecorder", "bb:present",
                "fd4jobworker:1",
            ),
            listOf("audio", "xma"),
            listOf("sdl", "bbpresent", "bbcpu", "dxvk-submit", "dxvk-queue", "dxvk-cs"),
            listOf("gpu", "xthread", "dxvk", "render", "worker"),
        )

        // Compiladores de pipeline: rodam em prioridade baixa de proposito e so tomariam o lugar das de cima.
        private val EXCLUDED_THREADS = listOf("vulkan pipeline", "vulkan storage", "dxvk-shader")

        internal fun normalizeTargetFps(fps: Int): Int = when {
            fps <= 0 -> 60
            else -> fps.coerceIn(20, 120)
        }

        internal fun targetBudgetNs(fps: Int): Long {
            val norm = normalizeTargetFps(fps)
            return 1_000_000_000L / norm.toLong()
        }

        /** Prioridade da thread (0 = a mais importante); null = fora da lista; -1 = nunca entra. */
        internal fun threadRank(name: String): Int? {
            val lower = name.trim().lowercase(Locale.ROOT)
            if (EXCLUDED_THREADS.any { lower.startsWith(it) }) return -1
            return THREAD_RANKS.indexOfFirst { rank -> rank.any { lower.contains(it) } }.takeIf { it >= 0 }
        }

        internal fun isPriorityThreadName(name: String): Boolean = (threadRank(name) ?: -1) >= 0

        internal fun thermalStatusName(status: Int): String = when (status) {
            PowerManager.THERMAL_STATUS_NONE -> "NONE"
            PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
            PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
            PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
            else -> "STATUS_$status"
        }

        private fun discoverThreadIds(pid: Int): IntArray {
            val taskDir = File("/proc/$pid/task")
            val entries = taskDir.listFiles() ?: return intArrayOf(Process.myTid())
            val mainTid = Process.myTid()
            val ranked = ArrayList<Pair<Int, Int>>(entries.size)
            for (d in entries) {
                val tid = d.name.toIntOrNull() ?: continue
                if (tid == mainTid) continue
                val rank = threadRank(runCatching { File(d, "comm").readText().trim() }.getOrDefault("")) ?: Int.MAX_VALUE
                if (rank >= 0) ranked += rank to tid
            }
            val chosen = ranked.sortedBy { it.first }.map { it.second }
            // A thread de UI do processo entra depois das que seguram o quadro.
            val own = if (pid == Process.myPid()) listOf(mainTid) else emptyList()
            val critical = ranked.count { it.first == 0 }.coerceAtMost(MAX_HINT_TIDS - 1)
            return (chosen.take(critical) + own + chosen.drop(critical)).distinct().take(MAX_HINT_TIDS).toIntArray()
        }
    }
}
