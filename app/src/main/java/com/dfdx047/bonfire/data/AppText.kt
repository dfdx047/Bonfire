package com.dfdx047.bonfire.data

import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale

/** Mensagem de erro feita fora das telas, no idioma do aplicativo: portugues, ou ingles para os outros. */
internal fun msg(pt: String, en: String): String {
    val tag = runCatching { AppCompatDelegate.getApplicationLocales()[0]?.language }.getOrNull() ?: Locale.getDefault().language
    return if (tag == "pt") pt else en
}
