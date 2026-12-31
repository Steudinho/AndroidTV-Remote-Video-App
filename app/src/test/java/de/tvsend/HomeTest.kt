package de.tvsend

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class HomeTest {
    @Test fun protectedVideoOpensInProviderApp() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val pm = org.robolectric.Shadows.shadowOf(a.packageManager)
        val c = android.content.ComponentName("com.netflix.ninja", "Main")
        pm.addActivityIfNotPresent(c)
        pm.addIntentFilterForActivity(c, android.content.IntentFilter(android.content.Intent.ACTION_VIEW).apply {
            addCategory(android.content.Intent.CATEGORY_DEFAULT); addDataScheme("https")
        })
        org.robolectric.Shadows.shadowOf(a.application).checkActivities(true)
        a.open(PlayRequest("https://www.netflix.com/watch/1"))
        val i = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertEquals("com.netflix.ninja", i.`package`)
        assertEquals("https://www.netflix.com/watch/1", i.dataString)
        a.open(PlayRequest("https://www.disneyplus.com/play/1"))
        assertNull("Ohne installierte App bleibt es im Browser", org.robolectric.Shadows.shadowOf(a).nextStartedActivity)
    }

    private fun shot(a: MainActivity, name: String) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = a.findViewById<View>(R.id.root)
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        File("build/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun back(a: MainActivity) = a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))

    @Test fun homeAndSettings() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val settings = a.findViewById<View>(R.id.settings)
        assertEquals("Bereit", a.findViewById<TextView>(R.id.title).text.toString())
        assertEquals(View.GONE, settings.visibility)
        shot(a, "home")
        a.findViewById<View>(R.id.openSettings).performClick()
        assertEquals(View.VISIBLE, settings.visibility)
        assertTrue(a.findViewById<TextView>(R.id.code).text.isNotEmpty())
        shot(a, "settings")
        val rows = a.findViewById<android.widget.LinearLayout>(R.id.settingsRows)
        rows.getChildAt(1).requestFocus()
        assertEquals("Updates", a.findViewById<TextView>(R.id.detailTitle).text.toString())
        assertEquals(View.GONE, a.findViewById<View>(R.id.pair).visibility)
        assertTrue(back(a))
        assertEquals(View.GONE, settings.visibility)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.home).visibility)
    }

    @Test fun holdRightScrubsAndReleasePlaysThere() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun state(at: Double) = a.onState(PlayState(at, 2400.0, false, false, false, 0, false, 720, emptyList()))
        fun key(action: Int, code: Int = android.view.KeyEvent.KEYCODE_DPAD_RIGHT) = a.dispatchKeyEvent(android.view.KeyEvent(action, code))
        val time = a.findViewById<TextView>(R.id.time)
        val bubble = a.findViewById<TextView>(R.id.seekTime)
        a.onDirectReady()
        state(600.0)
        assertTrue(time.text.startsWith("10:00 / 40:00"))
        key(android.view.KeyEvent.ACTION_DOWN)
        looper.idleFor(java.time.Duration.ofSeconds(4))
        state(604.0)
        assertEquals(View.VISIBLE, bubble.visibility)
        val shown = bubble.text.toString()
        assertNotEquals("10:10", shown)
        assertTrue("Leiste bleibt beim Ziel", time.text.startsWith(shown))
        shot(a, "seek")
        key(android.view.KeyEvent.ACTION_UP)
        state(604.0)
        assertEquals(View.GONE, bubble.visibility)
        assertFalse("springt nicht kurz zurück", time.text.startsWith("10:0"))
        // Abbrechen mit Zurück
        key(android.view.KeyEvent.ACTION_DOWN)
        looper.idleFor(java.time.Duration.ofSeconds(2))
        assertTrue(back(a))
        assertEquals(View.GONE, bubble.visibility)
        looper.idleFor(java.time.Duration.ofSeconds(6))
        state(700.0)
        assertTrue(time.text.startsWith("11:40"))
    }
}
