// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.dfdx047.bonfire.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.DarkMode
import com.dfdx047.bonfire.data.ThemeMode

/**
 * Paleta Fogueira (extraida de Fogueira.dc.html):
 * preto abissal, pedra envelhecida, pergaminho/cinza claro, brasa laranja e ouro quente.
 */
object BonfireColors {
    val Abyss = Color(0xFF050505)
    val StoneDark = Color(0xFF0E0C0A)
    val StoneCard = Color(0xFF171310)
    val StoneHigh = Color(0xFF211B16)
    val StoneBorder = Color(0xFF342A21)

    val Parchment = Color(0xFFECE4D2)
    val WarmText = Color(0xFFD9D2C3)
    val Ash = Color(0xFFB3AA9A)

    val Ember = Color(0xFFFFA24A)
    val EmberHover = Color(0xFFFFCF99)
    val Flame = Color(0xFFE65A14)
    val Cinder = Color(0xFF8A3A12)
    val DeepCinder = Color(0xFF3E1908)

    val Ok = Color(0xFF6BBF7A)
    val Warn = Color(0xFFE8A44A)
    val Error = Color(0xFFD9534F)
}

val CinzelFamily = FontFamily(
    Font(
        resId = R.font.cinzel_regular,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400)),
    ),
    Font(
        resId = R.font.cinzel_regular,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        resId = R.font.cinzel_regular,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
)

val CormorantFamily = FontFamily(
    Font(
        resId = R.font.cormorant_garamond_regular,
        weight = FontWeight.Medium,
        style = FontStyle.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
    Font(
        resId = R.font.cormorant_garamond_italic,
        weight = FontWeight.Medium,
        style = FontStyle.Italic,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
)

private val BonfireDark = darkColorScheme(
    primary = BonfireColors.Ember,
    onPrimary = Color(0xFF1A0D04),
    primaryContainer = BonfireColors.DeepCinder,
    onPrimaryContainer = BonfireColors.EmberHover,
    secondary = BonfireColors.Ash,
    onSecondary = Color(0xFF1A1612),
    secondaryContainer = Color(0xFF28221C),
    onSecondaryContainer = BonfireColors.Parchment,
    tertiary = BonfireColors.Flame,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF471C08),
    onTertiaryContainer = BonfireColors.EmberHover,
    background = BonfireColors.Abyss,
    onBackground = BonfireColors.Parchment,
    surface = BonfireColors.StoneDark,
    onSurface = BonfireColors.Parchment,
    surfaceVariant = BonfireColors.StoneHigh,
    onSurfaceVariant = BonfireColors.Ash,
    surfaceContainer = BonfireColors.StoneCard,
    surfaceContainerHigh = BonfireColors.StoneHigh,
    surfaceContainerHighest = Color(0xFF2A221C),
    outline = Color(0xFF5D4D3F),
    outlineVariant = BonfireColors.StoneBorder,
    error = BonfireColors.Error,
)

private val BonfireLight = lightColorScheme(
    primary = Color(0xFF8A3A12),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDFC7),
    onPrimaryContainer = Color(0xFF331100),
    secondary = Color(0xFF5E5245),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6DDD0),
    onSecondaryContainer = Color(0xFF1F1A14),
    tertiary = Color(0xFFB34712),
    onTertiary = Color.White,
    background = Color(0xFFF6F2EB),
    onBackground = Color(0xFF1C1713),
    surface = Color(0xFFF6F2EB),
    onSurface = Color(0xFF1C1713),
    surfaceVariant = Color(0xFFE8E0D4),
    onSurfaceVariant = Color(0xFF544B41),
    surfaceContainer = Color(0xFFEDE6DC),
    surfaceContainerHigh = Color(0xFFE4DBCE),
    outline = Color(0xFF807466),
    outlineVariant = Color(0xFFD0C5B6),
    error = Color(0xFFBA1A1A),
)

private val BonfireTypography = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontFamily = CinzelFamily, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp),
        headlineSmall = t.headlineSmall.copy(fontFamily = CinzelFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleLarge = t.titleLarge.copy(fontFamily = CinzelFamily, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp),
    )
}

val BonfireTitleStyle = TextStyle(
    fontFamily = CinzelFamily,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = 3.5.sp,
)

val BonfireSubtitleStyle = TextStyle(
    fontFamily = CormorantFamily,
    fontWeight = FontWeight.Medium,
    fontStyle = FontStyle.Italic,
)

val BonfireMenuStyle = TextStyle(
    fontFamily = CinzelFamily,
    fontWeight = FontWeight.Normal,
    letterSpacing = 4.sp,
)

@Composable
fun DarkSoulsTheme(
    themeMode: ThemeMode = ThemeMode.BONFIRE,
    darkMode: DarkMode = DarkMode.DARK,
    content: @Composable () -> Unit,
) {
    val dark = when (darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = when {
        themeMode == ThemeMode.MATERIAL_YOU && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> BonfireDark
        else -> BonfireLight
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = BonfireTypography,
        content = content,
    )
}
