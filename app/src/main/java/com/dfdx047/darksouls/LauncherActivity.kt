package com.dfdx047.darksouls

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dfdx047.darksouls.data.SoulsGame
import com.dfdx047.darksouls.ui.LauncherApp
import com.dfdx047.darksouls.ui.LauncherViewModel
import com.dfdx047.darksouls.ui.theme.DarkSoulsTheme

class LauncherActivity : AppCompatActivity() {
    private val vm: LauncherViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            DarkSoulsTheme(themeMode = vm.themeMode, darkMode = vm.darkMode) {
                LauncherApp(
                    vm = vm,
                    onExitApp = { finishAffinity() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshInstalls()
        vm.refreshSaves()
    }

    /** Navegacao rapida por controle/D-Pad (Esquerda = Dark Souls, Direita = Dark Souls II). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                vm.selectGame(SoulsGame.DS1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> {
                vm.selectGame(SoulsGame.DS2)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
