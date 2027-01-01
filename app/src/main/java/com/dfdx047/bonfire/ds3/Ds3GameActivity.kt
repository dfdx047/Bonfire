// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.GameOrientation
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.SoulsMeta
import com.dfdx047.bonfire.game.GameOverlay
import org.libsdl.app.SoulsPad
import java.io.File
import java.util.concurrent.Executors

/**
 * Dark Souls III no Bonfire (processo :ds3). O jogo e um processo filho (run-bionic.sh -> bb-probe do runtime do
 * DS3 Recomp); esta Activity e a "tela" dele: recebe os quadros (BbPresent), toca o som (Ds3Audio), escreve o estado
 * do controle (Ds3Pad, toque do GameOverlay + controle fisico), atende pedidos de texto (ime.request), pausa o
 * processo com SIGSTOP em segundo plano e mostra o contador de desempenho (Ds3PerfOverlay).
 */
class Ds3GameActivity : Activity(), SurfaceHolder.Callback {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "Ds3-start").apply { isDaemon = true } }
    /** Gravacoes dos ajustes ao vivo (o worker fica preso no waitFor do jogo enquanto ele roda). */
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "Ds3-io").apply { isDaemon = true } }
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView
    private var overlay: GameOverlay? = null
    private var perf: Ds3PerfOverlay? = null
    private var adpf: com.dfdx047.bonfire.game.AdpfController? = null
    private var pad: Ds3Pad? = null
    private var audio: Ds3Audio? = null
    private var hud: Ds3Hud? = null
    private lateinit var cfg: Ds3Config
    @Volatile private var game: Process? = null
    @Volatile private var gamePid = 0
    @Volatile private var destroyed = false
    private var presentStarted = false
    private var started = false
    private var startWaitUntil = 0L
    private val pauseLock = Any()
    private var backgrounded = false
    private var userPaused = false
    private var stopped = false
    private var imeOpen = false
    private var selectHeld = false
    private var startHeld = false
    private var comboUsed = false
    @Volatile private var quitting = false
    @Volatile private var trophyLogFile: File? = null
    private var trophyLogOffset = 0L
    private var trophyLogCarry = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPaths.init(this)
        SoulsMeta.releaseGpuClock()
        current = this
        val prefs = LauncherPrefs(this)
        val params = if (isInMultiWindowMode) {
            null
        } else {
            when (prefs.gameOrientation) {
                GameOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                GameOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        if (params != null) requestedOrientation = params
        cfg = Ds3Config.load()
        val problem = when {
            !Ds3Runtime.runtimePresent(this) -> "Este APK nao traz o runtime do DS3 (build sem -Pds.buildDs3)."
            !Ds3Runtime.checkGame(cfg.gameDir).ok -> "Pasta do Dark Souls III invalida: ${cfg.gameDir.ifBlank { "(nenhuma)" }}"
            Ds3Runtime.activeAot(this, Ds3Overlay.gameVersion(cfg)) == null -> "Sem codigo nativo para a versao ${Ds3Overlay.gameVersion(cfg) ?: "?"} do Dark Souls III. Veja Jogos > Dark Souls III."
            else -> null
        }
        if (problem != null) {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        root.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status = TextView(this).apply {
            setTextColor(Color.rgb(232, 214, 186)); textSize = 15f; gravity = Gravity.CENTER
            text = "Dark Souls III: iniciando..."
        }
        root.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val perfView = TextView(this).apply { visibility = View.GONE }
        root.addView(perfView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
            .apply { topMargin = 8; leftMargin = 8 })
        setContentView(root)
        immersive()

        val base = Ds3Runtime.base(this)
        hud = Ds3Hud(File(base, "hud.shm"))
        val p = Ds3Pad(File(base, "android-pad.state"))
        pad = p
        SoulsPad.setPcSink(object : SoulsPad.PcSink {
            override fun onButton(keycode: Int, down: Boolean) = p.touchButton(keycode, down)
            override fun onAxis(axis: Int, value: Float) = p.touchAxis(axis, value)
        })
        overlay = GameOverlay(this, SoulsGame.DS3).also { it.attachTo(root) }
        perf = Ds3PerfOverlay(perfView, { gamePid }, ::describeImage).also { it.level = cfg.overlayLevel; it.start() }
        adpf = com.dfdx047.bonfire.game.AdpfController(
            context = this,
            game = SoulsGame.DS3,
            initialTargetFps = if (cfg.fpsLimit > 0) cfg.fpsLimit else 60,
            frameCountProvider = { BbPresent.frames() },
            childPidProvider = { gamePid },
            gpuBound = true,
            onThermalStatus = ::onHeat,
        ).also { it.start() }
        if (cfg.fpsLimit == 40) askDisplayFor(40)
        main.postDelayed(::sampleLoadMemory, 1000)
        main.postDelayed(::pollIme, 500)
        main.postDelayed(::watchFrames, 1000)
        main.postDelayed(::pollTrophies, 1000)
        io.execute { runCatching { Ds3Trophies.ensureIconsExtracted(cfg.gameDir) } }
    }

    private fun describeImage(): String {
        val c = cfg
        val dev = Ds3Device.get()
        val up = when (val u = c.upscalerInEffect(dev)) { "temporal" -> "GSR 2 (${c.gsr2Res})"; "spatial" -> "FSR 1"; "sharpen" -> "RCAS"; else -> u }
        return "${c.sceneInEffect(dev)} -> 1080p $up · ${dev.name}"
    }

    // ------------------------------------------------------------------ inicio do jogo

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!presentStarted) {
            presentStarted = true
            val r = runCatching { BbPresent.start(holder, File(Ds3Runtime.files(this), "bbpresent.sock").path) }
            AppLog.i("ds3", "present: ${r.getOrElse { it.toString() }}")
            BbPresent.watchRotation(this)
        }
        tryStart()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = tryStart()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && presentStarted) tryStart()
    }

    /**
     * O tamanho da tela vale para a sessao inteira. Com o aparelho bloqueado, ou antes de a tela girar, ele vem em pe: o jogo
     * abria num retangulo de 486x1080 e parava ali. Espera o desbloqueio, e ate 2 s pelo giro (janela dividida nao gira).
     */
    private fun tryStart() {
        if (started || destroyed) return
        if (getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) return
        val w = surface.width
        val h = surface.height
        val now = android.os.SystemClock.uptimeMillis()
        if (startWaitUntil == 0L) startWaitUntil = now + 2000
        val wantsLandscape = requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if ((w <= 0 || h <= 0 || (wantsLandscape && w < h)) && now < startWaitUntil) {
            main.postDelayed(::tryStart, 200)
            return
        }
        started = true
        worker.execute { startGame(w.takeIf { it > 0 } ?: 1920, h.takeIf { it > 0 } ?: 1080) }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {}

    private fun startGame(w: Int, h: Int) {
        try {
            Ds3Runtime.ensureFiles(this)
            val dev = Ds3Device.get()
            val pick = Ds3Runtime.pickDriver(this, cfg, dev)
            val real = windowManager.maximumWindowMetrics.bounds
            Ds3Runtime.writeLaunchFiles(this, cfg, dev, real.width(), real.height(), pick)
            launched = cfg
            main.post { if (heatStep > 0) writeLive() } // o aparelho ja estava quente: o arquivo do inicio nao leva o degrau
            val base = Ds3Runtime.base(this)
            File(base, "ime.request").delete(); File(base, "ime.request.result").delete()
            val fifo = File(base, "audio.fifo")
            Ds3Runtime.ensureFifo(fifo)
            audio = Ds3Audio(fifo).also {
                it.setVolume(com.dfdx047.bonfire.data.GameConfig.load(SoulsGame.DS3).volume)
                it.start()
            }
            val log = Ds3Runtime.logFile(this)
            log.parentFile?.mkdirs()
            val prev = File(log.parentFile, "android-game.prev.log")
            if (log.length() > 0) { prev.delete(); log.renameTo(prev) }
            trophyLogOffset = 0L
            trophyLogCarry = ""
            trophyLogFile = log
            val run = Ds3Overlay.resolve(this, cfg)
            val extra = HashMap<String, String>()
            if (com.dfdx047.bonfire.BuildConfig.DEBUG) {
                intent?.getStringExtra("com.dfdx047.bonfire.ENV")?.split(';')?.forEach { kv ->
                    val i = kv.indexOf('=')
                    if (i > 0) extra[kv.substring(0, i).trim()] = kv.substring(i + 1).trim()
                }
            }
            val pb = Ds3Runtime.processBuilder(this, run.dir, w, h, pick, File(base, "hud.shm"), extra)
            pb.redirectErrorStream(true).redirectOutput(log)
            AppLog.i("ds3", "Iniciando DS3 ${run.version ?: "?"}${if (run.translated) " em portugues" else ""}: ${w}x$h, ${pick.why}, perfil ${cfg.profile}, cena ${cfg.scene}, fps ${cfg.fpsLimit}")
            val proc = pb.start()
            game = proc
            synchronized(pauseLock) { gamePid = pidOf(proc) }
            main.post(::applyPause)
            val code = proc.waitFor()
            AppLog.i("ds3", "DS3 terminou com codigo $code")
            synchronized(pauseLock) { gamePid = 0; stopped = false }
            game = null
            if (!destroyed) main.post {
                if (destroyed) return@post
                if (code != 0 && BbPresent.frames() == 0L) {
                    val tail = runCatching { log.readLines().takeLast(12).joinToString("\n") }.getOrDefault("")
                    AlertDialog.Builder(this).setTitle("Dark Souls III parou (codigo $code)").setMessage(tail)
                        .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
                } else {
                    finish()
                }
            }
        } catch (e: Throwable) {
            AppLog.e("ds3", "falha ao iniciar o DS3: ${e.message}", e)
            main.post { if (!destroyed) { Toast.makeText(this, "DS3: ${e.message}", Toast.LENGTH_LONG).show(); finish() } }
        }
    }

    private fun watchFrames() {
        if (destroyed) return
        if (BbPresent.frames() > 0) { status.visibility = View.GONE; return }
        main.postDelayed(::watchFrames, 500)
    }

    /**
     * Observa o log do runtime do DS3 (`Runtime: trophy <id> unlocked` emitido por sceNpTrophyUnlockTrophy)
     * lendo apenas bytes novos desde o ultimo offset, gravando o trofeu e disparando AchievementToast + Station-Z.
     */
    private fun pollTrophies() {
        if (destroyed) return
        val f = trophyLogFile
        if (f != null && f.isFile) {
            io.execute {
                val unlocked = readNewTrophyIds(f)
                for (id in unlocked) {
                    val items = Ds3Trophies.recordUnlock(id)
                    for (item in items) {
                        val ev = com.dfdx047.bonfire.game.NativeGameState.UnlockedAchievement(
                            id = item.id,
                            imageId = item.imageId,
                            gamerscore = item.gamerscore,
                            label = item.label,
                            description = item.description,
                        )
                        overlay?.onExternalAchievementUnlocked(ev)
                    }
                }
            }
        }
        main.postDelayed(::pollTrophies, 400)
    }

    private fun readNewTrophyIds(file: File): List<Int> = runCatching {
        val len = file.length()
        if (len < trophyLogOffset) {
            trophyLogOffset = 0L
            trophyLogCarry = ""
        }
        if (len <= trophyLogOffset) return emptyList()
        val toRead = (len - trophyLogOffset).coerceAtMost(256L * 1024L).toInt()
        val buf = ByteArray(toRead)
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(trophyLogOffset)
            raf.readFully(buf)
        }
        trophyLogOffset += toRead
        val chunk = trophyLogCarry + String(buf, Charsets.UTF_8)
        val lastNl = chunk.lastIndexOf('\n')
        val complete = if (lastNl >= 0) {
            trophyLogCarry = chunk.substring(lastNl + 1)
            chunk.substring(0, lastNl + 1)
        } else {
            trophyLogCarry = if (chunk.length > 512) chunk.takeLast(512) else chunk
            ""
        }
        if (complete.contains("Runtime: trophy ")) Ds3Trophies.parseUnlockedIdsFromText(complete) else emptyList()
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------ pausa (SIGSTOP/SIGCONT)

    fun setUserPaused(paused: Boolean) {
        synchronized(pauseLock) { userPaused = paused }
        applyPause()
    }

    private fun applyPause() {
        synchronized(pauseLock) {
            // No Mali, SIGSTOP com a janela visivel congela fences/buffers do ASurfaceControl e trava o Choreographer (ANR).
            val hold = backgrounded || (userPaused && !Ds3Device.get().mali)
            val stop = hold && gamePid > 0
            if (userPaused) pad?.reset()
            if (stop && !stopped) { pad?.reset(); android.os.Process.sendSignal(gamePid, SIGSTOP) }
            else if (!stop && stopped && gamePid > 0) android.os.Process.sendSignal(gamePid, SIGCONT)
            stopped = stop
            if (hold) audio?.pause() else audio?.resume()
        }
    }

    override fun onResume() {
        super.onResume()
        adpf?.onResume()
        overlay?.onResume()
        immersive()
    }

    override fun onPause() {
        adpf?.onPause()
        overlay?.onPause()
        pad?.reset()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        synchronized(pauseLock) { backgrounded = false }
        if (::cfg.isInitialized) { BbPresent.setHold(false); applyPause() }
    }

    override fun onStop() {
        synchronized(pauseLock) { backgrounded = true }
        if (::cfg.isInitialized) { BbPresent.setHold(true); applyPause() }
        super.onStop()
    }

    override fun onDestroy() {
        destroyed = true
        adpf?.stop()
        if (current === this) current = null
        SoulsPad.setPcSink(null)
        overlay?.onDestroy()
        perf?.stop()
        main.removeCallbacksAndMessages(null)
        val g = game
        if (g != null) {
            synchronized(pauseLock) { if (stopped && gamePid > 0) android.os.Process.sendSignal(gamePid, SIGCONT) }
            g.destroy()
            runCatching { g.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS) }
            g.destroyForcibly()
        }
        audio?.stop()
        pad?.quit()
        runCatching { BbPresent.stop() }
        super.onDestroy()
        if (isFinishing) android.os.Process.killProcess(android.os.Process.myPid())
    }

    // ------------------------------------------------------------------ saida limpa ("Quit Game" do jogo)

    /**
     * "Voltar a Fogueira" do menu lateral. Matar o processo com o personagem no mundo faz o DS3 avisar no inicio
     * seguinte ("At the end of the previous session, Quit Game might not have been selected"). Com o jogador no mundo
     * (HUD flags & 2), o app faz o proprio "Quit Game" do jogo pelo controle: fecha janelas abertas (circulo enquanto o
     * nivel de menu nao for 3), OPTIONS, 4x direita (o menu abre sempre em Equipment; a 5a e System), cruz, L1 (o System
     * abre sempre em Game Options; L1 volta a ultima aba, Quit Game), cruz, esquerda (o dialogo abre em NO), cruz.
     * O jogo salva e volta a tela de titulo (flags & 2 cai); o app espera os saves pararem de mudar e so entao encerra.
     * Sem HUD, fora do mundo ou se o jogo nao chegar ao titulo em 20 s, encerra como antes (os saves ja estao gravados:
     * o runtime grava com write() direto, sem buffer no processo).
     */
    fun quitToBonfire() {
        if (quitting) return
        quitting = true
        setUserPaused(false)
        pad?.reset()
        overlay?.closeSideMenu()
        status.text = "Salvando e saindo (Quit Game)..."
        status.visibility = View.VISIBLE
        status.setBackgroundColor(Color.argb(170, 0, 0, 0))
        status.setPadding(40, 24, 40, 24)
        Thread({
            val clean = runCatching { quitGameSequence() }.onFailure { AppLog.w("ds3", "saida limpa: $it") }.getOrDefault(false)
            waitSavesQuiet()
            AppLog.i("ds3", "saida pelo menu lateral: ${if (clean) "Quit Game do jogo concluido" else "sem Quit Game (fora do mundo ou sem HUD)"}")
            main.post { if (!destroyed) finishAndRemoveTask() }
        }, "Ds3-quit").apply { isDaemon = true }.start()
    }

    /** true quando o jogo saiu do mundo pelo proprio Quit Game. Os toques vao pela fila do runtime
     *  (android-pad.queue, runtime_pad.c): cada evento conta leituras do controle pelo jogo (uma por quadro), entao a
     *  sequencia nao depende do relogio nem de quadros perdidos; o runtime anota "<seq> done" em .done ao fim. */
    private fun quitGameSequence(): Boolean {
        val h = hud ?: return false
        if (game == null || h.inWorld() != true) return false
        AppLog.i("ds3", "saida limpa: no mundo, menu=${h.menuLevel()}")
        val queue = Ds3PadQueue(File(Ds3Runtime.base(this), "android-pad.queue"))
        fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
            val end = System.currentTimeMillis() + ms
            while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
            return cond()
        }
        // janelas abertas (inventario, fogueira, dialogos): circulo ate o nivel de menu voltar a 3
        for (i in 0 until 8) {
            val lvl = h.menuLevel() ?: break
            if (lvl == 3) break
            queue.run(3000L, "press circle 2", "wait 30")
        }
        // logo depois de carregar o mundo (ou de uma cena) o jogo ignora o OPTIONS por alguns segundos: tenta abrir o
        // menu a cada ~2 s por ate ~12 s, e so aperta de novo com o menu fechado (nivel 3), para nao fecha-lo
        var sequences = 0
        var opens = 0
        while (sequences < 2 && opens < 6) {
            if (h.inWorld() != true) return true
            opens++
            queue.run(3000L, "press options 2", "wait 20")
            if (!waitFor(1500L) { (h.menuLevel() ?: 3) != 3 }) {
                AppLog.w("ds3", "saida limpa: o menu nao abriu (tentativa $opens, menu=${h.menuLevel()})")
                continue
            }
            Thread.sleep(600L)
            if ((h.menuLevel() ?: 3) != 1) {
                AppLog.w("ds3", "saida limpa: menu=${h.menuLevel()} depois de abrir (tentativa $opens)")
                for (i in 0 until 4) { if ((h.menuLevel() ?: 3) == 3) break; queue.run(3000L, "press circle 2", "wait 30") }
                continue
            }
            sequences++
            AppLog.i("ds3", "saida limpa: menu aberto, Quit Game (sequencia $sequences)")
            queue.run(
                10_000L,
                "wait 20",
                // toques de 2 leituras: a ~25 fps um toque de 6 leituras (240 ms) ja dispara a repeticao do menu e o
                // cursor anda duas casas (no Odin 3 a 1a tentativa abria Status em vez de System). Da Equipment, uma
                // vez para a esquerda da a volta ate System, qualquer que seja o estado de Messages.
                "press left 2", "wait 30",
                "press cross 2", "wait 50",   // System (abre em Game Options)
                "press l1 2", "wait 30",      // ultima aba: Quit Game
                "press cross 2", "wait 40",   // "Save the game and return to title menu?" (cursor em NO)
                "press left 2", "wait 20",
                "press cross 2",
            )
            if (waitFor(10_000L) { h.inWorld() == false }) return true
            AppLog.w("ds3", "saida limpa: a sequencia $sequences nao voltou ao titulo (menu=${h.menuLevel()})")
            // nao saiu: fecha o que ficou aberto e tenta uma segunda vez
            for (i in 0 until 6) { if ((h.menuLevel() ?: 3) == 3) break; queue.run(3000L, "press circle 2", "wait 30") }
        }
        return h.inWorld() == false
    }

    /** Espera os saves pararem de mudar (1,5 s sem escrita, no maximo 8 s): nada e morto no meio de um save. */
    private fun waitSavesQuiet() {
        val dir = Ds3Runtime.savesDir()
        fun newest(): Long = dir.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L
        val end = System.currentTimeMillis() + 8000L
        var last = newest()
        var stableSince = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            Thread.sleep(250L)
            val n = newest()
            if (n != last) { last = n; stableSince = System.currentTimeMillis() }
            if (System.currentTimeMillis() - stableSince >= 1500L && System.currentTimeMillis() - last >= 1500L) return
        }
    }

    // ------------------------------------------------------------------ configuracao ao vivo (menu lateral)

    /** O menu lateral mudou algo: ctrl-live.state ao vivo; o resto vale no proximo inicio. */
    fun onDs3ConfigChanged(next: Ds3Config) {
        cfg = next
        perf?.level = next.overlayLevel
        io.execute { runCatching { next.save() }.onFailure { AppLog.w("ds3", "ajustes: $it") } }
        writeLive()
    }

    // ------------------------------------------------------------------ calor e memoria (D5)

    private var heatStep = 0
    private var pendingCoolStep = 0

    /** Sobe de degrau na hora; desce so depois de COOL_DOWN_MS sem voltar a esquentar. */
    private fun onHeat(status: Int) {
        val step = Ds3Heat.stepFor(status)
        main.removeCallbacks(coolDown)
        if (step > heatStep) applyHeat(step)
        else if (step < heatStep) { pendingCoolStep = step; main.postDelayed(coolDown, Ds3Heat.COOL_DOWN_MS) }
    }

    private val coolDown = Runnable { if (!destroyed) applyHeat(pendingCoolStep) }

    private fun applyHeat(step: Int) {
        heatStep = step
        writeLive()
        val cap = heatCap()
        AppLog.i("ds3", "Calor: degrau $step, limite ${if (cap > 0) "$cap FPS" else "do jogador (${cfg.fpsLimit})"}")
    }

    /** O limite com que o jogo foi iniciado e o que vale ate reiniciar. */
    private fun heatCap(): Int = Ds3Heat.fpsCap(heatStep, (launched ?: cfg).fpsLimit, displayHz())

    @Suppress("DEPRECATION")
    private fun displayHz(): Float = windowManager.defaultDisplay.refreshRate

    private fun writeLive() {
        val c = Ds3Heat.quality(heatStep, cfg)
        val cap = heatCap()
        adpf?.updateTargetFps(if (cap > 0) cap else if (cfg.fpsLimit > 0) cfg.fpsLimit else 60)
        io.execute { runCatching { Ds3Runtime.writeLive(this, c, fpsCap = cap) }.onFailure { AppLog.w("ds3", "ajustes ao vivo: $it") } }
    }

    /** 40 FPS pede um modo de tela multiplo de 40 (120 Hz), na mesma resolucao; sem ele cada quadro duraria 1 ou 2 atualizacoes. */
    @Suppress("DEPRECATION")
    private fun askDisplayFor(fps: Int) {
        val display = windowManager.defaultDisplay
        val now = display.mode
        if (Ds3Heat.fits(fps, now.refreshRate)) return
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && Ds3Heat.fits(fps, it.refreshRate) }
            .minByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
    }

    private val loadMemory = Ds3LoadMemory({
        runCatching {
            File("/proc/meminfo").useLines { l -> l.firstOrNull { it.startsWith("MemAvailable:") } }
                ?.filter { it.isDigit() }?.toLong()?.div(1024)
        }.getOrNull()
    }) { AppLog.i("ds3", it) }

    private fun sampleLoadMemory() {
        if (destroyed) return
        if (gamePid > 0 && !backgrounded) io.execute { loadMemory.sample(hud?.inWorld(), android.os.SystemClock.elapsedRealtime()) }
        main.postDelayed(::sampleLoadMemory, 1000)
    }

    fun ds3Config(): Ds3Config = cfg

    /** A configuracao com que o processo do jogo foi iniciado (para marcar o que so vale ao reiniciar). */
    @Volatile var launched: Ds3Config? = null
        private set

    fun setVolume(percent: Int) { audio?.setVolume(percent) }

    // ------------------------------------------------------------------ texto (nome do personagem)

    private fun pollIme() {
        if (destroyed) return
        val req = File(Ds3Runtime.base(this), "ime.request")
        if (!imeOpen && req.isFile) {
            val lines = runCatching { req.readLines() }.getOrDefault(emptyList())
            req.delete()
            val max = lines.getOrNull(0)?.trim()?.toIntOrNull() ?: 16
            showIme(maxOf(1, max), lines.getOrNull(1) ?: "", lines.getOrNull(2) ?: "")
        }
        main.postDelayed(::pollIme, 250)
    }

    private fun showIme(max: Int, title: String, initial: String) {
        imeOpen = true
        pad?.reset()
        var answered = false
        val field = EditText(this).apply {
            setSingleLine(true); setText(initial); setSelection(text.length)
            filters = arrayOf(InputFilter.LengthFilter(max))
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        fun answer(ok: Boolean) {
            if (answered) return
            answered = true
            val base = Ds3Runtime.base(this)
            Ds3Runtime.writeText(File(base, "ime.request.result"), (if (ok) "ok" else "cancel") + "\n" + field.text.toString().replace('\n', ' ') + "\n")
        }
        val dialog = AlertDialog.Builder(this).setTitle(title.ifEmpty { "Dark Souls III" }).setView(field)
            .setPositiveButton("OK") { _, _ -> answer(true) }
            .setNegativeButton(com.dfdx047.bonfire.R.string.cancel) { _, _ -> answer(false) }
            .setOnCancelListener { answer(false) }.create()
        field.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            answer(true); dialog.dismiss(); true
        }
        dialog.window?.apply {
            // No alto da tela: deitado, o teclado cobre a metade de baixo e tapava o campo e os botoes
            setGravity(android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        dialog.setOnDismissListener { imeOpen = false; immersive() }
        dialog.show()
        field.requestFocus()
    }

    // ------------------------------------------------------------------ entrada

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (quitting) return true
        overlay?.onScreenTouch(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (quitting) return true
        val o = overlay
        if (o != null) {
            if (o.isMenuOpen() && o.handleGamepadMotion(ev)) return true
            o.onPhysicalInput(ev.device)
        }
        if ((ev.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK && ev.action == MotionEvent.ACTION_MOVE) {
            if (o?.isMenuOpen() == true) return true
            pad?.padMotion(
                ev.getAxisValue(MotionEvent.AXIS_X), ev.getAxisValue(MotionEvent.AXIS_Y),
                ev.getAxisValue(MotionEvent.AXIS_Z), ev.getAxisValue(MotionEvent.AXIS_RZ),
                maxOf(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE)),
                maxOf(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS)),
                ev.getAxisValue(MotionEvent.AXIS_HAT_X), ev.getAxisValue(MotionEvent.AXIS_HAT_Y),
            )
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (quitting) return true
        val o = overlay
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (o != null) {
            // SELECT + START abre/fecha o menu lateral (como no DS1/DS2)
            if (code == KeyEvent.KEYCODE_BUTTON_SELECT) { selectHeld = down; if (!down) comboUsed = false }
            if (code == KeyEvent.KEYCODE_BUTTON_START) { startHeld = down; if (!down) comboUsed = false }
            if (selectHeld && startHeld && !comboUsed) {
                comboUsed = true
                pad?.reset()
                o.toggleMenu(true)
                return true
            }
            if (code == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) o.onBackPressed()
                return true
            }
            if (o.isMenuOpen()) {
                if (o.handleGamepadKey(event)) return true
                if (isPad(event)) return true
            }
            o.onPhysicalInput(event.device)
        }
        if (isPad(event) && code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN &&
            (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)
        ) {
            if (event.repeatCount == 0 && pad?.padButton(code, down) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isPad(e: KeyEvent): Boolean {
        val s = e.source
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (s and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
    }

    private fun immersive() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        private const val SIGSTOP = 19
        private const val SIGCONT = 18
        @Volatile private var current: Ds3GameActivity? = null

        /** Estado para a troca MENU <-> COMBATE do GameOverlay (Ds3Hud): -1 desconhecido, 0 menu, 1 jogando. */
        fun playControlState(): Int = current?.hud?.playControlState() ?: -1

        fun instance(): Ds3GameActivity? = current

        private fun pidOf(p: Process): Int =
            runCatching { p.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(p) }.getOrDefault(0)
    }
}
