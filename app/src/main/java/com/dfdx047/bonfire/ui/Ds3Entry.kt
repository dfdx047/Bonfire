// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.dfdx047.bonfire.R

/**
 * O app DS3 Recomp (Lazaer-YZY/ds3-recomp, GPL-3.0), quando instalado: o Bonfire roda o DS3 com o mesmo runtime
 * (pacote ds3/), mas continua oferecendo abrir o app original na tela de jogos do DS3.
 */
object Ds3Entry {
    const val PACKAGE = "com.lazaer.ds3"
    const val RELEASES_URL = "https://github.com/Lazaer-YZY/ds3-recomp/releases"

    fun isInstalled(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(PACKAGE) != null

    /** O DS3 Recomp so foi feito e testado com Turnip em Adreno. */
    fun isAdreno(): Boolean = android.os.Build.HARDWARE.contains("qcom", ignoreCase = true) ||
        android.os.Build.SOC_MANUFACTURER.equals("Qualcomm", ignoreCase = true)

    fun launch(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun openReleases(context: Context) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: ActivityNotFoundException) {
        }
    }
}

