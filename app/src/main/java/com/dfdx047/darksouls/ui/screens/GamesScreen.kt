package com.dfdx047.darksouls.ui.screens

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
import androidx.compose.material.icons.filled.FolderOpen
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
import com.dfdx047.darksouls.R
import com.dfdx047.darksouls.data.AppPaths
import com.dfdx047.darksouls.data.InstallStatus
import com.dfdx047.darksouls.data.SoulsGame
import com.dfdx047.darksouls.ui.LauncherViewModel
import com.dfdx047.darksouls.ui.components.ButtonRow
import com.dfdx047.darksouls.ui.components.Level
import com.dfdx047.darksouls.ui.components.SectionCard
import com.dfdx047.darksouls.ui.components.SettingSegmented
import com.dfdx047.darksouls.ui.components.StatusLine
import com.dfdx047.darksouls.ui.components.formatBytes

@Composable
fun GamesScreen(vm: LauncherViewModel) {
    val context = LocalContext.current
    val game = vm.selectedGame
    val info = vm.installs[game]
    var confirmClear by remember { mutableStateOf(false) }

    val pickIso = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importIso(context, uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.importFolder(context, uri)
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
                    SoulsGame.DS1 to "Dark Souls",
                    SoulsGame.DS2 to "Dark Souls II",
                ),
                selected = game,
                onSelect = vm::selectGame,
            )
        }

        SectionCard(stringResource(R.string.games_status_title, game.displayName), Icons.Filled.Album) {
            val status = info?.status ?: InstallStatus.MISSING
            val (statusText, level) = when (status) {
                InstallStatus.READY -> stringResource(R.string.games_status_installed) to Level.OK
                InstallStatus.PARTIAL -> stringResource(R.string.games_status_partial) to Level.WARN
                InstallStatus.MISSING -> stringResource(R.string.games_status_missing) to Level.INFO
            }
            StatusLine(statusText, level)

            if (info != null && info.xexFound) {
                Text(
                    if (info.fromIso) stringResource(R.string.games_source_iso) else stringResource(R.string.games_source_folder),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val meta = listOfNotNull(
                    info.xexTitleId?.let { "Title ID: $it" },
                    info.xexSha1Short?.let { "XEX SHA-1: $it…" },
                    if (info.fileCount > 0) stringResource(R.string.games_files_count, info.fileCount, formatBytes(info.totalBytes)) else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (game == SoulsGame.DS2) {
                StatusLine(stringResource(R.string.games_ds2_disc_note), Level.INFO)
            }

            ButtonRow {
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
