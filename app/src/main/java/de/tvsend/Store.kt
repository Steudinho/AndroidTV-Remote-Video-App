package de.tvsend

import android.content.Context

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("tvsend", Context.MODE_PRIVATE)

    val token: String = prefs.getString("token", null)
        ?: Pairing.newToken().also { prefs.edit().putString("token", it).apply() }

    /** Es kam schon einmal ein Video vom iPhone an. */
    var used: Boolean
        get() = prefs.getBoolean("used", false)
        set(on) = prefs.edit().putBoolean("used", on).apply()

    fun player(site: String): String? = prefs.getString("player:$site", null)
    fun rememberPlayer(site: String, signature: String) = prefs.edit().putString("player:$site", signature).apply()

    fun desktop(site: String) = prefs.getBoolean("desktop:$site", site == "youtube.com" || site == "youtu.be")
    fun setDesktop(site: String, on: Boolean) = prefs.edit().putBoolean("desktop:$site", on).apply()

    fun adBlock(site: String) = prefs.getBoolean("adblock:$site", true)
    fun setAdBlock(site: String, on: Boolean) = prefs.edit().putBoolean("adblock:$site", on).apply()
}
