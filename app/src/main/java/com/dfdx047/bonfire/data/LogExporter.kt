package com.dfdx047.bonfire.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.dfdx047.bonfire.BuildConfig
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.TurnipSupport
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
            )
            for (f in candidates) {
                if (!f.isFile) continue
                z.putNextEntry(ZipEntry(f.name))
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
