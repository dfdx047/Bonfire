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
import com.dfdx047.bonfire.data.SoulsGame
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
    private lateinit var rootLayout: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private var started = false
    private var nativeReady = false
    private var lastSurface: Surface? = null
    private var lastW = 0
    private var lastH = 0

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

    private fun setPadAxis(axis: Int, value: Float) {
        val v = value.coerceIn(-1f, 1f)
        val dead = if (abs(v) < 0.08f) 0f else v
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
        val id = intent?.getStringExtra(SoulsGame.EXTRA)
        game = SoulsGame.byId(id ?: SoulsGame.DS1_PC.id)
        val prefs = LauncherPrefs(this)
        applyOrientation(prefs.gameOrientation)

        val cfg = GameConfig.load(game)
        GameConfig.save(game, cfg)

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
            Os.setenv("DS1_PC_VSYNC", if (cfg.pcVsync) "1" else "0", true)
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
        if (DriverRepository.activeDriverKind() != DriverKind.TURNIP) return
        val gpu = TurnipSupport.detect()
        val env = HashMap<String, String>()
        TurnipSupport.applyAutoEnv(gpu, env)
        for ((k, v) in env) {
            runCatching { Os.setenv(k, v, true) }
            Log.i(TAG, "Turnip auto: $k=$v")
        }
    }

    private var imeSink: ImeSinkView? = null

    /** Abre o teclado do Android; o texto digitado vira WM_CHAR no jogo (nativeSendChar). */
    fun showKeyboard() {
        val v = imeSink ?: return
        v.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.showSoftInput(v, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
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

    override fun onDestroy() {
        SoulsPad.setPcSink(null)
        super.onDestroy()
        if (isFinishing) {
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val src = event.source
        val isPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        if (isPad && event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            val down = event.action == KeyEvent.ACTION_DOWN
            if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                if (setPadButton(event.keyCode, down)) return true
            }
        }
        if (nativeReady && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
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

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            val lx = event.getAxisValue(MotionEvent.AXIS_X)
            val ly = event.getAxisValue(MotionEvent.AXIS_Y)
            val rx = event.getAxisValue(MotionEvent.AXIS_Z)
            val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
            val lt = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rt = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            padLx = (if (abs(lx) < 0.08f) 0f else lx.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padLy = (if (abs(ly) < 0.08f) 0f else -ly.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padRx = (if (abs(rx) < 0.08f) 0f else rx.coerceIn(-1f, 1f) * 32767f).roundToInt()
            padRy = (if (abs(ry) < 0.08f) 0f else -ry.coerceIn(-1f, 1f) * 32767f).roundToInt()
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
        return super.onGenericMotionEvent(event)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val surface = holder.surface ?: return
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
                    // O libds1pc escolhe e abre o DXVK (1.9.2b ou 2.7.1) no boot; ver ds1_d3d9.cpp.
                    System.loadLibrary("ds1pc")
                    libLoaded = true
                    nativeReady = true
                    nativeSetSurface(surface, cfg.pcWidth, cfg.pcHeight)
                    nativeStartDs1Pc(exePath, gameDir, cfg.pcWidth, cfg.pcHeight, cfg.pcFpsCap)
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
        if (started && (surface !== lastSurface || (width > 0 && height > 0 && (width != lastW || height != lastH)))) {
            if (surface === lastSurface && width == lastW && height == lastH && lastW > 0 && lastH > 0) return
            lastSurface = surface
            lastW = width
            lastH = height
            runCatching { nativeSetSurface(surface, width, height) }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        runCatching { nativeClearSurface() }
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
        )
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
