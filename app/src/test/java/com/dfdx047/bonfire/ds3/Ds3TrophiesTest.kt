// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import com.dfdx047.bonfire.data.AchievementItem
import com.dfdx047.bonfire.data.AchievementsCatalog
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.StationZCloudBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Ds3TrophiesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun catalogHasAll43OfficialTrophiesWithTrilingualStrings() {
        assertEquals(43, Ds3Trophies.ALL.size)
        assertEquals((0..42).toList(), Ds3Trophies.ALL.map { it.id })
        assertEquals(1, Ds3Trophies.ALL.count { it.grade == Ds3Trophies.Grade.PLATINUM })
        assertEquals(3, Ds3Trophies.ALL.count { it.grade == Ds3Trophies.Grade.GOLD })
        assertEquals(13, Ds3Trophies.ALL.count { it.grade == Ds3Trophies.Grade.SILVER })
        assertEquals(26, Ds3Trophies.ALL.count { it.grade == Ds3Trophies.Grade.BRONZE })
        for (spec in Ds3Trophies.ALL) {
            assertTrue("PT name missing for ${spec.id}", spec.namePt.isNotBlank())
            assertTrue("PT desc missing for ${spec.id}", spec.descPt.isNotBlank())
            assertTrue("EN name missing for ${spec.id}", spec.nameEn.isNotBlank())
            assertTrue("EN desc missing for ${spec.id}", spec.descEn.isNotBlank())
            assertTrue("ES name missing for ${spec.id}", spec.nameEs.isNotBlank())
            assertTrue("ES desc missing for ${spec.id}", spec.descEs.isNotBlank())
        }
    }

    @Test
    fun parsesRuntimeTrophyUnlockLines() {
        val log = """
            [DS3] Boot ok
            Runtime: trophy 41 unlocked
            Some noise line
            Runtime: trophy 27 unlocked
            Runtime: trophy 41 unlocked
            Runtime: trophy 999 unlocked
        """.trimIndent()
        assertEquals(listOf(41, 27), Ds3Trophies.parseUnlockedIdsFromText(log))
    }

    @Test
    fun extractsUnencryptedPngIconsFromTrpV3() {
        val trp = File(tmp.root, "trophy00.trp")
        val outDir = File(tmp.root, "icons").apply { mkdirs() }
        val fakePng = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        val tableOff = 0x60
        val entrySize = 64
        val dataOff = tableOff + 2 * entrySize
        RandomAccessFile(trp, "rw").use { f ->
            val hdr = ByteBuffer.allocate(tableOff).order(ByteOrder.BIG_ENDIAN)
            hdr.putInt(0, 0xDCA24D00.toInt())
            hdr.putInt(4, 3) // ver 3
            hdr.putLong(8, (dataOff + fakePng.size).toLong())
            hdr.putInt(16, 2) // 2 entries
            hdr.putInt(20, entrySize)
            f.write(hdr.array())

            // Entry 0: encrypted ESFM (flag = 3) -> ignored
            val e0 = ByteBuffer.allocate(entrySize).order(ByteOrder.BIG_ENDIAN)
            "TROPCONF.ESFM".toByteArray(Charsets.US_ASCII).copyInto(e0.array())
            e0.putLong(32, dataOff.toLong())
            e0.putLong(40, fakePng.size.toLong())
            e0.putInt(48, 3)
            f.write(e0.array())

            // Entry 1: unencrypted TROP041.PNG (flag = 0) -> extracted to 42.png
            val e1 = ByteBuffer.allocate(entrySize).order(ByteOrder.BIG_ENDIAN)
            "TROP041.PNG".toByteArray(Charsets.US_ASCII).copyInto(e1.array())
            e1.putLong(32, dataOff.toLong())
            e1.putLong(40, fakePng.size.toLong())
            e1.putInt(48, 0)
            f.write(e1.array())

            f.write(fakePng)
        }
        val count = Ds3Trophies.extractTrpIcons(trp, outDir)
        assertEquals(1, count)
        val icon = File(outDir, "42.png")
        assertTrue(icon.isFile)
        assertEquals(fakePng.size.toLong(), icon.length())
    }

    @Test
    fun stationZJsonIncludesDs3Trophies() {
        val cat = AchievementsCatalog(
            game = SoulsGame.DS3,
            gameImported = true,
            items = listOf(
                AchievementItem(
                    id = 41,
                    imageId = 42,
                    label = "Acender",
                    description = "Acenda uma fogueira pela primeira vez.",
                    unachieved = "Acenda uma fogueira pela primeira vez.",
                    gamerscore = 15,
                    secret = false,
                    unlocked = true,
                    unlockedAt = 134100000000000000L,
                    iconFile = null,
                ),
            ),
        )
        val root = JSONObject(StationZCloudBridge.buildAchievementsJson(listOf(cat)))
        val arr = root.getJSONArray("conquistas")
        assertEquals(1, arr.length())
        assertEquals("ds3_41", arr.getJSONObject(0).getString("id"))
        assertEquals("Acender", arr.getJSONObject(0).getString("titulo"))
    }
}
