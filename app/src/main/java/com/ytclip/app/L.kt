package com.ytclip.app

import android.content.Context
import android.graphics.Typeface

/** Tiny English / Farsi helper. The choice is made on first launch and stored. */
object L {
    @Volatile var fa = false
    private var tf: Typeface? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ytclip", Context.MODE_PRIVATE)

    fun has(ctx: Context): Boolean = prefs(ctx).contains("lang")

    fun load(ctx: Context) {
        fa = prefs(ctx).getString("lang", "en") == "fa"
    }

    fun set(ctx: Context, lang: String) {
        prefs(ctx).edit().putString("lang", lang).apply()
        fa = lang == "fa"
    }

    fun t(en: String, faText: String): String = if (fa) faText else en

    /** B Nazanin, only used in Farsi mode. */
    fun font(ctx: Context): Typeface? {
        if (!fa) return null
        if (tf == null) {
            tf = try {
                Typeface.createFromAsset(ctx.assets, "b_nazanin.ttf")
            } catch (t: Throwable) {
                null
            }
        }
        return tf
    }
}
