// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.system.Os
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.GameConfig
import com.dfdx047.bonfire.data.GameOrientation
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.PcSaves
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.SoulsMeta
import com.dfdx047.bonfire.drivers.DriverKind
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.TurnipSupport
import org.libsdl.app.SoulsPad
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Activity do Dark Souls 1 PC (DFDRecomp x86->ARM64 + DXVK 2.7.1 Native).
 * Reutiliza exatamente o mesmo GameOverlay, TouchControlsView e InGameSideMenu da launcher Bonfire!
 */
class PcGameActivity : Activity(), SurfaceHolder.Callback {
    private var game: SoulsGame = SoulsGame.DS1_PC
    private var overlay: GameOverlay? = null
    private var adpf: AdpfController? = null
    private lateinit var rootLayout: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private var started = false
    private var nativeReady = false
    private var lastSurface: Surface? = null
    private val surfaceLock = Any()
    /** A janela que existe agora; null entre surfaceDestroyed e o surfaceCreated seguinte. */
    private var liveSurface: Surface? = null
    private var lastW = 0
    private var lastH = 0
    private var pcWidth = 1280
    private var pcHeight = 720
    @Volatile private var stickDeadzone = 0.08f
    private var selectHeld = false
    private var startHeld = false
    private var comboConsumed = false
    @Volatile private var quitting = false
    private var quitStatus: android.widget.TextView? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // Estado XInput combinado (toque + controle fisico)
    private var padButtons = 0
    private var padLt = 0
    private var padRt = 0
    private var padLx = 0
    private var padLy = 0
    private var padRx = 0
    private var padRy = 0

    private fun pushPadState() {
        if (!nativeReady) return
        runCatching { nativeUpdateGamepad(padButtons, padLt, padRt, padLx, padLy, padRx, padRy) }
    }

    private fun keycodeToXInputBit(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> 0x0001
        KeyEvent.KEYCODE_DPAD_DOWN -> 0x0002
        KeyEvent.KEYCODE_DPAD_LEFT -> 0x0004
        KeyEvent.KEYCODE_DPAD_RIGHT -> 0x0008
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> 0x0010
        KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BACK -> 0x0020
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 0x0040
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 0x0080
        KeyEvent.KEYCODE_BUTTON_L1 -> 0x0100
        KeyEvent.KEYCODE_BUTTON_R1 -> 0x0200
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> 0x1000
        KeyEvent.KEYCODE_BUTTON_B -> 0x2000
        KeyEvent.KEYCODE_BUTTON_X -> 0x4000
        KeyEvent.KEYCODE_BUTTON_Y -> 0x8000
        else -> 0
    }

    private fun setPadButton(keyCode: Int, down: Boolean): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_L2) {
            padLt = if (down) 255 else 0
            pushPadState()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_R2) {
            padRt = if (down) 255 else 0
            pushPadState()
            return true
        }
        val bit = keycodeToXInputBit(keyCode)
        if (bit == 0) return false
        padButtons = if (down) (padButtons or bit) else (padButtons and bit.inv())
        pushPadState()
        return true
    }

    private fun resetPadState() {
        padButtons = 0
        padLt = 0
        padRt = 0
        padLx = 0
        padLy = 0
        padRx = 0
        padRy = 0
        pushPadState()
    }

    fun setDeadzone(dz: Double) {
        stickDeadzone = dz.toFloat().coerceIn(0.02f, 0.5f)
    }

    @Volatile private var volume = 100
    @Volatile private var inBackground = false

    /** Volume do launcher (0 a 100); vale na hora. */
    fun setVolume(percent: Int) {
        volume = percent
        applyAudio()
    }

    private fun applyAudio() {
        if (nativeReady) runCatching { nativeSetAudio(inBackground, volume) }
    }

    private fun setPadAxis(axis: Int, value: Float) {
        val v = value.coerceIn(-1f, 1f)
        val dz = stickDeadzone
        val dead = if (abs(v) < dz) 0f else v
        when (axis) {
            0 -> padLx = (dead * 32767f).roundToInt()
            1 -> padLy = (-dead * 32767f).roundToInt()
            2 -> padRx = (dead * 32767f).roundToInt()
            3 -> padRy = (-dead * 32767f).roundToInt()
            4 -> padLt = (((v + 1f) * 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
            5 -> padRt = (((v + 1f) * 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
        }
        pushPadState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SoulsMeta.releaseGpuClock()
        val id = intent?.getStringExtra(SoulsGame.EXTRA)
        game = SoulsGame.byId(id ?: SoulsGame.DS1_PC.id)
        val prefs = LauncherPrefs(this)
        applyOrientation(prefs.gameOrientation)

        val cfg = GameConfig.load(game)
        GameConfig.save(game, cfg)
        pcWidth = cfg.pcWidth
        pcHeight = cfg.pcHeight
        setDeadzone(cfg.deadzone)
        volume = cfg.volume

        val gameDir = AppPaths.pcGameRootDir(game).apply { mkdirs() }
        val exeFile = AppPaths.pcExeFile(game)
        val logFile = AppPaths.lastRunLog(game).also { it.parentFile?.mkdirs() }
        val dxvkCacheDir = File(AppPaths.userDataDir(game), "dxvk_cache").apply { mkdirs() }
        val builtinPtbrDir = com.dfdx047.bonfire.data.BuiltinPtbr.ensureExtracted(this, game)
        val customPackInstalled = com.dfdx047.bonfire.data.GameFiles.inspectPtbrPack(game).installed
        val effectivePtbrDir = if (customPackInstalled) AppPaths.ptbrPackDir(game) else (builtinPtbrDir ?: AppPaths.ptbrPackDir(game))

        runCatching {
            Os.setenv("REX_APP_DIR", AppPaths.appDir.absolutePath, true)
            Os.setenv("REX_NATIVE_LIB_DIR", applicationInfo.nativeLibraryDir, true)
            Os.setenv("DFD_GAME_DIR", gameDir.absolutePath, true)
            Os.setenv("DFD_LOG_FILE", logFile.absolutePath, true)
            Os.setenv("DXVK_STATE_CACHE_PATH", dxvkCacheDir.absolutePath, true)
            Os.setenv("DXVK_CONFIG_FILE", File(dxvkCacheDir, "dxvk.conf").absolutePath, true)
            Os.setenv("DS1_PC_WIDTH", cfg.pcWidth.toString(), true)
            Os.setenv("DS1_PC_HEIGHT", cfg.pcHeight.toString(), true)
            Os.setenv("DS1_PC_FPS_CAP", cfg.pcFpsCap.toString(), true)
            Os.setenv("DS1_PC_UNLOCK_FPS", if (cfg.pcUnlockFps) "1" else "0", true)
            Os.setenv("DXVK_FI", if (cfg.pcDxvkFrameGen) "1" else "0", true)
            Os.setenv("MGR_DXVK_FP16", if (cfg.pcDxvkFp16) "1" else "0", true)
            Os.setenv("DS1_PC_DEBUG", if (cfg.pcDebugLog) "1" else "0", true)
            @Suppress("DEPRECATION")
            val displayHz = windowManager.defaultDisplay.refreshRate
            Os.setenv("DS1_PC_VSYNC", if (cfg.pcQueuedPresent(displayHz)) "1" else "0", true)
            // Pacote PT-BR: usa o pacote customizado se importado pelo usuario, senao usa o PT-BR embutido no APK.
            Os.setenv("DS1_PC_PTBR", if (cfg.ptbrPackEnabled) "1" else "0", true)
            Os.setenv("DS1_PC_PTBR_DIR", effectivePtbrDir.absolutePath, true)
            // Só em debug: `am start ... --es com.dfdx047.bonfire.ENV "K=V;K2=V2"` para testes A/B pelo adb.
            if (com.dfdx047.bonfire.BuildConfig.DEBUG) {
                intent?.getStringExtra("com.dfdx047.bonfire.ENV")?.split(';')?.forEach { kv ->
                    val i = kv.indexOf('=')
                    if (i > 0) Os.setenv(kv.substring(0, i).trim(), kv.substring(i + 1).trim(), true)
                }
            }
        }
        installCustomVulkanDriver(AppPaths.appDir)
        applyTurnipAutoEnv(AppPaths.appDir)
        if (!hasVulkanForDxvk()) {
            val need = vulkanVersionName(com.dfdx047.bonfire.BuildConfig.DS1_PC_MIN_VULKAN)
            AppLog.e("pc-game", "Driver Vulkan do sistema abaixo de $need e nenhum driver alternativo ativo: DXVK nao inicia")
            android.widget.Toast.makeText(
                this, getString(com.dfdx047.bonfire.R.string.pc_err_vulkan13, need), android.widget.Toast.LENGTH_LONG,
            ).show()
            finish()
            return
        }
        if (Os.getenv("REX_VULKAN_DRIVER_NAME") == null && isQualcommSoc()) {
            // Driver Qualcomm proprietario (ex.: Adreno 830 v0.891) corrompe depth/sombras do DS1 PC;
            // com Turnip a imagem fica limpa. Aviso so, sem bloquear.
            android.widget.Toast.makeText(
                this, getString(com.dfdx047.bonfire.R.string.pc_warn_qcom_driver), android.widget.Toast.LENGTH_LONG,
            ).show()
        }

        AppLog.i("pc-game", "Iniciando ${game.displayName} (${exeFile.absolutePath}) ${cfg.pcWidth}x${cfg.pcHeight}@${cfg.pcFpsCap}")

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        rootLayout = FrameLayout(this)
        surfaceView = SurfaceView(this)
        surfaceView.holder.setFormat(android.graphics.PixelFormat.RGBX_8888)
        surfaceView.holder.addCallback(this)
        rootLayout.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        imeSink = ImeSinkView(this).also { rootLayout.addView(it, FrameLayout.LayoutParams(1, 1)) }
        quitStatus = android.widget.TextView(this).apply {
            setTextColor(android.graphics.Color.rgb(232, 214, 186))
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(android.graphics.Color.argb(180, 0, 0, 0))
            setPadding(40, 24, 40, 24)
            visibility = View.GONE
        }.also {
            rootLayout.addView(
                it,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.CENTER,
                ),
            )
        }
        setContentView(rootLayout)
        enterImmersive()

        SoulsPad.setPcSink(object : SoulsPad.PcSink {
            override fun onButton(keycode: Int, down: Boolean) {
                setPadButton(keycode, down)
            }
            override fun onAxis(axis: Int, value: Float) {
                setPadAxis(axis, value)
            }
        })
        overlay = GameOverlay(this, game).also { it.attachTo(rootLayout) }
        val targetFps = if (cfg.pcUnlockFps) cfg.pcFpsCap else 30
        adpf = AdpfController(
            context = this,
            game = game,
            initialTargetFps = targetFps,
            frameCountProvider = { if (libLoaded) runCatching { nativeFrames() }.getOrDefault(0L) else 0L },
        ).also { it.start() }
    }

    private fun installCustomVulkanDriver(appDir: File) {
        runCatching {
            Os.unsetenv("REX_VULKAN_DRIVER_DIR")
            Os.unsetenv("REX_VULKAN_DRIVER_NAME")
            Os.unsetenv("TU_DEBUG")
            Os.unsetenv("FD_DEV_FEATURES")
        }
        val internalDriverDir = File(filesDir, "driver")
        val activeDir = File(appDir, "driver")
        val failMarker = File(activeDir, ".failed")
        if (failMarker.isFile) failMarker.delete()

        val active = DriverRepository.activeDriverInfo()
        val candidates = activeDir.listFiles { _, name -> !name.startsWith(".") && name.endsWith(".so") }
        if (candidates.isNullOrEmpty() || active == null) {
            internalDriverDir.deleteRecursively()
            return
        }
        val incompat = DriverRepository.validateCompatibility(active)
        if (incompat != null) {
            Log.e(TAG, "Driver alternativo incompativel: $incompat -> usando driver do sistema")
            runCatching { failMarker.writeText(incompat, Charsets.UTF_8) }
            internalDriverDir.deleteRecursively()
            return
        }
        val mainLib = active.library
        try {
            internalDriverDir.deleteRecursively()
            internalDriverDir.mkdirs()
            for (so in candidates) {
                val dst = File(internalDriverDir, so.name)
                Files.copy(so.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
                dst.setReadable(true, false)
                dst.setExecutable(true, false)
            }
            Os.setenv("REX_VULKAN_DRIVER_DIR", internalDriverDir.absolutePath + "/", true)
            Os.setenv("REX_VULKAN_DRIVER_NAME", mainLib.name, true)
            Log.i(TAG, "Driver Vulkan alternativo: ${mainLib.name} (${active.kind})")
        } catch (e: Throwable) {
            Log.e(TAG, "Erro ao preparar driver alternativo", e)
            internalDriverDir.deleteRecursively()
        }
    }

    /**
     * O DXVK empacotado exige uma versao minima de Vulkan (BuildConfig.DS1_PC_MIN_VULKAN: 1.1 no dxvk-native
     * 1.9.2b, 1.3 no DXVK 2.7). Sem driver alternativo (Turnip) ativo, o driver do sistema precisa declarar
     * essa versao; senao o DXVK lanca DxvkError("No adapters") e o processo aborta sem mensagem
     * (ex.: Retroid Pocket 5 / Adreno 650 com driver 1.1 e DXVK 2.7).
     */
    private fun hasVulkanForDxvk(): Boolean {
        if (Os.getenv("REX_VULKAN_DRIVER_NAME") != null) return true
        return packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
            com.dfdx047.bonfire.BuildConfig.DS1_PC_MIN_VULKAN,
        )
    }

    private fun vulkanVersionName(v: Int): String = "${(v shr 22) and 0x7F}.${(v shr 12) and 0x3FF}"

    // ro.hardware = "qcom" em Snapdragon (Odin 3, RP5); SOC_MANUFACTURER nao serve (Odin 3 reporta "ayn").
    private fun isQualcommSoc(): Boolean = android.os.Build.HARDWARE.contains("qcom", ignoreCase = true)

    private fun applyTurnipAutoEnv(appDir: File) {
        if (Os.getenv("REX_VULKAN_DRIVER_NAME") == null) return
        val activeDir = File(appDir, "driver")
        val sos = activeDir.listFiles { _, n -> !n.startsWith(".") && n.endsWith(".so") }
        if (sos.isNullOrEmpty()) return
        val kind = DriverRepository.activeDriverKind()
        if (kind == DriverKind.PANVK && Os.getenv("PANVK_DEBUG") == null) {
            for ((k, v) in DriverRepository.panvkEnv()) {
                runCatching { Os.setenv(k, v, true) }
                AppLog.i("driver", "PanVK: $k=$v")
            }
        }
        if (kind != DriverKind.TURNIP) return
        val gpu = TurnipSupport.detect()
        val env = HashMap<String, String>()
        TurnipSupport.applyAutoEnv(gpu, env)
        for ((k, v) in env) {
            runCatching { Os.setenv(k, v, true) }
            Log.i(TAG, "Turnip auto: $k=$v")
        }
    }

    private var imeSink: ImeSinkView? = null
    private var keyboardDialogOpen = false

    /**
     * Abre dialogo nativo com EditText + teclado do Android e injeta os caracteres digitados no DS1 PC
     * (WM_KEYDOWN + WM_CHAR + WM_KEYUP + Enter). Muito mais confiavel que View 1x1 invisivel em modo
     * imersivo no Android 11-15, alem de oferecer botao ESC para sair do campo sem travar.
     */
    fun showKeyboard() {
        if (keyboardDialogOpen || isFinishing || isDestroyed) return
        keyboardDialogOpen = true
        resetPadState()
        val field = android.widget.EditText(this).apply {
            setSingleLine(true)
            hint = getString(com.dfdx047.bonfire.R.string.pc_keyboard_dialog_hint)
            filters = arrayOf(android.text.InputFilter.LengthFilter(24))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val padPx = (20 * resources.displayMetrics.density).roundToInt()
        val container = FrameLayout(this).apply {
            setPadding(padPx, padPx / 2, padPx, 0)
            addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        var submitted = false
        fun submitText(text: String) {
            if (submitted || !nativeReady) return
            submitted = true
            val clean = text.replace("\r", "").replace("\n", "")
            Thread({
                // Envia caractere a caractere com folga entre quadros para nao estourar a fila de mensagens do DS1 PC.
                for (ch in clean) {
                    runCatching { nativeSendChar(ch.code) }
                    Thread.sleep(35L)
                }
                Thread.sleep(60L)
                runCatching { nativeSendChar(0x0D) } // Enter confirma o nome
            }, "ds1-pc-kbd").apply { isDaemon = true }.start()
        }
        fun sendEscape() {
            if (submitted || !nativeReady) return
            submitted = true
            Thread({
                runCatching { nativeSendChar(0x1B) }
            }, "ds1-pc-esc").apply { isDaemon = true }.start()
        }

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(com.dfdx047.bonfire.R.string.pc_keyboard_dialog_title)
            .setView(container)
            .setPositiveButton(com.dfdx047.bonfire.R.string.ok) { _, _ ->
                submitText(field.text?.toString().orEmpty())
            }
            .setNeutralButton(com.dfdx047.bonfire.R.string.pc_keyboard_send_esc) { _, _ ->
                sendEscape()
            }
            .setNegativeButton(com.dfdx047.bonfire.R.string.cancel, null)
            .create()

        field.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                submitText(field.text?.toString().orEmpty())
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        dialog.window?.apply {
            // No alto da tela: deitado, o teclado cobre a metade de baixo e tapava o campo e os botoes
            setGravity(android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        dialog.setOnDismissListener {
            keyboardDialogOpen = false
            enterImmersive()
        }
        dialog.show()
        field.requestFocus()
        field.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** View invisivel que recebe o IME e repassa caracteres, Backspace e Enter para o jogo. */
    private inner class ImeSinkView(ctx: android.content.Context) : android.view.View(ctx) {
        init {
            isFocusable = true
            isFocusableInTouchMode = true
        }

        override fun onCheckIsTextEditor(): Boolean = true

        override fun onCreateInputConnection(outAttrs: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection {
            outAttrs.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            outAttrs.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            return object : android.view.inputmethod.BaseInputConnection(this, false) {
                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    text?.forEach { ch -> if (nativeReady) runCatching { nativeSendChar(ch.code) } }
                    return true
                }

                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                    repeat(beforeLength.coerceIn(0, 64)) { if (nativeReady) runCatching { nativeSendChar(0x08) } }
                    return true
                }

                override fun performEditorAction(actionCode: Int): Boolean {
                    if (nativeReady) runCatching { nativeSendChar(0x0D) }
                    val imm = context.getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.hideSoftInputFromWindow(windowToken, 0)
                    return true
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        inBackground = false
        applyAudio()
        adpf?.onResume()
        overlay?.onResume()
        enterImmersive()
    }

    override fun onPause() {
        inBackground = true
        applyAudio()
        adpf?.onPause()
        overlay?.onPause()
        resetPadState()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersive()
    }

    override fun onDestroy() {
        adpf?.stop()
        mainHandler.removeCallbacksAndMessages(null)
        SoulsPad.setPcSink(null)
        overlay?.onDestroy()
        super.onDestroy()
        // Processo :game dedicado mantem estado global nativo (DFDRecomp + DXVK + adrenotools);
        // encerrar sempre garante relancamento limpo sem tela preta.
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /**
     * Saida limpa "Voltar a Fogueira": quando o jogador esta no mundo 3D (playControlState == 1),
     * aciona o proprio "Sair do jogo" do Dark Souls 1 (START -> ESQUERDA -> A -> CIMA -> A -> ESQUERDA -> A),
     * aguarda voltar ao titulo e o DRAKS0005.sl2 estabilizar, eliminando o aviso de saida incorreta.
     */
    fun quitToBonfire() {
        if (quitting) return
        quitting = true
        resetPadState()
        overlay?.closeSideMenu()
        quitStatus?.apply {
            text = getString(com.dfdx047.bonfire.R.string.pc_quitting_clean)
            visibility = View.VISIBLE
            bringToFront()
        }
        Thread({
            val clean = runCatching { runCleanQuitSequence() }
                .onFailure { AppLog.w("pc-game", "saida limpa PC: $it") }
                .getOrDefault(false)
            waitSaveQuiet()
            AppLog.i("pc-game", "saida pelo menu lateral: ${if (clean) "Quit Game concluido" else "fora do mundo / encerramento direto"}")
            mainHandler.post { if (!isFinishing && !isDestroyed) finishAndRemoveTask() }
        }, "ds1-pc-quit").apply { isDaemon = true }.start()
    }

    private fun runCleanQuitSequence(): Boolean {
        if (!nativeReady || playControlState() != 1) return false
        fun pulse(bit: Int, holdMs: Long = 90L, waitMs: Long = 220L) {
            runCatching { nativeUpdateGamepad(bit, 0, 0, 0, 0, 0, 0) }
            Thread.sleep(holdMs)
            runCatching { nativeUpdateGamepad(0, 0, 0, 0, 0, 0, 0) }
            Thread.sleep(waitMs)
        }
        fun waitUntil(ms: Long, cond: () -> Boolean): Boolean {
            val end = System.currentTimeMillis() + ms
            while (System.currentTimeMillis() < end) {
                if (cond()) return true
                Thread.sleep(100L)
            }
            return cond()
        }
        // Abre menu principal (START = 0x0010)
        pulse(0x0010, 100L, 450L)
        if (!waitUntil(1500L) { playControlState() == 0 }) return false
        // Barra superior do DS1: Equipamento -> esquerda envolve ate Sistema (ou 4x direita)
        pulse(0x0004 /* DPAD_LEFT */, 90L, 260L)
        pulse(0x1000 /* A: abrir Sistema */, 90L, 380L)
        // Em Sistema: seta CIMA envolve da 1a opcao ate a ultima ("Sair do jogo")
        pulse(0x0001 /* DPAD_UP */, 90L, 260L)
        pulse(0x1000 /* A: Sair do jogo */, 90L, 380L)
        // Dialogo de confirmacao abre em NAO -> ESQUERDA seleciona SIM -> A confirma
        pulse(0x0004 /* DPAD_LEFT */, 90L, 240L)
        pulse(0x1000 /* A: SIM */, 90L, 300L)
        // Aguarda gravacao do save (DRAKS0005.sl2) concluir
        Thread.sleep(2200L)
        return true
    }

    private fun waitSaveQuiet() {
        val dir = File(AppPaths.pcGameRootDir(game), "saves")
        fun newest(): Long = dir.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L
        val end = System.currentTimeMillis() + 5000L
        var last = newest()
        var stableSince = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            Thread.sleep(200L)
            val n = newest()
            if (n != last) {
                last = n
                stableSince = System.currentTimeMillis()
            }
            if (System.currentTimeMillis() - stableSince >= 1000L && System.currentTimeMillis() - last >= 1000L) return
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (quitting) return true
        overlay?.onScreenTouch(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (quitting) return true
        val o = overlay
        val code = event.keyCode
        val action = event.action
        val down = action == KeyEvent.ACTION_DOWN
        if (o != null) {
            // SELECT + START abre/fecha o menu lateral (identico ao DS1/DS2 Xbox e DS3)
            if (code == KeyEvent.KEYCODE_BUTTON_SELECT) {
                selectHeld = down
                if (!down) comboConsumed = false
            } else if (code == KeyEvent.KEYCODE_BUTTON_START) {
                startHeld = down
                if (!down) comboConsumed = false
            }
            if (selectHeld && startHeld && !comboConsumed) {
                comboConsumed = true
                resetPadState()
                o.toggleMenu(true)
                return true
            }
            if (code == KeyEvent.KEYCODE_BACK) {
                if (action == KeyEvent.ACTION_UP) o.onBackPressed()
                return true
            }
            if (o.isMenuOpen()) {
                if (o.handleGamepadKey(event)) return true
                if (isPadEvent(event)) return true
            }
            o.onPhysicalInput(event.device)
        }
        val isPad = isPadEvent(event) || code == KeyEvent.KEYCODE_DPAD_CENTER
        if (isPad && code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP) {
                if (setPadButton(code, down)) return true
            }
        }
        if (nativeReady && action == KeyEvent.ACTION_DOWN) {
            when (code) {
                KeyEvent.KEYCODE_DEL -> { runCatching { nativeSendChar(0x08) }; return true }
                KeyEvent.KEYCODE_ENTER -> { runCatching { nativeSendChar(0x0D) }; return true }
                else -> {
                    val u = event.unicodeChar
                    if (u in 0x20..0x7E) {
                        runCatching { nativeSendChar(u) }
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isPadEvent(event: KeyEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (quitting) return true
        val o = overlay
        if (o != null) {
            if (o.isMenuOpen() && o.handleGamepadMotion(event)) return true
            o.onPhysicalInput(event.device)
        }
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            if (o?.isMenuOpen() == true) return true
            val dz = stickDeadzone
            val lx = event.getAxisValue(MotionEvent.AXIS_X)
            val ly = event.getAxisValue(MotionEvent.AXIS_Y)
            val rx = event.getAxisValue(MotionEvent.AXIS_Z)
            val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
            val lt = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rt = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            padLx = (if (abs(lx) < dz) 0f else lx.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padLy = (if (abs(ly) < dz) 0f else -ly.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padRx = (if (abs(rx) < dz) 0f else rx.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padRy = (if (abs(ry) < dz) 0f else -ry.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padLt = (lt.coerceIn(0f, 1f) * 255f).roundToInt()
            padRt = (rt.coerceIn(0f, 1f) * 255f).roundToInt()
            padButtons = (padButtons and 0x000F.inv()) or
                (if (hy < -0.5f) 0x0001 else 0) or
                (if (hy > 0.5f) 0x0002 else 0) or
                (if (hx < -0.5f) 0x0004 else 0) or
                (if (hx > 0.5f) 0x0008 else 0)
            pushPadState()
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val surface = holder.surface ?: return
        synchronized(surfaceLock) { liveSurface = surface }
        val cfg = GameConfig.load(game)
        if (!started) {
            started = true
            lastSurface = surface
            lastW = cfg.pcWidth
            lastH = cfg.pcHeight
            val exePath = AppPaths.pcExeFile(game).absolutePath
            val gameDir = AppPaths.pcGameRootDir(game).absolutePath
            Thread({
                try {
                    val moved = PcSaves.migrate(File(gameDir))
                    if (moved > 0) AppLog.i("saves", "Save do DS1 PC levado da raiz do jogo para saves/")
                    // O libds1pc escolhe e abre o DXVK (1.9.2b ou 2.7.1) no boot; ver ds1_d3d9.cpp.
                    System.loadLibrary("ds1pc")
                    libLoaded = true
                    nativeReady = true
                    applyAudio()
                    // A tela pode ter apagado enquanto a biblioteca carregava: sem janela, o jogo espera a proxima.
                    synchronized(surfaceLock) {
                        liveSurface?.let { nativeSetSurface(it, cfg.pcWidth, cfg.pcHeight) }
                    }
                    val failure = nativeStartDs1Pc(exePath, gameDir, cfg.pcWidth, cfg.pcHeight, cfg.pcFpsCap)
                    if (failure != null) {
                        AppLog.e("pc-game", "O jogo nao iniciou: $failure")
                        runOnUiThread { showStartFailure(failure) }
                        return@Thread
                    }
                    // O jogo encerrou (Quit Game) ou o boot falhou antes do loop: volta ao launcher.
                    AppLog.i("pc-game", "libds1pc retornou; encerrando a Activity")
                    runOnUiThread { if (!isFinishing) finish() }
                } catch (t: Throwable) {
                    Log.e(TAG, "Falha ao executar libds1pc.so", t)
                    AppLog.e("pc-game", "Falha nativa PC: ${t.message}", t)
                    val reason = t.message ?: t.javaClass.simpleName
                    runOnUiThread {
                        android.widget.Toast.makeText(
                            this,
                            getString(com.dfdx047.bonfire.R.string.pc_native_failed, reason),
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                        if (!isFinishing) finish()
                    }
                }
            }, "ds1-pc-main").start()
        } else {
            runCatching { nativeSetSurface(surface, cfg.pcWidth, cfg.pcHeight) }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val surface = holder.surface ?: return
        // Nao sobrescrever a resolucao de renderizacao escolhida (pcWidth x pcHeight) com o tamanho fisico da tela!
        if (started && surface !== lastSurface) {
            lastSurface = surface
            lastW = pcWidth
            lastH = pcHeight
            runCatching { nativeSetSurface(surface, pcWidth, pcHeight) }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(surfaceLock) {
            liveSurface = null
            if (libLoaded) runCatching { nativeClearSurface() }
        }
    }

    /** Diz por que o jogo nao abriu, em vez de voltar ao launcher calado (P9). */
    private fun showStartFailure(code: String) {
        if (isFinishing || isDestroyed) return
        val text = when (code) {
            "exe_missing" -> com.dfdx047.bonfire.R.string.pc_exe_missing
            "exe_not_pe" -> com.dfdx047.bonfire.R.string.pc_exe_not_pe
            "exe_drm" -> com.dfdx047.bonfire.R.string.pc_exe_drm
            "exe_version" -> com.dfdx047.bonfire.R.string.pc_exe_version
            "memory" -> com.dfdx047.bonfire.R.string.pc_start_memory
            else -> com.dfdx047.bonfire.R.string.pc_start_runtime
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(com.dfdx047.bonfire.R.string.pc_start_failed_title)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun applyOrientation(mode: GameOrientation) {
        if (isInMultiWindowMode) return
        requestedOrientation = when (mode) {
            GameOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            GameOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            GameOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
    }

    private fun enterImmersive() {
        val controller = window.insetsController
        if (controller != null) {
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    companion object {
        private const val TAG = "BonfirePcGame"

        @JvmStatic external fun nativeSetSurface(surface: Surface, width: Int, height: Int)
        @JvmStatic external fun nativeClearSurface()
        @JvmStatic external fun nativeStartDs1Pc(
            exePath: String,
            gameDir: String,
            width: Int,
            height: Int,
            fpsCap: Int,
        ): String?
        @JvmStatic external fun nativeUpdateGamepad(
            buttons: Int,
            lt: Int,
            rt: Int,
            lx: Int,
            ly: Int,
            rx: Int,
            ry: Int,
        )
        @JvmStatic external fun nativeSendChar(ch: Int)
        @JvmStatic external fun nativeSetAudio(paused: Boolean, volume: Int)
        @JvmStatic external fun nativeFrames(): Long
        @JvmStatic external fun nativePlayControlState(): Int
        @JvmStatic external fun nativeDebugPlayState(): String

        /** libds1pc carregada neste processo (as funcoes nativas abaixo so existem depois disso). */
        @Volatile
        private var libLoaded = false

        /**
         * Estado do jogador no DS1 PC para a troca automatica A·MENU <-> COMB do overlay:
         * -1 = jogo ainda nao carregado, 0 = menu/cutscene/morto/carregando, 1 = gameplay livre.
         */
        fun playControlState(): Int =
            if (!libLoaded) -1 else runCatching { nativePlayControlState() }.getOrDefault(-1)

        /** Diagnostico do probe (ponteiros, hp, mascara do MenuMan, remo). */
        fun debugPlayState(): String =
            if (!libLoaded) "lib nao carregada" else runCatching { nativeDebugPlayState() }.getOrDefault("err")
    }
}
