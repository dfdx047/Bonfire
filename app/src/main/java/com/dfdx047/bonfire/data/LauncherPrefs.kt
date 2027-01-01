// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.content.SharedPreferences

enum class ThemeMode(val key: String) { BONFIRE("bonfire"), MATERIAL_YOU("material_you") }
enum class DarkMode(val key: String) { SYSTEM("system"), LIGHT("light"), DARK("dark") }
enum class AppLanguage(val tag: String) { SYSTEM(""), PORTUGUESE("pt-BR"), ENGLISH("en"), SPANISH("es") }
enum class GameOrientation(val key: String) { LANDSCAPE("landscape"), PORTRAIT("portrait"), AUTO("auto") }

enum class ControlStyle(val key: String) {
    SOULS("souls"), MINIMAL("minimal"), XBOX("xbox"), PLAYSTATION("playstation"), NINTENDO("nintendo");
    val iconic: Boolean get() = this == SOULS || this == MINIMAL
}

enum class Directional(val key: String) { STICK("stick"), DPAD("dpad") }
enum class TouchMode(val key: String) { AUTO("auto"), ON("on"), OFF("off") }
enum class ButtonBadge(val key: String) { XBOX("xbox"), PLAYSTATION("playstation"), NINTENDO("nintendo"), NONE("none") }

inline fun <reified T : Enum<T>> enumByKey(value: String?, default: T, key: (T) -> String): T =
    enumValues<T>().firstOrNull { key(it) == value } ?: default

class LauncherPrefs(context: Context) {
    private val appContext = context.applicationContext

    @Suppress("DEPRECATION")
    private val prefs: SharedPreferences
        get() = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_MULTI_PROCESS)

    var selectedGame: SoulsGame
        get() = SoulsGame.byId(prefs.getString(KEY_SELECTED_GAME, null))
        set(v) = prefs.edit().putString(KEY_SELECTED_GAME, v.id).apply()

    /** Pasta (SAF) que a pessoa escolheu para os saves de cada jogo, e se ela recebe uma copia ao sair dele. */
    fun saveFolder(game: SoulsGame): String? = prefs.getString("save_folder_${game.id}", null)
    fun setSaveFolder(game: SoulsGame, uri: String?) =
        prefs.edit().putString("save_folder_${game.id}", uri).remove("save_folder_print_${game.id}").apply()
    fun saveFolderAuto(game: SoulsGame): Boolean = prefs.getBoolean("save_folder_auto_${game.id}", false)
    fun setSaveFolderAuto(game: SoulsGame, on: Boolean) = prefs.edit().putBoolean("save_folder_auto_${game.id}", on).apply()
    fun saveFolderPrint(game: SoulsGame): String? = prefs.getString("save_folder_print_${game.id}", null)
    fun setSaveFolderPrint(game: SoulsGame, print: String) = prefs.edit().putString("save_folder_print_${game.id}", print).apply()

    var themeMode: ThemeMode
        get() = enumByKey(prefs.getString(KEY_THEME, null), ThemeMode.BONFIRE) { it.key }
        set(v) = prefs.edit().putString(KEY_THEME, v.key).apply()

    var darkMode: DarkMode
        get() = enumByKey(prefs.getString(KEY_DARK, null), DarkMode.DARK) { it.key }
        set(v) = prefs.edit().putString(KEY_DARK, v.key).apply()

    var gameOrientation: GameOrientation
        get() = enumByKey(prefs.getString(KEY_ORIENTATION, null), GameOrientation.LANDSCAPE) { it.key }
        set(v) = prefs.edit().putString(KEY_ORIENTATION, v.key).apply()

    var controlStyle: ControlStyle
        get() = enumByKey(prefs.getString(KEY_CONTROL_STYLE, null), ControlStyle.SOULS) { it.key }
        set(v) = prefs.edit().putString(KEY_CONTROL_STYLE, v.key).apply()

    var directional: Directional
        get() = enumByKey(prefs.getString(KEY_DIRECTIONAL, null), Directional.STICK) { it.key }
        set(v) = prefs.edit().putString(KEY_DIRECTIONAL, v.key).apply()

    var buttonBadge: ButtonBadge
        get() = enumByKey(prefs.getString(KEY_BADGE, null), ButtonBadge.XBOX) { it.key }
        set(v) = prefs.edit().putString(KEY_BADGE, v.key).apply()

    var touchMode: TouchMode
        get() = enumByKey(prefs.getString(KEY_TOUCH_MODE, null), TouchMode.AUTO) { it.key }
        set(v) = prefs.edit().putString(KEY_TOUCH_MODE, v.key).apply()

    var touchOpacity: Float
        get() = prefs.getFloat(KEY_TOUCH_OPACITY, 0.75f).coerceIn(0.1f, 1f)
        set(v) = prefs.edit().putFloat(KEY_TOUCH_OPACITY, v.coerceIn(0.1f, 1f)).apply()

    var touchScale: Float
        get() = prefs.getFloat(KEY_TOUCH_SCALE, 1.0f).coerceIn(0.5f, 1.6f)
        set(v) = prefs.edit().putFloat(KEY_TOUCH_SCALE, v.coerceIn(0.5f, 1.6f)).apply()

    var touchCameraDelta: Boolean
        get() = prefs.getBoolean(KEY_CAMERA_DELTA, true)
        set(v) = prefs.edit().putBoolean(KEY_CAMERA_DELTA, v).apply()

    var touchCameraSensitivity: Float
        get() = prefs.getFloat(KEY_CAMERA_SENS, 1.0f).coerceIn(0.3f, 2.5f)
        set(v) = prefs.edit().putFloat(KEY_CAMERA_SENS, v.coerceIn(0.3f, 2.5f)).apply()

    var touchHaptics: Boolean
        get() = prefs.getBoolean(KEY_TOUCH_HAPTICS, true)
        set(v) = prefs.edit().putBoolean(KEY_TOUCH_HAPTICS, v).apply()

    var pauseOnMenus: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_MENUS, true)
        set(v) = prefs.edit().putBoolean(KEY_PAUSE_MENUS, v).apply()

    var hideOverlayButtons: Boolean
        get() = prefs.getBoolean(KEY_HIDE_OVERLAY_BUTTONS, false)
        set(v) = prefs.edit().putBoolean(KEY_HIDE_OVERLAY_BUTTONS, v).apply()

    var touchAutoSwitch: Boolean
        get() = prefs.getBoolean(KEY_TOUCH_AUTO_SWITCH, true)
        set(v) = prefs.edit().putBoolean(KEY_TOUCH_AUTO_SWITCH, v).apply()

    // Audio ambiente e efeitos sonoros da launcher
    var launcherMusicEnabled: Boolean
        get() = prefs.getBoolean(KEY_LAUNCHER_MUSIC_ENABLED, true)
        set(v) = prefs.edit().putBoolean(KEY_LAUNCHER_MUSIC_ENABLED, v).apply()

    var launcherMusicVolume: Float
        get() = prefs.getFloat(KEY_LAUNCHER_MUSIC_VOLUME, 0.26f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat(KEY_LAUNCHER_MUSIC_VOLUME, v.coerceIn(0f, 1f)).apply()

    var launcherSfxEnabled: Boolean
        get() = prefs.getBoolean(KEY_LAUNCHER_SFX_ENABLED, true)
        set(v) = prefs.edit().putBoolean(KEY_LAUNCHER_SFX_ENABLED, v).apply()

    var launcherSfxVolume: Float
        get() = prefs.getFloat(KEY_LAUNCHER_SFX_VOLUME, 0.70f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat(KEY_LAUNCHER_SFX_VOLUME, v.coerceIn(0f, 1f)).apply()

    fun customSoundName(slotKey: String): String? =
        prefs.getString("${KEY_CUSTOM_SOUND_PREFIX}$slotKey", null)?.takeIf { it.isNotBlank() }

    fun setCustomSoundName(slotKey: String, name: String?) {
        val ed = prefs.edit()
        if (name.isNullOrBlank()) ed.remove("${KEY_CUSTOM_SOUND_PREFIX}$slotKey")
        else ed.putString("${KEY_CUSTOM_SOUND_PREFIX}$slotKey", name)
        ed.apply()
    }

    companion object {
        const val PREFS_NAME = "darksouls_launcher"
        const val KEY_SELECTED_GAME = "selected_game"
        const val KEY_THEME = "theme"
        const val KEY_DARK = "dark_mode"
        const val KEY_ORIENTATION = "game_orientation"
        const val KEY_CONTROL_STYLE = "control_style"
        const val KEY_DIRECTIONAL = "touch_directional"
        const val KEY_BADGE = "touch_badge"
        const val KEY_TOUCH_MODE = "touch_mode"
        const val KEY_TOUCH_OPACITY = "touch_opacity"
        const val KEY_TOUCH_SCALE = "touch_scale"
        const val KEY_CAMERA_DELTA = "touch_camera_delta"
        const val KEY_CAMERA_SENS = "touch_camera_sens"
        const val KEY_TOUCH_HAPTICS = "touch_haptics"
        const val KEY_PAUSE_MENUS = "pause_on_menus"
        const val KEY_HIDE_OVERLAY_BUTTONS = "hide_overlay_buttons"
        const val KEY_TOUCH_AUTO_SWITCH = "touch_auto_switch"
        const val KEY_LAUNCHER_MUSIC_ENABLED = "launcher_music_enabled"
        const val KEY_LAUNCHER_MUSIC_VOLUME = "launcher_music_volume"
        const val KEY_LAUNCHER_SFX_ENABLED = "launcher_sfx_enabled"
        const val KEY_LAUNCHER_SFX_VOLUME = "launcher_sfx_volume"
        const val KEY_CUSTOM_SOUND_PREFIX = "launcher_sound_name_"
    }
}
