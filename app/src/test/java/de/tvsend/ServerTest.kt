package de.tvsend

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class ServerTest {
    private val pairing = Pairing("geheim")
    private var got: PlayRequest? = null
    private val server = RemoteServer(0, "Fire TV", pairing, { File("src/main/assets/$it").readText() }) { got = it }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun get(path: String): Pair<Int, String> {
        val c = URL("http://127.0.0.1:${server.listeningPort}$path").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        return c.responseCode to (c.errorStream ?: c.inputStream).bufferedReader().readText()
    }

    @Test fun wrongKeyIsRejected() {
        assertEquals(403, get("/play?k=falsch&url=https://x.de").first)
        assertEquals(403, get("/play?url=https://x.de").first)
        assertNull(got)
    }

    @Test fun shortcutRequest() {
        val d = URLEncoder.encode("""{"u":"https://x.de/v?a=1&b=2","t":60,"l":900}""", "UTF-8")
        assertEquals(200, get("/play?k=geheim&d=$d").first)
        assertEquals(PlayRequest("https://x.de/v?a=1&b=2", null, 60.0, 900.0), got)
    }

    @Test fun rawAndEncodedUrl() {
        get("/play?k=geheim&url=https://x.de/v?a=1&b=2%20c")
        assertEquals("https://x.de/v?a=1&b=2%20c", got?.url)
        get("/play?k=geheim&url=https%3A%2F%2Fx.de%2Fv%3Fa%3D1")
        assertEquals("https://x.de/v?a=1", got?.url)
    }

    @Test fun nonWebUrlIsRejected() = assertEquals(400, get("/play?k=geheim&url=javascript:alert(1)").first)

    @Test fun setupNeedsCode() {
        assertFalse(get("/").second.contains("geheim"))
        assertTrue(get("/?code=${pairing.code}").second.contains("\"geheim\"".replace("\"", "&quot;")))
    }

    @Test fun secondTvIsMergedIntoOneScript() {
        val add = URLEncoder.encode("""[["Fire TV","http://10.0.0.5:8099","abc"],["Böse","javascript:x","k"],["<b>","http://10.0.0.6:8099","d'e"]]""", "UTF-8")
        val page = get("/?code=${pairing.code}&add=$add").second
        val own = "http://127.0.0.1:${server.listeningPort}"
        assertTrue(page.replace("\\/", "/").contains("""var tvs = [["Fire TV","http://10.0.0.5:8099","abc"],["Fire TV (127.0.0.1)","$own","geheim"]]""".replace("\"", "&quot;")))
        assertTrue(page.contains("class=\"many\""))
        assertFalse(page.contains("javascript:x"))
        assertTrue("Nach falschem Code bleibt der erste Fernseher erhalten", get("/?code=1&add=$add").second.contains("10.0.0.5"))
    }

    @Test fun codeChangesAfterFiveFailures() {
        val old = pairing.code
        val wrong = if (old == "000000") "000001" else "000000"
        repeat(5) { assertFalse(pairing.tryCode(wrong)) }
        assertNotEquals(old, pairing.code)
    }
}
