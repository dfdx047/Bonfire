// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dfdx047.bonfire.BuildConfig
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class AppUpdateInfo(
    val tag: String,
    val versionName: String,
    val title: String,
    val htmlUrl: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val changelogPt: String,
    val changelogEn: String,
    val changelogEs: String,
    val isNewer: Boolean,
) {
    fun changelogFor(lang: String): String = when (lang.lowercase()) {
        "pt" -> changelogPt.ifBlank { changelogEn.ifBlank { changelogEs } }
        "es" -> changelogEs.ifBlank { changelogEn.ifBlank { changelogPt } }
        else -> changelogEn.ifBlank { changelogPt.ifBlank { changelogEs } }
    }
}

/**
 * Verificador e instalador de atualizacoes via GitHub Releases (dfdx047/Bonfire),
 * com previa do changelog nos 3 idiomas (PT-BR / EN / ES).
 */
object AppUpdater {
    private const val RELEASES_API = "https://api.github.com/repos/dfdx047/Bonfire/releases?per_page=5"
    private const val RAW_BASE = "https://raw.githubusercontent.com/dfdx047/Bonfire/main"

    fun checkLatest(
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
    ): AppUpdateInfo? {
        val json = httpGetText(RELEASES_API) ?: return null
        return parseReleasesJson(
            json = json,
            currentVersion = currentVersion,
            currentVersionCode = currentVersionCode,
            fallbackChangelogFetcher = ::fetchTopChangelogSection,
        )
    }

    internal fun parseReleasesJson(
        json: String,
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        fallbackChangelogFetcher: (String, String) -> String = { _, _ -> "" },
    ): AppUpdateInfo? {
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val rel = arr.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name", "").trim()
            if (tag.isEmpty()) continue
            val assets = rel.optJSONArray("assets") ?: continue
            var apkName = ""
            var apkUrl = ""
            var apkSize = 0L
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true) && !name.contains("debug", ignoreCase = true)) {
                    apkName = name
                    apkUrl = a.optString("browser_download_url", "")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
            if (apkUrl.isEmpty()) continue

            val versionName = tag.removePrefix("v").removePrefix("V")
            val body = rel.optString("body", "")
            val parsed = parseMultilingualNotes(body)
            val pt = parsed["pt"].orEmpty().ifBlank { fallbackChangelogFetcher("CHANGELOG.pt-BR.md", versionName) }
            val en = parsed["en"].orEmpty().ifBlank { fallbackChangelogFetcher("CHANGELOG.md", versionName) }
            val es = parsed["es"].orEmpty().ifBlank { fallbackChangelogFetcher("CHANGELOG.es.md", versionName) }
            val remoteVersionCode = extractVersionCode(body)

            return AppUpdateInfo(
                tag = tag,
                versionName = versionName,
                title = rel.optString("name", tag).ifBlank { tag },
                htmlUrl = rel.optString("html_url", "https://github.com/dfdx047/Bonfire/releases"),
                apkName = apkName,
                apkUrl = apkUrl,
                apkSize = apkSize,
                changelogPt = pt.ifBlank { cleanMarkdown(body) },
                changelogEn = en.ifBlank { cleanMarkdown(body) },
                changelogEs = es.ifBlank { cleanMarkdown(body) },
                isNewer = isUpdateNewer(versionName, currentVersion, remoteVersionCode, currentVersionCode),
            )
        }
        return null
    }

    internal fun extractVersionCode(body: String): Int? =
        Regex("""versionCode\s*[:=]?\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(body)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()

    internal fun isUpdateNewer(
        remoteVersion: String,
        currentVersion: String,
        remoteVersionCode: Int? = null,
        currentVersionCode: Int = 0,
    ): Boolean {
        val cmp = compareVersions(remoteVersion, currentVersion)
        if (cmp != 0) return cmp > 0
        if (remoteVersionCode != null && currentVersionCode > 0) {
            return remoteVersionCode > currentVersionCode
        }
        return false
    }

    fun downloadApk(
        ctx: Context,
        info: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { if (it.isFile) it.delete() }
        val dst = File(dir, info.apkName.ifBlank { "Bonfire-${info.tag}.apk" })

        val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Bonfire/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: info.apkSize
            val buf = ByteArray(64 * 1024)
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dst).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                }
            }
            if (downloaded <= 0L || total > 0L && downloaded != total) {
                dst.delete()
                error(ctx.getString(com.dfdx047.bonfire.R.string.update_incomplete, downloaded, total))
            }
            return dst
        } finally {
            conn.disconnect()
        }
    }

    fun launchInstaller(ctx: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(settingsIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        return true
    }

    fun defaultPreviewLanguage(): String {
        return when (Locale.getDefault().language.lowercase()) {
            "pt" -> "pt"
            "es" -> "es"
            else -> "en"
        }
    }

    internal fun compareVersions(a: String, b: String): Int {
        fun parts(v: String): List<Int> =
            v.removePrefix("v").removePrefix("V")
                .substringBefore('-')
                .split('.')
                .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val da = pa.getOrElse(i) { 0 }
            val db = pb.getOrElse(i) { 0 }
            if (da != db) return da.compareTo(db)
        }
        return 0
    }

    internal fun parseMultilingualNotes(body: String): Map<String, String> {
        val out = mutableMapOf<String, StringBuilder>()
        var current: String? = null
        for (rawLine in body.lines()) {
            val line = rawLine.trim()
            val isHeading2 = line.startsWith("## ") && !line.startsWith("###")
            val isHeading3 = line.startsWith("###")
            when {
                (isHeading2 || isHeading3) && (
                    line.contains("Português", ignoreCase = true) ||
                        line.contains("Portugues", ignoreCase = true) ||
                        line.contains("(PT-BR)", ignoreCase = true) ||
                        line.contains("Novidades", ignoreCase = true)
                    ) -> {
                    current = "pt"
                    continue
                }
                (isHeading2 || isHeading3) && (
                    line.contains("English", ignoreCase = true) ||
                        line.contains("(EN)", ignoreCase = true) ||
                        line.contains("What's new", ignoreCase = true)
                    ) -> {
                    current = "en"
                    continue
                }
                (isHeading2 || isHeading3) && (
                    line.contains("Español", ignoreCase = true) ||
                        line.contains("Espanol", ignoreCase = true) ||
                        line.contains("(ES)", ignoreCase = true) ||
                        line.contains("Novedades", ignoreCase = true)
                    ) -> {
                    current = "es"
                    continue
                }
                line == "---" -> {
                    current = null
                    continue
                }
            }
            if (current != null && line.isNotEmpty() && !line.startsWith("<")) {
                out.getOrPut(current!!) { StringBuilder() }.appendLine(cleanMarkdownLine(line))
            }
        }
        return out.mapValues { it.value.toString().trim() }
    }

    private fun fetchTopChangelogSection(fileName: String, versionName: String): String {
        val raw = httpGetText("$RAW_BASE/$fileName") ?: return ""
        val lines = raw.lines()
        val sb = StringBuilder()
        var capturing = false
        for (l in lines) {
            val t = l.trim()
            if (t.startsWith("## ")) {
                if (capturing) break
                if (t.contains(versionName, ignoreCase = true) || sb.isEmpty()) {
                    capturing = true
                }
                continue
            }
            if (!capturing) continue
            if (t == "---") break
            if (t.startsWith("<") || t.startsWith("**Download") || t.startsWith("**Descarga")) continue
            if (t.isNotEmpty()) sb.appendLine(cleanMarkdownLine(t))
        }
        return sb.toString().trim()
    }

    private fun cleanMarkdown(text: String): String =
        text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("<") && it != "---" }
            .joinToString("\n") { cleanMarkdownLine(it) }

    private fun cleanMarkdownLine(line: String): String =
        line.replace(Regex("^###\\s*"), "")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")

    private fun httpGetText(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 10_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Bonfire/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
