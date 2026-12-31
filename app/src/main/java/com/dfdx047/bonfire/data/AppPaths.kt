// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import java.io.File

/**
 * Pastas do aplicativo no armazenamento do dispositivo:
 *   <appDir>/games/ds1/         arquivos de Dark Souls 1 (default.xex + dados)
 *   <appDir>/games/ds2/         arquivos de Dark Souls II (default.xex + dados)
 *   <appDir>/ds1.toml           configuracoes do runtime de Dark Souls 1
 *   <appDir>/ds2.toml           configuracoes do runtime de Dark Souls II
 *   <appDir>/user_data/ds1/     saves e caches de Dark Souls 1
 *   <appDir>/user_data/ds2/     saves e caches de Dark Souls II
 *   <appDir>/driver/            driver Vulkan ativo (libadrenotools)
 *   <appDir>/drivers/           drivers alternativos instalados
 *   <appDir>/logs/              logs do app, sessao e capturas .dfc
 */
object AppPaths {
    lateinit var appDir: File
        private set
    lateinit var internalDir: File
        private set
    lateinit var cacheDir: File
        private set
    var nativeLibDir: File? = null
        private set

    fun init(context: Context) {
        appDir = (context.getExternalFilesDir(null) ?: context.filesDir).also { it.mkdirs() }
        internalDir = context.filesDir
        cacheDir = context.cacheDir
        nativeLibDir = context.applicationInfo?.nativeLibraryDir?.let { File(it) }
        IsoSource.init(context)
        runCatching { com.dfdx047.bonfire.ds3.Ds3Runtime.primeBundledAot(context) }
    }

    fun gameDir(game: SoulsGame): File = File(appDir, "games/${game.dirName}")
    fun pcExeFile(game: SoulsGame): File {
        val dir = gameDir(game)
        val upper = File(dir, "DARKSOULS.exe")
        val lower = File(dir, "darksouls.exe")
        val dataUpper = File(dir, "DATA/DARKSOULS.exe")
        return when {
            upper.isFile -> upper
            lower.isFile -> lower
            dataUpper.isFile -> dataUpper
            else -> upper
        }
    }
    fun pcGameRootDir(game: SoulsGame): File = pcExeFile(game).parentFile ?: gameDir(game)
    fun pcIniFile(game: SoulsGame): File = File(pcGameRootDir(game), "DarkSouls.ini")
    fun xexFile(game: SoulsGame): File {
        val dir = gameDir(game)
        val upper = File(dir, "Default.xex")
        val lower = File(dir, "default.xex")
        return when {
            lower.isFile -> lower
            upper.isFile -> upper
            else -> lower
        }
    }
    fun userToml(game: SoulsGame): File = File(appDir, game.tomlName)
    fun userDataDir(game: SoulsGame): File = File(appDir, "user_data/${game.userDataName}")
    fun runtimeUserDataDir(game: SoulsGame): File = File(appDir, game.id)
    fun ds2DlcDir(): File = File(runtimeUserDataDir(SoulsGame.DS2), "dlc")
    fun ds2InstalledDlcDir(): File =
        File(runtimeUserDataDir(SoulsGame.DS2), "0000000000000000/${SoulsGame.DS2.titleIdHex}/00000002")
    fun legacyDs2DlcDir(): File = File(userDataDir(SoulsGame.DS2), "dlc")
    fun legacyDs2InstalledDlcDir(): File =
        File(userDataDir(SoulsGame.DS2), "0000000000000000/${SoulsGame.DS2.titleIdHex}/00000002")
    fun ptbrPackDir(game: SoulsGame): File = File(appDir, "mods/${game.id}/ptbr")
    fun lastRunLog(game: SoulsGame): File = File(logsDir, "${game.id}_last.log")

    val logsDir: File get() = File(appDir, "logs")
    val appLog: File get() = File(logsDir, "app.log")
    val audioDir: File get() = File(appDir, "audio")
    val driversDir: File get() = File(appDir, "drivers")
    val activeDriverDir: File get() = File(appDir, "driver")
    val controlsDir: File get() = File(internalDir, "controls")
    val controlsFile: File get() = File(controlsDir, "layout_souls_v1.json")
    val controlsMenuFile: File get() = File(controlsDir, "layout_souls_menu_v1.json")
    val controlsFullFile: File get() = File(controlsDir, "layout_souls_full_v1.json")
    val padsDir: File get() = File(controlsDir, "pads")
}
