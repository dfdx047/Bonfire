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
    /** Media ID (8 hex) e SHA-1 do default.xex da unica revisao recompilada (ver tools/versions.env). */
    val supportedMediaIdHex: String,
    val supportedXexSha1: String,
    @StringRes val titleRes: Int,
) {
    DS1(
        id = "ds1",
        dirName = "ds1",
        tomlName = "ds1.toml",
        userDataName = "ds1",
        titleIdHex = "4E4D083A",
        titleId = 0x4E4D083AL,
        supportedMediaIdHex = "23025213",
        supportedXexSha1 = "50a6d16f479a75edc28fbd01c0324f7876d50c70",
        titleRes = R.string.bonfire_ds1_title,
    ),
    DS2(
        id = "ds2",
        dirName = "ds2",
        tomlName = "ds2.toml",
        userDataName = "ds2",
        titleIdHex = "465307E4",
        titleId = 0x465307E4L,
        supportedMediaIdHex = "458B3E06",
        supportedXexSha1 = "a3e7f5f4970e13d5b5d25f947e393a04afe49449",
        titleRes = R.string.bonfire_ds2_title,
    );

    val libName: String get() = "libgame_$id"

    val displayName: String
        get() = when (this) {
            DS1 -> "Dark Souls"
            DS2 -> "Dark Souls II"
        }

    companion object {
        const val EXTRA = "com.dfdx047.bonfire.GAME"
        fun byId(id: String?): SoulsGame = entries.firstOrNull { it.id == id } ?: DS1
    }
}
