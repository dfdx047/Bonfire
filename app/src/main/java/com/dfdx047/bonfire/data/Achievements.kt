// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import androidx.appcompat.app.AppCompatDelegate
import org.json.JSONArray
import java.io.File
import java.util.Locale

data class AchievementItem(
    val id: Int,
    val imageId: Int,
    val label: String,
    val description: String,
    val unachieved: String,
    val gamerscore: Int,
    val secret: Boolean,
    val unlocked: Boolean,
    val unlockedAt: Long, // Windows FILETIME (100ns ticks since 1601-01-01)
    val iconFile: File?,
) {
    val unlockedAtEpochMs: Long
        get() = if (unlockedAt > 116444736000000000L) {
            (unlockedAt - 116444736000000000L) / 10_000L
        } else {
            0L
        }
}

data class AchievementsCatalog(
    val game: SoulsGame,
    val items: List<AchievementItem>,
    val gameImported: Boolean,
) {
    val unlockedCount: Int get() = items.count { it.unlocked }
    val totalCount: Int get() = items.size
    val earnedScore: Int get() = items.filter { it.unlocked }.sumOf { it.gamerscore }
    val totalScore: Int get() = items.sumOf { it.gamerscore }
}

/**
 * Carrega a lista de conquistas do XDBF do jogo (Dark Souls 1 ou Dark Souls II) via libsouls_meta.so
 * e combina com o estado de desbloqueio salvo pelo ReXGlue em achievements/<TITLE_ID>.toml.
 */
object Achievements {
    private const val FLAG_SHOW_UNACHIEVED = 0x8

    // Cache em memoria por (game, langId, xexLastModified) para evitar re-descriptografar o XEX a cada abertura
    private data class CacheKey(val game: SoulsGame, val langId: Int, val xexMtime: Long)
    private data class RawEntry(
        val id: Int,
        val imageId: Int,
        val label: String,
        val description: String,
        val unachieved: String,
        val gamerscore: Int,
        val secret: Boolean,
        val iconFile: File?,
    )

    private val rawCache = HashMap<CacheKey, List<RawEntry>>()

    fun iconDir(game: SoulsGame): File = File(AppPaths.cacheDir, "ach_icons/${game.id}")

    fun iconFileFor(game: SoulsGame, imageId: Int): File? {
        if (imageId <= 0) return null
        val f = File(iconDir(game), "$imageId.png")
        return if (f.isFile && f.length() > 8L) f else null
    }

    /**
     * Mapeia o idioma atual da launcher para o enum XLanguage da tabela XDBF XSTR do Xbox 360:
     * 1=EN, 2=JA, 3=DE, 4=FR, 5=ES, 6=IT, 7=KO, 8=ZH_TW, 9=PT, 10=ZH_CN, 11=PL, 12=RU.
     */
    fun currentXdbfLangId(): Int {
        val tag = AppCompatDelegate.getApplicationLocales()[0]?.language ?: Locale.getDefault().language
        return when (tag.lowercase(Locale.ROOT)) {
            "pt" -> 9  // Portuguese (fallback automatico para default/ingles no C++ se ausente)
            "es" -> 5  // Spanish
            "de" -> 3  // German
            "fr" -> 4  // French
            "it" -> 6  // Italian
            "ja" -> 2  // Japanese
            "ko" -> 7  // Korean
            "ru" -> 12 // Russian
            else -> 1  // English
        }
    }

    fun load(game: SoulsGame): AchievementsCatalog {
        if (game.isPs4) {
            return com.dfdx047.bonfire.ds3.Ds3Trophies.loadCatalog()
        }
        val xex = AppPaths.xexFile(game)
        if (!xex.isFile) {
            return AchievementsCatalog(game, emptyList(), gameImported = false)
        }
        val langId = currentXdbfLangId()
        val key = CacheKey(game, langId, xex.lastModified())
        val raw = synchronized(rawCache) { rawCache[key] } ?: parseXex(game, xex, langId).also {
            if (it.isNotEmpty()) synchronized(rawCache) { rawCache[key] = it }
        }
        val unlocks = loadUnlocks(game)
        val items = raw.map { r ->
            val u = unlocks[r.id]
            AchievementItem(
                id = r.id,
                imageId = r.imageId,
                label = r.label,
                description = r.description,
                unachieved = r.unachieved,
                gamerscore = r.gamerscore,
                secret = r.secret,
                unlocked = u != null,
                unlockedAt = u ?: 0L,
                iconFile = r.iconFile?.takeIf { it.isFile } ?: iconFileFor(game, r.imageId),
            )
        }
        return AchievementsCatalog(game, items, gameImported = true)
    }

    private fun parseXex(game: SoulsGame, xex: File, langId: Int): List<RawEntry> {
        val dir = iconDir(game).apply { mkdirs() }
        val json = SoulsMeta.readAchievementsJson(xex, langId, dir) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optInt("id", 0)
                    if (id == 0) continue
                    val imageId = o.optInt("imageId", 0)
                    val flags = o.optInt("flags", 0)
                    val secret = (flags and FLAG_SHOW_UNACHIEVED) == 0
                    val icon = File(dir, "$imageId.png").takeIf { imageId > 0 && it.isFile }
                    add(
                        RawEntry(
                            id = id,
                            imageId = imageId,
                            label = o.optString("label", "#$id"),
                            description = o.optString("desc", ""),
                            unachieved = o.optString("unachieved", ""),
                            gamerscore = o.optInt("score", 0),
                            secret = secret,
                            iconFile = icon,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Le os arquivos <TITLE_ID>.toml de desbloqueios do ReXGlue em ambos os caminhos
     * (user_data/<id>/achievements/ e <appDir>/<id>/achievements/ para retrocompatibilidade).
     */
    private fun loadUnlocks(game: SoulsGame): Map<Int, Long> {
        val out = HashMap<Int, Long>()
        val candidates = listOf(
            File(AppPaths.userDataDir(game), "achievements/${game.titleIdHex}.toml"),
            File(AppPaths.appDir, "${game.id}/achievements/${game.titleIdHex}.toml"),
        )
        for (file in candidates) {
            if (!file.isFile) continue
            parseUnlockToml(file, out)
        }
        return out
    }

    private fun parseUnlockToml(file: File, out: MutableMap<Int, Long>) {
        var curId: Int? = null
        var curUnlocked = false
        var curTime = 0L

        fun commit() {
            val id = curId ?: return
            if (curUnlocked) {
                val prev = out[id]
                if (prev == null || curTime > prev) {
                    out[id] = curTime
                }
            }
        }

        runCatching {
            file.forEachLine { rawLine ->
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) return@forEachLine
                if (line.startsWith("[")) {
                    commit()
                    curId = null
                    curUnlocked = false
                    curTime = 0L
                    // Suporta [unlocked.38] (ReXGlue), [achievements.38] e [[achievements]]
                    val dotted = Regex("""^\[(?:unlocked|achievements)\.(\d+)]$""").matchEntire(line)
                    if (dotted != null) {
                        curId = dotted.groupValues[1].toIntOrNull()
                        curUnlocked = true
                    }
                    return@forEachLine
                }
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEachLine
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
        }
    }
}
