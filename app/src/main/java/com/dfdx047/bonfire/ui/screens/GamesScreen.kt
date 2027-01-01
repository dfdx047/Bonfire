// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.GameLanguage
import com.dfdx047.bonfire.data.InstallStatus
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.components.ButtonRow
import com.dfdx047.bonfire.ui.components.Level
import com.dfdx047.bonfire.ui.components.SectionCard
import com.dfdx047.bonfire.ui.components.SettingDropdown
import com.dfdx047.bonfire.ui.components.SettingSegmented
import com.dfdx047.bonfire.ui.components.SettingSwitch
import com.dfdx047.bonfire.ui.components.StatusLine
import com.dfdx047.bonfire.ui.components.formatBytes

@Composable
fun GamesScreen(vm: LauncherViewModel) {
    val context = LocalContext.current
    val game = vm.selectedGame
    val info = vm.installs[game]
    var confirmClear by remember { mutableStateOf(false) }

    val pickIso = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importIso(context, uri)
    }
    val pickPcZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPcZip(context, uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.importFolder(context, uri)
    }
    val pickDs2Dlc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importDs2Dlc(context, uri)
    }
    val pickPtbrZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPtbrPackZip(context, uri)
    }
    val pickPtbrFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.importPtbrPackFolder(context, uri)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(stringResource(R.string.games_selected_label), Icons.Filled.SportsEsports, subtitle = stringResource(R.string.games_status_sub)) {
            SettingSegmented(
                title = stringResource(R.string.tab_games),
                options = listOf(
                    SoulsGame.DS1 to "DS1",
                    SoulsGame.DS1_PC to "DS1 PC",
                    SoulsGame.DS2 to "DS2",
                    SoulsGame.DS3 to "DS3",
                ),
                selected = game,
                onSelect = vm::selectGame,
            )
        }

        SectionCard(stringResource(R.string.games_need_title), Icons.Filled.Info, subtitle = stringResource(R.string.games_need_sub)) {
            val (need, note) = when (game) {
                SoulsGame.DS1_PC -> stringResource(R.string.games_need_pc) to stringResource(R.string.games_need_pc_note)
                SoulsGame.DS2 -> stringResource(R.string.games_need_ds2, game.supportedMediaIdHex ?: "?") to stringResource(R.string.games_need_ds2_note)
                else -> stringResource(R.string.games_need_ds1, game.supportedMediaIdHex ?: "?") to stringResource(R.string.games_need_ds1_note)
            }
            Text(need, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (game.isPc) {
                Text(
                    stringResource(R.string.games_need_pc_sha, game.knownXexSha1 ?: "?"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(stringResource(R.string.games_status_title, game.displayName), Icons.Filled.Album) {
            val status = info?.status ?: InstallStatus.MISSING
            val (statusText, level) = when (status) {
                InstallStatus.READY -> stringResource(R.string.games_status_installed) to Level.OK
                InstallStatus.PARTIAL -> stringResource(R.string.games_status_partial) to Level.WARN
                InstallStatus.MISSING -> stringResource(R.string.games_status_missing) to Level.INFO
                InstallStatus.WRONG_GAME -> stringResource(
                    R.string.games_status_wrong_game, info?.xexTitleId ?: "?", game.titleIdHex,
                ) to Level.ERROR
            }
            StatusLine(statusText, level)
            if (info?.otherRevision == true) {
                StatusLine(
                    stringResource(
                        R.string.games_dialog_other_revision_body,
                        game.displayName, info.xexMediaId ?: "?", game.supportedMediaIdHex ?: "?",
                    ),
                    Level.ERROR,
                )
            } else if (info?.versionMismatch == true) {
                StatusLine(
                    if (game.isPc) stringResource(R.string.games_status_version_mismatch_pc, info.xexSha1Short ?: "?")
                    else stringResource(R.string.games_status_version_mismatch),
                    Level.WARN,
                )
            }

            if (info?.swappedArchives == true) {
                StatusLine(stringResource(R.string.games_status_swapped_archives), Level.WARN)
            }

            if (info != null && info.xexFound) {
                Text(
                    if (info.fromIso) stringResource(R.string.games_source_iso) else stringResource(R.string.games_source_folder),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val meta = listOfNotNull(
                    info.xexTitleId?.let { "Title ID: $it" },
                    info.xexMediaId?.let { "Media ID: $it" },
                    info.xexSha1Short?.let { "XEX SHA-1: $it…" },
                    if (info.fileCount > 0) stringResource(R.string.games_files_count, info.fileCount, formatBytes(info.totalBytes)) else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (game == SoulsGame.DS2) {
                StatusLine(stringResource(R.string.games_ds2_disc_note), Level.INFO)
                val dlc = vm.ds2Dlc
                if (dlc.ready) {
                    StatusLine(
                        stringResource(
                            R.string.games_ds2_dlc_ready,
                            dlc.packageCount,
                            formatBytes(dlc.totalBytes),
                        ),
                        Level.OK,
                    )
                } else {
                    StatusLine(stringResource(R.string.games_ds2_dlc_missing), Level.WARN)
                }
            }

            ButtonRow {
                if (game.isPc) {
                    Button(
                        onClick = { pickFolder.launch(null) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FolderOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.pc_import_folder))
                    }
                    FilledTonalButton(
                        onClick = { pickPcZip.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FileOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.pc_import_zip))
                    }
                } else {
                    Button(
                        onClick = { pickIso.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.Album, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.games_import_iso))
                    }
                    FilledTonalButton(
                        onClick = { pickFolder.launch(null) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FolderOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.games_import_folder))
                    }
                }
                if (game == SoulsGame.DS2) {
                    FilledTonalButton(
                        onClick = { pickDs2Dlc.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FileOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.games_import_ds2_dlc))
                    }
                }
                OutlinedButton(
                    onClick = { vm.verifyCurrentGame() },
                    enabled = vm.busy == null,
                ) {
                    Icon(Icons.Filled.Verified, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.games_verify))
                }
                if (info?.xexFound == true) {
                    OutlinedButton(
                        onClick = { confirmClear = true },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.Delete, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.games_clear_files))
                    }
                }
            }

            Text(
                stringResource(R.string.games_path_label, AppPaths.gameDir(game).absolutePath),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!game.isPc) { // idioma do XEX so existe nas versoes Xbox 360
            SectionCard(stringResource(R.string.games_lang_title), Icons.Filled.Language, subtitle = stringResource(R.string.games_lang_sub)) {
                val langOptions = if (game == SoulsGame.DS2) {
                    listOf(
                        GameLanguage.AUTO to stringResource(R.string.games_lang_auto),
                        GameLanguage.PORTUGUESE to "Português (Brasil)",
                        GameLanguage.ENGLISH to "English",
                        GameLanguage.SPANISH to "Español",
                        GameLanguage.FRENCH to "Français",
                        GameLanguage.GERMAN to "Deutsch",
                        GameLanguage.ITALIAN to "Italiano",
                        GameLanguage.POLISH to "Polski",
                        GameLanguage.RUSSIAN to "Русский",
                        GameLanguage.JAPANESE to "日本語",
                    )
                } else {
                    listOf(
                        GameLanguage.AUTO to stringResource(R.string.games_lang_auto),
                        GameLanguage.ENGLISH to "English",
                        GameLanguage.SPANISH to "Español",
                        GameLanguage.FRENCH to "Français",
                        GameLanguage.GERMAN to "Deutsch",
                        GameLanguage.ITALIAN to "Italiano",
                        GameLanguage.JAPANESE to "日本語",
                        GameLanguage.PORTUGUESE to stringResource(R.string.games_lang_pt_mod),
                    )
                }
                SettingDropdown(
                    title = stringResource(R.string.games_lang_label),
                    options = langOptions,
                    selected = vm.config.gameLanguage,
                    onSelect = { chosen -> vm.updateConfig { it.copy(gameLanguage = chosen) } },
                )
                StatusLine(
                    stringResource(if (game == SoulsGame.DS2) R.string.games_lang_note_ds2 else R.string.games_lang_note_ds1),
                    Level.INFO,
                )
            }
        }

        // Pacote PT-BR a parte: Xbox (overlay de game:) e PC (sobreposicao dos dvdbnd*.bdt em memoria).
        run {
            SectionCard(
                stringResource(R.string.games_ptbr_pack_title),
                Icons.Filled.Language,
                subtitle = stringResource(R.string.games_ptbr_pack_sub),
            ) {
                val pack = vm.ptbrPacks[game]
                val packInstalled = pack?.installed == true
                val hasBuiltinPtbr = com.dfdx047.bonfire.data.BuiltinPtbr.hasBuiltin(game)
                StatusLine(
                    when {
                        packInstalled -> stringResource(
                            R.string.games_ptbr_pack_status_ready,
                            pack!!.fileCount,
                            formatBytes(pack.totalBytes),
                        )
                        hasBuiltinPtbr -> stringResource(R.string.games_ptbr_builtin_ready)
                        else -> stringResource(R.string.games_ptbr_pack_status_empty)
                    },
                    if (packInstalled || hasBuiltinPtbr) Level.OK else Level.INFO,
                )
                SettingSwitch(
                    title = stringResource(R.string.games_ptbr_pack_toggle),
                    subtitle = stringResource(R.string.games_ptbr_pack_toggle_sub),
                    checked = vm.config.ptbrPackEnabled,
                    enabled = (hasBuiltinPtbr || packInstalled) && vm.busy == null,
                    onChange = { enabled -> vm.updateConfig { it.copy(ptbrPackEnabled = enabled) } },
                )
                if (pack?.wholeArchives == true) {
                    StatusLine(stringResource(R.string.games_ptbr_whole_archives), Level.INFO)
                }
                StatusLine(stringResource(R.string.games_ptbr_security_warn), Level.WARN)
                ButtonRow {
                    FilledTonalButton(
                        onClick = { pickPtbrZip.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FileOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.games_ptbr_import_zip))
                    }
                    OutlinedButton(
                        onClick = { pickPtbrFolder.launch(null) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FolderOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.games_ptbr_import_folder))
                    }
                    if (packInstalled) {
                        OutlinedButton(
                            onClick = vm::clearPtbrPack,
                            enabled = vm.busy == null,
                        ) {
                            Icon(Icons.Filled.Delete, null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.games_ptbr_clear))
                        }
                    }
                }
                if (game.isPc) {
                    StatusLine(stringResource(R.string.games_ptbr_pack_pc_note), Level.INFO)
                }
                Text(
                    stringResource(R.string.games_ptbr_pack_path, AppPaths.ptbrPackDir(game).absolutePath),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.games_clear_confirm_title, game.displayName)) },
            text = { Text(stringResource(R.string.games_clear_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    vm.clearCurrentGameFiles()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
