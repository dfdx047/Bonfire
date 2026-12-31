package com.dfdx047.bonfire.ui.screens

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.SaveManager
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.components.ButtonRow
import com.dfdx047.bonfire.ui.components.Level
import com.dfdx047.bonfire.ui.components.SectionCard
import com.dfdx047.bonfire.ui.components.SettingDropdown
import com.dfdx047.bonfire.ui.components.SettingSwitch
import com.dfdx047.bonfire.ui.components.StatusLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SavesScreen(vm: LauncherViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { SavesCard(vm) }
}

/** Saves: exportar, importar e a pasta de cada jogo. O jogo se escolhe aqui mesmo, sem trocar o da tela inicial. */
@Composable
fun SavesCard(vm: LauncherViewModel) {
    val context = LocalContext.current
    var gameId by rememberSaveable(vm.selectedGame.id) { mutableStateOf(vm.selectedGame.id) }
    val game = SoulsGame.byId(gameId)
    val count = vm.saveCounts[game] ?: 0
    val idle = vm.busy == null && !vm.savesBusy
    val prefs = remember { LauncherPrefs(context) }
    var auto by remember(game, vm.savesVersion) { mutableStateOf(prefs.saveFolderAuto(game)) }
    var choosing by remember(game) { mutableStateOf(false) }

    class Folder(val name: String?, val ready: Boolean, val backups: List<SaveManager.Backup>)
    val folder by produceState(Folder(null, false, emptyList()), game, vm.savesVersion) {
        value = withContext(Dispatchers.IO) {
            Folder(SaveManager.folderName(context, game), SaveManager.folder(context, game) != null, SaveManager.listFolder(context, game))
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportSaves(context, game, uri)
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreSaves(context, game, uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setSaveFolder(context, game, uri)
    }

    SectionCard(stringResource(R.string.saves_card), Icons.Filled.Save, subtitle = stringResource(R.string.saves_sub)) {
        SettingDropdown(stringResource(R.string.saves_game), SoulsGame.entries.map { it.id to it.displayName }, game.id) { gameId = it }
        StatusLine(
            if (count > 0) stringResource(R.string.saves_found, count) else stringResource(R.string.saves_none, game.displayName),
            if (count > 0) Level.OK else Level.INFO,
        )
        ButtonRow {
            FilledTonalButton(
                onClick = { if (folder.ready) vm.exportSavesToFolder(context, game) else export.launch(SaveManager.suggestedName(game)) },
                enabled = count > 0 && idle,
            ) {
                Icon(Icons.Filled.Download, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.saves_export))
            }
            OutlinedButton(
                onClick = { if (folder.backups.isNotEmpty()) choosing = true else import.launch(arrayOf("*/*")) },
                enabled = idle,
            ) {
                Icon(Icons.Filled.Restore, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.saves_import))
            }
        }
        StatusLine(
            when {
                folder.name == null -> stringResource(R.string.saves_folder_none, game.displayName)
                folder.ready -> stringResource(R.string.saves_folder_is, folder.name.orEmpty(), folder.backups.size)
                else -> stringResource(R.string.saves_folder_lost, folder.name.orEmpty())
            },
            if (folder.name != null && !folder.ready) Level.ERROR else Level.INFO,
        )
        ButtonRow {
            OutlinedButton(onClick = { pickFolder.launch(null) }, enabled = idle) {
                Icon(Icons.Filled.FolderOpen, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (folder.name == null) R.string.saves_folder_pick else R.string.saves_folder_change))
            }
            if (folder.name != null) {
                TextButton(onClick = { vm.setSaveFolder(context, game, null) }, enabled = idle) { Text(stringResource(R.string.saves_folder_clear)) }
            }
        }
        if (folder.ready) {
            SettingSwitch(
                title = stringResource(R.string.saves_auto),
                subtitle = stringResource(R.string.saves_auto_sub),
                checked = auto,
                onChange = { auto = it; prefs.setSaveFolderAuto(game, it) },
            )
        }
    }

    if (choosing) {
        var picked by remember { mutableStateOf<SaveManager.Backup?>(null) }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.saves_choose, game.displayName)) },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    for (b in folder.backups) {
                        Column(Modifier.fillMaxWidth().clickable { picked = b }.padding(vertical = 8.dp)) {
                            Text(
                                b.name, style = MaterialTheme.typography.bodyMedium,
                                color = if (picked == b) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                DateUtils.formatDateTime(context, b.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NUMERIC_DATE) +
                                    " · " + Formatter.formatShortFileSize(context, b.size),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = picked != null, onClick = { choosing = false; picked?.let { vm.restoreSaves(context, game, it.uri) } }) {
                    Text(stringResource(R.string.saves_import))
                }
            },
            dismissButton = {
                TextButton(onClick = { choosing = false; import.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.saves_other_file)) }
            },
        )
    }
}
