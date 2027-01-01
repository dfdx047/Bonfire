// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.controls.LayoutKind
import com.dfdx047.bonfire.data.AchievementsCatalog
import com.dfdx047.bonfire.data.ButtonBadge
import com.dfdx047.bonfire.data.ControlStyle
import com.dfdx047.bonfire.data.Directional
import com.dfdx047.bonfire.data.FrameGenMode
import com.dfdx047.bonfire.data.GameConfig
import com.dfdx047.bonfire.data.InternalResolution
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.TouchMode
import com.dfdx047.bonfire.ui.theme.DarkSoulsTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dono de Lifecycle + SavedStateRegistry para hospedar um ComposeView sobre o SDLActivity.
 */
class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun onCreate() {
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onResume() {
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED) &&
            lifecycleRegistry.currentState != Lifecycle.State.RESUMED
        ) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    fun onPause() {
        if (lifecycleRegistry.currentState == Lifecycle.State.RESUMED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
    }

    fun onDestroy() {
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}

enum class InGameTab { GRAPHICS, CONTROLS, SESSION }

/**
 * Estado e logica do menu lateral em tempo real + toast de conquistas, compartilhado entre
 * Compose e GameOverlay (suporta toque e controle fisico automaticamente).
 */
class InGameOverlayState(
    val game: SoulsGame,
    private val prefs: LauncherPrefs,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onCloseMenu()
        fun onConfigChanged(newConfig: GameConfig, appliedRefreshRate: Boolean)
        fun onPrefsChanged()
        fun onSelectLayout(kind: LayoutKind)
        fun onOpenControlsEditor()
        fun onExportLogs()
        /** Jogos de Xbox 360: pede ao renderizador a captura de 2 quadros (.dfc). */
        fun onCaptureFrames() {}
        fun onExitToBonfire()
        /** DS1 PC: abre o teclado do Android (nome do personagem, mensagens). */
        fun onShowKeyboard() {}
        /** DS3: ajustes do runtime (ctrl-live.state ao vivo; o resto no proximo inicio). */
        fun onDs3ConfigChanged(next: com.dfdx047.bonfire.ds3.Ds3Config) {}
        /** DS3: a configuracao com que o jogo foi iniciado. */
        fun ds3Launched(): com.dfdx047.bonfire.ds3.Ds3Config? = null
        fun displayModesHz(): List<Float> = emptyList()
    }

    var menuOpen by mutableStateOf(false)
    var activeTab by mutableStateOf(InGameTab.GRAPHICS)
    var focusedIndex by mutableIntStateOf(0)
    var gamepadActive by mutableStateOf(false)
    var confirmExit by mutableStateOf(false)

    // Snapshot reativo das preferencias (atualizado em tempo real)
    var themeMode by mutableStateOf(prefs.themeMode)
    var darkMode by mutableStateOf(prefs.darkMode)
    var config by mutableStateOf(GameConfig.load(game))
    /** DS3: ajustes do runtime (null nos outros jogos). */
    var ds3 by mutableStateOf(if (game.isPs4) com.dfdx047.bonfire.ds3.Ds3Config.load() else null)
    var achievementsCatalog by mutableStateOf<AchievementsCatalog?>(null)
    var activeToast by mutableStateOf<NativeGameState.UnlockedAchievement?>(null)
    var stationZFooterMode by mutableIntStateOf(br.com.stationz.cloud.StationCloud.FOOTER_NONE)

    // Controles de toque (reativos)
    var touchMode by mutableStateOf(prefs.touchMode)
    var touchAutoSwitch by mutableStateOf(prefs.touchAutoSwitch)
    var currentLayout by mutableStateOf(LayoutKind.GAMEPLAY)
    var manualOverride by mutableStateOf(false)
    var directional by mutableStateOf(prefs.directional)
    var controlStyle by mutableStateOf(prefs.controlStyle)
    var buttonBadge by mutableStateOf(prefs.buttonBadge)
    var touchOpacity by mutableFloatStateOf(prefs.touchOpacity)
    var touchScale by mutableFloatStateOf(prefs.touchScale)
    var touchCameraDelta by mutableStateOf(prefs.touchCameraDelta)
    var touchCameraSensitivity by mutableFloatStateOf(prefs.touchCameraSensitivity)
    var touchHaptics by mutableStateOf(prefs.touchHaptics)
    var pauseOnMenus by mutableStateOf(prefs.pauseOnMenus)
    var hideOverlayButtons by mutableStateOf(prefs.hideOverlayButtons)

    // Controle de repeticao para analogico/hat no gamepad
    private var lastNavMs = 0L
    private var lastAxisDir = 0 // 1=U, 2=D, 3=L, 4=R

    // Handlers das linhas atuais para navegacao por controle
    internal var rowAdjustHandlers: List<(Int) -> Unit> = emptyList()
    internal var rowActivateHandlers: List<() -> Unit> = emptyList()

    fun syncFromDisk(layout: LayoutKind, manual: Boolean) {
        themeMode = prefs.themeMode
        darkMode = prefs.darkMode
        config = GameConfig.load(game)
        if (game.isPs4) ds3 = com.dfdx047.bonfire.ds3.Ds3Config.load()
        touchMode = prefs.touchMode
        touchAutoSwitch = prefs.touchAutoSwitch
        currentLayout = layout
        manualOverride = manual
        directional = prefs.directional
        controlStyle = prefs.controlStyle
        buttonBadge = prefs.buttonBadge
        touchOpacity = prefs.touchOpacity
        touchScale = prefs.touchScale
        touchCameraDelta = prefs.touchCameraDelta
        touchCameraSensitivity = prefs.touchCameraSensitivity
        touchHaptics = prefs.touchHaptics
        pauseOnMenus = prefs.pauseOnMenus
        hideOverlayButtons = prefs.hideOverlayButtons
        confirmExit = false
    }

    fun updateConfig(refreshRateDirty: Boolean = false, block: (GameConfig) -> GameConfig) {
        val next = block(config)
        if (next == config) return
        config = next
        applyLiveCvars(next)
        callbacks.onConfigChanged(next, refreshRateDirty)
    }

    fun updateDs3(block: (com.dfdx047.bonfire.ds3.Ds3Config) -> com.dfdx047.bonfire.ds3.Ds3Config) {
        val cur = ds3 ?: return
        val next = block(cur)
        if (next == cur) return
        ds3 = next
        callbacks.onDs3ConfigChanged(next)
    }

    fun ds3Launched(): com.dfdx047.bonfire.ds3.Ds3Config? = callbacks.ds3Launched()
    fun displayModesHz(): List<Float> = callbacks.displayModesHz()

    private fun applyLiveCvars(c: GameConfig) {
        if (game.isPs4 || game.isPc) return
        if (game == SoulsGame.DS2) {
            NativeGameState.setCvar("souls_fps_limit", c.frameRate.coerceIn(0, 60).toString())
        }
        NativeGameState.setCvar("souls_zerofg_mode", c.frameGen.value)
        NativeGameState.setCvar("souls_zerofg_max_height", c.frameGen.maxHeight.toString())
        NativeGameState.setCvar("souls_zerofg_multiplier", (if (c.frameGenMultiplier >= 3) 4 else 2).toString())
        NativeGameState.setCvar("dbz3_frame_interpolation", (c.frameGen != FrameGenMode.OFF).toString())
        NativeGameState.setCvar("dbz3_frame_interpolation_quality", c.frameGen.fallbackQuality.toString())
        NativeGameState.setCvar("present_effect", c.presentEffect)
        NativeGameState.setCvar("present_cas_additional_sharpness", c.casSharpness.coerceIn(0.0, 1.0).toString())
        NativeGameState.setCvar("present_fsr_sharpness_reduction", c.fsrSharpness.coerceIn(0.0, 2.0).toString())
        NativeGameState.setCvar("swap_post_effect", c.fxaa)
        NativeGameState.setCvar("anisotropic_override", c.anisotropic.coerceIn(-1, 5).toString())
        NativeGameState.setCvar("present_letterbox", (c.aspect != "stretch").toString())
        NativeGameState.setCvar("debug_overlay", c.showFps.toString())
        NativeGameState.setCvar("debug_overlay_detail", c.fpsDetail)
        NativeGameState.setVolume(c.volume.coerceIn(0, 100))
        NativeGameState.setCvar("vibration", c.vibration.toString())
        val dz = c.deadzone.coerceIn(0.0, 0.5).toString()
        NativeGameState.setCvar("left_stick_deadzone_percentage", dz)
        NativeGameState.setCvar("right_stick_deadzone_percentage", dz)
        NativeGameState.setCvar("log_level", if (c.verboseLog) "debug" else "info")
        NativeGameState.setCvar("dbz3_perf_logging", c.perfLogging.toString())
    }

    fun updatePref(block: () -> Unit) {
        block()
        prefs.touchMode = touchMode
        prefs.touchAutoSwitch = touchAutoSwitch
        prefs.directional = directional
        prefs.controlStyle = controlStyle
        prefs.buttonBadge = buttonBadge
        prefs.touchOpacity = touchOpacity
        prefs.touchScale = touchScale
        prefs.touchCameraDelta = touchCameraDelta
        prefs.touchCameraSensitivity = touchCameraSensitivity
        prefs.touchHaptics = touchHaptics
        prefs.pauseOnMenus = pauseOnMenus
        prefs.hideOverlayButtons = hideOverlayButtons
        callbacks.onPrefsChanged()
    }

    fun selectTab(tab: InGameTab) {
        if (activeTab != tab) {
            activeTab = tab
            focusedIndex = 0
            confirmExit = false
        }
    }

    fun closeMenu() = callbacks.onCloseMenu()
    fun openControlsEditor() = callbacks.onOpenControlsEditor()
    fun exportLogs() = callbacks.onExportLogs()
    fun captureFrames() = callbacks.onCaptureFrames()
    fun showKeyboard() = callbacks.onShowKeyboard()
    fun exitToBonfire() = callbacks.onExitToBonfire()
    fun selectLayout(kind: LayoutKind) {
        currentLayout = kind
        manualOverride = true
        callbacks.onSelectLayout(kind)
    }

    fun handleKeyEvent(ev: KeyEvent): Boolean {
        if (!menuOpen) return false
        val code = ev.keyCode
        val isNavKey = code in setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        )
        if (!isNavKey) return false
        if (ev.action != KeyEvent.ACTION_DOWN) return true

        gamepadActive = true
        val count = rowActivateHandlers.size.coerceAtLeast(1)
        when (code) {
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START -> {
                if (confirmExit) confirmExit = false else closeMenu()
            }
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                val tabs = InGameTab.entries
                selectTab(tabs[(activeTab.ordinal - 1 + tabs.size) % tabs.size])
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                val tabs = InGameTab.entries
                selectTab(tabs[(activeTab.ordinal + 1) % tabs.size])
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                focusedIndex = (focusedIndex - 1 + count) % count
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                focusedIndex = (focusedIndex + 1) % count
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                rowAdjustHandlers.getOrNull(focusedIndex)?.invoke(-1)
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                rowAdjustHandlers.getOrNull(focusedIndex)?.invoke(+1)
            }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                rowActivateHandlers.getOrNull(focusedIndex)?.invoke()
            }
        }
        return true
    }

    fun handleMotionEvent(ev: MotionEvent): Boolean {
        if (!menuOpen) return false
        if ((ev.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK &&
            (ev.source and InputDevice.SOURCE_DPAD) != InputDevice.SOURCE_DPAD
        ) {
            return false
        }
        val hatX = ev.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val lx = ev.getAxisValue(MotionEvent.AXIS_X)
        val ly = ev.getAxisValue(MotionEvent.AXIS_Y)
        val dx = if (abs(hatX) > 0.5f) hatX else lx
        val dy = if (abs(hatY) > 0.5f) hatY else ly

        val dir = when {
            abs(dy) >= abs(dx) && dy < -0.55f -> 1
            abs(dy) >= abs(dx) && dy > 0.55f -> 2
            abs(dx) > abs(dy) && dx < -0.55f -> 3
            abs(dx) > abs(dy) && dx > 0.55f -> 4
            else -> 0
        }
        if (dir == 0) {
            lastAxisDir = 0
            return true
        }
        val now = android.os.SystemClock.uptimeMillis()
        val delay = if (dir == lastAxisDir) 170L else 0L
        if (now - lastNavMs < delay) return true
        lastNavMs = now
        lastAxisDir = dir
        gamepadActive = true

        val count = rowActivateHandlers.size.coerceAtLeast(1)
        when (dir) {
            1 -> focusedIndex = (focusedIndex - 1 + count) % count
            2 -> focusedIndex = (focusedIndex + 1) % count
            3 -> rowAdjustHandlers.getOrNull(focusedIndex)?.invoke(-1)
            4 -> rowAdjustHandlers.getOrNull(focusedIndex)?.invoke(+1)
        }
        return true
    }
}

/**
 * Raiz Compose do overlay in-game: combina o toast flutuante de conquistas (sempre acima) e
 * o menu lateral minimalista (quando aberto), seguindo o tema da launcher (Fogueira / Material You).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun InGameOverlayRoot(state: InGameOverlayState) {
    DarkSoulsTheme(themeMode = state.themeMode, darkMode = state.darkMode) {
        // Sem ripple no overlay do jogo (issue #8): o RippleHostView do Compose podia iniciar a animacao
        // depois de a View ser desanexada (toque curto que fecha/troca o painel no mesmo frame) e o
        // IllegalStateException "Cannot start this animator on a detached view" derrubava o processo :game.
        // O menu ja mostra foco/selecao com cores proprias, entao nao perde retorno visual.
        CompositionLocalProvider(LocalRippleConfiguration provides null) {
            Box(modifier = Modifier.fillMaxSize()) {
                InGameSideMenuDrawer(state = state)

                AchievementToastBanner(
                    event = state.activeToast,
                    game = state.game,
                    stationZFooterMode = state.stationZFooterMode,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp, start = 16.dp, end = 16.dp),
                )
            }
        }
    }
}

private sealed class MenuRowSpec {
    data class Cycle(
        val key: String,
        val title: String,
        val subtitle: String,
        val valueLabel: String,
        val onStep: (Int) -> Unit,
    ) : MenuRowSpec()

    data class Toggle(
        val key: String,
        val title: String,
        val subtitle: String,
        val checked: Boolean,
        val onToggle: (Boolean) -> Unit,
    ) : MenuRowSpec()

    data class Range(
        val key: String,
        val title: String,
        val subtitle: String,
        val value: Float,
        val range: ClosedFloatingPointRange<Float>,
        val step: Float,
        val valueLabel: String,
        val onValue: (Float) -> Unit,
    ) : MenuRowSpec()

    data class Action(
        val key: String,
        val title: String,
        val subtitle: String,
        val icon: ImageVector,
        val destructive: Boolean = false,
        val emphasized: Boolean = false,
        val onClick: () -> Unit,
    ) : MenuRowSpec()

    data class Info(
        val key: String,
        val title: String,
        val subtitle: String,
        val valueLabel: String,
    ) : MenuRowSpec()
}

@Composable
private fun InGameSideMenuDrawer(state: InGameOverlayState) {
    val cs = MaterialTheme.colorScheme

    // Scrim de fundo (toque fora fecha o menu)
    AnimatedVisibility(
        visible = state.menuOpen,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(150)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.44f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        state.gamepadActive = false
                        state.closeMenu()
                    },
                ),
        )
    }

    // Painel lateral minimalista encostado na esquerda
    AnimatedVisibility(
        visible = state.menuOpen,
        enter = slideInHorizontally(
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            initialOffsetX = { -it },
        ) + fadeIn(tween(180)),
        exit = slideOutHorizontally(
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            targetOffsetX = { -it },
        ) + fadeOut(tween(140)),
    ) {
        Surface(
            color = cs.surface.copy(alpha = 0.96f),
            tonalElevation = 4.dp,
            shadowElevation = 14.dp,
            shape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.65f)),
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 334.dp)
                .fillMaxWidth(0.86f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}, // consome toques dentro do painel
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                DrawerHeader(state = state)
                DrawerTabStrip(state = state)
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))

                Box(modifier = Modifier.weight(1f)) {
                    DrawerTabBody(state = state)
                }

                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                DrawerFooterLegend(gamepadActive = state.gamepadActive)
            }
        }
    }
}

@Composable
private fun DrawerHeader(state: InGameOverlayState) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.game.displayName,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp),
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.ingame_menu_subtitle),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = {
                state.gamepadActive = false
                state.closeMenu()
            },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.ingame_resume),
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun DrawerTabStrip(state: InGameOverlayState) {
    val cs = MaterialTheme.colorScheme
    val tabs = listOf(
        Triple(InGameTab.GRAPHICS, Icons.Rounded.Tune, stringResource(R.string.ingame_tab_graphics)),
        Triple(InGameTab.CONTROLS, Icons.Rounded.Gamepad, stringResource(R.string.ingame_tab_controls)),
        Triple(InGameTab.SESSION, Icons.Rounded.PowerSettingsNew, stringResource(R.string.ingame_tab_session)),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tabs.forEach { (tab, icon, label) ->
            val selected = state.activeTab == tab
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = if (selected) cs.primaryContainer else cs.surfaceContainerHigh.copy(alpha = 0.65f),
                border = BorderStroke(
                    width = if (selected) 1.dp else 0.75.dp,
                    color = if (selected) cs.primary.copy(alpha = 0.75f) else cs.outlineVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .clickable {
                        state.gamepadActive = false
                        state.selectTab(tab)
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerTabBody(state: InGameOverlayState) {
    val rows = when (state.activeTab) {
        InGameTab.GRAPHICS -> when {
            state.ds3 != null -> buildDs3GraphicsRows(state)
            state.game.isPc -> buildPcGraphicsRows(state)
            else -> buildGraphicsRows(state)
        }
        InGameTab.CONTROLS -> buildControlsRows(state)
        InGameTab.SESSION -> buildSessionRows(state)
    }

    // Atualiza os handlers de controle para o conjunto de linhas da aba ativa
    state.rowAdjustHandlers = rows.map { row ->
        when (row) {
            is MenuRowSpec.Cycle -> row.onStep
            is MenuRowSpec.Toggle -> { _ -> row.onToggle(!row.checked) }
            is MenuRowSpec.Range -> { dir ->
                val next = (row.value + dir * row.step).coerceIn(row.range.start, row.range.endInclusive)
                row.onValue(next)
            }
            is MenuRowSpec.Action -> { _ -> }
            is MenuRowSpec.Info -> { _ -> }
        }
    }
    state.rowActivateHandlers = rows.map { row ->
        when (row) {
            is MenuRowSpec.Cycle -> { { row.onStep(+1) } }
            is MenuRowSpec.Toggle -> { { row.onToggle(!row.checked) } }
            is MenuRowSpec.Range -> { {
                val next = (row.value + row.step).let { if (it > row.range.endInclusive) row.range.start else it }
                row.onValue(next)
            } }
            is MenuRowSpec.Action -> row.onClick
            is MenuRowSpec.Info -> { {} }
        }
    }
    if (state.focusedIndex >= rows.size && rows.isNotEmpty()) {
        state.focusedIndex = rows.lastIndex
    }

    val listState = rememberLazyListState()
    LaunchedEffect(state.activeTab, state.focusedIndex, state.gamepadActive) {
        if (state.gamepadActive && rows.isNotEmpty()) {
            val targetIdx = if (state.activeTab == InGameTab.SESSION && state.achievementsCatalog != null) {
                state.focusedIndex + 1
            } else {
                state.focusedIndex
            }
            runCatching { listState.animateScrollToItem(targetIdx.coerceAtLeast(0)) }
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.activeTab == InGameTab.SESSION) {
            state.achievementsCatalog?.let { catalog ->
                item(key = "session_ach_card") {
                    SessionAchievementCard(catalog = catalog)
                }
            }
        }

        itemsIndexed(rows, key = { _, r ->
            when (r) {
                is MenuRowSpec.Cycle -> r.key
                is MenuRowSpec.Toggle -> r.key
                is MenuRowSpec.Range -> r.key
                is MenuRowSpec.Action -> r.key
                is MenuRowSpec.Info -> r.key
            }
        }) { index, row ->
            val focused = state.gamepadActive && state.focusedIndex == index
            when (row) {
                is MenuRowSpec.Cycle -> CompactCycleRow(
                    row = row,
                    focused = focused,
                    onTouch = { state.gamepadActive = false; state.focusedIndex = index },
                )
                is MenuRowSpec.Toggle -> CompactToggleRow(
                    row = row,
                    focused = focused,
                    onTouch = { state.gamepadActive = false; state.focusedIndex = index },
                )
                is MenuRowSpec.Range -> CompactSliderRow(
                    row = row,
                    focused = focused,
                    onTouch = { state.gamepadActive = false; state.focusedIndex = index },
                )
                is MenuRowSpec.Action -> CompactActionRow(
                    row = row,
                    focused = focused,
                    onTouch = { state.gamepadActive = false; state.focusedIndex = index },
                )
                is MenuRowSpec.Info -> CompactInfoRow(row = row, focused = focused)
            }
        }
    }
}

@Composable
private fun buildPcGraphicsRows(state: InGameOverlayState): List<MenuRowSpec> {
    val c = state.config
    val list = ArrayList<MenuRowSpec>(8)
    val restartNote = stringResource(R.string.ingame_hint_restart)

    val resOpts = listOf(
        (800 to 450) to "450p (800×450)",
        (1024 to 576) to "576p (1024×576)",
        (1280 to 720) to "720p (1280×720)",
        (1600 to 900) to "900p (1600×900)",
        (1920 to 1080) to "1080p (1920×1080)",
    )
    val curRes = c.pcWidth to c.pcHeight
    val curResIdx = resOpts.indexOfFirst { it.first == curRes }.let { if (it < 0) 2 else it }
    list += MenuRowSpec.Cycle(
        key = "pc_res",
        title = stringResource(R.string.pc_res_title),
        subtitle = restartNote,
        valueLabel = resOpts[curResIdx].second,
        onStep = { d ->
            val next = resOpts[(curResIdx + d + resOpts.size) % resOpts.size].first
            state.updateConfig { it.copy(pcWidth = next.first, pcHeight = next.second) }
        },
    )

    val fpsOpts = listOf(30 to "30 FPS", 60 to "60 FPS", 120 to stringResource(R.string.pc_fps_free))
    val curFpsIdx = fpsOpts.indexOfFirst { it.first == c.pcFpsCap }.let { if (it < 0) 1 else it }
    list += MenuRowSpec.Cycle(
        key = "pc_fps",
        title = stringResource(R.string.pc_fps_title),
        subtitle = restartNote,
        valueLabel = fpsOpts[curFpsIdx].second,
        onStep = { d ->
            val cap = fpsOpts[(curFpsIdx + d + fpsOpts.size) % fpsOpts.size].first
            state.updateConfig { it.copy(pcFpsCap = cap, pcUnlockFps = cap > 30) }
        },
    )

    list += MenuRowSpec.Toggle(
        key = "pc_aa",
        title = stringResource(R.string.pc_aa_title),
        subtitle = restartNote,
        checked = c.pcAntialiasing,
        onToggle = { v -> state.updateConfig { it.copy(pcAntialiasing = v) } },
    )
    list += MenuRowSpec.Toggle(
        key = "pc_blur",
        title = stringResource(R.string.pc_blur_title),
        subtitle = restartNote,
        checked = c.pcMotionBlur,
        onToggle = { v -> state.updateConfig { it.copy(pcMotionBlur = v) } },
    )
    list += MenuRowSpec.Toggle(
        key = "pc_vsync",
        title = stringResource(R.string.pc_vsync_title),
        subtitle = restartNote,
        checked = c.pcVsync,
        onToggle = { v -> state.updateConfig { it.copy(pcVsync = v) } },
    )
    list += MenuRowSpec.Toggle(
        key = "pc_fi",
        title = stringResource(R.string.pc_fi_title),
        subtitle = restartNote,
        checked = c.pcDxvkFrameGen,
        onToggle = { v -> state.updateConfig { it.copy(pcDxvkFrameGen = v) } },
    )
    list += MenuRowSpec.Toggle(
        key = "pc_fp16",
        title = stringResource(R.string.pc_fp16_title),
        subtitle = restartNote,
        checked = c.pcDxvkFp16,
        onToggle = { v -> state.updateConfig { it.copy(pcDxvkFp16 = v) } },
    )
    return list
}

@Composable
private fun buildGraphicsRows(state: InGameOverlayState): List<MenuRowSpec> {
    val c = state.config
    val list = ArrayList<MenuRowSpec>(12)

    // FPS limit (DS2 ao vivo; DS1 fixo 30)
    if (state.game == SoulsGame.DS2) {
        val fpsOpts = listOf(30, 60, 0)
        val fpsLabel = when (c.frameRate) {
            60 -> stringResource(R.string.fps_60)
            0 -> stringResource(R.string.fps_unlimited)
            else -> stringResource(R.string.fps_30)
        }
        list += MenuRowSpec.Cycle(
            key = "gfx_fps",
            title = stringResource(R.string.settings_framerate),
            subtitle = stringResource(R.string.ingame_hint_fps_live),
            valueLabel = fpsLabel,
            onStep = { d ->
                val cur = fpsOpts.indexOf(c.frameRate).let { if (it < 0) 0 else it }
                val next = fpsOpts[(cur + d + fpsOpts.size) % fpsOpts.size]
                state.updateConfig(refreshRateDirty = true) { it.copy(frameRate = next) }
            },
        )
    } else {
        list += MenuRowSpec.Info(
            key = "gfx_fps_ds1",
            title = stringResource(R.string.settings_framerate),
            subtitle = stringResource(R.string.ingame_hint_fps_ds1),
            valueLabel = stringResource(R.string.fps_30),
        )
    }

    // ZeroFG
    val fgOpts = FrameGenMode.entries
    val fgLabel = when (c.frameGen) {
        FrameGenMode.OFF -> stringResource(R.string.framegen_off)
        FrameGenMode.PERFORMANCE -> stringResource(R.string.framegen_performance)
        FrameGenMode.BALANCED -> stringResource(R.string.framegen_balanced)
        FrameGenMode.QUALITY -> stringResource(R.string.framegen_quality)
    }
    list += MenuRowSpec.Cycle(
        key = "gfx_fg",
        title = stringResource(R.string.settings_framegen),
        subtitle = stringResource(R.string.ingame_hint_fg),
        valueLabel = fgLabel,
        onStep = { d ->
            val next = fgOpts[(c.frameGen.ordinal + d + fgOpts.size) % fgOpts.size]
            state.updateConfig(refreshRateDirty = true) { it.copy(frameGen = next) }
        },
    )
    if (c.frameGen != FrameGenMode.OFF) {
        list += MenuRowSpec.Cycle(
            key = "gfx_fg_mult",
            title = stringResource(R.string.settings_framegen_mult),
            subtitle = stringResource(R.string.settings_framegen_mult_sub),
            valueLabel = "${c.frameGenMultiplier}x",
            onStep = { _ ->
                state.updateConfig(refreshRateDirty = true) {
                    it.copy(frameGenMultiplier = if (it.frameGenMultiplier >= 3) 2 else 4)
                }
            },
        )
    }

    // Upscaler
    val upOpts = listOf("bilinear", "cas", "fsr")
    val upLabel = when (c.presentEffect) {
        "bilinear" -> stringResource(R.string.upscaler_bilinear)
        "fsr" -> stringResource(R.string.upscaler_fsr)
        else -> stringResource(R.string.upscaler_cas)
    }
    list += MenuRowSpec.Cycle(
        key = "gfx_upscaler",
        title = stringResource(R.string.settings_upscaler),
        subtitle = stringResource(R.string.ingame_hint_upscaler),
        valueLabel = upLabel,
        onStep = { d ->
            val cur = upOpts.indexOf(c.presentEffect).let { if (it < 0) 1 else it }
            val next = upOpts[(cur + d + upOpts.size) % upOpts.size]
            state.updateConfig { it.copy(presentEffect = next) }
        },
    )

    // Nitidez (quando CAS ou FSR)
    if (c.presentEffect == "cas") {
        list += MenuRowSpec.Range(
            key = "gfx_cas_sharp",
            title = stringResource(R.string.settings_sharpness),
            subtitle = stringResource(R.string.ingame_hint_sharpness),
            value = c.casSharpness.toFloat(),
            range = 0f..1f,
            step = 0.1f,
            valueLabel = "${(c.casSharpness * 100).roundToInt()}%",
            onValue = { v -> state.updateConfig { it.copy(casSharpness = v.toDouble()) } },
        )
    } else if (c.presentEffect == "fsr") {
        val uiVal = (2.0 - c.fsrSharpness).toFloat().coerceIn(0f, 2f)
        list += MenuRowSpec.Range(
            key = "gfx_fsr_sharp",
            title = stringResource(R.string.settings_sharpness),
            subtitle = stringResource(R.string.ingame_hint_sharpness),
            value = uiVal,
            range = 0f..2f,
            step = 0.2f,
            valueLabel = "${(uiVal * 50).roundToInt()}%",
            onValue = { v -> state.updateConfig { it.copy(fsrSharpness = (2.0 - v).coerceIn(0.0, 2.0)) } },
        )
    }

    // FXAA
    val aaOpts = listOf("none", "fxaa", "fxaa_extreme")
    val aaLabel = when (c.fxaa) {
        "fxaa" -> stringResource(R.string.fxaa_normal)
        "fxaa_extreme" -> stringResource(R.string.fxaa_extreme)
        else -> stringResource(R.string.fxaa_none)
    }
    list += MenuRowSpec.Cycle(
        key = "gfx_fxaa",
        title = stringResource(R.string.settings_fxaa),
        subtitle = stringResource(R.string.ingame_hint_fxaa),
        valueLabel = aaLabel,
        onStep = { d ->
            val cur = aaOpts.indexOf(c.fxaa).let { if (it < 0) 0 else it }
            val next = aaOpts[(cur + d + aaOpts.size) % aaOpts.size]
            state.updateConfig { it.copy(fxaa = next) }
        },
    )

    // Anisotropico
    val anisoOpts = listOf(-1, 0, 1, 2, 3, 4, 5)
    val anisoLabel = when (c.anisotropic) {
        -1 -> stringResource(R.string.aniso_game)
        0 -> stringResource(R.string.fxaa_none)
        1 -> "1x"
        2 -> "2x"
        3 -> "4x"
        4 -> "8x"
        else -> "16x"
    }
    list += MenuRowSpec.Cycle(
        key = "gfx_aniso",
        title = stringResource(R.string.settings_anisotropic),
        subtitle = stringResource(R.string.ingame_hint_aniso),
        valueLabel = anisoLabel,
        onStep = { d ->
            val cur = anisoOpts.indexOf(c.anisotropic).let { if (it < 0) 0 else it }
            val next = anisoOpts[(cur + d + anisoOpts.size) % anisoOpts.size]
            state.updateConfig { it.copy(anisotropic = next) }
        },
    )

    // Proporcao
    list += MenuRowSpec.Cycle(
        key = "gfx_aspect",
        title = stringResource(R.string.settings_aspect),
        subtitle = stringResource(R.string.ingame_hint_aspect),
        valueLabel = if (c.aspect == "stretch") stringResource(R.string.aspect_stretch)
        else stringResource(R.string.aspect_original),
        onStep = {
            state.updateConfig { it.copy(aspect = if (it.aspect == "stretch") "original" else "stretch") }
        },
    )

    // Medidor de FPS
    val fpsMeterLabel = when (c.fpsLevel) {
        1 -> stringResource(R.string.fps_meter_simple)
        2 -> stringResource(R.string.fps_meter_full)
        else -> stringResource(R.string.fps_meter_off)
    }
    list += MenuRowSpec.Cycle(
        key = "gfx_fps_meter",
        title = stringResource(R.string.settings_fps_meter),
        subtitle = stringResource(R.string.ingame_hint_fps_meter),
        valueLabel = fpsMeterLabel,
        onStep = { d ->
            val next = (c.fpsLevel + d + 3) % 3
            state.updateConfig { it.withFpsLevel(next) }
        },
    )

    // Volume
    list += MenuRowSpec.Range(
        key = "gfx_volume",
        title = stringResource(R.string.settings_volume),
        subtitle = stringResource(R.string.ingame_hint_volume),
        value = c.volume.toFloat(),
        range = 0f..100f,
        step = 10f,
        valueLabel = "${c.volume}%",
        onValue = { v -> state.updateConfig { it.copy(volume = v.roundToInt().coerceIn(0, 100)) } },
    )

    // Resolucao interna (salva para proximo boot)
    val resOpts = InternalResolution.optionsFor(state.game)
    list += MenuRowSpec.Cycle(
        key = "gfx_res",
        title = stringResource(R.string.settings_resolution),
        subtitle = stringResource(R.string.ingame_hint_restart),
        valueLabel = c.resolution.label,
        onStep = { d ->
            val cur = resOpts.indexOf(c.resolution).coerceAtLeast(0)
            val next = resOpts[(cur + d + resOpts.size) % resOpts.size]
            state.updateConfig { it.copy(resolution = next) }
        },
    )

    return list
}

@Composable
private fun buildControlsRows(state: InGameOverlayState): List<MenuRowSpec> {
    val c = state.config
    val list = ArrayList<MenuRowSpec>(14)

    // Modo de toque
    val tmOpts = TouchMode.entries
    val tmLabel = when (state.touchMode) {
        TouchMode.AUTO -> stringResource(R.string.touch_mode_auto)
        TouchMode.ON -> stringResource(R.string.touch_mode_on)
        TouchMode.OFF -> stringResource(R.string.touch_mode_off)
    }
    list += MenuRowSpec.Cycle(
        key = "ctl_touch_mode",
        title = stringResource(R.string.settings_touch),
        subtitle = stringResource(R.string.ingame_hint_touch_mode),
        valueLabel = tmLabel,
        onStep = { d ->
            val next = tmOpts[(state.touchMode.ordinal + d + tmOpts.size) % tmOpts.size]
            state.touchMode = next
            state.updatePref {}
        },
    )

    // Troca automatica Combate <-> Menu
    list += MenuRowSpec.Toggle(
        key = "ctl_auto_switch",
        title = stringResource(R.string.settings_auto_switch),
        subtitle = stringResource(R.string.ingame_hint_auto_switch),
        checked = state.touchAutoSwitch,
        onToggle = { v ->
            state.touchAutoSwitch = v
            if (v) state.manualOverride = false
            state.updatePref {}
        },
    )

    // Layout ativo agora
    val layOpts = LayoutKind.entries
    val layLabel = when (state.currentLayout) {
        LayoutKind.GAMEPLAY -> stringResource(R.string.ingame_layout_combat)
        LayoutKind.MENU -> stringResource(R.string.ingame_layout_menu)
        LayoutKind.FULL -> stringResource(R.string.ingame_layout_full)
    }
    list += MenuRowSpec.Cycle(
        key = "ctl_layout",
        title = stringResource(R.string.ingame_layout),
        subtitle = stringResource(R.string.ingame_hint_layout),
        valueLabel = layLabel,
        onStep = { d ->
            val next = layOpts[(state.currentLayout.ordinal + d + layOpts.size) % layOpts.size]
            state.selectLayout(next)
        },
    )

    // Opacidade
    list += MenuRowSpec.Range(
        key = "ctl_opacity",
        title = stringResource(R.string.settings_touch_opacity),
        subtitle = stringResource(R.string.ingame_hint_opacity),
        value = state.touchOpacity,
        range = 0.1f..1.0f,
        step = 0.1f,
        valueLabel = "${(state.touchOpacity * 100).roundToInt()}%",
        onValue = { v ->
            state.touchOpacity = v.coerceIn(0.1f, 1.0f)
            state.updatePref {}
        },
    )

    // Escala dos botoes
    list += MenuRowSpec.Range(
        key = "ctl_scale",
        title = stringResource(R.string.settings_touch_scale),
        subtitle = stringResource(R.string.ingame_hint_scale),
        value = state.touchScale,
        range = 0.6f..1.5f,
        step = 0.1f,
        valueLabel = "${(state.touchScale * 100).roundToInt()}%",
        onValue = { v ->
            state.touchScale = v.coerceIn(0.6f, 1.5f)
            state.updatePref {}
        },
    )

    // Direcional
    list += MenuRowSpec.Cycle(
        key = "ctl_dir",
        title = stringResource(R.string.ingame_directional),
        subtitle = stringResource(R.string.ingame_hint_directional),
        valueLabel = if (state.directional == Directional.STICK) stringResource(R.string.directional_stick)
        else stringResource(R.string.directional_dpad),
        onStep = {
            state.directional = if (state.directional == Directional.STICK) Directional.DPAD else Directional.STICK
            state.updatePref {}
        },
    )

    // Estilo visual
    val styleOpts = ControlStyle.entries
    val styleLabel = when (state.controlStyle) {
        ControlStyle.SOULS -> stringResource(R.string.ctl_style_souls)
        ControlStyle.MINIMAL -> stringResource(R.string.ctl_style_minimal)
        ControlStyle.XBOX -> "Xbox"
        ControlStyle.PLAYSTATION -> "PlayStation"
        ControlStyle.NINTENDO -> "Nintendo"
    }
    list += MenuRowSpec.Cycle(
        key = "ctl_style",
        title = stringResource(R.string.settings_touch_style),
        subtitle = stringResource(R.string.ingame_hint_style),
        valueLabel = styleLabel,
        onStep = { d ->
            val next = styleOpts[(state.controlStyle.ordinal + d + styleOpts.size) % styleOpts.size]
            state.controlStyle = next
            state.updatePref {}
        },
    )

    // Rotulo dos botoes
    val badgeOpts = ButtonBadge.entries
    val badgeLabel = when (state.buttonBadge) {
        ButtonBadge.XBOX -> "Xbox"
        ButtonBadge.PLAYSTATION -> "PlayStation"
        ButtonBadge.NINTENDO -> "Nintendo"
        ButtonBadge.NONE -> stringResource(R.string.badge_none)
    }
    list += MenuRowSpec.Cycle(
        key = "ctl_badge",
        title = stringResource(R.string.ingame_badge),
        subtitle = stringResource(R.string.ingame_hint_badges),
        valueLabel = badgeLabel,
        onStep = { d ->
            val next = badgeOpts[(state.buttonBadge.ordinal + d + badgeOpts.size) % badgeOpts.size]
            state.buttonBadge = next
            state.updatePref {}
        },
    )

    // Camera no toque
    list += MenuRowSpec.Cycle(
        key = "ctl_cam_mode",
        title = stringResource(R.string.settings_camera_mode),
        subtitle = stringResource(R.string.ingame_hint_camera_mode),
        valueLabel = if (state.touchCameraDelta) stringResource(R.string.camera_mode_delta)
        else stringResource(R.string.camera_mode_stick),
        onStep = {
            state.touchCameraDelta = !state.touchCameraDelta
            state.updatePref {}
        },
    )

    // Sensibilidade da camera
    list += MenuRowSpec.Range(
        key = "ctl_cam_sens",
        title = stringResource(R.string.settings_camera_sens),
        subtitle = stringResource(R.string.ingame_hint_camera_sens),
        value = state.touchCameraSensitivity,
        range = 0.3f..2.5f,
        step = 0.15f,
        valueLabel = "${(state.touchCameraSensitivity * 100).roundToInt()}%",
        onValue = { v ->
            state.touchCameraSensitivity = v.coerceIn(0.3f, 2.5f)
            state.updatePref {}
        },
    )

    // Zona morta do controle fisico
    list += MenuRowSpec.Range(
        key = "ctl_deadzone",
        title = stringResource(R.string.settings_deadzone),
        subtitle = stringResource(R.string.ingame_hint_deadzone),
        value = c.deadzone.toFloat(),
        range = 0f..0.40f,
        step = 0.02f,
        valueLabel = "${(c.deadzone * 100).roundToInt()}%",
        onValue = { v -> state.updateConfig { it.copy(deadzone = v.toDouble()) } },
    )

    // Vibracao controle fisico
    list += MenuRowSpec.Toggle(
        key = "ctl_vibration",
        title = stringResource(R.string.settings_rumble),
        subtitle = stringResource(R.string.ingame_hint_vibration),
        checked = c.vibration,
        onToggle = { v -> state.updateConfig { it.copy(vibration = v) } },
    )

    // Retorno tatil (toque)
    list += MenuRowSpec.Toggle(
        key = "ctl_haptics",
        title = stringResource(R.string.settings_touch_haptics),
        subtitle = stringResource(R.string.ingame_hint_haptics),
        checked = state.touchHaptics,
        onToggle = { v ->
            state.touchHaptics = v
            state.updatePref {}
        },
    )

    // Pausar ao abrir o menu
    list += MenuRowSpec.Toggle(
        key = "ctl_pause_menu",
        title = stringResource(R.string.settings_pause_menus),
        subtitle = stringResource(R.string.ingame_hint_pause_menu),
        checked = state.pauseOnMenus,
        onToggle = { v ->
            state.pauseOnMenus = v
            state.updatePref {}
        },
    )

    // Ocultar botoes superiores
    list += MenuRowSpec.Toggle(
        key = "ctl_hide_pills",
        title = stringResource(R.string.settings_hide_overlay_buttons),
        subtitle = stringResource(R.string.ingame_hint_hide_pills),
        checked = state.hideOverlayButtons,
        onToggle = { v ->
            state.hideOverlayButtons = v
            state.updatePref {}
        },
    )

    // Abrir editor visual de toque
    list += MenuRowSpec.Action(
        key = "ctl_editor",
        title = stringResource(R.string.settings_touch_edit),
        subtitle = stringResource(R.string.ingame_hint_edit_layout),
        icon = Icons.Rounded.Gamepad,
        onClick = { state.openControlsEditor() },
    )

    return list
}

@Composable
private fun buildSessionRows(state: InGameOverlayState): List<MenuRowSpec> {
    val c = state.config
    val list = ArrayList<MenuRowSpec>(6)

    list += MenuRowSpec.Action(
        key = "ses_resume",
        title = stringResource(R.string.ingame_resume),
        subtitle = stringResource(R.string.ingame_resume_sub),
        icon = Icons.Rounded.PlayArrow,
        emphasized = true,
        onClick = { state.closeMenu() },
    )

    if (state.game.isPc) {
        list += MenuRowSpec.Action(
            key = "ses_keyboard",
            title = stringResource(R.string.pc_keyboard),
            subtitle = stringResource(R.string.pc_keyboard_sub),
            icon = Icons.Rounded.Keyboard,
            onClick = { state.showKeyboard() },
        )
    }

    list += MenuRowSpec.Action(
        key = "ses_export_logs",
        title = stringResource(R.string.ingame_export_logs),
        subtitle = stringResource(R.string.ingame_export_logs_sub),
        icon = Icons.Rounded.Description,
        onClick = { state.exportLogs() },
    )

    if (state.game.isPc) {
        list += MenuRowSpec.Toggle(
            key = "ses_pc_debug",
            title = stringResource(R.string.pc_debug_title),
            subtitle = stringResource(R.string.ingame_hint_restart),
            checked = c.pcDebugLog,
            onToggle = { v -> state.updateConfig { it.copy(pcDebugLog = v) } },
        )
    } else if (!state.game.isPs4) {
        list += MenuRowSpec.Toggle(
            key = "ses_verbose_log",
            title = stringResource(R.string.settings_verbose_log),
            subtitle = stringResource(R.string.ingame_hint_verbose_log),
            checked = c.verboseLog,
            onToggle = { v -> state.updateConfig { it.copy(verboseLog = v) } },
        )

        list += MenuRowSpec.Toggle(
            key = "ses_perf_log",
            title = stringResource(R.string.settings_perf_log),
            subtitle = stringResource(R.string.ingame_hint_perf_log),
            checked = c.perfLogging,
            onToggle = { v -> state.updateConfig { it.copy(perfLogging = v) } },
        )

        list += MenuRowSpec.Action(
            key = "ses_capture",
            title = stringResource(R.string.ingame_capture),
            subtitle = stringResource(R.string.ingame_capture_sub),
            icon = Icons.Rounded.PhotoCamera,
            onClick = { state.captureFrames() },
        )
    }

    if (!state.confirmExit) {
        list += MenuRowSpec.Action(
            key = "ses_exit",
            title = stringResource(R.string.ingame_exit_bonfire),
            subtitle = stringResource(R.string.ingame_exit_bonfire_sub),
            icon = Icons.AutoMirrored.Rounded.ExitToApp,
            destructive = true,
            onClick = { state.confirmExit = true },
        )
    } else {
        list += MenuRowSpec.Action(
            key = "ses_exit_confirm",
            title = stringResource(R.string.ingame_exit_confirm),
            subtitle = stringResource(R.string.ingame_exit_confirm_sub),
            icon = Icons.AutoMirrored.Rounded.ExitToApp,
            destructive = true,
            onClick = { state.exitToBonfire() },
        )
    }

    return list
}

@Composable
private fun SessionAchievementCard(catalog: AchievementsCatalog) {
    val cs = MaterialTheme.colorScheme
    val pct = if (catalog.totalCount > 0) {
        catalog.unlockedCount.toFloat() / catalog.totalCount.toFloat()
    } else 0f

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.85f),
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.EmojiEvents,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.ach_title),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${catalog.unlockedCount}/${catalog.totalCount} · ${catalog.earnedScore}G",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = cs.primary,
                )
            }
            LinearProgressIndicator(
                progress = { pct.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = cs.primary,
                trackColor = cs.surfaceVariant,
            )
        }
    }
}

@Composable
private fun RowContainer(
    focused: Boolean,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bg = if (focused) cs.primaryContainer.copy(alpha = 0.42f) else cs.surfaceContainer.copy(alpha = 0.72f)
    val border = if (focused) cs.primary else cs.outlineVariant.copy(alpha = 0.42f)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(if (focused) 1.25.dp else 0.75.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onClick)
                else Modifier,
            ),
    ) {
        content()
    }
}

@Composable
private fun CompactCycleRow(row: MenuRowSpec.Cycle, focused: Boolean, onTouch: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    RowContainer(
        focused = focused,
        onClick = {
            onTouch()
            row.onStep(+1)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = RoundedCornerShape(7.dp),
                color = if (focused) cs.primary.copy(alpha = 0.22f) else cs.surfaceContainerHigh,
                border = BorderStroke(0.75.dp, if (focused) cs.primary else cs.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Text(
                    text = row.valueLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (focused) cs.primary else cs.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun CompactToggleRow(row: MenuRowSpec.Toggle, focused: Boolean, onTouch: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    RowContainer(
        focused = focused,
        onClick = {
            onTouch()
            row.onToggle(!row.checked)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = row.checked,
                onCheckedChange = {
                    onTouch()
                    row.onToggle(it)
                },
                modifier = Modifier.scale(0.76f),
            )
        }
    }
}

@Composable
private fun CompactSliderRow(row: MenuRowSpec.Range, focused: Boolean, onTouch: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    RowContainer(focused = focused) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = row.subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = row.valueLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = cs.primary,
                )
            }
            Slider(
                value = row.value.coerceIn(row.range.start, row.range.endInclusive),
                onValueChange = {
                    onTouch()
                    row.onValue(it)
                },
                valueRange = row.range,
                colors = SliderDefaults.colors(
                    thumbColor = cs.primary,
                    activeTrackColor = cs.primary,
                    inactiveTrackColor = cs.surfaceVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp),
            )
        }
    }
}

@Composable
private fun CompactActionRow(row: MenuRowSpec.Action, focused: Boolean, onTouch: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tint = when {
        row.destructive -> cs.error
        row.emphasized -> cs.primary
        else -> cs.onSurface
    }
    val containerColor = when {
        focused -> cs.primaryContainer.copy(alpha = 0.55f)
        row.destructive -> cs.error.copy(alpha = 0.12f)
        row.emphasized -> cs.primary.copy(alpha = 0.14f)
        else -> cs.surfaceContainer.copy(alpha = 0.78f)
    }
    val borderColor = when {
        focused -> cs.primary
        row.destructive -> cs.error.copy(alpha = 0.45f)
        row.emphasized -> cs.primary.copy(alpha = 0.50f)
        else -> cs.outlineVariant.copy(alpha = 0.45f)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (focused) 1.25.dp else 0.85.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable {
                onTouch()
                row.onClick()
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(
                imageVector = row.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(17.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CompactInfoRow(row: MenuRowSpec.Info, focused: Boolean) {
    val cs = MaterialTheme.colorScheme
    RowContainer(focused = focused) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = row.valueLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DrawerFooterLegend(gamepadActive: Boolean) {
    val cs = MaterialTheme.colorScheme
    val text = if (gamepadActive) {
        stringResource(R.string.ingame_legend_gamepad)
    } else {
        stringResource(R.string.ingame_legend_touch)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                letterSpacing = 0.2.sp,
            ),
            color = cs.onSurfaceVariant.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------------- DS3 (DS3 Recomp)

/** Texto do DS3 em portugues ou ingles. */
@Composable
private fun t3(pt: String, en: String): String = com.dfdx047.bonfire.ui.screens.tr(pt, en)

/**
 * Aba Graficos do DS3: o que o runtime segue ao vivo pelo ctrl-live.state (upscaler, nitidez, AA, motion
 * blur, LOD gerado, niveis de qualidade) e o que so vale no proximo inicio (cena, FPS, preset), marcado.
 */
@Composable
private fun buildDs3GraphicsRows(state: InGameOverlayState): List<MenuRowSpec> {
    val c = state.ds3 ?: return emptyList()
    val launched = state.ds3Launched()
    val list = ArrayList<MenuRowSpec>(24)
    val restart = t3("Vale no próximo início", "Applies on next start")
    val live = t3("Ao vivo", "Live")
    fun <T> step(opts: List<T>, cur: T, d: Int): T {
        val i = opts.indexOf(cur).let { if (it < 0) 0 else it }
        return opts[(i + d + opts.size) % opts.size]
    }
    fun custom(b: (com.dfdx047.bonfire.ds3.Ds3Config) -> com.dfdx047.bonfire.ds3.Ds3Config) =
        state.updateDs3 { b(it).copy(profile = "custom") }

    if (launched != null && c.restartDiffers(launched)) {
        list += MenuRowSpec.Info(
            key = "ds3_restart",
            title = t3("Reinício pendente", "Restart pending"),
            subtitle = t3("Saia e abra o DS3 de novo para aplicar o que está marcado", "Exit and start DS3 again to apply the marked options"),
            valueLabel = "↻",
        )
    }
    val dev = remember { com.dfdx047.bonfire.ds3.Ds3Device.get() }
    val run = launched ?: c
    list += MenuRowSpec.Info(
        key = "ds3_effect",
        title = t3("Em vigor", "In effect"),
        subtitle = "${run.sceneInEffect(dev)} → 1920x1080 · " +
            "${run.upscalerInEffect(dev)} · preset ${run.presetInEffect(dev)}",
        valueLabel = if (run.fpsLimit == 0) "∞ FPS" else "${run.fpsLimit} FPS",
    )

    // Ao vivo
    val ups = listOf("off", "sharpen", "spatial", "temporal")
    val upName = mapOf("auto" to "Auto", "off" to t3("Linear", "Linear"), "sharpen" to "RCAS", "spatial" to "FSR 1", "temporal" to "GSR 2")
    list += MenuRowSpec.Cycle(
        key = "ds3_up", title = "Upscaler",
        subtitle = if (c.upscaler == "auto") t3("Auto → fixo: próximo início", "Auto → fixed: next start") else live,
        valueLabel = upName[c.upscaler] ?: c.upscaler,
        onStep = { d ->
            val opts = if (launched?.upscaler == "auto") listOf("auto") + ups else ups
            custom { it.copy(upscaler = step(opts, it.upscaler, d)) }
        },
    )
    list += MenuRowSpec.Range(
        key = "ds3_sharp", title = t3("Nitidez", "Sharpness"), subtitle = live,
        value = c.sharpness, range = 0f..1f, step = 0.05f,
        valueLabel = c.sharpnessText(),
        onValue = { v -> custom { it.copy(sharpness = (v * 20).toInt() / 20f) } },
    )
    val aa = listOf("game", "fxaa", "off")
    list += MenuRowSpec.Cycle(
        key = "ds3_aa", title = t3("Antisserrilhado", "Anti-aliasing"), subtitle = live,
        valueLabel = when (c.aaMode) { "game" -> t3("Do jogo", "Game"); "fxaa" -> "FXAA"; else -> t3("Desligado", "Off") },
        onStep = { d -> custom { it.withAaMode(step(aa, it.aaMode, d)) } },
    )
    list += MenuRowSpec.Toggle(
        key = "ds3_mblur", title = "Motion blur", subtitle = live, checked = c.motionBlur,
        onToggle = { v -> custom { it.copy(motionBlur = v) } },
    )
    val lodOpts = listOf(com.dfdx047.bonfire.ds3.Ds3Config.LOD_GEN_AUTO, 0, 3)
    list += MenuRowSpec.Cycle(
        key = "ds3_lod", title = t3("LOD gerado", "Generated LOD"),
        subtitle = if (launched?.lodGen == 0) t3("Ligar: próximo início", "Turning on: next start") else live,
        valueLabel = when { c.lodGen < 0 -> "Auto"; c.lodGen == 0 -> t3("Desligado", "Off"); else -> String.format(java.util.Locale.ROOT, "%.2f px", c.lodGenPx) },
        onStep = { d -> custom { it.copy(lodGen = step(lodOpts, if (it.lodGen > 0) 3 else it.lodGen, d)) } },
    )
    val modelOpts = listOf(0, 2, 3)
    list += MenuRowSpec.Cycle(
        key = "ds3_model", title = t3("Detalhe dos modelos", "Model detail"), subtitle = live,
        valueLabel = when (c.modelLod) { 2 -> t3("Baixo", "Low"); 3 -> t3("Mínimo", "Minimum"); else -> t3("Alto", "High") },
        onStep = { d -> custom { it.copy(modelLod = step(modelOpts, it.modelLod, d)) } },
    )
    val lv = listOf(t3("Off", "Off"), t3("Baixo", "Low"), t3("Médio", "Med"), t3("Alto", "High"), t3("Máx", "Max"))
    val qRows = listOf(
        com.dfdx047.bonfire.ds3.Ds3Config.Q_SHADOW to t3("Sombras", "Shadows"),
        com.dfdx047.bonfire.ds3.Ds3Config.Q_SSAO to "SSAO",
        com.dfdx047.bonfire.ds3.Ds3Config.Q_DOF to t3("Profundidade de campo", "Depth of field"),
        com.dfdx047.bonfire.ds3.Ds3Config.Q_LIGHTING to t3("Iluminação", "Lighting"),
        com.dfdx047.bonfire.ds3.Ds3Config.Q_EFFECT to t3("Efeitos", "Effects"),
        com.dfdx047.bonfire.ds3.Ds3Config.Q_REFLECTION to t3("Reflexos", "Reflections"),
        com.dfdx047.bonfire.ds3.Ds3Config.Q_WATER to t3("Água", "Water"),
        com.dfdx047.bonfire.ds3.Ds3Config.Q_SHADER to "Shaders",
    )
    for ((idx, name) in qRows) {
        list += MenuRowSpec.Cycle(
            key = "ds3_q$idx", title = name, subtitle = live,
            valueLabel = lv.getOrElse(c.q(idx)) { c.q(idx).toString() },
            onStep = { d -> custom { it.withQuality(idx, (it.q(idx) + d + 5) % 5) } },
        )
    }
    list += MenuRowSpec.Cycle(
        key = "ds3_overlay", title = t3("Contador de desempenho", "Performance overlay"), subtitle = live,
        valueLabel = when (c.overlayLevel) { 1 -> "FPS"; 2 -> t3("Tempos", "Times"); 3 -> t3("Completo", "Full"); else -> t3("Off", "Off") },
        onStep = { d -> state.updateDs3 { it.copy(overlayLevel = (it.overlayLevel + d + 4) % 4) } },
    )
    list += MenuRowSpec.Range(
        key = "ds3_volume", title = t3("Volume", "Volume"), subtitle = live,
        value = state.config.volume.toFloat(), range = 0f..100f, step = 5f,
        valueLabel = "${state.config.volume}%",
        onValue = { v -> state.updateConfig { it.copy(volume = v.toInt().coerceIn(0, 100)) } },
    )

    // Proximo inicio
    fun mark(changed: Boolean) = if (changed) "↻ $restart" else restart
    val scenes = listOf("auto", "640x360", "960x540", "1280x720", "native")
    list += MenuRowSpec.Cycle(
        key = "ds3_scene", title = t3("Resolução da cena", "Scene resolution"),
        subtitle = mark(launched != null && launched.scene != c.scene),
        valueLabel = if (c.scene == "native") t3("Nativa", "Native") else if (c.scene == "auto") "Auto" else c.scene,
        onStep = { d -> custom { it.copy(scene = step(scenes, it.scene, d)) } },
    )
    val fps = com.dfdx047.bonfire.ds3.Ds3Heat.fpsChoices(state.displayModesHz(), c.fpsLimit)
    list += MenuRowSpec.Cycle(
        key = "ds3_fps", title = t3("Limite de FPS", "FPS limit"),
        subtitle = mark(launched != null && launched.fpsLimit != c.fpsLimit),
        valueLabel = if (c.fpsLimit == 0) "∞" else "${c.fpsLimit}",
        onStep = { d -> custom { it.copy(fpsLimit = step(fps, it.fpsLimit, d)) } },
    )
    val presets = listOf("auto", "low", "medium", "high")
    list += MenuRowSpec.Cycle(
        key = "ds3_preset", title = t3("Preset do runtime", "Runtime preset"),
        subtitle = mark(launched != null && launched.perfPreset != c.perfPreset),
        valueLabel = c.perfPreset.replaceFirstChar { it.uppercase() },
        onStep = { d -> custom { it.copy(perfPreset = step(presets, it.perfPreset, d)) } },
    )
    return list
}
