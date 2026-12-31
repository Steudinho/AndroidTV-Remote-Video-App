package de.tvsend

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class LogicTest {
    private fun v(id: Int, duration: Double, area: Double, muted: Boolean = false, sig: String = "s$id", src: String = "https://c.de/$id.mp4") =
        Video("f", id, src, duration, area, muted = muted, signature = sig)

    private fun winner(vararg v: Video, hint: PlayRequest? = null, remembered: String? = null, last: Boolean = false) =
        Ranker.clearWinner(Ranker.rank(v.toList(), hint, remembered), last)?.id

    @Test fun longVideoBeatsAd() = assertEquals(1, winner(v(1, 2530.0, 0.3), v(2, 30.0, 0.5, muted = true)))
    @Test fun hintBeatsSize() =
        assertEquals(2, winner(v(1, 2530.0, 0.5), v(2, 205.0, 0.2), hint = PlayRequest("https://x.de", duration = 205.4)))
    @Test fun hintOnShortAdDoesNotWin() {
        val ad = PlayRequest("https://x.de", src = "https://c.de/2.mp4", duration = 30.0)
        assertEquals(1, winner(v(1, 1500.0, 0.3), v(2, 30.0, 0.5), hint = ad))
        assertNull("Allein geladene Werbung gewinnt nicht sofort", winner(v(2, 30.0, 0.5), hint = ad))
    }
    @Test fun hintSrcIgnoresQuery() = assertEquals(
        2, winner(v(1, 2530.0, 0.5), v(2, -1.0, 0.2, src = "https://c.de/m.mp4?t=2"), hint = PlayRequest("https://x.de", src = "https://c.de/m.mp4?t=1")),
    )
    @Test fun liveStreamCounts() = assertEquals(1, winner(v(1, Double.POSITIVE_INFINITY, 0.4), v(2, 20.0, 0.1)))
    @Test fun similarVideosAreAmbiguous() = assertNull(winner(v(1, 700.0, 0.3), v(2, 900.0, 0.3), last = true))
    @Test fun rememberedPlayerWins() = assertEquals(2, winner(v(1, 700.0, 0.3), v(2, 900.0, 0.3), remembered = "s2"))
    @Test fun prerollAloneIsTakenOnlyAtTheEnd() {
        assertNull(winner(v(1, 30.0, 0.4)))
        assertEquals(1, winner(v(1, 30.0, 0.4), last = true))
    }

    @Test fun sites() {
        assertTrue(Sites.sameSite("www.a.co.uk", "m.a.co.uk"))
        assertFalse(Sites.sameSite("a.co.uk", "b.co.uk"))
        assertFalse(Sites.sameSite("a.com", "b.com"))
    }

    @Test fun adBlocker() {
        val b = AdBlocker(setOf("ads.com"))
        assertTrue(b.blocks("x.ads.com"))
        assertFalse(b.blocks("notads.com"))
        val real = AdBlocker.load(File("src/main/assets/blocklist.txt").bufferedReader())
        assertTrue(real.blocks("ad.doubleclick.net"))
        assertFalse(real.blocks("www.youtube.com"))
    }

    @Test fun requestParsing() {
        val r = PlayRequest.fromJson("""{"u":"https://x.de/a?b=1&c=2#d","s":"blob:abc","t":12,"l":300.5}""")!!
        assertEquals(PlayRequest("https://x.de/a?b=1&c=2#d", null, 12.0, 300.5), r)
        assertNull(PlayRequest.fromJson("""{"u":"javascript:alert(1)"}"""))
        assertNull(PlayRequest.fromJson("kaputt"))
    }

    @Test fun providerApps() {
        assertEquals("Netflix", ProviderApps.forUrl("https://www.netflix.com/watch/1?x=2")?.name)
        assertEquals("Prime Video", ProviderApps.forUrl("https://www.amazon.de/gp/video/detail/B0/ref=x")?.name)
        assertNull(ProviderApps.forUrl("https://www.amazon.de/dp/B0"))
        assertNull(ProviderApps.forUrl("https://example.org/netflix.com"))
    }

    @Test fun biggestVideoWinsAgainstPreviews() {
        fun r(vararg v: Video) = Ranker.clearWinner(Ranker.rank(v.toList(), null, null), lastChance = true)?.id
        val main = v(1, -1.0, 0.3)
        assertEquals(1, r(main, v(2, -1.0, 0.1), v(3, -1.0, 0.1)))
        assertEquals("Vorschauen in Links zählen nicht", 1, r(main, v(2, 900.0, 0.25).copy(linked = true)))
        assertEquals("Werbung daneben", 1, r(main, v(2, 30.0, 0.3)))
        assertNull("Gleich groß: der Nutzer wählt", r(main, v(2, -1.0, 0.25)))
    }

    @Test fun scrubber() {
        val s = Scrubber()
        s.press(1, 100.0, 1800.0, 0); s.release(); s.press(1, 100.0, 1800.0, 300); s.tick(500); s.release()
        assertEquals("Zweimal tippen", 120.0, s.target, 0.01)
        assertFalse(s.held)
        s.stop()
        fun hold(ms: Long, length: Double): Double {
            s.stop(); s.press(1, 0.0, length, 0)
            for (t in 40..ms step 40) s.tick(t)
            return s.target
        }
        assertTrue("fein am Anfang: ${hold(1400, 1800.0)}", hold(1400, 1800.0) in 18.0..30.0)
        assertTrue(s.held)
        assertTrue("langes Video zügig, aber nicht zu schnell: ${hold(12000, 7200.0)}", hold(12000, 7200.0) in 1200.0..1700.0)
        assertTrue("wird schneller", hold(8000, 2400.0) - hold(7000, 2400.0) > 2 * (hold(3000, 2400.0) - hold(2000, 2400.0)))
        assertEquals("bleibt vor dem Ende", 1799.0, hold(60000, 1800.0), 0.01)
        s.stop(); s.press(-1, 4.0, 1800.0, 0)
        assertEquals(0.0, s.target, 0.0)
    }

    @Test fun directUrls() {
        fun r(l: String) = PlayRequest.fromJson("""{"u":"https://x.de/v","s":"https://c.de/a.m3u8?t=1","m":["https://c.de/b.mp4","blob:x"],"a":"iPhone","f":"https://e.de/1"$l}""")!!
        assertEquals(listOf("https://c.de/a.m3u8?t=1", "https://c.de/b.mp4"), r(""","l":600""").directUrls())
        assertEquals("Livestream ohne Länge: nur die sichere Adresse", listOf("https://c.de/a.m3u8?t=1"), r("").directUrls())
        assertTrue("Werbung", r(""","l":30""").directUrls().isEmpty())
        assertTrue(PlayRequest("https://x.de", duration = 600.0).directUrls().isEmpty())
        assertEquals("https://e.de/1", r("").embed)
        assertEquals("https://x.de/", DirectPlayer.originOf("https://x.de/v?a=1"))
    }

    @Test fun youtubeUsesDesktopSite() {
        assertEquals("https://www.youtube.com/watch?v=1", Sites.desktopUrl("https://m.youtube.com/watch?v=1"))
        assertEquals("https://m.example.org/a", Sites.desktopUrl("https://m.example.org/a"))
    }

    @Test fun youtubeLinks() {
        assertEquals("https://www.youtube.com/watch?v=abcdefghi_1&t=75s", ProviderApps.youtubeLink("https://m.youtube.com/watch?app=x&v=abcdefghi_1", 75.4))
        assertEquals("https://www.youtube.com/watch?v=abcdefghi_1", ProviderApps.youtubeLink("https://youtu.be/abcdefghi_1?si=1", 0.0))
        assertNull(ProviderApps.youtubeLink("https://m.youtube.com/", 0.0))
        assertNull(ProviderApps.youtubeLink("https://example.org/watch?v=abcdefghi_1", 0.0))
    }

    private fun release(tag: String, assets: String) = """{"tag_name":"$tag","assets":[$assets]}"""

    @Test fun updates() {
        val apk = """{"name":"tv.apk","browser_download_url":"https://g/tv.apk","digest":"sha256:ab"}"""
        assertEquals(Update("1.10.0", "https://g/tv.apk", "ab"), Updater.parse(release("v1.10.0", apk), "1.9.0"))
        assertNull(Updater.parse(release("v1.9.0", apk), "1.9.0"))
        assertNull(Updater.parse(release("v2.0.0", ""), "1.9.0"))
        val f = File.createTempFile("apk", null).apply { writeText("abc") }
        assertTrue(Updater.verify(f, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
        assertFalse(Updater.verify(f, "ab"))
    }
}
