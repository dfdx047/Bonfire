// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.FrameGenMode
import com.dfdx047.bonfire.data.GameConfig
import com.dfdx047.bonfire.data.GameOrientation
import com.dfdx047.bonfire.data.GraphicsPreset
import com.dfdx047.bonfire.data.InternalResolution
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.components.Level
import com.dfdx047.bonfire.ui.components.Pill
import com.dfdx047.bonfire.ui.components.SectionCard
import com.dfdx047.bonfire.ui.components.SettingDropdown
import com.dfdx047.bonfire.ui.components.SettingSegmented
import com.dfdx047.bonfire.ui.components.SettingSlider
import com.dfdx047.bonfire.ui.components.SettingSwitch
import com.dfdx047.bonfire.ui.components.StatusLine
import com.dfdx047.bonfire.ui.theme.BonfireColors
import kotlin.math.roundToInt

@Composable
fun PerformanceScreen(vm: LauncherViewModel) {
    val c = vm.config
    val recommended = remember { GameConfig.recommendedPreset() }
    val current = c.matchingPreset()

    val presetNames = mapOf(
        GraphicsPreset.MINIMUM to stringResource(R.string.preset_minimum),
        GraphicsPreset.LIGHT to stringResource(R.string.preset_light),
        GraphicsPreset.BALANCED to stringResource(R.string.preset_balanced),
        GraphicsPreset.HIGH to stringResource(R.string.preset_high),
        GraphicsPreset.ULTRA to stringResource(R.string.preset_ultra),
    )
    val presetDescs = mapOf(
        GraphicsPreset.MINIMUM to stringResource(R.string.preset_minimum_desc),
        GraphicsPreset.LIGHT to stringResource(R.string.preset_light_desc),
        GraphicsPreset.BALANCED to stringResource(R.string.preset_balanced_desc),
        GraphicsPreset.HIGH to stringResource(R.string.preset_high_desc),
        GraphicsPreset.ULTRA to stringResource(R.string.preset_ultra_desc),
    )
    val presetSocs = mapOf(
        GraphicsPreset.MINIMUM to stringResource(R.string.preset_minimum_socs),
        GraphicsPreset.LIGHT to stringResource(R.string.preset_light_socs),
        GraphicsPreset.BALANCED to stringResource(R.string.preset_balanced_socs),
        GraphicsPreset.HIGH to stringResource(R.string.preset_high_socs),
        GraphicsPreset.ULTRA to stringResource(R.string.preset_ultra_socs),
    )

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StatusLine(stringResource(R.string.settings_saved_note), Level.INFO)

        // Bloco dedicado para configuracoes graficas da versao PC (sincronizado com DarkSouls.ini)
        if (vm.selectedGame.isPc) {
            SectionCard(stringResource(R.string.pc_gfx_title), Icons.Filled.Speed, subtitle = stringResource(R.string.pc_gfx_subtitle)) {
                val resOptions = listOf(
                    // A tabela de modos do DARKSOULS.exe comeca em 800x450: abaixo disso o jogo cai para o desktop (1080p).
                    (800 to 450) to "450p",
                    (1024 to 576) to "576p",
                    (1280 to 720) to "720p",
                    (1600 to 900) to "900p",
                    (1920 to 1080) to "1080p",
                )
                val curRes = c.pcWidth to c.pcHeight
                SettingSegmented(
                    title = stringResource(R.string.pc_res_title),
                    subtitle = stringResource(R.string.pc_res_sub),
                    options = resOptions,
                    selected = resOptions.firstOrNull { it.first == curRes }?.first ?: (1280 to 720),
                    onSelect = { (w, h) -> vm.updateConfig { it.copy(pcWidth = w, pcHeight = h) } },
                )
                SettingSegmented(
                    title = stringResource(R.string.pc_fps_title),
                    subtitle = stringResource(R.string.pc_fps_sub),
                    options = listOf(30 to "30 FPS", 60 to "60 FPS", 120 to stringResource(R.string.pc_fps_free)),
                    selected = c.pcFpsCap,
                    onSelect = { cap -> vm.updateConfig { it.copy(pcFpsCap = cap, pcUnlockFps = cap > 30) } },
                )
                SettingSwitch(
                    title = stringResource(R.string.pc_aa_title),
                    subtitle = stringResource(R.string.pc_aa_sub),
                    checked = c.pcAntialiasing,
                    onChange = { v -> vm.updateConfig { it.copy(pcAntialiasing = v) } },
                )
                SettingSwitch(
                    title = stringResource(R.string.pc_blur_title),
                    subtitle = stringResource(R.string.pc_blur_sub),
                    checked = c.pcMotionBlur,
                    onChange = { v -> vm.updateConfig { it.copy(pcMotionBlur = v) } },
                )
                SettingSwitch(
                    title = stringResource(R.string.pc_vsync_title),
                    subtitle = stringResource(R.string.pc_vsync_sub),
                    checked = c.pcVsync,
                    onChange = { v -> vm.updateConfig { it.copy(pcVsync = v) } },
                )
                SettingSwitch(
                    title = stringResource(R.string.pc_fi_title),
                    subtitle = stringResource(R.string.pc_fi_sub),
                    checked = c.pcDxvkFrameGen,
                    onChange = { v -> vm.updateConfig { it.copy(pcDxvkFrameGen = v) } },
                )
                SettingSwitch(
                    title = stringResource(R.string.pc_fp16_title),
                    subtitle = stringResource(R.string.pc_fp16_sub),
                    checked = c.pcDxvkFp16,
                    onChange = { v -> vm.updateConfig { it.copy(pcDxvkFp16 = v) } },
                )
                SettingSwitch(
                    title = stringResource(R.string.pc_debug_title),
                    subtitle = stringResource(R.string.pc_debug_sub),
                    checked = c.pcDebugLog,
                    onChange = { v -> vm.updateConfig { it.copy(pcDebugLog = v) } },
                )
            }
            SectionCard(stringResource(R.string.settings_image), Icons.Filled.Wallpaper) {
                SettingSegmented(
                    title = stringResource(R.string.settings_orientation),
                    options = listOf(
                        GameOrientation.LANDSCAPE to stringResource(R.string.orientation_landscape),
                        GameOrientation.PORTRAIT to stringResource(R.string.orientation_portrait),
                        GameOrientation.AUTO to stringResource(R.string.orientation_auto),
                    ),
                    selected = vm.gameOrientation,
                    onSelect = vm::setGameOrientation,
                )
            }
            return@Column
        }

        // Perfis graficos
        SectionCard(stringResource(R.string.preset_title), Icons.Filled.Tune, subtitle = stringResource(R.string.preset_sub)) {
            GraphicsPreset.entries.forEach { p ->
                PresetCard(
                    name = presetNames.getValue(p),
                    desc = presetDescs.getValue(p),
                    socs = stringResource(R.string.preset_for, presetSocs.getValue(p)),
                    selected = current == p,
                    recommended = recommended == p,
                    onClick = { vm.updateConfig { it.withPreset(p) } },
                )
            }
            StatusLine(
                if (current == null) stringResource(R.string.preset_custom, presetNames.getValue(recommended))
                else stringResource(R.string.preset_recommended, presetNames.getValue(recommended)),
                if (current == recommended) Level.OK else Level.INFO,
            )
            if (current != recommended) {
                OutlinedButton(onClick = { vm.updateConfig { it.withPreset(recommended) } }) {
                    Text(stringResource(R.string.preset_apply_recommended, presetNames.getValue(recommended)))
                }
            }
        }

        // Desempenho
        SectionCard(stringResource(R.string.settings_performance), Icons.Filled.Speed) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_api), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text("Vulkan", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Text(stringResource(R.string.settings_api_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()

            if (vm.selectedGame == SoulsGame.DS1) {
                SettingSegmented(
                    title = stringResource(R.string.settings_framerate),
                    subtitle = stringResource(R.string.settings_framerate_ds1_sub),
                    options = listOf(30 to stringResource(R.string.fps_30)),
                    selected = 30,
                    onSelect = { vm.updateConfig { it.copy(frameRate = 30) } },
                )
            } else {
                SettingSegmented(
                    title = stringResource(R.string.settings_framerate),
                    subtitle = stringResource(R.string.settings_framerate_ds2_sub),
                    options = listOf(
                        30 to stringResource(R.string.fps_30),
                        60 to stringResource(R.string.fps_60),
                        0 to stringResource(R.string.fps_unlimited),
                    ),
                    selected = c.frameRate,
                    onSelect = { fps -> vm.updateConfig { it.copy(frameRate = fps) } },
                )
                if (c.frameRate == 60 || c.frameRate == 0) {
                    StatusLine(stringResource(R.string.settings_framerate_ds2_warn), Level.WARN)
                }
            }

            val context = androidx.compose.ui.platform.LocalContext.current
            val systemHasVulkan13 = remember(context) {
                context.packageManager.hasSystemFeature(
                    android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
                    0x403000,
                )
            }
            val customDriverActive = remember(vm.activeDriver) { vm.activeDriver != null }
            val zeroFgLikelyUnsupported = !systemHasVulkan13 && !customDriverActive

            SettingSegmented(
                title = stringResource(R.string.settings_framegen),
                subtitle = stringResource(R.string.settings_framegen_sub),
                options = listOf(
                    FrameGenMode.OFF to stringResource(R.string.framegen_off),
                    FrameGenMode.PERFORMANCE to stringResource(R.string.framegen_performance),
                    FrameGenMode.BALANCED to stringResource(R.string.framegen_balanced),
                    FrameGenMode.QUALITY to stringResource(R.string.framegen_quality),
                ),
                selected = c.frameGen,
                onSelect = { fg -> vm.updateConfig { it.copy(frameGen = fg) } },
            )
            if (zeroFgLikelyUnsupported) {
                StatusLine(stringResource(R.string.settings_framegen_vk13_warn), Level.WARN)
            }
            if (c.frameGen != FrameGenMode.OFF) {
                SettingSegmented(
                    title = stringResource(R.string.settings_framegen_mult),
                    subtitle = stringResource(R.string.settings_framegen_mult_sub),
                    options = listOf(2 to "2x", 4 to "4x"),
                    selected = c.frameGenMultiplier,
                    onSelect = { m -> vm.updateConfig { it.copy(frameGenMultiplier = m) } },
                )
            }

            SettingSegmented(
                title = stringResource(R.string.settings_resolution),
                subtitle = stringResource(R.string.perf_resolution_sub),
                options = InternalResolution.optionsFor(vm.selectedGame).map { it to it.label },
                selected = c.resolution,
                onSelect = { r -> vm.updateConfig { it.copy(resolution = r) } },
            )
            SettingSwitch(
                title = stringResource(R.string.settings_drs),
                subtitle = stringResource(
                    if (c.resolution.scale == 1 && c.resolution.percent > 50) R.string.settings_drs_sub
                    else R.string.settings_drs_unavailable,
                ),
                checked = c.dynamicResolution && c.resolution.scale == 1 && c.resolution.percent > 50,
                enabled = c.resolution.scale == 1 && c.resolution.percent > 50,
                onChange = { v -> vm.updateConfig { it.copy(dynamicResolution = v) } },
            )
            when {
                c.resolution.percent < 100 && c.resolution.scale == 1 -> StatusLine(
                    stringResource(R.string.perf_resolution_low, (c.resolution.pixelFactor * 100).roundToInt()),
                    Level.INFO,
                )
                c.resolution.scale >= 2 -> StatusLine(
                    stringResource(R.string.perf_resolution_high, c.resolution.pixelFactor.roundToInt()),
                    Level.WARN,
                )
            }

            SettingSegmented(
                title = stringResource(R.string.settings_fps_meter),
                options = listOf(
                    0 to stringResource(R.string.fps_meter_off),
                    1 to stringResource(R.string.fps_meter_simple),
                    2 to stringResource(R.string.fps_meter_full),
                ),
                selected = c.fpsLevel,
                onSelect = { lvl -> vm.updateConfig { it.withFpsLevel(lvl) } },
            )
        }

        // Imagem e filtros
        SectionCard(stringResource(R.string.settings_image), Icons.Filled.Wallpaper) {
            SettingSegmented(
                title = stringResource(R.string.settings_upscaler),
                options = listOf(
                    "bilinear" to stringResource(R.string.upscaler_bilinear),
                    "cas" to stringResource(R.string.upscaler_cas),
                    "fsr" to stringResource(R.string.upscaler_fsr),
                ),
                selected = c.presentEffect,
                onSelect = { v -> vm.updateConfig { it.copy(presentEffect = v) } },
            )

            if (c.presentEffect == "cas") {
                SettingSlider(
                    title = stringResource(R.string.settings_sharpness),
                    value = c.casSharpness.toFloat(),
                    range = 0f..1f,
                    label = { v -> "${(v * 100).roundToInt()}%" },
                ) { v -> vm.updateConfig { it.copy(casSharpness = v.toDouble()) } }
            } else if (c.presentEffect == "fsr") {
                SettingSlider(
                    title = stringResource(R.string.settings_sharpness),
                    value = (2.0 - c.fsrSharpness).toFloat().coerceIn(0f, 2f),
                    range = 0f..2f,
                    label = { v -> "${(v * 50).roundToInt()}%" },
                ) { v -> vm.updateConfig { it.copy(fsrSharpness = (2.0 - v).coerceIn(0.0, 2.0)) } }
            }

            SettingSegmented(
                title = stringResource(R.string.settings_fxaa),
                options = listOf(
                    "none" to stringResource(R.string.fxaa_none),
                    "fxaa" to stringResource(R.string.fxaa_normal),
                    "fxaa_extreme" to stringResource(R.string.fxaa_extreme),
                ),
                selected = c.fxaa,
                onSelect = { v -> vm.updateConfig { it.copy(fxaa = v) } },
            )

            SettingDropdown(
                title = stringResource(R.string.settings_anisotropic),
                options = listOf(
                    -1 to stringResource(R.string.aniso_game),
                    0 to stringResource(R.string.fxaa_none),
                    1 to "1x",
                    2 to "2x",
                    3 to "4x",
                    4 to "8x",
                    5 to "16x",
                ),
                selected = c.anisotropic,
                onSelect = { v -> vm.updateConfig { it.copy(anisotropic = v) } },
            )

            SettingSegmented(
                title = stringResource(R.string.settings_aspect),
                options = listOf(
                    "original" to stringResource(R.string.aspect_original),
                    "stretch" to stringResource(R.string.aspect_stretch),
                ),
                selected = c.aspect,
                onSelect = { v -> vm.updateConfig { it.copy(aspect = v) } },
            )

            SettingSegmented(
                title = stringResource(R.string.settings_orientation),
                options = listOf(
                    GameOrientation.LANDSCAPE to stringResource(R.string.orientation_landscape),
                    GameOrientation.PORTRAIT to stringResource(R.string.orientation_portrait),
                    GameOrientation.AUTO to stringResource(R.string.orientation_auto),
                ),
                selected = vm.gameOrientation,
                onSelect = vm::setGameOrientation,
            )
        }

        // Audio
        SectionCard(stringResource(R.string.settings_audio_title), Icons.AutoMirrored.Filled.VolumeUp) {
            SettingSlider(
                title = stringResource(R.string.settings_volume),
                value = c.volume.toFloat(),
                range = 0f..100f,
                label = { v -> "${v.roundToInt()}%" },
            ) { v -> vm.updateConfig { it.copy(volume = v.roundToInt().coerceIn(0, 100)) } }
        }
    }
}

@Composable
private fun PresetCard(
    name: String,
    desc: String,
    socs: String,
    selected: Boolean,
    recommended: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                if (recommended) {
                    Spacer(Modifier.width(8.dp))
                    Pill(stringResource(R.string.preset_badge_rec), BonfireColors.Ok)
                }
            }
            Text(desc, style = MaterialTheme.typography.bodySmall)
            Text(socs, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
