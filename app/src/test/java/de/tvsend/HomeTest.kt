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
        rows.getChildAt(3).requestFocus()
        assertEquals("Updates", a.findViewById<TextView>(R.id.detailTitle).text.toString())
        assertEquals(View.GONE, a.findViewById<View>(R.id.pair).visibility)
        rows.getChildAt(1).requestFocus()
        shot(a, "airplay")
        rows.getChildAt(1).performClick()
        assertEquals("market", org.robolectric.Shadows.shadowOf(a).nextStartedActivity.data?.scheme)
        assertTrue(back(a))
        assertEquals(View.GONE, settings.visibility)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.home).visibility)
    }
}
