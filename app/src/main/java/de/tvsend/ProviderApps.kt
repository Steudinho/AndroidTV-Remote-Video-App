package de.tvsend

/**
 * Anbieter mit Kopierschutz. Deren eigene TV-App hat die nötige Lizenz für dieses Gerät,
 * deshalb öffnen wir das Video dort, wenn sie installiert ist.
 */
data class Provider(val name: String, val packages: List<String>)

object ProviderApps {
    private val bySite = mapOf(
        "netflix.com" to Provider("Netflix", listOf("com.netflix.ninja")),
        "disneyplus.com" to Provider("Disney+", listOf("com.disney.disneyplus")),
        "primevideo.com" to Provider("Prime Video", listOf("com.amazon.amazonvideo.livingroom")),
        "dazn.com" to Provider("DAZN", listOf("com.dazn")),
        "hbomax.com" to Provider("HBO Max", listOf("com.wbd.stream")),
        "max.com" to Provider("HBO Max", listOf("com.wbd.stream")),
        "paramountplus.com" to Provider("Paramount+", listOf("com.cbs.ca", "com.cbs.app")),
        "crunchyroll.com" to Provider("Crunchyroll", listOf("com.crunchyroll.crunchyroid")),
        "joyn.de" to Provider("Joyn", listOf("de.prosiebensat1digital.seventv")),
    )
    private val appleTv = Provider("Apple TV", listOf("com.apple.atve.androidtv.appletv"))
    private val rtl = Provider("RTL+", listOf("de.rtli.tvnow"))

    const val YOUTUBE = "com.google.android.youtube.tv"

    /** Link für die YouTube-App an der aktuellen Stelle oder null, wenn die Seite kein YouTube-Video ist. */
    fun youtubeLink(url: String, position: Double): String? {
        if (Sites.siteOf(hostOf(url)) !in setOf("youtube.com", "youtu.be")) return null
        val id = Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/live/)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1) ?: return null
        return "https://www.youtube.com/watch?v=$id" + if (position >= 1) "&t=${position.toInt()}s" else ""
    }

    fun forUrl(url: String): Provider? {
        val host = hostOf(url)
        val site = Sites.siteOf(host)
        return when {
            host == "tv.apple.com" -> appleTv
            host == "plus.rtl.de" -> rtl
            // Amazon-Shopseiten bleiben im Browser, nur Videoseiten gehören zur App.
            site.startsWith("amazon.") -> bySite["primevideo.com"].takeIf { Regex("^https?://[^/]+/(?:[^?#]*/)?(gp/video|video)/").containsMatchIn(url) }
            else -> bySite[site]
        }
    }
}
