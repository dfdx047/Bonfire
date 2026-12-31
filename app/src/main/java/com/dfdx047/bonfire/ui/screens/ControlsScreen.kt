// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import com.dfdx047.bonfire.controls.ControlLayoutStore
import com.dfdx047.bonfire.controls.ControlsEditorActivity
import com.dfdx047.bonfire.controls.PadMapperActivity
import com.dfdx047.bonfire.data.ButtonBadge
import com.dfdx047.bonfire.data.ControlStyle
import com.dfdx047.bonfire.data.Directional
import com.dfdx047.bonfire.data.TouchMode
import com.dfdx047.bonfire.ui.LauncherViewModel
import com.dfdx047.bonfire.ui.components.ButtonRow
import com.dfdx047.bonfire.ui.components.SectionCard
import com.dfdx047.bonfire.ui.components.SettingDropdown
import com.dfdx047.bonfire.ui.components.SettingSegmented
import com.dfdx047.bonfire.ui.components.SettingSlider
import com.dfdx047.bonfire.ui.components.SettingSwitch
import kotlin.math.roundToInt

@Composable
fun ControlsScreen(vm: LauncherViewModel) {
    val c = vm.config
    val context = LocalContext.current
    var confirmReset by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(stringResource(R.string.settings_controls), Icons.Filled.Gamepad, subtitle = stringResource(R.string.settings_touch_sub)) {
            SettingSegmented(
                title = stringResource(R.string.settings_touch),
                subtitle = stringResource(R.string.settings_touch_mode_sub),
                options = listOf(
                    TouchMode.AUTO to stringResource(R.string.touch_mode_auto),
                    TouchMode.ON to stringResource(R.string.touch_mode_on),
                    TouchMode.OFF to stringResource(R.string.touch_mode_off),
                ),
                selected = vm.touchMode,
                onSelect = vm::setTouchMode,
            )

            SettingSegmented(
                title = stringResource(R.string.ingame_directional),
                subtitle = stringResource(R.string.settings_directional_sub),
                options = listOf(
                    Directional.STICK to stringResource(R.string.directional_stick),
                    Directional.DPAD to stringResource(R.string.directional_dpad),
                ),
                selected = vm.directional,
                onSelect = vm::setDirectional,
            )

            SettingDropdown(
                title = stringResource(R.string.settings_touch_style),
                options = listOf(
                    ControlStyle.SOULS to stringResource(R.string.ctl_style_souls),
                    ControlStyle.MINIMAL to stringResource(R.string.ctl_style_minimal),
                    ControlStyle.XBOX to "Xbox",
                    ControlStyle.PLAYSTATION to "PlayStation",
                    ControlStyle.NINTENDO to "Nintendo",
                ),
                selected = vm.controlStyle,
                onSelect = vm::setControlStyle,
            )

            if (vm.controlStyle.iconic) {
                SettingSegmented(
                    title = stringResource(R.string.ingame_badge),
                    options = listOf(
                        ButtonBadge.XBOX to "Xbox",
                        ButtonBadge.PLAYSTATION to "PS",
                        ButtonBadge.NINTENDO to "Nintendo",
                        ButtonBadge.NONE to stringResource(R.string.badge_none),
                    ),
                    selected = vm.buttonBadge,
                    onSelect = vm::setButtonBadge,
                )
            }

            SettingSlider(
                title = stringResource(R.string.settings_touch_opacity),
                value = vm.touchOpacity,
                range = 0.1f..1f,
                label = { v -> "${(v * 100).roundToInt()}%" },
            ) { vm.setTouchOpacity(it) }

            SettingSlider(
                title = stringResource(R.string.settings_touch_scale),
                value = vm.touchScale,
                range = 0.5f..1.6f,
                label = { v -> "${(v * 100).roundToInt()}%" },
            ) { vm.setTouchScale(it) }

            SettingSegmented(
                title = stringResource(R.string.settings_camera_mode),
                subtitle = stringResource(R.string.settings_camera_mode_sub),
                options = listOf(
                    false to stringResource(R.string.camera_mode_stick),
                    true to stringResource(R.string.camera_mode_delta),
                ),
                selected = vm.touchCameraDelta,
                onSelect = vm::setTouchCameraDelta,
            )

            SettingSlider(
                title = stringResource(R.string.settings_camera_sens),
                value = vm.touchCameraSensitivity,
                range = 0.3f..2.5f,
                label = { v -> "${(v * 100).roundToInt()}%" },
            ) { vm.setTouchCameraSensitivity(it) }

            SettingSwitch(
                stringResource(R.string.settings_auto_switch),
                stringResource(R.string.settings_auto_switch_sub),
                checked = vm.touchAutoSwitch,
                onChange = vm::setTouchAutoSwitch,
            )
            SettingSwitch(stringResource(R.string.settings_touch_haptics), checked = vm.touchHaptics, onChange = vm::setTouchHaptics)
            SettingSwitch(
                stringResource(R.string.settings_pause_menus),
                stringResource(R.string.settings_pause_menus_sub),
                checked = vm.pauseOnMenus,
                onChange = vm::setPauseOnMenus,
            )
            SettingSwitch(
                stringResource(R.string.settings_hide_overlay_buttons),
                stringResource(R.string.settings_hide_overlay_buttons_sub),
                checked = vm.hideOverlayButtons,
                onChange = vm::setHideOverlayButtons,
            )

            ButtonRow {
                FilledTonalButton(onClick = { context.startActivity(Intent(context, ControlsEditorActivity::class.java)) }) {
                    Icon(Icons.Filled.Edit, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_touch_edit))
                }
                OutlinedButton(onClick = { confirmReset = true }) {
                    Icon(Icons.Filled.RestartAlt, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.reset))
                }
            }
        }

        // Legenda Dark Souls
        SectionCard(
            stringResource(R.string.controls_scheme_title),
            Icons.Filled.SportsEsports,
            subtitle = stringResource(R.string.controls_scheme_sub),
        ) {
            val rows = listOf(
                "RB / RT" to stringResource(R.string.ctl_legend_rb_rt),
                "LB / LT" to stringResource(R.string.ctl_legend_lb_lt),
                "B" to stringResource(R.string.ctl_legend_b),
                "A / X / Y" to stringResource(R.string.ctl_legend_axy),
                "R3" to stringResource(R.string.ctl_legend_r3),
                "D-Pad" to stringResource(R.string.ctl_legend_dpad),
                "Start / Back" to stringResource(R.string.ctl_legend_start_back),
            )
            rows.forEachIndexed { idx, (btn, desc) ->
                Row(Modifier.fillMaxWidth()) {
                    Text(btn, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(104.dp))
                    Text(desc, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
                if (idx < rows.lastIndex) HorizontalDivider()
            }
        }

        // Controle fisico
        SectionCard(stringResource(R.string.settings_physical_pad), Icons.Filled.SportsEsports) {
            SettingSlider(
                title = stringResource(R.string.settings_deadzone),
                value = c.deadzone.toFloat(),
                range = 0f..0.5f,
                label = { v -> "${(v * 100).roundToInt()}%" },
            ) { v -> vm.updateConfig { it.copy(deadzone = v.toDouble()) } }

            FilledTonalButton(onClick = { context.startActivity(Intent(context, PadMapperActivity::class.java)) }) {
                Icon(Icons.Filled.SportsEsports, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.mapper_open))
            }

            SettingSwitch(stringResource(R.string.settings_rumble), checked = c.vibration) { on ->
                vm.updateConfig { it.copy(vibration = on) }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.settings_touch_reset_title)) },
            text = { Text(stringResource(R.string.settings_touch_reset_text)) },
            confirmButton = {
                TextButton(onClick = {
                    ControlLayoutStore.resetAll()
                    confirmReset = false
                }) { Text(stringResource(R.string.reset)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
