// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import br.com.stationz.cloud.StationCloudGate
import com.dfdx047.bonfire.data.LauncherAudio
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.SoulsMeta
import com.dfdx047.bonfire.data.StationZCloudBridge
import com.dfdx047.bonfire.data.UpdateNotifier
import com.dfdx047.bonfire.ui.GamepadAction
import com.dfdx047.bonfire.ui.LauncherApp
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.launchSelectedGame
import com.dfdx047.bonfire.ui.theme.DarkSoulsTheme
import kotlin.math.abs

class LauncherActivity : AppCompatActivity() {
    private val vm: LauncherViewModel by viewModels()

    // Controle de repeticao para stick/hat analogico no modo controle
    private var lastAxisDir: GamepadAction? = null
    private var lastAxisAtMs: Long = 0L

    // Flag atualizada pelo LauncherApp para saber se estamos na tela principal (ou sub-telas)
    @Volatile
    var interceptDirectionsForHome: Boolean = true

    // Station-Z Cloud Gate (guia/03 Caso 2: launcher proprio confere a nuvem antes de abrir o jogo)
    private var pendingCloudGame: SoulsGame? = null
    // O resultado do StationCloudGate chega antes do onResume: marcar a volta ali gastava a marca ao abrir o jogo, e nem a
    // copia dos saves nem o envio ao Station-Z rodavam ao sair dele. A volta so vale depois que o jogo cobriu a launcher.
    private var gameLaunched: Boolean = false
    private var returningFromGame: Boolean = false
    private val stationCloudGateLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val game = pendingCloudGame ?: return@registerForActivityResult
            pendingCloudGame = null
            val restored = res.data?.getBooleanExtra(StationCloudGate.EXTRA_RESTORED, false) == true
            if (restored) {
                StationZCloudBridge.mergeAchievementsFromLastBackup(applicationContext)
                vm.refreshSaves()
                vm.refreshAchievements()
            }
            gameLaunched = true
            launchSelectedGame(this, game)
        }

    private fun launchGameWithCloudCheck(game: SoulsGame) {
        if (pendingCloudGame != null) return
        pendingCloudGame = game
        // Sem Station-Z instalado, StationCloudGate devolve RESULT_OK na hora sem atraso perceptivel.
        runCatching {
            stationCloudGateLauncher.launch(StationCloudGate.intent(this))
        }.onFailure {
            pendingCloudGame = null
            gameLaunched = true
            launchSelectedGame(this, game)
        }
    }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                vm.updateInfo?.takeIf { it.isNewer }?.let { info ->
                    UpdateNotifier.notifyUpdateAvailable(applicationContext, info)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // O sistema pode encerrar o processo da launcher enquanto o jogo roda (pouca RAM): sem isto a volta nao copiava
        // os saves nem avisava o Station-Z.
        returningFromGame = savedInstanceState?.getBoolean(STATE_IN_GAME) == true
        LauncherAudio.init(this)
        UpdateNotifier.ensureChannel(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && UpdateNotifier.shouldRequestPermission(this)) {
            UpdateNotifier.markPermissionRequested(this)
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        handleUpdateIntent(intent)
        // Regra 1 de guia/04-conquistas.md: grava conquistas.json completo ao abrir o jogo.
        StationZCloudBridge.exportAchievementsAsync(applicationContext)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val compose = ComposeView(this).apply {
            setContent {
                DarkSoulsTheme(themeMode = vm.themeMode, darkMode = vm.darkMode) {
                    LauncherApp(
                        vm = vm,
                        onHomeStateChanged = { onHome -> interceptDirectionsForHome = onHome },
                        onLaunchGame = { game -> launchGameWithCloudCheck(game) },
                        onExitApp = { finishAffinity() },
                    )
                }
            }
        }
        setContentView(KeyFirstLayout(this, compose))
    }

    /**
     * Depois de um toque a janela fica em modo toque, e o ViewRootImpl consome a primeira tecla de navegacao (D-Pad)
     * so para sair desse modo: ela nem chegava ao dispatchKeyEvent e a Fogueira parecia ignorar o primeiro aperto do
     * controle. Aqui, antes do IME (etapa anterior a essa), a propria view sai do modo toque e a tecla segue normal.
     */
    private class KeyFirstLayout(context: android.content.Context, private val content: View) : FrameLayout(context) {
        init {
            addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            // No modo toque o Compose perde o foco de view; este layout o recebe (filhos primeiro fora do modo toque) e
            // assim fica na cadeia de foco por onde passa o dispatchKeyEventPreIme
            isFocusableInTouchMode = true
            descendantFocusability = FOCUS_AFTER_DESCENDANTS
            defaultFocusHighlightEnabled = false
        }

        override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
            // Sai do modo toque aqui e devolve o foco ao Compose (se o proprio layout ficou com ele, por exemplo depois de
            // trocar de tela, as teclas parariam nele e as opcoes nao receberiam o D-Pad)
            if (event.action == KeyEvent.ACTION_DOWN && (isInTouchMode || isFocused) && isNavigationKey(event.keyCode)) {
                content.requestFocusFromTouch()
            }
            return super.dispatchKeyEventPreIme(event)
        }

        private fun isNavigationKey(code: Int) = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_SPACE,
            -> true
            else -> false
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) keepKeyFocus()
    }

    /** Garante uma view com foco (o KeyFirstLayout, no modo toque): sem foco nenhum, o preIme nao e chamado. */
    private fun keepKeyFocus() {
        if (window.decorView.findFocus() != null) return
        val layout = findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) as? KeyFirstLayout ?: return
        layout.requestFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_IN_GAME, returningFromGame)
    }

    private companion object {
        const val STATE_IN_GAME = "in_game"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }

    private fun handleUpdateIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE, false) == true) {
            intent.removeExtra(UpdateNotifier.EXTRA_OPEN_UPDATE)
            UpdateNotifier.cancelUpdateNotification(applicationContext)
            vm.openUpdateFromNotification()
        }
    }

    override fun onResume() {
        super.onResume()
        LauncherAudio.onLauncherResume(this)
        SoulsMeta.releaseGpuClock()
        vm.refreshInstalls()
        vm.refreshSaves()
        vm.refreshAchievements()
        vm.refreshCustomSounds()
        vm.reloadConfigs()
        if (returningFromGame) {
            returningFromGame = false
            // Os jogos rodam em processos separados (:game / :ds3); ao voltar a Fogueira,
            // garante que conquistas.json e saves atualizados sejam entregues ao Station-Z.
            StationZCloudBridge.exportAndSyncAsync(applicationContext)
            vm.autoExportSaves(applicationContext)
        } else {
            StationZCloudBridge.exportAchievementsAsync(applicationContext)
        }
    }

    override fun onPause() {
        LauncherAudio.onLauncherPause()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (gameLaunched) {
            gameLaunched = false
            returningFromGame = true
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
            ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
        ) {
            vm.setGamepadMode(false)
        }
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP) keepKeyFocus()
        return handled
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val src = ev.source
        val isJoystick = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (isJoystick && ev.action == MotionEvent.ACTION_MOVE) {
            val hatX = ev.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val stickX = ev.getAxisValue(MotionEvent.AXIS_X)
            val stickY = ev.getAxisValue(MotionEvent.AXIS_Y)
            val x = if (abs(hatX) > abs(stickX)) hatX else stickX
            val y = if (abs(hatY) > abs(stickY)) hatY else stickY

            val dir = when {
                abs(x) >= 0.55f && abs(x) >= abs(y) -> if (x < 0f) GamepadAction.LEFT else GamepadAction.RIGHT
                abs(y) >= 0.55f -> if (y < 0f) GamepadAction.UP else GamepadAction.DOWN
                else -> null
            }

            if (dir == null) {
                lastAxisDir = null
            } else {
                val now = SystemClock.uptimeMillis()
                val repeatMs = if (dir == lastAxisDir) 175L else 0L
                if (dir != lastAxisDir || now - lastAxisAtMs >= repeatMs) {
                    lastAxisDir = dir
                    lastAxisAtMs = now
                    vm.setGamepadMode(true)
                    if (interceptDirectionsForHome) {
                        vm.emitGamepad(dir)
                        return true
                    } else {
                        // Nas telas de configuracoes / conquistas, sintetiza D-Pad para o Compose navegar o foco
                        val kc = when (dir) {
                            GamepadAction.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
                            GamepadAction.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
                            GamepadAction.UP -> KeyEvent.KEYCODE_DPAD_UP
                            GamepadAction.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
                            else -> KeyEvent.KEYCODE_UNKNOWN
                        }
                        if (kc != KeyEvent.KEYCODE_UNKNOWN) {
                            super.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, kc))
                            super.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, kc))
                            return true
                        }
                    }
                }
                return true
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isGamepadKey = event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            event.isFromSource(InputDevice.SOURCE_DPAD) ||
            KeyEvent.isGamepadButton(event.keyCode)

        if (isGamepadKey && event.action == KeyEvent.ACTION_DOWN) {
            vm.setGamepadMode(true)
        }

        // Em qualquer tela, trata botoes dedicados de controle
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    vm.emitGamepad(GamepadAction.L1)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    vm.emitGamepad(GamepadAction.R1)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_X -> {
                    vm.emitGamepad(GamepadAction.X)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_Y -> {
                    vm.emitGamepad(GamepadAction.Y)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_START -> {
                    vm.emitGamepad(GamepadAction.START)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_B -> {
                    vm.emitGamepad(GamepadAction.BACK)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A -> {
                    if (interceptDirectionsForHome) {
                        vm.emitGamepad(GamepadAction.CONFIRM)
                        return true
                    }
                    // Em sub-telas, converte BUTTON_A em DPAD_CENTER para ativar botoes/switches do Compose
                    return super.dispatchKeyEvent(
                        KeyEvent(event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_DPAD_CENTER, event.repeatCount),
                    )
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (interceptDirectionsForHome) {
                    vm.emitGamepad(GamepadAction.LEFT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (interceptDirectionsForHome) {
                    vm.emitGamepad(GamepadAction.RIGHT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> if (interceptDirectionsForHome) {
                    vm.emitGamepad(GamepadAction.UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (interceptDirectionsForHome) {
                    vm.emitGamepad(GamepadAction.DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (interceptDirectionsForHome) {
                    vm.emitGamepad(GamepadAction.CONFIRM)
                    return true
                }
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_L1,
                KeyEvent.KEYCODE_BUTTON_R1,
                KeyEvent.KEYCODE_BUTTON_X,
                KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BUTTON_START,
                KeyEvent.KEYCODE_BUTTON_B,
                -> return true
                KeyEvent.KEYCODE_BUTTON_A -> {
                    if (interceptDirectionsForHome) return true
                    return super.dispatchKeyEvent(
                        KeyEvent(event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_DPAD_CENTER, event.repeatCount),
                    )
                }
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                -> if (interceptDirectionsForHome) return true
            }
        }

        return super.dispatchKeyEvent(event)
    }
}
