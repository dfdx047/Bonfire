// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    private val sampleReleasesJson = """
        [
          {
            "tag_name": "v0.6.2-draft",
            "name": "Bonfire v0.6.2 Draft",
            "draft": true,
            "html_url": "https://github.com/dfdx047/Bonfire/releases/tag/v0.6.2",
            "body": "draft",
            "assets": [
              {
                "name": "Bonfire-v0.6.2.apk",
                "browser_download_url": "https://example.invalid/Bonfire-v0.6.2.apk",
                "size": 130000000
              }
            ]
          },
          {
            "tag_name": "v0.6.1",
            "name": "Bonfire v0.6.1",
            "draft": false,
            "html_url": "https://github.com/dfdx047/Bonfire/releases/tag/v0.6.1",
            "body": "> `Bonfire-v0.6.1.apk` (**123 MB**, `versionCode 15`, Android 11+ ARM64)\n\n---\n\n<a id=\"-português-br\"></a>\n## 🇧🇷 Português (BR)\n\n### 🔥 Dark Souls III\n- Runtime DS3 embutido.\n\n---\n\n<a id=\"-english\"></a>\n## 🇺🇸 English\n\n### 🔥 Dark Souls III\n- Embedded DS3 runtime.\n\n---\n\n<a id=\"-español\"></a>\n## 🇪🇸 Español\n\n### 🔥 Dark Souls III\n- Runtime DS3 integrado.\n",
            "assets": [
              {
                "name": "Bonfire-v0.6.1-debug.apk",
                "browser_download_url": "https://example.invalid/debug.apk",
                "size": 999
              },
              {
                "name": "Bonfire-v0.6.1.apk",
                "browser_download_url": "https://github.com/dfdx047/Bonfire/releases/download/v0.6.1/Bonfire-v0.6.1.apk",
                "size": 128437135
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun parsesV061ReleaseAndDetectsNewerFromLowerVersion() {
        val info = AppUpdater.parseReleasesJson(
            json = sampleReleasesJson,
            currentVersion = "0.4.5",
            currentVersionCode = 12,
        )
        assertNotNull(info)
        info!!
        assertEquals("v0.6.1", info.tag)
        assertEquals("0.6.1", info.versionName)
        assertEquals("Bonfire-v0.6.1.apk", info.apkName)
        assertTrue(info.isNewer)
        assertTrue(info.changelogPt.contains("Runtime DS3 embutido"))
        assertTrue(info.changelogEn.contains("Embedded DS3 runtime"))
        assertTrue(info.changelogEs.contains("Runtime DS3 integrado"))
    }

    @Test
    fun sameVersionWithLowerVersionCodeIsNewer() {
        val info = AppUpdater.parseReleasesJson(
            json = sampleReleasesJson,
            currentVersion = "0.6.1",
            currentVersionCode = 14,
        )
        assertNotNull(info)
        assertTrue(info!!.isNewer)
    }

    @Test
    fun sameOrHigherVersionIsNotNewer() {
        val same = AppUpdater.parseReleasesJson(
            json = sampleReleasesJson,
            currentVersion = "0.6.1",
            currentVersionCode = 15,
        )
        assertNotNull(same)
        assertFalse(same!!.isNewer)

        val newerLocal = AppUpdater.parseReleasesJson(
            json = sampleReleasesJson,
            currentVersion = "0.6.2",
            currentVersionCode = 16,
        )
        assertNotNull(newerLocal)
        assertFalse(newerLocal!!.isNewer)
    }

    @Test
    fun parsesLegacyH3MultilingualNotes() {
        val legacyBody = """
            ### Novidades (PT-BR)
            - Item PT
            ---
            ### What's new (EN)
            - Item EN
            ---
            ### Novedades (ES)
            - Item ES
        """.trimIndent()
        val map = AppUpdater.parseMultilingualNotes(legacyBody)
        assertEquals("- Item PT", map["pt"])
        assertEquals("- Item EN", map["en"])
        assertEquals("- Item ES", map["es"])
    }

    @Test
    fun versionComparisonHandlesMajorMinorPatch() {
        assertTrue(AppUpdater.compareVersions("0.6.2", "0.6.1") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.0", "0.9.9") > 0)
        assertEquals(0, AppUpdater.compareVersions("v0.6.2", "0.6.2"))
        assertTrue(AppUpdater.compareVersions("0.6.1", "0.6.2") < 0)
        assertEquals(15, AppUpdater.extractVersionCode("versionCode 15"))
        assertEquals(16, AppUpdater.extractVersionCode("versionCode = 16"))
    }
}
