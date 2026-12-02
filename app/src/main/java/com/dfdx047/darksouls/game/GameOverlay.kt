package com.dfdx047.darksouls.game

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.dfdx047.darksouls.controls.ControlElement
import com.dfdx047.darksouls.controls.ControlLayout
import com.dfdx047.darksouls.controls.ControlLayoutStore
import com.dfdx047.darksouls.controls.ControlsEditorActivity
import com.dfdx047.darksouls.controls.LayoutKind
import com.dfdx047.darksouls.controls.PadInput
import com.dfdx047.darksouls.data.AppPaths
import com.dfdx047.darksouls.data.LauncherPrefs
import com.dfdx047.darksouls.data.SoulsGame
import com.dfdx047.darksouls.data.TouchMode
import org.libsdl.app.SoulsPad

/**
 * Camada de controles por toque e menu rapido por cima do SDLActivity.
 * - Injeta o gamepad virtual SoulsPad no SDL3 assim que a biblioteca nativa carrega.
 * - Alterna entre layouts (Combate, Menus, Controle Completo) e respeita o modo Automatico/Ligado/Desligado.
 * - Oferece menu rapido de pausa (retomar, trocar layout, editar controles, sair para a Fogueira).
 */
class GameOverlay(
    private val activity: Activity,
    private val game: SoulsGame,
) {
    private val prefs = LauncherPrefs(activity)
    private val main = Handler(Looper.getMainLooper())
    private var rootView: ViewGroup? = null
    private var touchView: TouchControlsView? = null
    private var menuBtn: TextView? = null
    private var layoutBtn: TextView? = null
    private var quickMenuOverlay: View? = null
    private var currentKind: LayoutKind = LayoutKind.MENU
    private var manualOverride: Boolean = false
    private val cachedLayouts = HashMap<LayoutKind, ControlLayout>(3)
    private val gameIdInt: Int = if (game == SoulsGame.DS2) 2 else 1
    private var playConfirmTicks: Int = 0
    private var autoShown: Boolean = true
    private var menuOpen: Boolean = false
    private val refCounts = HashMap<PadInput, Int>()
    private val dpadPrev = HashMap<String, Set<PadInput>>()

    private val attachRunnable = object : Runnable {
        override fun run() {
            if (!SoulsPad.attach()) {
                main.postDelayed(this, 250L)
            }
        }
    }

    // Troca automatica rapida (~20 Hz / 50 ms) entre MENU e COMB baseada no estado real do jogo:
    // - COMB -> MENU e instantanea (0 ms) ao abrir START, fogueira, NPC, cutscene ou morrer.
    // - MENU -> COMB exige 2 leituras seguidas (~100 ms) para evitar piscada em transicoes de loading.
    private val autoSwitchRunnable = object : Runnable {
        override fun run() {
            if (!menuOpen && !manualOverride && prefs.touchAutoSwitch) {
                when (NativeGameState.playControlState(gameIdInt)) {
                    0 -> {
                        playConfirmTicks = 0
                        if (currentKind != LayoutKind.MENU) {
                            switchLayoutFast(LayoutKind.MENU)
                        }
                    }
                    1 -> {
                        playConfirmTicks++
                        if (currentKind != LayoutKind.GAMEPLAY && playConfirmTicks >= 2) {
                            switchLayoutFast(LayoutKind.GAMEPLAY)
                        }
                    }
                    else -> {
                        playConfirmTicks = 0
                    }
                }
            }
            main.postDelayed(this, 50L)
        }
    }

    fun attachTo(root: ViewGroup) {
        rootView = root
        AppPaths.init(activity)
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val view = TouchControlsView(activity).apply {
            game = this@GameOverlay.game
            listener = object : TouchControlsView.Listener {
                override fun onPress(element: ControlElement) {
                    if (!SoulsPad.isAttached()) SoulsPad.attach()
                    element.inputs.forEach { setInput(it, true) }
                }

                override fun onRelease(element: ControlElement) {
                    element.inputs.forEach { setInput(it, false) }
                }

                override fun onStick(right: Boolean, x: Float, y: Float) {
                    if (!SoulsPad.isAttached()) SoulsPad.attach()
                    if (right) {
                        SoulsPad.axis(2, x)
                        SoulsPad.axis(3, y)
                    } else {
                        SoulsPad.axis(0, x)
                        SoulsPad.axis(1, y)
                    }
                }

                override fun onDpad(element: ControlElement, inputs: Set<PadInput>) {
                    if (!SoulsPad.isAttached()) SoulsPad.attach()
                    val old = dpadPrev[element.id] ?: emptySet()
                    for (off in old - inputs) setInput(off, false)
                    for (on in inputs - old) setInput(on, true)
                    dpadPrev[element.id] = inputs
                }

                override fun onLookTap(element: ControlElement) {
                    if (!SoulsPad.isAttached()) SoulsPad.attach()
                    setInput(PadInput.R3, true)
                    main.postDelayed({ setInput(PadInput.R3, false) }, 90L)
                }
            }
        }
        touchView = view
        root.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val isDs2 = game == SoulsGame.DS2
        val pillBg = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(if (isDs2) Color.argb(170, 12, 15, 22) else Color.argb(170, 16, 12, 10))
                setStroke(
                    dp(1),
                    if (isDs2) Color.argb(185, 134, 148, 168) else Color.argb(185, 162, 122, 78),
                )
            }
        }
        val pillTextColor = if (isDs2) Color.rgb(218, 226, 238) else Color.rgb(232, 214, 186)

        val mBtn = TextView(activity).apply {
            text = "≡"
            textSize = 16f
            setTextColor(pillTextColor)
            gravity = Gravity.CENTER
            background = pillBg()
            setOnClickListener { openQuickMenu() }
        }
        menuBtn = mBtn
        root.addView(
            mBtn,
            FrameLayout.LayoutParams(dp(40), dp(34), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(8)
                marginStart = dp(10)
            },
        )

        val lBtn = TextView(activity).apply {
            text = "COMB"
            textSize = 10.5f
            setTextColor(pillTextColor)
            gravity = Gravity.CENTER
            background = pillBg()
            setOnClickListener { cycleLayout() }
        }
        layoutBtn = lBtn
        root.addView(
            lBtn,
            FrameLayout.LayoutParams(dp(48), dp(34), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(8)
                marginStart = dp(56)
            },
        )

        currentKind = if (prefs.touchAutoSwitch) LayoutKind.MENU else LayoutKind.GAMEPLAY
        reloadAppearance()
        main.postDelayed(attachRunnable, 300L)
        main.postDelayed(autoSwitchRunnable, 120L)
    }

    private fun switchLayoutFast(kind: LayoutKind) {
        currentKind = kind
        val v = touchView ?: return
        v.layout = cachedLayouts.getOrPut(kind) { ControlLayoutStore.load(kind) }
        updateLayoutBadge()
    }

    private fun updateLayoutBadge() {
        val tag = when (currentKind) {
            LayoutKind.GAMEPLAY -> "COMB"
            LayoutKind.MENU -> "MENU"
            LayoutKind.FULL -> "FULL"
        }
        layoutBtn?.text = if (!manualOverride && prefs.touchAutoSwitch) "A·$tag" else tag
    }

    fun reloadAppearance() {
        val v = touchView ?: return
        cachedLayouts.clear()
        LayoutKind.entries.forEach { k -> cachedLayouts[k] = ControlLayoutStore.load(k) }
        v.layout = cachedLayouts.getValue(currentKind)
        v.style = prefs.controlStyle
        v.badge = prefs.buttonBadge
        v.globalOpacity = prefs.touchOpacity
        v.globalScale = prefs.touchScale
        v.cameraDeltaMode = prefs.touchCameraDelta
        v.cameraSensitivity = prefs.touchCameraSensitivity
        v.hapticsEnabled = prefs.touchHaptics
        updateLayoutBadge()
        updateVisibility()
    }

    fun onResume() {
        reloadAppearance()
        if (!SoulsPad.isAttached()) {
            main.postDelayed(attachRunnable, 200L)
        }
        main.removeCallbacks(autoSwitchRunnable)
        main.postDelayed(autoSwitchRunnable, 80L)
    }

    fun onPause() {
        main.removeCallbacks(autoSwitchRunnable)
        touchView?.releaseAll()
        releaseAllInputs()
    }

    fun onDestroy() {
        main.removeCallbacks(attachRunnable)
        main.removeCallbacks(autoSwitchRunnable)
        releaseAllInputs()
        SoulsPad.detach()
    }

    fun onPhysicalInput(device: InputDevice?) {
        if (device == null) return
        val sources = device.sources
        val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (isGamepad && prefs.touchMode == TouchMode.AUTO && autoShown) {
            autoShown = false
            updateVisibility()
        }
    }

    fun onScreenTouch(ev: MotionEvent) {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && prefs.touchMode == TouchMode.AUTO && !autoShown) {
            autoShown = true
            updateVisibility()
        }
    }

    fun onBackPressed(): Boolean {
        if (menuOpen) {
            closeQuickMenu()
            return true
        }
        openQuickMenu()
        return true
    }

    private fun cycleLayout() {
        if (!manualOverride && prefs.touchAutoSwitch) {
            // 1o toque: entra em modo manual ciclando para o proximo layout
            manualOverride = true
            val next = when (currentKind) {
                LayoutKind.GAMEPLAY -> LayoutKind.MENU
                LayoutKind.MENU -> LayoutKind.FULL
                LayoutKind.FULL -> LayoutKind.GAMEPLAY
            }
            switchLayoutFast(next)
            return
        }
        val next = when (currentKind) {
            LayoutKind.GAMEPLAY -> LayoutKind.MENU
            LayoutKind.MENU -> LayoutKind.FULL
            LayoutKind.FULL -> {
                if (prefs.touchAutoSwitch) {
                    manualOverride = false
                    val st = NativeGameState.playControlState(gameIdInt)
                    if (st == 1) LayoutKind.GAMEPLAY else LayoutKind.MENU
                } else {
                    LayoutKind.GAMEPLAY
                }
            }
        }
        switchLayoutFast(next)
    }

    private fun updateVisibility() {
        val showTouch = when (prefs.touchMode) {
            TouchMode.ON -> true
            TouchMode.OFF -> false
            TouchMode.AUTO -> autoShown
        }
        touchView?.visibility = if (showTouch) View.VISIBLE else View.GONE
        val hideChrome = prefs.hideOverlayButtons
        val chromeVis = if (hideChrome) View.GONE else View.VISIBLE
        menuBtn?.visibility = chromeVis
        layoutBtn?.visibility = if (showTouch && !hideChrome) View.VISIBLE else View.GONE
    }

    private fun closeQuickMenu() {
        val overlay = quickMenuOverlay
        if (overlay != null) {
            rootView?.removeView(overlay)
            quickMenuOverlay = null
        }
        menuOpen = false
        NativeGameState.setPaused(false)
    }

    private fun openQuickMenu() {
        val root = rootView ?: return
        if (menuOpen) return
        menuOpen = true
        touchView?.releaseAll()
        releaseAllInputs()
        if (prefs.pauseOnMenus) {
            NativeGameState.setPaused(true)
        }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()
        val isDs2 = game == SoulsGame.DS2

        val backdrop = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(180, 4, 3, 2))
            isClickable = true
            isFocusable = true
            setOnClickListener { closeQuickMenu() }
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            isClickable = true
            background = GradientDrawable().apply {
                setColor(if (isDs2) Color.rgb(14, 17, 24) else Color.rgb(18, 13, 10))
                cornerRadius = dp(10).toFloat()
                setStroke(
                    dp(1),
                    if (isDs2) Color.rgb(132, 146, 168) else Color.rgb(164, 122, 76),
                )
            }
        }

        val title = TextView(activity).apply {
            text = game.displayName
            textSize = 16f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextColor(if (isDs2) Color.rgb(220, 228, 242) else Color.rgb(238, 222, 194))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
        card.addView(title)

        val entries = listOf(
            "Continuar jogo" to { closeQuickMenu() },
            "Trocar layout (${layoutBtn?.text ?: "COMB"})" to {
                cycleLayout()
                closeQuickMenu()
            },
            "Editar posição dos controles" to {
                closeQuickMenu()
                activity.startActivity(Intent(activity, ControlsEditorActivity::class.java))
            },
            "Mostrar / ocultar controles na tela" to {
                autoShown = !autoShown
                prefs.touchMode = if (autoShown) TouchMode.ON else TouchMode.OFF
                updateVisibility()
                closeQuickMenu()
            },
            "Voltar à Fogueira (Launcher)" to {
                closeQuickMenu()
                activity.finishAndRemoveTask()
            },
        )

        entries.forEachIndexed { idx, (label, action) ->
            val btn = TextView(activity).apply {
                text = label
                textSize = 13.5f
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                setTextColor(
                    if (idx == entries.lastIndex) Color.rgb(232, 142, 98)
                    else if (isDs2) Color.rgb(212, 220, 234) else Color.rgb(228, 214, 192),
                )
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = GradientDrawable().apply {
                    setColor(if (isDs2) Color.rgb(24, 29, 40) else Color.rgb(30, 22, 17))
                    cornerRadius = dp(6).toFloat()
                    setStroke(
                        dp(1),
                        if (isDs2) Color.argb(120, 128, 142, 166) else Color.argb(120, 152, 114, 72),
                    )
                }
                setOnClickListener { action() }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (idx > 0) topMargin = dp(8)
            }
            card.addView(btn, lp)
        }

        backdrop.addView(
            card,
            FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        root.addView(
            backdrop,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        quickMenuOverlay = backdrop
    }

    private fun setInput(input: PadInput, down: Boolean) {
        val prev = refCounts[input] ?: 0
        val next = if (down) prev + 1 else (prev - 1).coerceAtLeast(0)
        refCounts[input] = next
        if (prev == 0 && next > 0) {
            sendPad(input, true)
        } else if (prev > 0 && next == 0) {
            sendPad(input, false)
        }
    }

    private fun releaseAllInputs() {
        for ((input, count) in refCounts) {
            if (count > 0) sendPad(input, false)
        }
        refCounts.clear()
        dpadPrev.clear()
        SoulsPad.axis(0, 0f)
        SoulsPad.axis(1, 0f)
        SoulsPad.axis(2, 0f)
        SoulsPad.axis(3, 0f)
    }

    private fun sendPad(input: PadInput, down: Boolean) {
        when (input) {
            PadInput.LT -> SoulsPad.axis(4, if (down) 1f else -1f)
            PadInput.RT -> SoulsPad.axis(5, if (down) 1f else -1f)
            PadInput.A -> SoulsPad.button(SoulsPad.KEY_A, down)
            PadInput.B -> SoulsPad.button(SoulsPad.KEY_B, down)
            PadInput.X -> SoulsPad.button(SoulsPad.KEY_X, down)
            PadInput.Y -> SoulsPad.button(SoulsPad.KEY_Y, down)
            PadInput.LB -> SoulsPad.button(SoulsPad.KEY_LB, down)
            PadInput.RB -> SoulsPad.button(SoulsPad.KEY_RB, down)
            PadInput.BACK -> SoulsPad.button(SoulsPad.KEY_BACK, down)
            PadInput.START -> SoulsPad.button(SoulsPad.KEY_START, down)
            PadInput.L3 -> SoulsPad.button(SoulsPad.KEY_L3, down)
            PadInput.R3 -> SoulsPad.button(SoulsPad.KEY_R3, down)
            PadInput.UP -> SoulsPad.button(SoulsPad.KEY_UP, down)
            PadInput.DOWN -> SoulsPad.button(SoulsPad.KEY_DOWN, down)
            PadInput.LEFT -> SoulsPad.button(SoulsPad.KEY_LEFT, down)
            PadInput.RIGHT -> SoulsPad.button(SoulsPad.KEY_RIGHT, down)
        }
    }
}
