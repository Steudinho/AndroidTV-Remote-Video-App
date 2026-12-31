package de.tvsend

import kotlin.math.abs

/** Trennt das Hauptvideo von Werbung, Vorschauen und Autoplay-Clips. */
object Ranker {
    private const val MIN_SCORE = 45.0
    private const val MIN_LEAD = 20.0

    fun rank(videos: List<Video>, hint: PlayRequest?, remembered: String?): List<Ranked> =
        videos.map { Ranked(it, score(it, hint, remembered)) }.sortedByDescending { it.score }

    /** Der eindeutige Sieger oder null. Mit lastChance reicht es, das einzige größere Video zu sein. */
    fun clearWinner(ranked: List<Ranked>, lastChance: Boolean = false): Video? {
        val first = ranked.firstOrNull() ?: return null
        val lead = first.score - (ranked.getOrNull(1)?.score ?: Double.NEGATIVE_INFINITY)
        if (first.score >= MIN_SCORE && lead >= MIN_LEAD) return first.video
        if (!lastChance) return null
        // Das mit Abstand größte Video ist das Hauptvideo, auch wenn seine Länge noch unbekannt ist.
        val own = ranked.map { it.video }.filter { !it.linked }.sortedByDescending { it.area }
        val main = own.firstOrNull { !it.isShort } ?: own.singleOrNull() ?: return null
        val next = own.filter { it !== main && !it.isShort }.maxOfOrNull { it.area } ?: 0.0
        return main.takeIf { it.area >= 0.1 && it.area >= next * 2 }
    }

    fun matchesHint(v: Video, hint: PlayRequest?): Boolean {
        if (hint == null) return false
        if (hint.src != null && hint.src.substringBefore('?') == v.src.substringBefore('?')) return true
        return hint.duration > 0 && v.duration > 0 && abs(hint.duration - v.duration) <= 2
    }

    private fun score(v: Video, hint: PlayRequest?, remembered: String?): Double {
        var s = 0.0
        // Lief auf dem iPhone gerade Werbung, zeigt der Hinweis auf den Werbeclip. Kurze Videos bekommen deshalb kaum Bonus.
        if (matchesHint(v, hint)) s += if (v.isShort) 10 else 100
        if (remembered != null && remembered == v.signature) s += 60
        s += when {
            v.duration == Double.POSITIVE_INFINITY -> 35.0
            v.duration <= 0 -> 5.0
            v.duration >= 600 -> 45.0
            v.duration >= 180 -> 35.0
            v.duration >= 60 -> 20.0
            v.duration >= 40 -> 5.0
            else -> -20.0
        }
        s += v.area.coerceIn(0.0, 1.0) * 40
        if (v.area < 0.05) s -= 20
        if (v.muted && v.loop) s -= 30
        if (v.linked) s -= 60
        if (v.playing) s += if (v.muted) -5 else 15
        return s
    }
}
