package de.tvsend

import android.content.Context

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("tvsend", Context.MODE_PRIVATE)

    val token: String = prefs.getString("token", null)
        ?: Pairing.newToken().also { prefs.edit().putString("token", it).apply() }

    fun player(site: String): String? = prefs.getString("player:$site", null)
    fun rememberPlayer(site: String, signature: String) = prefs.edit().putString("player:$site", signature).apply()

    fun adBlock(site: String) = prefs.getBoolean("adblock:$site", true)
    fun setAdBlock(site: String, on: Boolean) = prefs.edit().putBoolean("adblock:$site", on).apply()
}
