// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.drivers.DriverAsset
import com.dfdx047.bonfire.drivers.DriverRelease
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.InstalledDriver
import com.dfdx047.bonfire.drivers.TurnipSupport
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.components.ButtonRow
import com.dfdx047.bonfire.ui.components.Level
import com.dfdx047.bonfire.ui.components.Pill
import com.dfdx047.bonfire.ui.components.SectionCard
import com.dfdx047.bonfire.ui.components.SettingSegmented
import com.dfdx047.bonfire.ui.components.StatusLine
import com.dfdx047.bonfire.ui.components.formatBytes
import com.dfdx047.bonfire.ui.theme.BonfireColors

@Composable
fun DriversScreen(vm: LauncherViewModel) {
    val context = LocalContext.current
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.importDriver(context, uri)
    }
    LaunchedEffect(Unit) { vm.refreshDrivers() }
    LaunchedEffect(vm.driverSources) {
        if (vm.driverSources.isNotEmpty() && vm.driverReleases.isEmpty() && !vm.driverReleasesLoading) {
            vm.loadDriverReleases(vm.driverSource)
        }
    }
    val radvOldAndroid = vm.isXclipse && Build.VERSION.SDK_INT < DriverRepository.RADV_MIN_API

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard(stringResource(R.string.drivers_device), Icons.Filled.PhoneAndroid) {
                Text(vm.socName, style = MaterialTheme.typography.bodyLarge)
                if (vm.gpuName.isNotEmpty()) {
                    Text(vm.gpuName, style = MaterialTheme.typography.bodyMedium)
                }
                val g = vm.turnipGpu
                if (g.adreno != 0) {
                    Text(stringResource(R.string.drivers_gpu_line, g.adreno, g.gen), style = MaterialTheme.typography.bodyMedium)
                }
                when {
                    vm.isAdreno -> {
                        val (res, lvl) = when (g.level) {
                            TurnipSupport.Level.STABLE -> R.string.drivers_turnip_stable to Level.OK
                            TurnipSupport.Level.EXPERIMENTAL -> R.string.drivers_turnip_experimental to Level.WARN
                            else -> R.string.drivers_turnip_unsupported to Level.WARN
                        }
                        StatusLine(stringResource(res, g.builds), lvl)
                        if (g.tuDebug.isNotEmpty()) {
                            StatusLine(stringResource(R.string.drivers_turnip_auto, g.tuDebug), Level.INFO)
                        }
                    }
                    vm.isXclipse -> StatusLine(stringResource(R.string.drivers_xclipse_warning), Level.WARN)
                    vm.isMali -> StatusLine(stringResource(R.string.drivers_mali_warning), Level.INFO)
                    else -> StatusLine(stringResource(R.string.drivers_not_adreno), Level.INFO)
                }
            }
        }

        if (!vm.isAdreno && !vm.isXclipse && !vm.isMali) return@LazyColumn

        item {
            SectionCard(stringResource(R.string.drivers_active_title), Icons.Filled.Memory) {
                val active = vm.activeDriver
                Text(
                    if (active == null) stringResource(R.string.driver_current_system)
                    else stringResource(R.string.driver_current, active),
                    style = MaterialTheme.typography.bodyLarge,
                )
                ButtonRow {
                    OutlinedButton(onClick = { vm.useSystemDriver() }, enabled = active != null) {
                        Text(stringResource(R.string.drivers_use_system))
                    }
                    FilledTonalButton(
                        onClick = { pickFile.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = vm.busy == null,
                    ) {
                        Icon(Icons.Filled.FileOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.drivers_import))
                    }
                }
                Text(
                    stringResource(R.string.drivers_restart_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (vm.installedDrivers.isNotEmpty()) {
            item { Text(stringResource(R.string.drivers_installed), style = MaterialTheme.typography.titleMedium) }
            items(vm.installedDrivers, key = { it.dir.name }) { d ->
                InstalledDriverCard(
                    d = d,
                    active = vm.activeDriver == d.dir.name,
                    onActivate = { vm.activateDriver(d) },
                    onDelete = { vm.deleteDriver(d) },
                )
            }
        }

        if (radvOldAndroid || vm.driverSources.isEmpty()) return@LazyColumn

        item {
            SectionCard(
                stringResource(R.string.drivers_download_title),
                Icons.Filled.CloudDownload,
                subtitle = stringResource(R.string.drivers_download_sub),
            ) {
                SettingSegmented(
                    title = stringResource(R.string.drivers_source),
                    options = vm.driverSources.map { it to it.short },
                    selected = vm.driverSource,
                    onSelect = { vm.loadDriverReleases(it) },
                )
                Text(vm.driverSource.label, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(vm.driverSource.pageUrl)))
                }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.open_on_github))
                }
                when {
                    vm.driverReleasesLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.loading))
                    }
                    vm.driverReleasesError -> StatusLine(stringResource(R.string.drivers_load_error), Level.ERROR)
                    vm.driverReleases.isEmpty() -> Text(stringResource(R.string.drivers_none_found))
                }
            }
        }

        items(vm.driverReleases, key = { "${it.source.owner}/${it.tag}" }) { r ->
            ReleaseCard(r, enabled = vm.busy == null) { vm.downloadDriver(it) }
        }
    }
}

@Composable
private fun InstalledDriverCard(
    d: InstalledDriver,
    active: Boolean,
    onActivate: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(d.name, style = MaterialTheme.typography.titleSmall)
                val meta = listOfNotNull(
                    d.version.takeIf { it.isNotBlank() },
                    d.author.takeIf { it.isNotBlank() },
                    d.library.name,
                ).joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (active) Pill(stringResource(R.string.drivers_in_use), BonfireColors.Ok)
            }
            if (!active) {
                TextButton(onClick = onActivate) {
                    Icon(Icons.Filled.CheckCircle, null)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.drivers_use))
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
        }
    }
}

@Composable
private fun ReleaseCard(
    r: DriverRelease,
    enabled: Boolean,
    onDownload: (DriverAsset) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(r.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(r.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            r.assets.forEach { a ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.name, style = MaterialTheme.typography.bodySmall)
                        if (a.size > 0) {
                            Text(formatBytes(a.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    FilledTonalButton(onClick = { onDownload(a) }, enabled = enabled) {
                        Icon(Icons.Filled.Download, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.drivers_download))
                    }
                }
            }
        }
    }
}
