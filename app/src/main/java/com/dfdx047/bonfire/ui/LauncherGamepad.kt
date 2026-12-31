// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui

import android.view.InputDevice
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dfdx047.bonfire.ui.theme.BonfireColors

enum class GamepadAction {
    LEFT,
    RIGHT,
    UP,
    DOWN,
    CONFIRM,
    BACK,
    L1,
    R1,
    X,
    Y,
    START,
}

fun hasConnectedGamepad(): Boolean = runCatching {
    InputDevice.getDeviceIds().any { id ->
        val dev = InputDevice.getDevice(id) ?: return@any false
        if (dev.isVirtual) return@any false
        val src = dev.sources
        ((src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) ||
            ((src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
    }
}.getOrDefault(false)

data class NavHint(val key: String, val label: String)

/**
 * Legenda de navegacao ultra-compacta e discreta para modo controle.
 * Aparece automaticamente ao usar o controle (ou com controle conectado) e some ao tocar na tela.
 */
@Composable
fun CompactNavLegend(
    visible: Boolean,
    hints: List<NavHint>,
    modifier: Modifier = Modifier,
    surfaceColor: Color = Color(0xBB0C0A08),
    borderColor: Color = BonfireColors.StoneBorder.copy(alpha = 0.75f),
    keyBg: Color = Color(0xFF231D18),
    keyFg: Color = BonfireColors.EmberHover,
    labelFg: Color = BonfireColors.Ash,
) {
    AnimatedVisibility(
        visible = visible && hints.isNotEmpty(),
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .background(surfaceColor, RoundedCornerShape(999.dp))
                .border(0.75.dp, borderColor, RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            hints.forEach { hint ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .background(keyBg, RoundedCornerShape(4.dp))
                            .border(0.5.dp, borderColor, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = hint.key,
                            color = keyFg,
                            fontSize = 9.sp,
                            lineHeight = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = hint.label,
                        color = labelFg,
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
