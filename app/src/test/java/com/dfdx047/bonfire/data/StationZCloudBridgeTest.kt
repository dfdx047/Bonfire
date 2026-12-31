// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StationZCloudBridgeTest {
    @Test
    fun filetimeToIsoUtc_convertsKnownTimestamp() {
        // 2026-12-07T20:54:00Z = 1796676840000 ms since 1970-01-01
        val epochMs = 1796676840000L
        val filetime = epochMs * 10_000L + 116444736000000000L
        assertEquals("2026-12-07T20:54:00Z", StationZCloudBridge.filetimeToIsoUtc(filetime))
        assertNull(StationZCloudBridge.filetimeToIsoUtc(0L))
    }

    @Test
    fun buildAchievementsJson_containsUnlockedAndLockedWithStableIds() {
        val epochMs = 1796676840000L
        val filetime = epochMs * 10_000L + 116444736000000000L
        val cat = AchievementsCatalog(
            game = SoulsGame.DS1,
            gameImported = true,
            items = listOf(
                AchievementItem(
                    id = 1,
                    imageId = 10,
                    label = "Enkindle",
                    description = "Light bonfire flame.",
                    unachieved = "Light a bonfire.",
                    gamerscore = 15,
                    secret = false,
                    unlocked = true,
                    unlockedAt = filetime,
                    iconFile = null,
                ),
                AchievementItem(
                    id = 2,
                    imageId = 11,
                    label = "Estus Flask",
                    description = "Acquire Estus Flask.",
                    unachieved = "Acquire Estus Flask.",
                    gamerscore = 15,
                    secret = false,
                    unlocked = false,
                    unlockedAt = 0L,
                    iconFile = null,
                ),
            ),
        )
        val root = JSONObject(StationZCloudBridge.buildAchievementsJson(listOf(cat)))
        val arr = root.getJSONArray("conquistas")
        assertEquals(2, arr.length())

        val first = arr.getJSONObject(0)
        assertEquals("ds1_1", first.getString("id"))
        assertEquals("Enkindle", first.getString("titulo"))
        assertEquals("Light bonfire flame.", first.getString("texto"))
        assertEquals("2026-12-07T20:54:00Z", first.getString("desbloqueada_em"))

        val second = arr.getJSONObject(1)
        assertEquals("ds1_2", second.getString("id"))
        assertTrue(second.isNull("desbloqueada_em"))
    }

    @Test
    fun mergeUnlockMaps_unionsAndKeepsEarliestTimestamp() {
        val localBackup = mapOf(1 to 134000000000000000L, 5 to 134000000050000000L)
        val cloudRestored = mapOf(1 to 134000000090000000L, 2 to 134000000020000000L)

        val merged = StationZCloudBridge.mergeUnlockMaps(localBackup, cloudRestored)
        assertEquals(3, merged.size)
        assertEquals(134000000000000000L, merged[1])
        assertEquals(134000000020000000L, merged[2])
        assertEquals(134000000050000000L, merged[5])

        val reparsed = StationZCloudBridge.parseUnlockTomlText(StationZCloudBridge.formatUnlockToml(merged))
        assertEquals(merged, reparsed)
    }
}
