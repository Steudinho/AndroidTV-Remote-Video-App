package de.tvsend

import org.json.JSONObject
import java.net.URI

/** Was das iPhone schickt. src/position/duration sind nur Hinweise und oft leer. */
data class PlayRequest(
    val url: String,
    val src: String? = null,
    val position: Double = 0.0,
    val duration: Double = 0.0,
    /** Weitere Videoadressen, die das iPhone auf der Seite gesehen hat. */
    val media: List<String> = emptyList(),
    /** Kennung des iPhone-Browsers. */
    val agent: String? = null,
    /** Adresse des größten eingebetteten Players. */
    val embed: String? = null,
) {
    /**
     * Adressen, die der Fernseher ohne Webseite abspielen kann. Kurze Videos sind meist Werbung.
     * Die zusätzlichen Adressen taugen nur, wenn die bekannte Länge sie bestätigen kann.
     */
    fun directUrls(): List<String> {
        val live = duration == 0.0 && src?.contains(".m3u8") == true
        if (duration < 60 && !live) return emptyList()
        return (listOfNotNull(src) + if (live) emptyList() else media).distinct()
    }

    companion object {
        fun fromJson(json: String): PlayRequest? = runCatching {
            val o = JSONObject(json)
            fromUrl(o.getString("u"))?.copy(
                src = o.optString("s").takeIf { it.startsWith("http") },
                position = o.optDouble("t", 0.0).orZero(),
                duration = o.optDouble("l", 0.0).orZero(),
                media = o.optJSONArray("m")?.let { a -> List(minOf(a.length(), 5)) { a.optString(it) } }.orEmpty().filter { it.startsWith("http") },
                agent = o.optString("a").takeIf { a -> a.isNotEmpty() && a.length < 400 && a.all { it in ' '..'~' } },
                embed = o.optString("f").takeIf { it.startsWith("http") },
            )
        }.getOrNull()

        fun fromUrl(url: String): PlayRequest? {
            val trimmed = url.trim()
            if (!Regex("^https?://[^/\\s]+.*", RegexOption.IGNORE_CASE).matches(trimmed)) return null
            return PlayRequest(trimmed)
        }

        private fun Double.orZero() = if (isFinite() && this > 0) this else 0.0
    }
}

/** Ein Video auf der Seite. duration: Sekunden, -1 unbekannt, Infinity = Livestream. area: Anteil am Bildschirm. */
data class Video(
    val frame: String,
    val id: Int,
    val src: String,
    val duration: Double,
    val area: Double,
    val muted: Boolean = false,
    val loop: Boolean = false,
    val playing: Boolean = false,
    val height: Int = 0,
    val signature: String = "",
    /** Steckt in einem Link: Vorschau eines anderen Videos. */
    val linked: Boolean = false,
) {
    /** Kürzer als eine Minute: oft Werbung oder Vorschau. */
    val isShort get() = duration > 0 && duration < 60
}

data class Ranked(val video: Video, val score: Double)

fun hostOf(url: String?): String =
    runCatching { URI(url!!.substringBefore('?').substringBefore('#')).host }.getOrNull()?.lowercase()
        ?: Regex("^[a-z]+://([^/:?#]+)", RegexOption.IGNORE_CASE).find(url.orEmpty())?.groupValues?.get(1)?.lowercase()
        ?: ""
