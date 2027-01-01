// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.dfdx047.bonfire.BuildConfig
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.TurnipSupport
import com.dfdx047.bonfire.ds3.Ds3Runtime
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object LogExporter {
    fun suggestedName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "Bonfire-logs-$stamp.zip"
    }

    private fun buildSummary(): String = buildString {
        appendLine("Bonfire Launcher ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        appendLine("SoC: ${DriverRepository.socName()}")
        appendLine("GPU: ${DriverRepository.gpuName(probe = false)}")
        appendLine("Turnip: ${TurnipSupport.detect()}")
        appendLine("Active driver: ${DriverRepository.activeDriverName() ?: "system"}")
        appendLine("Native ready: ${BuildConfig.NATIVE_READY}")
    }

    fun writeZip(out: OutputStream) {
        ZipOutputStream(out.buffered()).use { z ->
            z.putNextEntry(ZipEntry("device_info.txt"))
            z.write(buildSummary().toByteArray())
            z.closeEntry()

            val candidates = listOf(
                AppPaths.appLog,
                AppPaths.userToml(SoulsGame.DS1),
                AppPaths.userToml(SoulsGame.DS1_PC),
                AppPaths.userToml(SoulsGame.DS2),
                AppPaths.lastRunLog(SoulsGame.DS1),
                AppPaths.lastRunLog(SoulsGame.DS1_PC),
                AppPaths.lastRunLog(SoulsGame.DS2),
                AppPaths.lastRunLog(SoulsGame.DS3),
                AppPaths.userToml(SoulsGame.DS3),
                File(AppPaths.appDir, "ds3_settings.toml"),
                // DS3: o log do runtime (run-bionic.sh + bb-probe), o anterior e o que o Bonfire escreveu para ele
                File(AppPaths.logsDir, "android-game.prev.log"),
                File(AppPaths.internalDir, "ds3/bbport/logs/android-game.log"),
                File(AppPaths.internalDir, "ds3/bbport/logs/android-game.prev.log"),
                File(AppPaths.internalDir, "ds3/bbport/logs/aot-misses.log"),
                File(AppPaths.internalDir, "ds3/bbport/bionic-local.sh"),
                File(AppPaths.internalDir, "ds3/bbport/ctrl-live.state"),
            )
            for (f in candidates) {
                if (!f.isFile) continue
                z.putNextEntry(ZipEntry(if (f.path.contains("/ds3/bbport/")) "ds3/" + f.name else f.name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            // DS3 no Mali: pipelines que derrubaram o driver e o SPIR-V deles (tools/ds3/mali_layer)
            File(AppPaths.internalDir, "ds3/bbport/${Ds3Runtime.MALI_GUARD_DIR}").listFiles().orEmpty()
                .filter { it.isFile && it.length() > 0 }.sortedBy { it.name }.take(40).forEach { f ->
                    z.putNextEntry(ZipEntry("ds3/${Ds3Runtime.MALI_GUARD_DIR}/" + f.name))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            for (f in FrameCapture.files()) {
                z.putNextEntry(ZipEntry("capture/" + f.name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    fun saveToUri(ctx: Context, uri: Uri) {
        ctx.contentResolver.openOutputStream(uri)?.use { writeZip(it) }
            ?: error("Não foi possível gravar o pacote de logs.")
    }

    fun share(ctx: Context) {
        val dir = File(AppPaths.cacheDir, "shared_logs").apply { mkdirs() }
        val file = File(dir, suggestedName())
        file.outputStream().use { writeZip(it) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, suggestedName()))
    }
}
