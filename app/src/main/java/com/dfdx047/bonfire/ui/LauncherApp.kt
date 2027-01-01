// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

@file:OptIn(ExperimentalMaterial3Api::class)

package com.dfdx047.bonfire.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.BuildConfig
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.drivers.MinimumGpu
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.ui.screens.AboutScreen
import com.dfdx047.bonfire.ui.screens.AchievementsScreen
import com.dfdx047.bonfire.ui.screens.BonfireScreen
import com.dfdx047.bonfire.ui.screens.ControlsScreen
import com.dfdx047.bonfire.ui.screens.DebugScreen
import com.dfdx047.bonfire.ui.screens.DriversScreen
import com.dfdx047.bonfire.ui.screens.GamesScreen
import com.dfdx047.bonfire.ui.screens.MoreScreen
import com.dfdx047.bonfire.ui.screens.PerformanceScreen
import com.dfdx047.bonfire.ui.screens.SavesScreen
import com.dfdx047.bonfire.ui.screens.SystemScreen

enum class SettingsTab(@StringRes val title: Int, val icon: ImageVector, val main: Boolean = true) {
    GAMES(R.string.tab_games, Icons.Filled.Album),
    GRAPHICS(R.string.tab_graphics, Icons.Filled.Tune),
    CONTROLS(R.string.tab_controls, Icons.Filled.Gamepad),
    DRIVERS(R.string.tab_drivers, Icons.Filled.Memory),
    MORE(R.string.tab_more, Icons.Filled.MoreHoriz),
    SAVES(R.string.saves_card, Icons.Filled.Save, main = false),
    SYSTEM(R.string.tab_system, Icons.Filled.Settings, main = false),
    DEBUG(R.string.tab_debug, Icons.Filled.BugReport, main = false),
    ABOUT(R.string.tab_about, Icons.Filled.Info, main = false),
}

private enum class LauncherRoute { HOME, SETTINGS, ACHIEVEMENTS }

@Composable
fun LauncherApp(
    vm: LauncherViewModel,
    onHomeStateChanged: (Boolean) -> Unit = {},
    onLaunchGame: ((SoulsGame) -> Unit)? = null,
    onExitApp: () -> Unit,
) {
    var route by rememberSaveable { mutableStateOf(LauncherRoute.HOME) }
    var tab by rememberSaveable { mutableStateOf(SettingsTab.GRAPHICS) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var showNotImported by remember { mutableStateOf(false) }
    var showNativeWip by remember { mutableStateOf(false) }
    var showVersionWarn by remember { mutableStateOf(false) }
    var showGpuWarn by remember { mutableStateOf(false) }
    var gpuWarnAccepted by rememberSaveable { mutableStateOf(false) }
    var ds3WarnAccepted by rememberSaveable { mutableStateOf(false) }

    val anyDialogOpen = showExitConfirm || showNotImported || showNativeWip || showVersionWarn || showGpuWarn ||
        vm.alertDialog != null || vm.updateDialogVisible
    LaunchedEffect(route, anyDialogOpen) {
        onHomeStateChanged(route == LauncherRoute.HOME && !anyDialogOpen)
    }
    LaunchedEffect(Unit) {
        vm.checkForUpdates(manual = false)
    }

    // Com a tela apagada o Android congela o processo e uma copia de dezenas de GB para no meio
    val view = androidx.compose.ui.platform.LocalView.current
    val working = vm.busy != null || vm.savesBusy || vm.ds3Job.kind != null || vm.updateProgress != null
    LaunchedEffect(view, working) { view.keepScreenOn = working }

    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                vm.checkDriverFallback()
                vm.refreshDrivers()
                vm.refreshAchievements()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(vm.message) {
        val m = vm.message ?: return@LaunchedEffect
        snackbar.showSnackbar(context.getString(m.res, *m.args.toTypedArray()))
        vm.message = null
    }

    // Navegacao de controle nas telas de configuracoes (LB/RB abas, X alterna jogo, B volta) e dialogos
    LaunchedEffect(vm.gamepadEvents, route, tab, anyDialogOpen) {
        vm.gamepadEvents.collect { action ->
            if (anyDialogOpen) {
                if (action == GamepadAction.BACK) {
                    showExitConfirm = false
                    showNotImported = false
                    showNativeWip = false
                    showVersionWarn = false
                    showGpuWarn = false
                    vm.dismissAlertDialog()
                }
                return@collect
            }
            if (route == LauncherRoute.SETTINGS) {
                val mains = SettingsTab.entries.filter { it.main }
                val curMain = if (tab.main) tab else SettingsTab.MORE
                val idx = mains.indexOf(curMain).coerceAtLeast(0)
                when (action) {
                    GamepadAction.L1 -> tab = mains[(idx - 1 + mains.size) % mains.size]
                    GamepadAction.R1 -> tab = mains[(idx + 1) % mains.size]
                    GamepadAction.X -> vm.selectGame(
                        when (vm.selectedGame) {
                            SoulsGame.DS1, SoulsGame.DS1_PC -> SoulsGame.DS2
                            SoulsGame.DS2 -> SoulsGame.DS3
                            SoulsGame.DS3 -> SoulsGame.DS1
                        },
                    )
                    // No controle, B volta direto para a Fogueira (com o mesmo jogo em foco), de qualquer aba
                    GamepadAction.BACK -> route = LauncherRoute.HOME
                    else -> Unit
                }
            }
        }
    }

    when (route) {
        LauncherRoute.HOME -> {
            Box(Modifier.fillMaxSize()) {
                BonfireScreen(
                    selected = vm.selectedGame,
                    installs = vm.installs,
                    achievements = vm.achievements,
                    gamepadMode = vm.gamepadMode,
                    gamepadEvents = vm.gamepadEvents,
                    dialogsOpen = anyDialogOpen,
                    onSelect = vm::selectGame,
                    onStart = {
                        val info = vm.installs[vm.selectedGame]
                        val gameBuilt = when (vm.selectedGame) {
                            SoulsGame.DS1 -> BuildConfig.HAS_DS1
                            SoulsGame.DS1_PC -> BuildConfig.HAS_DS1_PC
                            SoulsGame.DS2 -> BuildConfig.HAS_DS2
                            SoulsGame.DS3 -> BuildConfig.HAS_DS3
                        }
                        when {
                            info?.status == com.dfdx047.bonfire.data.InstallStatus.WRONG_GAME ->
                                vm.showMessage(
                                    R.string.games_status_wrong_game,
                                    info.xexTitleId ?: "?", vm.selectedGame.titleIdHex,
                                )
                            info == null -> vm.refreshInstalls() // ainda conferindo os arquivos ao abrir a launcher
                            !info.ready -> showNotImported = true
                            !gameBuilt -> showNativeWip = true
                            // Issue #25: below the README's minimum the games were only seen failing
                            !gpuWarnAccepted && MinimumGpu.below(DriverRepository.gpuName()) -> showGpuWarn = true
                            vm.selectedGame == SoulsGame.DS3 && !ds3WarnAccepted &&
                                MinimumGpu.tooSlowForDs3(DriverRepository.gpuName()) -> showGpuWarn = true
                            info.versionMismatch -> showVersionWarn = true
                            else -> onLaunchGame?.invoke(vm.selectedGame) ?: launchSelectedGame(context, vm.selectedGame)
                        }
                    },
                    onProfile = { route = LauncherRoute.ACHIEVEMENTS },
                    onSettings = {
                        tab = SettingsTab.GRAPHICS
                        route = LauncherRoute.SETTINGS
                    },
                    onExit = { showExitConfirm = true },
                )
                SnackbarHost(
                    hostState = snackbar,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 66.dp),
                )
            }
        }
        LauncherRoute.ACHIEVEMENTS -> {
            BackHandler { route = LauncherRoute.HOME }
            AchievementsScreen(
                vm = vm,
                initialGame = vm.selectedGame,
                onBack = { route = LauncherRoute.HOME },
            )
        }
        LauncherRoute.SETTINGS -> {
            BackHandler {
                route = LauncherRoute.HOME
            }
            val config = LocalConfiguration.current
            val rail = config.screenWidthDp > config.screenHeightDp && config.screenWidthDp >= 600
            val current = if (tab.main) tab else SettingsTab.MORE
            val mains = SettingsTab.entries.filter { it.main }

            // No controle, o foco das opcoes precisa saltar aos olhos: o estado de foco do ripple do Material vira uma
            // camada ambar forte (o padrao, ~10% de branco, quase nao aparece no tema escuro)
            val focusRipple = if (vm.gamepadMode) {
                RippleConfiguration(
                    color = MaterialTheme.colorScheme.primary,
                    rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.34f, hoveredAlpha = 0.08f, pressedAlpha = 0.24f),
                )
            } else {
                LocalRippleConfiguration.current
            }
            CompositionLocalProvider(LocalRippleConfiguration provides focusRipple) {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbar) },
                    contentWindowInsets = WindowInsets.safeDrawing,
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        if (!rail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 0.dp,
                            ) {
                                mains.forEach { t ->
                                    NavigationBarItem(
                                        selected = t == current,
                                        onClick = { tab = t },
                                        icon = { Icon(t.icon, null) },
                                        label = { Text(stringResource(t.title), maxLines = 1, softWrap = false) },
                                        alwaysShowLabel = true,
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                                        ),
                                    )
                                }
                            }
                        }
                    },
                ) { inner ->
                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(inner)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        if (rail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                windowInsets = WindowInsets(0),
                            ) {
                                Spacer(Modifier.weight(1f))
                                mains.forEach { t ->
                                    NavigationRailItem(
                                        selected = t == current,
                                        onClick = { tab = t },
                                        icon = { Icon(t.icon, null) },
                                        label = { Text(stringResource(t.title), maxLines = 1, softWrap = false) },
                                        alwaysShowLabel = true,
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                                        ),
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                            }
                        }

                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            SettingsTopBar(
                                tab = tab,
                                selectedGame = vm.selectedGame,
                                onSelectGame = vm::selectGame,
                                onBack = { route = LauncherRoute.HOME },
                            )
                            BusyBar(vm.busy)
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when (tab) {
                                    SettingsTab.GAMES -> if (vm.selectedGame == SoulsGame.DS3) {
                                        com.dfdx047.bonfire.ui.screens.Ds3GamesScreen(vm)
                                    } else {
                                        GamesScreen(vm)
                                    }
                                    SettingsTab.GRAPHICS -> if (vm.selectedGame == SoulsGame.DS3) {
                                        com.dfdx047.bonfire.ui.screens.Ds3SettingsScreen(vm)
                                    } else {
                                        PerformanceScreen(vm)
                                    }
                                    SettingsTab.CONTROLS -> ControlsScreen(vm)
                                    SettingsTab.DRIVERS -> DriversScreen(vm)
                                    SettingsTab.MORE -> MoreScreen { tab = it }
                                    SettingsTab.SAVES -> SavesScreen(vm)
                                    SettingsTab.SYSTEM -> SystemScreen(vm)
                                    SettingsTab.DEBUG -> DebugScreen(vm)
                                    SettingsTab.ABOUT -> AboutScreen(vm)
                                }
                                if (vm.gamepadMode) {
                                    CompactNavLegend(
                                        visible = true,
                                        hints = listOf(
                                            NavHint("LB/RB", stringResource(R.string.nav_hint_tab)),
                                            NavHint("X", stringResource(R.string.nav_hint_game)),
                                            NavHint("A", stringResource(R.string.nav_hint_select)),
                                            NavHint("B", stringResource(R.string.cfg_back)),
                                        ),
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(bottom = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNotImported) {
        AlertDialog(
            onDismissRequest = { showNotImported = false },
            title = { Text(stringResource(R.string.bonfire_not_ready_title, vm.selectedGame.displayName)) },
            text = {
                Text(
                    stringResource(
                        if (vm.selectedGame.isPs4) R.string.bonfire_not_ready_text_ds3 else R.string.bonfire_not_ready_text,
                        vm.selectedGame.displayName,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNotImported = false
                    tab = SettingsTab.GAMES
                    route = LauncherRoute.SETTINGS
                }) { Text(stringResource(R.string.bonfire_go_import)) }
            },
            dismissButton = {
                TextButton(onClick = { showNotImported = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showNativeWip) {
        AlertDialog(
            onDismissRequest = { showNativeWip = false },
            title = { Text(stringResource(R.string.bonfire_native_wip_title, vm.selectedGame.displayName)) },
            text = { Text(stringResource(R.string.bonfire_native_wip_text, vm.selectedGame.displayName)) },
            confirmButton = {
                TextButton(onClick = { showNativeWip = false }) { Text(stringResource(R.string.ok)) }
            },
        )
    }

    if (showGpuWarn) {
        val ds3Only = !MinimumGpu.below(DriverRepository.gpuName())
        AlertDialog(
            onDismissRequest = { showGpuWarn = false },
            title = { Text(stringResource(if (ds3Only) R.string.launch_ds3_warn_title else R.string.launch_gpu_warn_title)) },
            text = {
                Text(stringResource(if (ds3Only) R.string.launch_ds3_warn_body else R.string.launch_gpu_warn_body, DriverRepository.gpuName()))
            },
            confirmButton = {
                TextButton(onClick = {
                    showGpuWarn = false
                    if (ds3Only) ds3WarnAccepted = true else gpuWarnAccepted = true
                    if (vm.installs[vm.selectedGame]?.versionMismatch == true) showVersionWarn = true
                    else onLaunchGame?.invoke(vm.selectedGame) ?: launchSelectedGame(context, vm.selectedGame)
                }) { Text(stringResource(R.string.games_dialog_start_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { showGpuWarn = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showVersionWarn) {
        val info = vm.installs[vm.selectedGame]
        val otherRevision = info?.otherRevision == true
        AlertDialog(
            onDismissRequest = { showVersionWarn = false },
            title = {
                Text(stringResource(if (otherRevision) R.string.games_dialog_other_revision_title else R.string.games_dialog_version_warn_title))
            },
            text = {
                Text(
                    if (otherRevision) stringResource(
                        R.string.games_dialog_other_revision_body,
                        vm.selectedGame.displayName, info?.xexMediaId ?: "?", vm.selectedGame.supportedMediaIdHex ?: "?",
                    ) else stringResource(
                        R.string.games_dialog_version_warn_body,
                        vm.selectedGame.displayName,
                        info?.xexSha1Short ?: "?",
                    ),
                )
            },
            confirmButton = {
                // Outra revisao nunca abre: so resta voltar.
                if (!otherRevision) TextButton(onClick = {
                    showVersionWarn = false
                    onLaunchGame?.invoke(vm.selectedGame) ?: launchSelectedGame(context, vm.selectedGame)
                }) { Text(stringResource(R.string.games_dialog_start_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { showVersionWarn = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    vm.alertDialog?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { vm.dismissAlertDialog() },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = { vm.dismissAlertDialog() }) { Text(stringResource(R.string.ok)) }
            },
        )
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text(stringResource(R.string.bonfire_exit_title)) },
            text = { Text(stringResource(R.string.bonfire_exit_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showExitConfirm = false
                    onExitApp()
                }) { Text(stringResource(R.string.bonfire_exit)) }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    val upd = vm.updateInfo
    if (vm.updateDialogVisible && upd != null) {
        var previewLang by remember(upd.tag) {
            mutableStateOf(com.dfdx047.bonfire.data.AppUpdater.defaultPreviewLanguage())
        }
        val progress = vm.updateProgress
        val apkReady = vm.downloadedUpdateApk?.isFile == true
        AlertDialog(
            onDismissRequest = { vm.dismissUpdateDialog() },
            title = {
                Text(
                    stringResource(
                        if (upd.isNewer) R.string.update_available_title else R.string.update_latest_title,
                        upd.tag,
                    ),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!upd.isNewer) {
                        Text(
                            stringResource(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        stringResource(R.string.update_changelog_label),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("pt" to "PT-BR", "en" to "EN", "es" to "ES").forEach { (code, label) ->
                            FilterChip(
                                selected = previewLang == code,
                                onClick = { previewLang = code },
                                label = { Text(label) },
                            )
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            upd.changelogFor(previewLang),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (progress != null) {
                        val pct = (progress * 100f).toInt().coerceIn(0, 100)
                        Text(
                            stringResource(R.string.update_downloading, pct),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                if (upd.isNewer) {
                    TextButton(
                        enabled = progress == null,
                        onClick = { vm.downloadAndInstallUpdate(context) },
                    ) {
                        Text(stringResource(if (apkReady) R.string.update_install_btn else R.string.update_download_btn))
                    }
                } else {
                    TextButton(onClick = { vm.dismissUpdateDialog() }) {
                        Text(stringResource(R.string.ok))
                    }
                }
            },
            dismissButton = if (upd.isNewer) {
                {
                    TextButton(
                        enabled = progress == null,
                        onClick = { vm.dismissUpdateDialog() },
                    ) {
                        Text(stringResource(R.string.update_later_btn))
                    }
                }
            } else null,
        )
    }
}

internal fun launchSelectedGame(context: android.content.Context, game: SoulsGame) {
    com.dfdx047.bonfire.data.LauncherAudio.playEnterGame(context, fadeOutMusic = true)
    if (!game.isPs4) {
        // Garante que nenhum processo :game anterior ainda vivo (ex.: relancamento rapido ou troca
        // DS1 Xbox <-> DS1 PC <-> DS2) cause tela preta por estado nativo sujo.
        com.dfdx047.bonfire.drivers.DriverRepository.killGameProcess(context)
    }
    val targetCls = when {
        game.isPs4 -> com.dfdx047.bonfire.ds3.Ds3GameActivity::class.java
        game.isPc -> com.dfdx047.bonfire.game.PcGameActivity::class.java
        else -> com.dfdx047.bonfire.game.GameActivity::class.java
    }
    val intent = android.content.Intent(context, targetCls).putExtra(SoulsGame.EXTRA, game.id)
    context.startActivity(intent)
}

@Composable
private fun SettingsTopBar(
    tab: SettingsTab,
    selectedGame: SoulsGame,
    onSelectGame: (SoulsGame) -> Unit,
    onBack: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cfg_back))
        }
        Icon(tab.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(tab.title),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = selectedGame == SoulsGame.DS1,
                onClick = { onSelectGame(SoulsGame.DS1) },
                label = { Text("DS1", maxLines = 1) },
            )
            FilterChip(
                selected = selectedGame == SoulsGame.DS1_PC,
                onClick = { onSelectGame(SoulsGame.DS1_PC) },
                label = { Text("DS1 PC", maxLines = 1) },
            )
            FilterChip(
                selected = selectedGame == SoulsGame.DS2,
                onClick = { onSelectGame(SoulsGame.DS2) },
                label = { Text("DS2", maxLines = 1) },
            )
            FilterChip(
                selected = selectedGame == SoulsGame.DS3,
                onClick = { onSelectGame(SoulsGame.DS3) },
                label = { Text("DS3", maxLines = 1) },
            )
        }
        Spacer(Modifier.width(6.dp))
    }
}

@Composable
private fun BusyBar(busy: BusyState?) {
    if (busy == null) return
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            stringResource(busy.label) + if (busy.detail.isNotEmpty()) " · ${busy.detail}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.heightIn(min = 4.dp))
        if (busy.progress != null) {
            LinearProgressIndicator(progress = { busy.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}
