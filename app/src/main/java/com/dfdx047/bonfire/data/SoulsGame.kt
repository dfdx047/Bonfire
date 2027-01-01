// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import androidx.annotation.StringRes
import com.dfdx047.bonfire.R

/**
 * Os dois jogos suportados pela launcher unificada (Dark Souls 1 e Dark Souls II, Xbox 360).
 * Cada jogo possui sua propria pasta de dados, arquivo .toml de configuracoes, saves e
 * biblioteca nativa recompilada (libgame_ds1 / libgame_ds2).
 */
enum class SoulsGame(
    val id: String,
    val dirName: String,
    val tomlName: String,
    val userDataName: String,
    val titleIdHex: String,
    val titleId: Long,
    @StringRes val titleRes: Int,
    val isPc: Boolean = false,
) {
    DS1(
        id = "ds1",
        dirName = "ds1",
        tomlName = "ds1.toml",
        userDataName = "ds1",
        titleIdHex = "4E4D083A",
        titleId = 0x4E4D083AL,
        titleRes = R.string.bonfire_ds1_title,
        isPc = false,
    ),
    DS1_PC(
        id = "ds1_pc",
        dirName = "ds1_pc",
        tomlName = "ds1_pc.toml",
        userDataName = "ds1_pc",
        titleIdHex = "000339DC", // Steam AppID 211420
        titleId = 211420L,
        titleRes = R.string.pc_title,
        isPc = true,
    ),
    DS2(
        id = "ds2",
        dirName = "ds2",
        tomlName = "ds2.toml",
        userDataName = "ds2",
        titleIdHex = "465307E4",
        titleId = 0x465307E4L,
        titleRes = R.string.bonfire_ds2_title,
        isPc = false,
    ),
    /** Dark Souls III (PS4, CUSA07439 Fire Fades Edition), pelo runtime do DS3 Recomp (pacote ds3/). */
    DS3(
        id = "ds3",
        dirName = "ds3",
        tomlName = "ds3.toml",
        userDataName = "ds3",
        titleIdHex = "CUSA07439",
        titleId = 7439L,
        titleRes = R.string.ds3_title,
        isPc = false,
    );

    /** Roda no runtime do DS3 (processo :ds3, Ds3GameActivity), nao no ReXGlue nem no DFDRecomp. */
    val isPs4: Boolean get() = this == DS3

    /** SHA-1 do executavel usado na recompilacao (tools/versions.env / pc_source). */
    val knownXexSha1: String?
        get() = when (this) {
            DS1 -> "50a6d16f479a75edc28fbd01c0324f7876d50c70"
            DS1_PC -> "06f3120323dfedb4123219bb7cd141993a2dcbad"
            DS2 -> "a3e7f5f4970e13d5b5d25f947e393a04afe49449"
            DS3 -> null
        }

    /** [SoulsMeta.xexCodeId] do executavel usado na recompilacao. */
    val knownXexCodeId: String?
        get() = when (this) {
            DS1 -> "5516FEC5CB9302BB"
            DS2 -> "637F9AB6706C488A"
            DS1_PC, DS3 -> null
        }

    /** Ponto de entrada do executavel usado na recompilacao. */
    val xexEntryPoint: Long?
        get() = when (this) {
            DS1 -> 0x826724F0L
            DS2 -> 0x829C3DE0L
            DS1_PC, DS3 -> null
        }

    /** Media IDs que fecham sempre ao abrir, com o mesmo ponto de entrada da revisao suportada (issues #19 e #26 e dois logs). */
    val brokenMediaIds: Set<String>
        get() = if (this == DS1) setOf("53830F53") else emptySet()

    /** Media ID (8 hex) do default.xex da revisao Xbox 360 suportada (tools/versions.env). */
    val supportedMediaIdHex: String?
        get() = when (this) {
            DS1 -> "23025213"
            DS2 -> "458B3E06"
            DS1_PC, DS3 -> null
        }

    val libName: String get() = if (isPc) "libds1pc" else "libgame_$id"

    val displayName: String
        get() = when (this) {
            DS1 -> "Dark Souls"
            DS1_PC -> "Dark Souls (PC)"
            DS2 -> "Dark Souls II"
            DS3 -> "Dark Souls III"
        }

    companion object {
        const val EXTRA = "com.dfdx047.bonfire.GAME"
        fun byId(id: String?): SoulsGame = entries.firstOrNull { it.id == id } ?: DS1
    }
}
