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
 * Dark Souls III nao roda dentro do Bonfire: e o port de PS4 do DS3 Recomp (Lazaer-YZY/ds3-recomp, GPL-3.0),
 * um app proprio que recompila o jogo no aparelho e depende do Turnip (so Adreno). O Bonfire so o abre.
 */
object Ds3Entry {
    const val PACKAGE = "com.ds3recomp.android"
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

/** Chip "DS3" da barra de jogos: abre o DS3 Recomp ou explica como obte-lo. */
@Composable
fun Ds3Chip() {
    val context = LocalContext.current
    var showInfo by remember { mutableStateOf(false) }
    FilterChip(
        selected = false,
        onClick = { if (!Ds3Entry.launch(context)) showInfo = true },
        label = { Text("DS3", maxLines = 1) },
    )
    if (showInfo) {
        val adreno = Ds3Entry.isAdreno()
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(stringResource(R.string.ds3_title)) },
            text = {
                Text(
                    stringResource(R.string.ds3_not_installed) +
                        if (adreno) "" else "\n\n" + stringResource(R.string.ds3_not_adreno),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showInfo = false
                    Ds3Entry.openReleases(context)
                }) { Text(stringResource(R.string.ds3_open_releases)) }
            },
            dismissButton = {
                TextButton(onClick = { showInfo = false }) { Text(stringResource(R.string.cfg_back)) }
            },
        )
    }
}
