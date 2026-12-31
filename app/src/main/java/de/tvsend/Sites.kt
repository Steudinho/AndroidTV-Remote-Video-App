package de.tvsend

object Sites {
    private val secondLevel = setOf("co", "com", "org", "net", "gov", "ac", "edu", "or", "ne")

    /** "www.video.example.co.uk" -> "example.co.uk" */
    fun siteOf(host: String): String {
        val h = host.lowercase().trimEnd('.')
        if (h.matches(Regex("[0-9.]+")) || h.contains(':')) return h
        val parts = h.split('.')
        val keep = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2] in secondLevel) 3 else 2
        return parts.takeLast(keep).joinToString(".")
    }

    fun isYouTube(url: String) = siteOf(hostOf(url)) in setOf("youtube.com", "youtu.be")

    /** Die mobile YouTube-Seite bietet auf Fernsehern nur kleine Auflösungen an. */
    fun desktopUrl(url: String) = if (isYouTube(url)) url.replaceFirst(Regex("^https?://m\\.youtube\\.com"), "https://www.youtube.com") else url

    fun sameSite(a: String, b: String) = siteOf(a) == siteOf(b)
}
