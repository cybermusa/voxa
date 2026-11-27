package com.kotha.voice

import android.content.Context

/** App language (not the dictation language): Bangla or English. Picked on first launch. */
object L {
    @Volatile var english = false
        private set

    fun init(ctx: Context) {
        english = Prefs(ctx).uiLang == "en"
    }

    fun set(ctx: Context, lang: String) {
        Prefs(ctx).uiLang = lang
        english = lang == "en"
    }

    fun t(bn: String, en: String) = if (english) en else bn
}
