// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import br.com.stationz.cloud.StationCloud
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/**
 * Ponte entre o Bonfire e a biblioteca stationz-cloud:
 * - gera `files/stationz/conquistas.json` com todas as conquistas (desbloqueadas e bloqueadas)
 *   de Dark Souls 1 e Dark Souls II no formato documentado em guia/04-conquistas.md;
 * - soma conquistas do backup local (`StationCloud.lastBackup`) apos uma restauracao da nuvem
 *   para nunca perder uma conquista ja obtida (guia/03-save-na-nuvem.md, item 4);
 * - dispara sincronizacao e consulta do rodape fora da thread principal.
 */
object StationZCloudBridge {
    private const val MAX_ICON_BYTES = 256L * 1024L
    private const val FILETIME_EPOCH_DIFF = 116444736000000000L
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bonfire-stationz-cloud").apply { isDaemon = true }
    }

    fun achievementsFile(context: Context): File = File(context.filesDir, "stationz/conquistas.json")

    /** Exporta o `conquistas.json` com escrita atomica (arquivo temporario + renameTo). */
    fun exportAchievementsJson(context: Context): File? = runCatching {
        AppPaths.init(context.applicationContext)
        val catalogs = listOf(SoulsGame.DS1, SoulsGame.DS2, SoulsGame.DS3)
            .map { Achievements.load(it) }
            .filter { it.gameImported && it.items.isNotEmpty() }
        if (catalogs.isEmpty()) return null

        val json = buildAchievementsJson(catalogs)
        val dst = achievementsFile(context)
        dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(dst)) {
            dst.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
        dst
    }.getOrNull()

    /** Gera o JSON no schema Station-Z (`{"conquistas":[...]}`). Pure/testavel em JVM. */
    internal fun buildAchievementsJson(catalogs: List<AchievementsCatalog>): String {
        val arr = JSONArray()
        for (cat in catalogs) {
            for (item in cat.items) {
                val o = JSONObject()
                o.put("id", "${cat.game.id}_${item.id}")
                o.put("titulo", item.label.ifBlank { "${cat.game.displayName} #${item.id}" })
                val desc = if (item.unlocked) {
                    item.description.ifBlank { item.unachieved }
                } else {
                    item.unachieved.ifBlank { item.description }
                }
                if (desc.isNotBlank()) o.put("texto", desc)
                val icon = item.iconFile?.takeIf { it.isFile && it.length() in 9L..MAX_ICON_BYTES }
                if (icon != null) o.put("imagem_local", icon.absolutePath)
                if (item.unlocked) {
                    val iso = filetimeToIsoUtc(item.unlockedAt) ?: epochMsToIsoUtc(System.currentTimeMillis())
                    o.put("desbloqueada_em", iso)
                } else {
                    o.put("desbloqueada_em", JSONObject.NULL)
                }
                arr.put(o)
            }
        }
        return JSONObject().put("conquistas", arr).toString(2)
    }

    internal fun filetimeToIsoUtc(filetime: Long): String? {
        if (filetime <= FILETIME_EPOCH_DIFF) return null
        val epochMs = (filetime - FILETIME_EPOCH_DIFF) / 10_000L
        return epochMsToIsoUtc(epochMs)
    }

    internal fun epochMsToIsoUtc(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(epochMs))
    }

    /** Exporta conquistas atualizadas sem bloquear a UI. */
    fun exportAchievementsAsync(context: Context) {
        val app = context.applicationContext
        io.execute { exportAchievementsJson(app) }
    }

    /** Exporta conquistas e entrega save/conquistas ao app Station-Z fora da thread principal. */
    fun exportAndSyncAsync(context: Context) {
        val app = context.applicationContext
        io.execute {
            exportAchievementsJson(app)
            runCatching { StationCloud.sync(app) }
        }
    }

    /** Consulta o modo do rodape de conquista sem rede e fora da thread principal (guia/05). */
    fun queryFooterModeAsync(context: Context, onResult: (Int) -> Unit) {
        val app = context.applicationContext
        io.execute {
            val mode = runCatching { StationCloud.footerMode(app) }.getOrDefault(StationCloud.FOOTER_NONE)
            onResult(mode)
        }
    }

    /**
     * Apos uma restauracao da nuvem (`StationCloudGate.EXTRA_RESTORED == true`), une as conquistas
     * gravadas no backup anterior (`StationCloud.lastBackup`) com as restauradas, preservando a
     * data mais antiga de cada conquista (guia/03-save-na-nuvem.md, item 4).
     */
    fun mergeAchievementsFromLastBackup(context: Context) {
        runCatching {
            AppPaths.init(context.applicationContext)
            val backupZip = StationCloud.lastBackup(context) ?: return
            if (!backupZip.isFile) return

            ZipFile(backupZip).use { zf ->
                for (game in listOf(SoulsGame.DS1, SoulsGame.DS2, SoulsGame.DS3)) {
                    val entryName = if (game.isPs4) {
                        "save/user_data/${game.id}/achievements/${game.titleIdHex}.toml"
                    } else {
                        "save/${game.id}/achievements/${game.titleIdHex}.toml"
                    }
                    val entry = zf.getEntry(entryName) ?: continue
                    val backupText = zf.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val backupUnlocks = parseUnlockTomlText(backupText)
                    if (backupUnlocks.isEmpty()) continue

                    val target = if (game.isPs4) {
                        File(AppPaths.userDataDir(game), "achievements/${game.titleIdHex}.toml")
                    } else {
                        File(AppPaths.runtimeUserDataDir(game), "achievements/${game.titleIdHex}.toml")
                    }
                    val restoredUnlocks = if (target.isFile) {
                        parseUnlockTomlText(target.readText(Charsets.UTF_8))
                    } else {
                        emptyMap()
                    }
                    val merged = mergeUnlockMaps(backupUnlocks, restoredUnlocks)
                    if (merged != restoredUnlocks) {
                        target.parentFile?.mkdirs()
                        val tmp = File(target.parentFile, "${target.name}.tmp")
                        tmp.writeText(formatUnlockToml(merged), Charsets.UTF_8)
                        if (!tmp.renameTo(target)) {
                            target.writeText(formatUnlockToml(merged), Charsets.UTF_8)
                            tmp.delete()
                        }
                    }
                }
            }
            exportAchievementsJson(context)
        }
    }

    internal fun parseUnlockTomlText(text: String): Map<Int, Long> {
        val out = LinkedHashMap<Int, Long>()
        var curId: Int? = null
        var curUnlocked = false
        var curTime = 0L

        fun commit() {
            val id = curId ?: return
            if (curUnlocked) {
                val prev = out[id]
                if (prev == null || (curTime > 0L && (prev == 0L || curTime < prev))) {
                    out[id] = curTime
                }
            }
        }

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("[")) {
                commit()
                curId = null
                curUnlocked = false
                curTime = 0L
                val dotted = Regex("""^\[(?:unlocked|achievements)\.(\d+)]$""").matchEntire(line)
                if (dotted != null) {
                    curId = dotted.groupValues[1].toIntOrNull()
                    curUnlocked = true
                }
                return@forEach
            }
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            val key = line.substring(0, eq).trim()
            val valStr = line.substring(eq + 1).trim().trim('"')
            when (key) {
                "id" -> {
                    curId = valStr.toIntOrNull()
                    curUnlocked = true
                }
                "unlocked" -> curUnlocked = valStr.equals("true", ignoreCase = true)
                "filetime", "unlocked_at", "unlocked_at_filetime", "timestamp" -> {
                    curTime = valStr.toLongOrNull() ?: curTime
                }
            }
        }
        commit()
        return out
    }

    /** Uniao dos dois mapas mantendo a data valida mais antiga (menor FILETIME > 0) de cada conquista. */
    internal fun mergeUnlockMaps(a: Map<Int, Long>, b: Map<Int, Long>): Map<Int, Long> {
        val out = LinkedHashMap<Int, Long>(a)
        for ((id, ts) in b) {
            val prev = out[id]
            out[id] = when {
                prev == null -> ts
                prev <= 0L -> ts
                ts <= 0L -> prev
                else -> minOf(prev, ts)
            }
        }
        return out.toSortedMap()
    }

    internal fun formatUnlockToml(unlocks: Map<Int, Long>): String = buildString {
        for ((id, filetime) in unlocks.toSortedMap()) {
            append("[unlocked.").append(id).append("]\n")
            append("unlocked = true\n")
            if (filetime > 0L) {
                append("filetime = ").append(filetime).append('\n')
            }
            append('\n')
        }
    }
}
