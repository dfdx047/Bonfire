package com.dfdx047.darksouls.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dfdx047.darksouls.BuildConfig
import com.dfdx047.darksouls.DarkSoulsApp
import com.dfdx047.darksouls.R
import com.dfdx047.darksouls.data.AppLanguage
import com.dfdx047.darksouls.data.DarkMode
import com.dfdx047.darksouls.data.LogExporter
import com.dfdx047.darksouls.data.SaveManager
import com.dfdx047.darksouls.data.ThemeMode
import com.dfdx047.darksouls.ui.LauncherViewModel
import com.dfdx047.darksouls.ui.SettingsTab
import com.dfdx047.darksouls.ui.components.ButtonRow
import com.dfdx047.darksouls.ui.components.Level
import com.dfdx047.darksouls.ui.components.SectionCard
import com.dfdx047.darksouls.ui.components.SettingSegmented
import com.dfdx047.darksouls.ui.components.SettingSwitch
import com.dfdx047.darksouls.ui.components.StatusLine
import com.dfdx047.darksouls.ui.theme.BonfireTitleStyle

@Composable
fun MoreScreen(goTo: (SettingsTab) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MoreEntry(SettingsTab.SYSTEM, stringResource(R.string.more_system_sub), goTo)
        MoreEntry(SettingsTab.DEBUG, stringResource(R.string.more_debug_sub), goTo)
        MoreEntry(SettingsTab.ABOUT, stringResource(R.string.more_about_sub), goTo)
    }
}

@Composable
private fun MoreEntry(tab: SettingsTab, subtitle: String, goTo: (SettingsTab) -> Unit) {
    Card(
        onClick = { goTo(tab) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(tab.icon, null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(tab.title), style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SystemScreen(vm: LauncherViewModel) {
    val context = LocalContext.current
    val game = vm.selectedGame
    val saveCount = vm.saveCounts[game] ?: 0

    val exportSaves = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportSaves(context, uri)
    }
    val importSaves = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreSaves(context, uri)
    }
    val saveLogs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.saveLogsTo(context, uri)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(stringResource(R.string.settings_app), Icons.Filled.Palette) {
            SettingSegmented(
                title = stringResource(R.string.settings_theme),
                subtitle = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) stringResource(R.string.settings_theme_material_unavailable) else null,
                options = listOf(
                    ThemeMode.BONFIRE to stringResource(R.string.theme_bonfire),
                    ThemeMode.MATERIAL_YOU to "Material You",
                ),
                selected = vm.themeMode,
                disabled = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) setOf(ThemeMode.MATERIAL_YOU) else emptySet(),
                onSelect = vm::setTheme,
            )

            SettingSegmented(
                title = stringResource(R.string.settings_dark),
                options = listOf(
                    DarkMode.SYSTEM to stringResource(R.string.dark_system),
                    DarkMode.LIGHT to stringResource(R.string.dark_light),
                    DarkMode.DARK to stringResource(R.string.dark_dark),
                ),
                selected = vm.darkMode,
                onSelect = vm::setDark,
            )

            SettingSegmented(
                title = stringResource(R.string.settings_language),
                subtitle = stringResource(R.string.settings_language_sub),
                options = listOf(
                    AppLanguage.SYSTEM to stringResource(R.string.lang_system),
                    AppLanguage.PORTUGUESE to "PT",
                    AppLanguage.ENGLISH to "EN",
                    AppLanguage.SPANISH to "ES",
                ),
                selected = vm.appLanguage,
                onSelect = vm::setLanguage,
            )
        }

        SectionCard(
            stringResource(R.string.saves_title, game.displayName),
            Icons.Filled.Save,
            subtitle = stringResource(R.string.saves_sub),
        ) {
            StatusLine(
                if (saveCount > 0) stringResource(R.string.saves_found, saveCount)
                else stringResource(R.string.saves_none, game.displayName),
                if (saveCount > 0) Level.OK else Level.INFO,
            )
            ButtonRow {
                FilledTonalButton(
                    onClick = { exportSaves.launch(SaveManager.suggestedName(game)) },
                    enabled = saveCount > 0 && vm.busy == null,
                ) {
                    Icon(Icons.Filled.Download, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.saves_export))
                }
                OutlinedButton(
                    onClick = { importSaves.launch(arrayOf("application/zip", "*/*")) },
                    enabled = vm.busy == null,
                ) {
                    Icon(Icons.Filled.Restore, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.saves_import))
                }
            }
        }

        SectionCard(
            stringResource(R.string.settings_logs),
            Icons.Filled.Description,
            subtitle = stringResource(R.string.settings_logs_sub),
        ) {
            ButtonRow {
                FilledTonalButton(onClick = { vm.shareLogs(context) }, enabled = vm.busy == null) {
                    Icon(Icons.Filled.Download, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.export_logs))
                }
                OutlinedButton(onClick = { saveLogs.launch(LogExporter.suggestedName()) }, enabled = vm.busy == null) {
                    Icon(Icons.Filled.Save, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.save_logs))
                }
            }
        }
    }
}

@Composable
fun DebugScreen(vm: LauncherViewModel) {
    val c = vm.config
    val context = LocalContext.current

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StatusLine(stringResource(R.string.debug_note), Level.INFO)

        SectionCard(
            stringResource(R.string.debug_logs_title),
            Icons.Filled.Description,
            subtitle = stringResource(R.string.debug_logs_sub),
        ) {
            SettingSwitch(
                stringResource(R.string.settings_verbose_log),
                stringResource(R.string.settings_verbose_log_sub),
                checked = c.verboseLog,
            ) { on -> vm.updateConfig { it.copy(verboseLog = on) } }

            SettingSwitch(
                stringResource(R.string.settings_perf_log),
                stringResource(R.string.settings_perf_log_sub),
                checked = c.perfLogging,
            ) { on -> vm.updateConfig { it.copy(perfLogging = on) } }

            OutlinedButton(onClick = { vm.shareLogs(context) }, enabled = vm.busy == null) {
                Text(stringResource(R.string.export_logs))
            }
        }

        SectionCard(stringResource(R.string.debug_capture_title), Icons.Filled.CameraAlt) {
            Text(stringResource(R.string.debug_capture_text), style = MaterialTheme.typography.bodySmall)
        }

        SectionCard(
            stringResource(R.string.perf_gpu_title),
            Icons.Filled.BugReport,
            subtitle = stringResource(R.string.perf_gpu_sub),
        ) {
            SettingSwitch(
                stringResource(R.string.settings_safe_gpu),
                stringResource(R.string.settings_safe_gpu_sub),
                checked = c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(safeGpu = on) } }

            if (c.safeGpu) StatusLine(stringResource(R.string.settings_safe_gpu_on), Level.WARN)
            HorizontalDivider()

            SettingSwitch(
                stringResource(R.string.settings_rt_direct),
                stringResource(R.string.settings_rt_direct_sub),
                checked = c.rtDirect,
                enabled = !c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(rtDirect = on) } }

            SettingSwitch(
                stringResource(R.string.settings_spec_shaders),
                stringResource(R.string.settings_spec_shaders_sub),
                checked = c.specShaders,
                enabled = !c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(specShaders = on) } }

            SettingSwitch(
                stringResource(R.string.settings_clear_1x),
                stringResource(R.string.settings_clear_1x_sub),
                checked = c.clearTo1x,
                enabled = !c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(clearTo1x = on) } }

            SettingSwitch(
                stringResource(R.string.settings_into_texture),
                stringResource(R.string.settings_into_texture_sub),
                checked = c.intoTexture,
                enabled = !c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(intoTexture = on) } }

            SettingSwitch(
                stringResource(R.string.settings_post_lite),
                stringResource(R.string.settings_post_lite_sub),
                checked = c.postLite,
                enabled = !c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(postLite = on) } }

            SettingSwitch(
                stringResource(R.string.settings_direct_resolve),
                stringResource(R.string.settings_direct_resolve_sub),
                checked = c.directResolve != 0,
                enabled = !c.safeGpu,
            ) { on -> vm.updateConfig { it.copy(directResolve = if (on) 1 else 0) } }

            if (c.directResolve != 0) {
                SettingSwitch(
                    stringResource(R.string.settings_direct_resolve_fast),
                    stringResource(R.string.settings_direct_resolve_fast_sub),
                    checked = c.directResolveFast,
                    enabled = !c.safeGpu,
                ) { on -> vm.updateConfig { it.copy(directResolveFast = on) } }
            }
        }
    }
}

@Composable
fun AboutScreen(vm: LauncherViewModel) {
    val context = LocalContext.current
    fun open(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(116.dp)
                .clip(RoundedCornerShape(26.dp)),
        ) {
            Icon(
                painterResource(R.drawable.ic_launcher_background),
                null,
                tint = Color.Unspecified,
                modifier = Modifier.fillMaxSize(),
            )
            Icon(
                painterResource(R.drawable.ic_launcher_foreground),
                null,
                tint = Color.Unspecified,
                modifier = Modifier.fillMaxSize().scale(1.5f),
            )
        }

        Text("DARK SOULS", style = BonfireTitleStyle.copy(fontSize = 28.sp), color = MaterialTheme.colorScheme.onBackground)
        Text("Dark Souls · Dark Souls II (Xbox 360)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.about_developer, DarkSoulsApp.DEVELOPER), style = MaterialTheme.typography.titleMedium)

        ButtonRow(center = true) {
            Button(onClick = { open(DarkSoulsApp.GITHUB_URL) }) {
                Icon(Icons.Filled.Code, null)
                Spacer(Modifier.width(6.dp))
                Text("GitHub")
            }
            OutlinedButton(onClick = { open(DarkSoulsApp.DISCORD_URL) }) { Text("Discord") }
            OutlinedButton(onClick = { open(DarkSoulsApp.YOUTUBE_URL) }) { Text("YouTube") }
        }

        OutlinedButton(onClick = { vm.shareLogs(context) }, enabled = vm.busy == null) {
            Text(stringResource(R.string.export_logs))
        }

        SectionCard(stringResource(R.string.about_project_title), Icons.Filled.Favorite, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about_project_text), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { open(DarkSoulsApp.REXGLUE_URL) }) {
                Text("ReXGlue SDK")
            }
            Text(stringResource(R.string.about_credits), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.about_legal), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
