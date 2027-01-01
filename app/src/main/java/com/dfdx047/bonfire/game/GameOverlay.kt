// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.dfdx047.bonfire.controls.ControlElement
import com.dfdx047.bonfire.controls.ControlLayout
import com.dfdx047.bonfire.controls.ControlLayoutStore
import com.dfdx047.bonfire.controls.ControlsEditorActivity
import com.dfdx047.bonfire.controls.LayoutKind
import com.dfdx047.bonfire.controls.PadInput
import com.dfdx047.bonfire.data.Achievements
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.FrameCapture
import com.dfdx047.bonfire.data.GameConfig
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.LogExporter
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.TouchMode
import org.libsdl.app.SoulsPad
import java.util.ArrayDeque
import java.util.concurrent.Executors

/**
 * Camada de controles por toque, menu lateral em tempo real e notificacoes de conquistas sobre o SDLActivity.
 * - Injeta o gamepad virtual SoulsPad no SDL3 assim que a biblioteca nativa carrega.
 * - Posiciona os botoes compactos no canto superior direito para nunca sobrepor o contador de FPS.
 * - Hospeda o menu lateral minimalista (abas Graficos / Controles / Sessao) e o banner flutuante
 *   de conquistas seguindo o tema da launcher (Fogueira ou Material You).
 */
class GameOverlay(
    private val activity: Activity,
    private val game: SoulsGame,
) {
    private val prefs = LauncherPrefs(activity)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "GameOverlayIO").apply { isDaemon = true }
    }

    private var rootView: ViewGroup? = null
    private var touchView: TouchControlsView? = null
    private var menuBtn: TextView? = null
    private var layoutBtn: TextView? = null
    private var kbdBtn: TextView? = null
    private var composeView: ComposeView? = null
    private var overlayOwner: OverlayOwner? = null
    private var overlayState: InGameOverlayState? = null
    private var rootLayoutListener: View.OnLayoutChangeListener? = null

    private var currentKind: LayoutKind = LayoutKind.MENU
    private var manualOverride: Boolean = false
    private val cachedLayouts = HashMap<LayoutKind, ControlLayout>(3)
    private val gameIdInt: Int = if (game == SoulsGame.DS2) 2 else 1
    private var playConfirmTicks: Int = 0
    private var autoShown: Boolean = true
    private var menuOpen: Boolean = false
    private var achievementBridgeReady: Boolean = false
    private val refCounts = HashMap<PadInput, Int>()
    private val dpadPrev = HashMap<String, Set<PadInput>>()

    private val toastQueue = ArrayDeque<NativeGameState.UnlockedAchievement>()
    private var toastShowing = false
    private val dismissToastRunnable = Runnable {
        overlayState?.activeToast = null
        main.postDelayed(nextToastRunnable, 320L)
    }
    private val nextToastRunnable = Runnable {
        toastShowing = false
        pumpToastQueue()
    }

    private val attachRunnable = object : Runnable {
        override fun run() {
            if (!SoulsPad.attach()) {
                main.postDelayed(this, 250L)
                return
            }
            ensureAchievementBridge()
        }
    }

    // Troca automatica rapida (~20 Hz / 50 ms) entre MENU e COMB baseada no estado real do jogo:
    // - COMB -> MENU e instantanea (0 ms) ao abrir START, fogueira, NPC, cutscene ou morrer.
    // - MENU -> COMB exige 2 leituras seguidas (~100 ms) para evitar piscada em transicoes de loading.
    private val autoSwitchRunnable = object : Runnable {
        override fun run() {
            if (!menuOpen && !manualOverride && prefs.touchAutoSwitch) {
                when (probePlayControlState()) {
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

    /**
     * Estado do jogador para a troca automatica: no PC le a memoria do DARKSOULS.exe recompilado
     * (libds1pc, PcGameActivity.playControlState); no Xbox, o NativeGameState da libgame_*.
     */
    private fun probePlayControlState(): Int = when {
        game == SoulsGame.DS3 -> com.dfdx047.bonfire.ds3.Ds3GameActivity.playControlState()
        game.isPc -> PcGameActivity.playControlState()
        else -> NativeGameState.playControlState(gameIdInt)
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
        fun matchParentParams(parent: ViewGroup): ViewGroup.LayoutParams =
            if (parent is RelativeLayout) {
                RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            } else {
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }

        touchView = view
        root.addView(view, matchParentParams(root))

        val isDs2 = game == SoulsGame.DS2
        val pillBg = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(15).toFloat()
                setColor(if (isDs2) Color.argb(155, 12, 15, 22) else Color.argb(155, 16, 12, 10))
                setStroke(
                    dp(1),
                    if (isDs2) Color.argb(165, 134, 148, 168) else Color.argb(165, 162, 122, 78),
                )
            }
        }
        val pillTextColor = if (isDs2) Color.rgb(218, 226, 238) else Color.rgb(232, 214, 186)

        // Canto superior DIREITO: nunca sobrepoe o contador de FPS no canto superior esquerdo
        val mBtn = TextView(activity).apply {
            text = "≡"
            textSize = 15f
            setTextColor(pillTextColor)
            gravity = Gravity.CENTER
            background = pillBg()
            setOnClickListener { openSideMenu(fromGamepad = false) }
        }
        menuBtn = mBtn
        val mLp: ViewGroup.MarginLayoutParams = if (root is RelativeLayout) {
            RelativeLayout.LayoutParams(dp(36), dp(30)).apply {
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
                addRule(RelativeLayout.ALIGN_PARENT_END)
                topMargin = dp(8)
                marginEnd = dp(10)
            }
        } else {
            FrameLayout.LayoutParams(dp(36), dp(30), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8)
                marginEnd = dp(10)
            }
        }
        root.addView(mBtn, mLp)

        val lBtn = TextView(activity).apply {
            text = "COMB"
            textSize = 10f
            setTextColor(pillTextColor)
            gravity = Gravity.CENTER
            background = pillBg()
            setOnClickListener { cycleLayout() }
        }
        layoutBtn = lBtn
        val lLp: ViewGroup.MarginLayoutParams = if (root is RelativeLayout) {
            RelativeLayout.LayoutParams(dp(46), dp(30)).apply {
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
                addRule(RelativeLayout.ALIGN_PARENT_END)
                topMargin = dp(8)
                marginEnd = dp(52)
            }
        } else {
            FrameLayout.LayoutParams(dp(46), dp(30), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8)
                marginEnd = dp(52)
            }
        }
        root.addView(lBtn, lLp)

        if (game.isPc) {
            val kBtn = TextView(activity).apply {
                text = "⌨"
                textSize = 14f
                setTextColor(pillTextColor)
                gravity = Gravity.CENTER
                background = pillBg()
                contentDescription = activity.getString(com.dfdx047.bonfire.R.string.pc_keyboard)
                setOnClickListener { (activity as? PcGameActivity)?.showKeyboard() }
            }
            kbdBtn = kBtn
            val kLp: ViewGroup.MarginLayoutParams = if (root is RelativeLayout) {
                RelativeLayout.LayoutParams(dp(36), dp(30)).apply {
                    addRule(RelativeLayout.ALIGN_PARENT_TOP)
                    addRule(RelativeLayout.ALIGN_PARENT_END)
                    topMargin = dp(8)
                    marginEnd = dp(104)
                }
            } else {
                FrameLayout.LayoutParams(dp(36), dp(30), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(8)
                    marginEnd = dp(104)
                }
            }
            root.addView(kBtn, kLp)
        }

        val state = InGameOverlayState(
            game = game,
            prefs = prefs,
            callbacks = object : InGameOverlayState.Callbacks {
                override fun onCloseMenu() {
                    closeSideMenu()
                }

                override fun onConfigChanged(newConfig: GameConfig, appliedRefreshRate: Boolean) {
                    io.execute { runCatching { GameConfig.save(game, newConfig) } }
                    (activity as? com.dfdx047.bonfire.ds3.Ds3GameActivity)?.setVolume(newConfig.volume)
                    (activity as? PcGameActivity)?.setDeadzone(newConfig.deadzone)
                    (activity as? PcGameActivity)?.setVolume(newConfig.volume)
                    if (appliedRefreshRate) {
                        (activity as? GameActivity)?.onLiveConfigRefreshRateChanged(newConfig)
                    }
                }

                override fun onPrefsChanged() {
                    manualOverride = overlayState?.manualOverride ?: manualOverride
                    reloadAppearance()
                }

                override fun onSelectLayout(kind: LayoutKind) {
                    manualOverride = true
                    switchLayoutFast(kind)
                }

                override fun onOpenControlsEditor() {
                    closeSideMenu()
                    activity.startActivity(
                        Intent(activity, ControlsEditorActivity::class.java).putExtra(ControlsEditorActivity.EXTRA_GAME, game.id),
                    )
                }

                override fun onExportLogs() {
                    io.execute {
                        val err = runCatching { LogExporter.share(activity) }.exceptionOrNull()
                        if (err != null) {
                            main.post {
                                Toast.makeText(activity, err.message ?: "Log error", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                override fun onCaptureFrames() {
                    // O menu fecha primeiro: com ele aberto o jogo pode estar pausado, e a captura comeca num swap.
                    closeSideMenu()
                    io.execute {
                        val ok = runCatching { FrameCapture.request() }.isSuccess
                        main.post {
                            val text = if (ok) R.string.ingame_capture_started else R.string.ingame_capture_failed
                            Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
                        }
                    }
                }

                override fun onExitToBonfire() {
                    closeSideMenu()
                    // DS3 e DS1 PC: executa o "Quit Game" do proprio jogo antes de encerrar
                    val ds3 = activity as? com.dfdx047.bonfire.ds3.Ds3GameActivity
                    val pc = activity as? PcGameActivity
                    when {
                        ds3 != null -> ds3.quitToBonfire()
                        pc != null -> pc.quitToBonfire()
                        else -> activity.finishAndRemoveTask()
                    }
                }

                override fun onDs3ConfigChanged(next: com.dfdx047.bonfire.ds3.Ds3Config) {
                    (activity as? com.dfdx047.bonfire.ds3.Ds3GameActivity)?.onDs3ConfigChanged(next)
                }

                override fun displayModesHz() = com.dfdx047.bonfire.ds3.Ds3Heat.displayModesHz(activity)
                override fun ds3Launched(): com.dfdx047.bonfire.ds3.Ds3Config? =
                    (activity as? com.dfdx047.bonfire.ds3.Ds3GameActivity)?.launched

                override fun onShowKeyboard() {
                    closeSideMenu()
                    (activity as? PcGameActivity)?.showKeyboard()
                }
            },
        )
        overlayState = state

        val owner = OverlayOwner().also { it.onCreate() }
        overlayOwner = owner
        activity.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(owner)
            decor.setViewTreeSavedStateRegistryOwner(owner)
        }
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        val cv = ComposeView(activity).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                InGameOverlayRoot(state = state)
            }
        }
        composeView = cv
        root.addView(cv, matchParentParams(root))

        val listener = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                touchView?.invalidate()
                menuBtn?.requestLayout()
                layoutBtn?.requestLayout()
            }
        }
        rootLayoutListener = listener
        root.addOnLayoutChangeListener(listener)

        currentKind = if (prefs.touchAutoSwitch) LayoutKind.MENU else LayoutKind.GAMEPLAY
        reloadAppearance()
        refreshAchievementsAsync()
        com.dfdx047.bonfire.data.StationZCloudBridge.queryFooterModeAsync(activity.applicationContext) { mode ->
            main.post { overlayState?.stationZFooterMode = mode }
        }

        main.postDelayed(attachRunnable, 300L)
        main.postDelayed(autoSwitchRunnable, 120L)
    }

    private fun ensureAchievementBridge() {
        if (achievementBridgeReady) return
        achievementBridgeReady = true
        NativeGameState.setAchievementListener { ev ->
            main.post { onAchievementUnlocked(ev) }
        }
    }

    private fun refreshAchievementsAsync() {
        io.execute {
            val catalog = runCatching { Achievements.load(game) }.getOrNull() ?: return@execute
            main.post {
                overlayState?.achievementsCatalog = catalog
            }
        }
    }

    /** Ponte publica para conquistas vindas de processos externos (ex.: trofeus PS4 do DS3). */
    fun onExternalAchievementUnlocked(ev: NativeGameState.UnlockedAchievement) {
        main.post { onAchievementUnlocked(ev) }
    }

    private fun onAchievementUnlocked(raw: NativeGameState.UnlockedAchievement) {
        // Completa metadados/icone a partir do catalogo XDBF se necessario e garante o icone extraido
        io.execute {
            val catalog = runCatching { Achievements.load(game) }.getOrNull()
            val match = catalog?.items?.firstOrNull { it.id == raw.id }
            val enriched = if (match != null) {
                raw.copy(
                    imageId = if (raw.imageId > 0) raw.imageId else match.imageId,
                    gamerscore = if (raw.gamerscore > 0) raw.gamerscore else match.gamerscore,
                    label = raw.label.ifBlank { match.label },
                    description = raw.description.ifBlank { match.description },
                )
            } else {
                raw
            }
            main.post {
                if (catalog != null) overlayState?.achievementsCatalog = catalog
                toastQueue.addLast(enriched)
                pumpToastQueue()
            }
            // Guia 04 (regra 4): grava conquistas.json atualizado e sincroniza imediatamente com o Station-Z.
            com.dfdx047.bonfire.data.StationZCloudBridge.exportAndSyncAsync(activity.applicationContext)
        }
    }

    private fun pumpToastQueue() {
        if (toastShowing) return
        val next = toastQueue.pollFirst() ?: return
        toastShowing = true
        overlayState?.activeToast = next
        AchievementChime.play(overlayState?.config?.volume ?: 100)
        main.removeCallbacks(dismissToastRunnable)
        main.postDelayed(dismissToastRunnable, 4500L)
    }

    /** Usado pelo AutoPilot em debug para testar o banner + som de conquista ao vivo. */
    fun triggerTestAchievement(requestedId: Int? = null) {
        io.execute {
            val catalog = runCatching { Achievements.load(game) }.getOrNull()
            val item = if (requestedId != null) {
                catalog?.items?.firstOrNull { it.id == requestedId }
            } else {
                catalog?.items?.firstOrNull { it.unlocked } ?: catalog?.items?.firstOrNull()
            }
            val ev = if (item != null) {
                NativeGameState.UnlockedAchievement(
                    id = item.id,
                    imageId = item.imageId,
                    gamerscore = item.gamerscore,
                    label = item.label,
                    description = item.description.ifBlank { item.unachieved },
                )
            } else {
                NativeGameState.UnlockedAchievement(
                    id = requestedId ?: 1,
                    imageId = 0,
                    gamerscore = 25,
                    label = game.displayName,
                    description = "Achievement test notification",
                )
            }
            main.post {
                if (catalog != null) overlayState?.achievementsCatalog = catalog
                toastQueue.addLast(ev)
                pumpToastQueue()
            }
        }
    }

    private fun switchLayoutFast(kind: LayoutKind) {
        currentKind = kind
        val v = touchView ?: return
        v.layout = cachedLayouts.getOrPut(kind) { ControlLayoutStore.load(kind, game) }
        overlayState?.currentLayout = kind
        updateLayoutBadge()
    }

    private fun updateLayoutBadge() {
        val tag = when (currentKind) {
            LayoutKind.GAMEPLAY -> "COMB"
            LayoutKind.MENU -> "MENU"
            LayoutKind.FULL -> "FULL"
        }
        layoutBtn?.text = if (!manualOverride && prefs.touchAutoSwitch) "A·$tag" else tag
        updateKbdVisibility()
    }

    private fun updateKbdVisibility() {
        val btn = kbdBtn ?: return
        val hideChrome = prefs.hideOverlayButtons
        val visible = game.isPc && !hideChrome && currentKind != LayoutKind.GAMEPLAY
        btn.visibility = if (visible) View.VISIBLE else View.GONE
        val lp = btn.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val layoutVisible = layoutBtn?.visibility == View.VISIBLE
        val wantEnd = ((if (layoutVisible) 104 else 52) * activity.resources.displayMetrics.density).toInt()
        if (lp.marginEnd != wantEnd) {
            lp.marginEnd = wantEnd
            btn.layoutParams = lp
        }
    }

    fun reloadAppearance() {
        val v = touchView ?: return
        cachedLayouts.clear()
        LayoutKind.entries.forEach { k -> cachedLayouts[k] = ControlLayoutStore.load(k, game) }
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
        overlayOwner?.onResume()
        reloadAppearance()
        overlayState?.syncFromDisk(currentKind, manualOverride)
        if (!SoulsPad.isAttached()) {
            main.postDelayed(attachRunnable, 200L)
        } else {
            ensureAchievementBridge()
        }
        main.removeCallbacks(autoSwitchRunnable)
        main.postDelayed(autoSwitchRunnable, 80L)
    }

    fun onPause() {
        overlayOwner?.onPause()
        main.removeCallbacks(autoSwitchRunnable)
        touchView?.releaseAll()
        releaseAllInputs()
    }

    fun onDestroy() {
        rootLayoutListener?.let { rootView?.removeOnLayoutChangeListener(it) }
        rootLayoutListener = null
        main.removeCallbacks(attachRunnable)
        main.removeCallbacks(autoSwitchRunnable)
        main.removeCallbacks(dismissToastRunnable)
        main.removeCallbacks(nextToastRunnable)
        NativeGameState.setAchievementListener(null)
        releaseAllInputs()
        SoulsPad.detach()
        overlayOwner?.onDestroy()
        io.shutdownNow()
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
        if (menuOpen) return
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && prefs.touchMode == TouchMode.AUTO && !autoShown) {
            autoShown = true
            updateVisibility()
        }
    }

    fun isMenuOpen(): Boolean = menuOpen

    fun handleGamepadKey(ev: KeyEvent): Boolean = overlayState?.handleKeyEvent(ev) == true

    fun handleGamepadMotion(ev: MotionEvent): Boolean = overlayState?.handleMotionEvent(ev) == true

    fun toggleMenu(fromGamepad: Boolean = false) {
        if (menuOpen) closeSideMenu() else openSideMenu(fromGamepad)
    }

    fun selectMenuTab(tab: InGameTab) {
        if (!menuOpen) openSideMenu(fromGamepad = false)
        overlayState?.selectTab(tab)
    }

    fun onBackPressed(): Boolean {
        if (menuOpen) {
            closeSideMenu()
            return true
        }
        openSideMenu(fromGamepad = false)
        return true
    }

    private fun cycleLayout() {
        if (!manualOverride && prefs.touchAutoSwitch) {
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
                    val st = probePlayControlState()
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
        updateKbdVisibility()
    }

    fun closeSideMenu() {
        if (!menuOpen) return
        menuOpen = false
        overlayState?.menuOpen = false
        overlayState?.confirmExit = false
        if (game == SoulsGame.DS3) (activity as? com.dfdx047.bonfire.ds3.Ds3GameActivity)?.setUserPaused(false)
        else if (!game.isPc) NativeGameState.setPaused(false)
    }

    fun openSideMenu(fromGamepad: Boolean = false) {
        if (menuOpen) return
        menuOpen = true
        touchView?.releaseAll()
        releaseAllInputs()
        if (prefs.pauseOnMenus) {
            if (game == SoulsGame.DS3) (activity as? com.dfdx047.bonfire.ds3.Ds3GameActivity)?.setUserPaused(true)
            else if (!game.isPc) NativeGameState.setPaused(true)
        }
        overlayState?.let { st ->
            st.syncFromDisk(currentKind, manualOverride)
            st.gamepadActive = fromGamepad
            st.focusedIndex = 0
            st.menuOpen = true
        }
        refreshAchievementsAsync()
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
