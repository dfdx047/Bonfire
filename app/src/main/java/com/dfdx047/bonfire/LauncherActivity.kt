package com.dfdx047.bonfire

import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dfdx047.bonfire.data.LauncherAudio
import com.dfdx047.bonfire.ui.GamepadAction
import com.dfdx047.bonfire.ui.LauncherApp
import com.dfdx047.bonfire.ui.LauncherViewModel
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LauncherAudio.init(this)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            DarkSoulsTheme(themeMode = vm.themeMode, darkMode = vm.darkMode) {
                LauncherApp(
                    vm = vm,
                    onHomeStateChanged = { onHome -> interceptDirectionsForHome = onHome },
                    onExitApp = { finishAffinity() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        LauncherAudio.onLauncherResume(this)
        vm.refreshInstalls()
        vm.refreshSaves()
        vm.refreshAchievements()
        vm.refreshCustomSounds()
        vm.reloadPcConfig()
    }

    override fun onPause() {
        LauncherAudio.onLauncherPause()
        super.onPause()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
            ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
        ) {
            vm.setGamepadMode(false)
        }
        return super.dispatchTouchEvent(ev)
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
