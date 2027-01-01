// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.Achievements
import com.dfdx047.bonfire.data.AchievementsCatalog
import com.dfdx047.bonfire.data.AppLanguage
import com.dfdx047.bonfire.data.AppLog
import com.dfdx047.bonfire.data.ButtonBadge
import com.dfdx047.bonfire.data.ControlStyle
import com.dfdx047.bonfire.data.DarkMode
import com.dfdx047.bonfire.data.Directional
import com.dfdx047.bonfire.data.Ds2DlcInfo
import com.dfdx047.bonfire.data.ConfigWriter
import com.dfdx047.bonfire.data.GameConfig
import com.dfdx047.bonfire.data.GameFiles
import com.dfdx047.bonfire.data.GameInstallInfo
import com.dfdx047.bonfire.data.GameOrientation
import com.dfdx047.bonfire.data.LauncherAudio
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.LauncherSoundSlot
import com.dfdx047.bonfire.data.LogExporter
import com.dfdx047.bonfire.data.SaveManager
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.ThemeMode
import com.dfdx047.bonfire.data.TouchMode
import com.dfdx047.bonfire.drivers.DriverAsset
import com.dfdx047.bonfire.drivers.DriverRelease
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.DriverSource
import com.dfdx047.bonfire.drivers.InstalledDriver
import com.dfdx047.bonfire.drivers.TurnipSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BusyState(@StringRes val label: Int, val detail: String = "", val progress: Float? = null)
data class UiMessage(@StringRes val res: Int, val args: List<Any> = emptyList())

/** O que a tela do DS3 mostra de um trabalho em andamento. */
class Ds3JobState {
    /** "pkg", "prep" ou "aot"; null = nada em andamento. */
    var kind by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var progress by mutableStateOf<Float?>(null)
    var note by mutableStateOf<Pair<String, com.dfdx047.bonfire.ui.components.Level>?>(null)
    /** Sobe ao fim de cada trabalho, para a tela reler o que esta instalado. */
    var version by mutableStateOf(0)
    val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
}

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = LauncherPrefs(app)

    var selectedGame by mutableStateOf(prefs.selectedGame)
        private set

    var ds1Config by mutableStateOf(GameConfig.load(SoulsGame.DS1))
        private set
    var ds1PcConfig by mutableStateOf(GameConfig.load(SoulsGame.DS1_PC))
        private set
    var ds2Config by mutableStateOf(GameConfig.load(SoulsGame.DS2))
        private set
    var ds3GameConfig by mutableStateOf(GameConfig.load(SoulsGame.DS3))
        private set
    /** Configuracoes proprias do DS3 (Ds3Config: perfis, cena, upscaler, LOD, qualidade...). */
    var ds3Config by mutableStateOf(com.dfdx047.bonfire.ds3.Ds3Config.load())
        private set

    fun updateDs3(transform: (com.dfdx047.bonfire.ds3.Ds3Config) -> com.dfdx047.bonfire.ds3.Ds3Config) {
        val next = transform(ds3Config)
        if (next == ds3Config) return
        ds3Config = next
        configEdits++
        ConfigWriter.submit { next.save() }
    }

    /** Instalacao de .PKG, imagem do jogo e AOT: vive aqui para nao morrer quando o usuario troca de aba. */
    val ds3Job = Ds3JobState()

    fun runDs3Job(kind: String, work: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
        if (ds3Job.kind != null) return
        ds3Job.kind = kind
        ds3Job.note = null
        ds3Job.progress = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                work()
            } catch (e: Exception) {
                AppLog.e("ds3", "Falha em $kind", e)
                withContext(Dispatchers.Main) {
                    ds3Job.note = (e.message ?: e.javaClass.simpleName) to com.dfdx047.bonfire.ui.components.Level.ERROR
                }
            } finally {
                withContext(Dispatchers.Main) {
                    ds3Job.kind = null
                    ds3Job.progress = null
                    ds3Job.status = null
                    ds3Job.version++
                }
                refreshInstalls()
            }
        }
    }

    fun postDs3Progress(status: String?, progress: Float?) {
        if (progressDue()) viewModelScope.launch(Dispatchers.Main) {
            ds3Job.status = status
            ds3Job.progress = progress
        }
    }

    fun reloadDs3() {
        viewModelScope.launch(Dispatchers.IO) {
            val fresh = com.dfdx047.bonfire.ds3.Ds3Config.load()
            withContext(Dispatchers.Main) { ds3Config = fresh }
        }
    }

    val config: GameConfig
        get() = when (selectedGame) {
            SoulsGame.DS1 -> ds1Config
            SoulsGame.DS1_PC -> ds1PcConfig
            SoulsGame.DS2 -> ds2Config
            SoulsGame.DS3 -> ds3GameConfig
        }

    var installs by mutableStateOf<Map<SoulsGame, GameInstallInfo>>(emptyMap())
        private set

    var ds2Dlc by mutableStateOf(GameFiles.inspectDs2Dlc())
        private set

    var ptbrPacks by mutableStateOf<Map<SoulsGame, com.dfdx047.bonfire.data.PtbrPackInfo>>(emptyMap())
        private set

    var saveCounts by mutableStateOf<Map<SoulsGame, Int>>(emptyMap())
        private set

    var achievements by mutableStateOf<Map<SoulsGame, AchievementsCatalog>>(emptyMap())
        private set

    var updateInfo by mutableStateOf<com.dfdx047.bonfire.data.AppUpdateInfo?>(null)
        private set
    var updateDialogVisible by mutableStateOf(false)
        private set
    var checkingUpdate by mutableStateOf(false)
        private set
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    var downloadedUpdateApk by mutableStateOf<java.io.File?>(null)
        private set
    private var autoUpdateChecked = false

    // Modo automatico controle/toque na launcher: ativa ao receber input de controle e oculta ao tocar na tela
    var gamepadMode by mutableStateOf(hasConnectedGamepad())
        private set

    private val _gamepadEvents = MutableSharedFlow<GamepadAction>(extraBufferCapacity = 12)
    val gamepadEvents = _gamepadEvents.asSharedFlow()

    @JvmName("applyGamepadMode")
    fun setGamepadMode(active: Boolean) {
        if (gamepadMode != active) gamepadMode = active
    }

    fun emitGamepad(action: GamepadAction) {
        setGamepadMode(true)
        _gamepadEvents.tryEmit(action)
    }

    // Preferencias da launcher
    var themeMode by mutableStateOf(prefs.themeMode)
        private set
    var darkMode by mutableStateOf(prefs.darkMode)
        private set
    var appLanguage by mutableStateOf(readCurrentLanguage())
        private set
    var gameOrientation by mutableStateOf(prefs.gameOrientation)
        private set
    var touchMode by mutableStateOf(prefs.touchMode)
        private set
    var directional by mutableStateOf(prefs.directional)
        private set
    var controlStyle by mutableStateOf(prefs.controlStyle)
        private set
    var buttonBadge by mutableStateOf(prefs.buttonBadge)
        private set
    var touchOpacity by mutableFloatStateOf(prefs.touchOpacity)
        private set
    var touchScale by mutableFloatStateOf(prefs.touchScale)
        private set
    var touchCameraDelta by mutableStateOf(prefs.touchCameraDelta)
        private set
    var touchCameraSensitivity by mutableFloatStateOf(prefs.touchCameraSensitivity)
        private set
    var touchHaptics by mutableStateOf(prefs.touchHaptics)
        private set
    var pauseOnMenus by mutableStateOf(prefs.pauseOnMenus)
        private set
    var hideOverlayButtons by mutableStateOf(prefs.hideOverlayButtons)
        private set
    var touchAutoSwitch by mutableStateOf(prefs.touchAutoSwitch)
        private set

    // Audio da launcher (musica ambiente + efeitos sonoros)
    var launcherMusicEnabled by mutableStateOf(prefs.launcherMusicEnabled)
        private set
    var launcherMusicVolume by mutableFloatStateOf(prefs.launcherMusicVolume)
        private set
    var launcherSfxEnabled by mutableStateOf(prefs.launcherSfxEnabled)
        private set
    var launcherSfxVolume by mutableFloatStateOf(prefs.launcherSfxVolume)
        private set
    var customSounds by mutableStateOf<Map<LauncherSoundSlot, String?>>(emptyMap())
        private set

    // Drivers
    var socName by mutableStateOf(DriverRepository.socName())
        private set
    var gpuName by mutableStateOf("")
        private set
    var turnipGpu by mutableStateOf(TurnipSupport.detect())
        private set
    var isAdreno by mutableStateOf(DriverRepository.isAdreno())
        private set
    var isXclipse by mutableStateOf(false)
        private set
    var isMali by mutableStateOf(false)
        private set
    var installedDrivers by mutableStateOf<List<InstalledDriver>>(emptyList())
        private set
    var activeDriver by mutableStateOf<String?>(null)
        private set
    var driverSources by mutableStateOf<List<DriverSource>>(emptyList())
        private set
    var driverSource by mutableStateOf(DriverRepository.TURNIP_SOURCES.first())
        private set
    var driverReleases by mutableStateOf<List<DriverRelease>>(emptyList())
        private set
    var driverReleasesLoading by mutableStateOf(false)
        private set
    var driverReleasesError by mutableStateOf(false)
        private set

    var busy by mutableStateOf<BusyState?>(null)
        private set
    var message by mutableStateOf<UiMessage?>(null)
    var alertDialog by mutableStateOf<Pair<String, String>?>(null)
        private set

    fun dismissAlertDialog() {
        alertDialog = null
    }

    @Volatile private var lastProgressMs = 0L

    /** As copias avisam a cada leitura (milhares por segundo); a tela so precisa de alguns avisos por segundo. */
    private fun progressDue(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastProgressMs < 100) return false
        lastProgressMs = now
        return true
    }

    private fun postProgress(state: BusyState) {
        if (progressDue()) viewModelScope.launch(Dispatchers.Main) { busy = state }
    }

    private fun handleImportSuccess(ctx: Context, game: SoulsGame, info: GameInstallInfo) {
        installs = installs + (game to info)
        when {
            info.otherRevision -> {
                alertDialog = ctx.getString(R.string.games_dialog_other_revision_title) to
                    ctx.getString(R.string.games_dialog_other_revision_body, game.displayName, info.xexMediaId ?: "?", game.supportedMediaIdHex ?: "?")
            }
            info.versionMismatch -> {
                val body = if (game.isPc) {
                    ctx.getString(R.string.games_status_version_mismatch_pc, info.xexSha1Short ?: "?")
                } else {
                    ctx.getString(R.string.games_dialog_version_warn_body, game.displayName, info.xexSha1Short ?: "?")
                }
                alertDialog = ctx.getString(R.string.games_dialog_version_warn_title) to body
            }
            info.status != com.dfdx047.bonfire.data.InstallStatus.READY -> {
                alertDialog = ctx.getString(R.string.games_dialog_import_err_title) to
                    ctx.getString(R.string.games_status_partial)
            }
            else -> {
                message = UiMessage(R.string.games_import_ok, listOf(game.displayName))
            }
        }
    }

    private fun handleImportFailure(ctx: Context, detail: String) {
        alertDialog = ctx.getString(R.string.games_dialog_import_err_title) to detail
    }

    init {
        LauncherAudio.init(app)
        refreshCustomSounds()
        refreshInstalls()
        refreshSaves()
        refreshDrivers()
        refreshAchievements()
    }

    fun selectGame(game: SoulsGame) {
        if (selectedGame == game) return
        selectedGame = game
        prefs.selectedGame = game
        LauncherAudio.playGameSwitch(getApplication())
    }

    /** [g] e lido na chamada: uma importacao termina minutos depois, com outro jogo ja escolhido na tela. */
    fun updateConfig(g: SoulsGame = selectedGame, transform: (GameConfig) -> GameConfig) {
        val next = transform(
            when (g) {
                SoulsGame.DS1 -> ds1Config
                SoulsGame.DS1_PC -> ds1PcConfig
                SoulsGame.DS2 -> ds2Config
                SoulsGame.DS3 -> ds3GameConfig
            },
        )
        when (g) {
            SoulsGame.DS1 -> ds1Config = next
            SoulsGame.DS1_PC -> ds1PcConfig = next
            SoulsGame.DS2 -> ds2Config = next
            SoulsGame.DS3 -> ds3GameConfig = next
        }
        configEdits++
        ConfigWriter.submit { GameConfig.save(g, next) }
    }

    /** Mudancas feitas aqui: uma releitura pedida antes de uma delas nao pode desfaze-la. */
    private var configEdits = 0

    fun showMessage(@androidx.annotation.StringRes res: Int, vararg args: Any) {
        message = UiMessage(res, args.toList())
    }

    /**
     * Rele a configuracao dos quatro jogos: o menu dentro do jogo grava do processo dele, e o launcher, com a copia
     * antiga na memoria, apagava essas mudancas na primeira opcao que o usuario mexesse aqui (X1).
     */
    fun reloadConfigs() {
        val edits = configEdits
        ConfigWriter.submit {
            val fresh = SoulsGame.entries.associateWith { GameConfig.load(it) }
            val freshDs3 = com.dfdx047.bonfire.ds3.Ds3Config.load()
            viewModelScope.launch(Dispatchers.Main) {
                if (edits != configEdits) return@launch
                ds1Config = fresh.getValue(SoulsGame.DS1)
                ds1PcConfig = fresh.getValue(SoulsGame.DS1_PC)
                ds2Config = fresh.getValue(SoulsGame.DS2)
                ds3GameConfig = fresh.getValue(SoulsGame.DS3)
                ds3Config = freshDs3
            }
        }
    }

    fun refreshInstalls() {
        viewModelScope.launch(Dispatchers.IO) {
            val map = mapOf(
                SoulsGame.DS1 to GameFiles.inspect(SoulsGame.DS1),
                SoulsGame.DS1_PC to GameFiles.inspect(SoulsGame.DS1_PC),
                SoulsGame.DS2 to GameFiles.inspect(SoulsGame.DS2),
                SoulsGame.DS3 to GameFiles.inspect(SoulsGame.DS3),
            )
            val dlc = GameFiles.inspectDs2Dlc()
            val packs = mapOf(
                SoulsGame.DS1 to GameFiles.inspectPtbrPack(SoulsGame.DS1),
                SoulsGame.DS1_PC to GameFiles.inspectPtbrPack(SoulsGame.DS1_PC),
                SoulsGame.DS2 to GameFiles.inspectPtbrPack(SoulsGame.DS2),
            )
            withContext(Dispatchers.Main) {
                installs = map
                ds2Dlc = dlc
                ptbrPacks = packs
            }
        }
    }

    fun refreshSaves() {
        viewModelScope.launch(Dispatchers.IO) {
            val map = mapOf(
                SoulsGame.DS1 to SaveManager.saveFiles(SoulsGame.DS1).size,
                SoulsGame.DS1_PC to SaveManager.saveFiles(SoulsGame.DS1_PC).size,
                SoulsGame.DS2 to SaveManager.saveFiles(SoulsGame.DS2).size,
                SoulsGame.DS3 to SaveManager.saveFiles(SoulsGame.DS3).size,
            )
            withContext(Dispatchers.Main) { saveCounts = map }
        }
    }

    fun refreshAchievements() {
        viewModelScope.launch(Dispatchers.IO) {
            val map = mapOf(
                SoulsGame.DS1 to Achievements.load(SoulsGame.DS1),
                SoulsGame.DS2 to Achievements.load(SoulsGame.DS2),
                SoulsGame.DS3 to Achievements.load(SoulsGame.DS3),
            )
            withContext(Dispatchers.Main) { achievements = map }
        }
    }

    fun importPcZip(ctx: Context, uri: Uri) {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { busy = BusyState(R.string.games_busy_importing, game.displayName) }
            try {
                val info = GameFiles.importPcZip(ctx, game, uri) { detail, prog ->
                    postProgress(BusyState(R.string.games_busy_importing, detail, prog))
                }
                withContext(Dispatchers.Main) {
                    handleImportSuccess(ctx, game, info)
                }
            } catch (t: Throwable) {
                AppLog.e("import", "Falha ao importar ZIP PC", t)
                withContext(Dispatchers.Main) {
                    handleImportFailure(ctx, t.message ?: "Erro")
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun importIso(ctx: Context, uri: Uri) {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { busy = BusyState(R.string.games_busy_importing, game.displayName) }
            try {
                val info = GameFiles.importIso(ctx, game, uri) { detail, prog ->
                    postProgress(BusyState(R.string.games_busy_importing, detail, prog))
                }
                withContext(Dispatchers.Main) {
                    handleImportSuccess(ctx, game, info)
                }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao importar ISO (${game.id})", e)
                withContext(Dispatchers.Main) {
                    handleImportFailure(ctx, e.message ?: "erro")
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun importFolder(ctx: Context, treeUri: Uri) {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { busy = BusyState(R.string.games_busy_importing, game.displayName) }
            try {
                val info = GameFiles.importFolder(ctx, game, treeUri) { detail, prog ->
                    postProgress(BusyState(R.string.games_busy_importing, detail, prog))
                }
                withContext(Dispatchers.Main) {
                    handleImportSuccess(ctx, game, info)
                }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao importar pasta (${game.id})", e)
                withContext(Dispatchers.Main) {
                    handleImportFailure(ctx, e.message ?: "erro")
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun importDs2Dlc(ctx: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                busy = BusyState(R.string.games_busy_importing, "Dark Souls II (Disco 2 / DLC)")
            }
            try {
                val dlc = GameFiles.importDs2Dlc(ctx, uri) { detail, prog ->
                    postProgress(BusyState(R.string.games_busy_importing, detail, prog))
                }
                withContext(Dispatchers.Main) {
                    ds2Dlc = dlc
                    message = UiMessage(R.string.games_ds2_dlc_import_ok, listOf(dlc.packageCount))
                }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao importar Disco 2 / DLC (ds2)", e)
                withContext(Dispatchers.Main) {
                    handleImportFailure(ctx, e.message ?: "erro")
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun importPtbrPackZip(ctx: Context, uri: Uri) {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                busy = BusyState(R.string.games_busy_importing, "${game.displayName} (PT-BR)")
            }
            try {
                val pack = GameFiles.importPtbrPackZip(ctx, game, uri) { detail, prog ->
                    postProgress(BusyState(R.string.games_busy_importing, detail, prog))
                }
                withContext(Dispatchers.Main) {
                    ptbrPacks = ptbrPacks + (game to pack)
                    if (pack.installed) updateConfig(game) { it.copy(ptbrPackEnabled = true) }
                    message = UiMessage(
                        if (pack.wholeArchives) R.string.games_ptbr_import_ok_filtered else R.string.games_ptbr_import_ok,
                        listOf(pack.fileCount),
                    )
                }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao importar pacote PT-BR ZIP (${game.id})", e)
                withContext(Dispatchers.Main) {
                    handleImportFailure(ctx, e.message ?: "erro")
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun importPtbrPackFolder(ctx: Context, treeUri: Uri) {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                busy = BusyState(R.string.games_busy_importing, "${game.displayName} (PT-BR)")
            }
            try {
                val pack = GameFiles.importPtbrPackFolder(ctx, game, treeUri) { detail, prog ->
                    postProgress(BusyState(R.string.games_busy_importing, detail, prog))
                }
                withContext(Dispatchers.Main) {
                    ptbrPacks = ptbrPacks + (game to pack)
                    if (pack.installed) updateConfig(game) { it.copy(ptbrPackEnabled = true) }
                    message = UiMessage(
                        if (pack.wholeArchives) R.string.games_ptbr_import_ok_filtered else R.string.games_ptbr_import_ok,
                        listOf(pack.fileCount),
                    )
                }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao importar pacote PT-BR pasta (${game.id})", e)
                withContext(Dispatchers.Main) {
                    handleImportFailure(ctx, e.message ?: "erro")
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun clearPtbrPack() {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            GameFiles.clearPtbrPack(game)
            val pack = GameFiles.inspectPtbrPack(game)
            withContext(Dispatchers.Main) {
                ptbrPacks = ptbrPacks + (game to pack)
                updateConfig(game) { it.copy(ptbrPackEnabled = false) }
                message = UiMessage(R.string.games_ptbr_cleared)
            }
        }
    }

    fun verifyCurrentGame() {
        val game = selectedGame
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { busy = BusyState(R.string.games_busy_verifying, game.displayName) }
            try {
                val info = GameFiles.inspect(game)
                val dlc = GameFiles.inspectDs2Dlc()
                withContext(Dispatchers.Main) {
                    installs = installs + (game to info)
                    ds2Dlc = dlc
                    message = UiMessage(if (info.ready) R.string.games_verified_ok else R.string.games_verified_missing)
                }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao conferir ${game.id}", e)
                withContext(Dispatchers.Main) { handleImportFailure(getApplication(), e.message ?: e.javaClass.simpleName) }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun clearCurrentGameFiles() {
        val game = selectedGame
        if (busy != null) return
        busy = BusyState(R.string.games_busy_clearing, game.displayName)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                GameFiles.clearFiles(game)
                val info = GameFiles.inspect(game)
                withContext(Dispatchers.Main) { installs = installs + (game to info) }
            } catch (e: Exception) {
                AppLog.e("import", "Falha ao apagar os arquivos de ${game.id}", e)
                withContext(Dispatchers.Main) { message = UiMessage(R.string.games_clear_failed, listOf(e.message ?: e.javaClass.simpleName)) }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    // Drivers
    fun refreshDrivers() {
        viewModelScope.launch(Dispatchers.IO) {
            val gpu = DriverRepository.gpuName(probe = true)
            val adreno = DriverRepository.isAdreno()
            val xclipse = DriverRepository.isXclipse(probe = false)
            val mali = DriverRepository.isMali(probe = false)
            val sources = DriverRepository.sourcesForDevice()
            val list = DriverRepository.listInstalled()
            val active = DriverRepository.activeDriverName()
            val tGpu = TurnipSupport.detect()
            withContext(Dispatchers.Main) {
                gpuName = gpu
                isAdreno = adreno
                isXclipse = xclipse
                isMali = mali
                turnipGpu = tGpu
                driverSources = sources
                if (sources.isNotEmpty() && driverSource !in sources) {
                    driverSource = sources.first()
                }
                installedDrivers = list
                activeDriver = active
            }
        }
    }

    fun loadDriverReleases(source: DriverSource) {
        driverSource = source
        driverReleasesLoading = true
        driverReleasesError = false
        driverReleases = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val releases = DriverRepository.fetchReleases(source)
                withContext(Dispatchers.Main) {
                    if (driverSource != source) return@withContext // o usuario ja escolheu outra fonte
                    driverReleases = releases
                    driverReleasesLoading = false
                }
            } catch (e: Exception) {
                AppLog.w("drivers", "Falha ao listar releases de ${source.label}", e)
                withContext(Dispatchers.Main) {
                    if (driverSource != source) return@withContext
                    driverReleasesLoading = false
                    driverReleasesError = true
                }
            }
        }
    }

    fun downloadDriver(asset: DriverAsset) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { busy = BusyState(R.string.drivers_download, asset.name) }
            try {
                val installed = DriverRepository.download(asset) { done, total ->
                    val p = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                    postProgress(BusyState(R.string.drivers_download, asset.name, p))
                }
                val list = DriverRepository.listInstalled()
                withContext(Dispatchers.Main) {
                    installedDrivers = list
                    message = UiMessage(R.string.drivers_installed_msg, listOf(installed.name))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    message = UiMessage(R.string.drivers_error_msg, listOf(e.message ?: "erro"))
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun importDriver(ctx: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val name = queryDisplayName(ctx, uri) ?: "driver.zip"
            withContext(Dispatchers.Main) { busy = BusyState(R.string.drivers_import, name) }
            try {
                val installed = DriverRepository.importUri(ctx, uri, name)
                val list = DriverRepository.listInstalled()
                withContext(Dispatchers.Main) {
                    installedDrivers = list
                    message = UiMessage(R.string.drivers_installed_msg, listOf(installed.name))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    message = UiMessage(R.string.drivers_error_msg, listOf(e.message ?: "erro"))
                }
            } finally {
                withContext(Dispatchers.Main) { busy = null }
            }
        }
    }

    fun activateDriver(d: InstalledDriver) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                DriverRepository.activate(d, getApplication())
                withContext(Dispatchers.Main) {
                    activeDriver = d.dir.name
                    message = UiMessage(R.string.drivers_activated_msg, listOf(d.name))
                }
            } catch (e: Exception) {
                AppLog.w("drivers", "Driver incompatível: ${d.name}", e)
                withContext(Dispatchers.Main) {
                    message = UiMessage(R.string.drivers_error_msg, listOf(e.message ?: "incompatível"))
                }
            }
        }
    }

    fun useSystemDriver() {
        viewModelScope.launch(Dispatchers.IO) {
            DriverRepository.useSystem(getApplication())
            withContext(Dispatchers.Main) {
                activeDriver = null
                message = UiMessage(R.string.drivers_system_msg)
            }
        }
    }

    fun deleteDriver(d: InstalledDriver) {
        viewModelScope.launch(Dispatchers.IO) {
            DriverRepository.delete(d, getApplication())
            val list = DriverRepository.listInstalled()
            val active = DriverRepository.activeDriverName()
            withContext(Dispatchers.Main) {
                installedDrivers = list
                activeDriver = active
            }
        }
    }

    fun checkDriverFallback() {
        viewModelScope.launch(Dispatchers.IO) {
            val failedReason = DriverRepository.consumeFailedMarker() ?: return@launch
            val active = DriverRepository.activeDriverName()
            withContext(Dispatchers.Main) {
                activeDriver = active
                message = UiMessage(R.string.drivers_error_msg, listOf(failedReason))
            }
        }
    }

    // Saves & Logs
    private fun saveTask(work: suspend () -> UiMessage) {
        if (busy != null || savesBusy) return
        savesBusy = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                work()
            } catch (e: Exception) {
                AppLog.i("saves", "Falha: $e")
                UiMessage(R.string.saves_error, listOf(e.message ?: e.javaClass.simpleName))
            }
            withContext(Dispatchers.Main) { savesBusy = false; message = result; savesVersion++ }
            refreshSaves()
        }
    }

    var savesBusy by mutableStateOf(false)
        private set
    /** Sobe a cada mudanca nos saves ou na pasta deles, para a tela reler a lista. */
    var savesVersion by mutableStateOf(0)
        private set

    fun exportSaves(ctx: Context, game: SoulsGame, dstUri: Uri) = saveTask {
        SaveManager.exportTo(ctx, game, dstUri)
        UiMessage(R.string.saves_exported)
    }

    fun exportSavesToFolder(ctx: Context, game: SoulsGame) = saveTask {
        UiMessage(R.string.saves_exported_as, listOf(SaveManager.exportToFolder(ctx, game)))
    }

    fun restoreSaves(ctx: Context, game: SoulsGame, srcUri: Uri) = saveTask {
        if (gameRunning(ctx)) UiMessage(R.string.saves_game_open)
        else UiMessage(R.string.saves_restored, listOf(SaveManager.restoreFrom(ctx, game, srcUri)))
    }

    fun setSaveFolder(ctx: Context, game: SoulsGame, tree: Uri?) = saveTask {
        SaveManager.setFolder(ctx, game, tree)
        UiMessage(if (tree == null) R.string.saves_folder_cleared else R.string.saves_folder_set)
    }

    fun autoExportSaves(ctx: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(2000) // o processo do jogo ainda pode estar fechando os arquivos
            var any = false
            for (g in SoulsGame.entries) {
                any = runCatching { SaveManager.autoExport(ctx, g) }
                    .onFailure { AppLog.i("saves", "Copia automatica de ${g.id}: $it") }.getOrDefault(false) || any
            }
            if (any) withContext(Dispatchers.Main) { savesVersion++ }
        }
    }

    /** Os jogos rodam nos processos :game e :ds3; trocar um save com o jogo aberto seria desfeito por ele. */
    private fun gameRunning(ctx: Context): Boolean =
        ctx.getSystemService(android.app.ActivityManager::class.java)?.runningAppProcesses.orEmpty()
            .any { it.processName.endsWith(":game") || it.processName.endsWith(":ds3") }

    /** Sem navegador instalado o startActivity derruba a launcher. */
    fun openLink(ctx: Context, url: String) {
        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { message = UiMessage(R.string.no_app_for_link, listOf(url)) }
    }

    fun shareLogs(ctx: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                LogExporter.share(ctx)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    message = UiMessage(R.string.logs_error, listOf(e.message ?: "erro"))
                }
            }
        }
    }

    fun saveLogsTo(ctx: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                LogExporter.saveToUri(ctx, uri)
                withContext(Dispatchers.Main) { message = UiMessage(R.string.logs_saved) }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    message = UiMessage(R.string.logs_error, listOf(e.message ?: "erro"))
                }
            }
        }
    }

    // Setters de preferencias
    @JvmName("applyTheme") fun setTheme(v: ThemeMode) { themeMode = v; prefs.themeMode = v }
    @JvmName("applyDark") fun setDark(v: DarkMode) { darkMode = v; prefs.darkMode = v }
    @JvmName("applyGameOrientation") fun setGameOrientation(v: GameOrientation) { gameOrientation = v; prefs.gameOrientation = v }
    @JvmName("applyTouchMode") fun setTouchMode(v: TouchMode) { touchMode = v; prefs.touchMode = v }
    @JvmName("applyDirectional") fun setDirectional(v: Directional) { directional = v; prefs.directional = v }
    @JvmName("applyControlStyle") fun setControlStyle(v: ControlStyle) { controlStyle = v; prefs.controlStyle = v }
    @JvmName("applyButtonBadge") fun setButtonBadge(v: ButtonBadge) { buttonBadge = v; prefs.buttonBadge = v }
    @JvmName("applyTouchOpacity") fun setTouchOpacity(v: Float) { touchOpacity = v; prefs.touchOpacity = v }
    @JvmName("applyTouchScale") fun setTouchScale(v: Float) { touchScale = v; prefs.touchScale = v }
    @JvmName("applyTouchCameraDelta") fun setTouchCameraDelta(v: Boolean) { touchCameraDelta = v; prefs.touchCameraDelta = v }
    @JvmName("applyTouchCameraSensitivity") fun setTouchCameraSensitivity(v: Float) { touchCameraSensitivity = v; prefs.touchCameraSensitivity = v }
    @JvmName("applyTouchHaptics") fun setTouchHaptics(v: Boolean) { touchHaptics = v; prefs.touchHaptics = v }
    @JvmName("applyPauseOnMenus") fun setPauseOnMenus(v: Boolean) { pauseOnMenus = v; prefs.pauseOnMenus = v }
    @JvmName("applyHideOverlayButtons") fun setHideOverlayButtons(v: Boolean) { hideOverlayButtons = v; prefs.hideOverlayButtons = v }
    @JvmName("applyTouchAutoSwitch") fun setTouchAutoSwitch(v: Boolean) { touchAutoSwitch = v; prefs.touchAutoSwitch = v }

    @JvmName("applyLauncherMusicEnabled")
    fun setLauncherMusicEnabled(v: Boolean) {
        launcherMusicEnabled = v
        prefs.launcherMusicEnabled = v
        LauncherAudio.onSettingsChanged(getApplication())
    }

    @JvmName("applyLauncherMusicVolume")
    fun setLauncherMusicVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        launcherMusicVolume = clamped
        prefs.launcherMusicVolume = clamped
        LauncherAudio.onSettingsChanged(getApplication())
    }

    @JvmName("applyLauncherSfxEnabled")
    fun setLauncherSfxEnabled(v: Boolean) {
        launcherSfxEnabled = v
        prefs.launcherSfxEnabled = v
    }

    @JvmName("applyLauncherSfxVolume")
    fun setLauncherSfxVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        launcherSfxVolume = clamped
        prefs.launcherSfxVolume = clamped
    }

    fun refreshCustomSounds() {
        customSounds = LauncherSoundSlot.entries.associateWith { LauncherAudio.customDisplayName(it) }
    }

    fun importLauncherSound(ctx: Context, slot: LauncherSoundSlot, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val name = LauncherAudio.importCustomSound(ctx, slot, uri)
                withContext(Dispatchers.Main) {
                    refreshCustomSounds()
                    message = UiMessage(R.string.launcher_audio_import_ok, listOf(name))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    message = UiMessage(R.string.launcher_audio_import_err, listOf(e.message ?: "erro"))
                }
            }
        }
    }

    fun resetLauncherSound(ctx: Context, slot: LauncherSoundSlot) {
        LauncherAudio.resetCustomSound(ctx, slot)
        refreshCustomSounds()
        message = UiMessage(R.string.launcher_audio_reset_ok)
    }

    fun previewLauncherSound(ctx: Context, slot: LauncherSoundSlot) {
        when (slot) {
            LauncherSoundSlot.THEME -> {
                if (!launcherMusicEnabled) {
                    setLauncherMusicEnabled(true)
                } else {
                    LauncherAudio.onSettingsChanged(ctx)
                }
            }
            LauncherSoundSlot.GAME_SWITCH -> LauncherAudio.playGameSwitch(ctx, forcePreview = true)
            LauncherSoundSlot.ENTER_GAME -> LauncherAudio.playEnterGame(ctx, fadeOutMusic = false, forcePreview = true)
        }
    }

    fun setLanguage(lang: AppLanguage) {
        appLanguage = lang
        val list = if (lang.tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
        else LocaleListCompat.forLanguageTags(lang.tag)
        AppCompatDelegate.setApplicationLocales(list)
    }

    private fun readCurrentLanguage(): AppLanguage {
        val tag = AppCompatDelegate.getApplicationLocales()[0]?.language ?: return AppLanguage.SYSTEM
        return when (tag) {
            "pt" -> AppLanguage.PORTUGUESE
            "en" -> AppLanguage.ENGLISH
            "es" -> AppLanguage.SPANISH
            else -> AppLanguage.SYSTEM
        }
    }

    fun checkForUpdates(
        manual: Boolean = false,
        simulatedCurrentVersion: String? = null,
        simulatedCurrentVersionCode: Int? = null,
    ) {
        if (checkingUpdate || updateProgress != null) return
        if (!manual && simulatedCurrentVersion == null && autoUpdateChecked) return
        autoUpdateChecked = true
        checkingUpdate = true
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching {
                    com.dfdx047.bonfire.data.AppUpdater.checkLatest(
                        currentVersion = simulatedCurrentVersion ?: com.dfdx047.bonfire.BuildConfig.VERSION_NAME,
                        currentVersionCode = simulatedCurrentVersionCode ?: com.dfdx047.bonfire.BuildConfig.VERSION_CODE,
                    )
                }.getOrNull()
            }
            checkingUpdate = false
            if (info == null) {
                if (manual) message = UiMessage(R.string.update_check_failed)
                return@launch
            }
            if (updateInfo?.tag != info.tag) downloadedUpdateApk = null // o APK baixado era de outra versao
            updateInfo = info
            if (info.isNewer) {
                com.dfdx047.bonfire.data.UpdateNotifier.notifyUpdateAvailable(
                    getApplication(),
                    info,
                    force = simulatedCurrentVersion != null,
                )
            }
            if (info.isNewer || manual) {
                updateDialogVisible = true
            }
        }
    }

    fun openUpdateFromNotification() {
        val info = updateInfo
        if (info != null) {
            updateDialogVisible = true
        } else {
            checkForUpdates(manual = true)
        }
    }

    fun dismissUpdateDialog() {
        if (updateProgress != null) return
        updateDialogVisible = false
        com.dfdx047.bonfire.data.UpdateNotifier.cancelUpdateNotification(getApplication())
    }

    fun downloadAndInstallUpdate(ctx: Context) {
        val info = updateInfo ?: return
        val existing = downloadedUpdateApk
        if (existing != null && existing.isFile) {
            val started = com.dfdx047.bonfire.data.AppUpdater.launchInstaller(ctx, existing)
            if (!started) message = UiMessage(R.string.update_permission_needed)
            return
        }
        if (updateProgress != null) return
        updateProgress = 0f
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    com.dfdx047.bonfire.data.AppUpdater.downloadApk(ctx, info) { done, total ->
                        val p = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        if (progressDue()) viewModelScope.launch(Dispatchers.Main) { updateProgress = p }
                    }
                }
            }
            updateProgress = null
            res.onSuccess { apk ->
                downloadedUpdateApk = apk
                val started = com.dfdx047.bonfire.data.AppUpdater.launchInstaller(ctx, apk)
                if (!started) message = UiMessage(R.string.update_permission_needed)
            }.onFailure { err ->
                message = UiMessage(R.string.update_download_failed, listOf(err.message ?: err.javaClass.simpleName))
            }
        }
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
