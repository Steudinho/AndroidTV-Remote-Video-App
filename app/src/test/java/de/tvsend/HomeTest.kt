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

    @Test fun startShowsReadyAndCode() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("Bereit", a.findViewById<TextView>(R.id.title).text.toString())
        assertTrue(a.findViewById<TextView>(R.id.code).text.isNotEmpty())
        val root = a.findViewById<View>(R.id.root)
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        File("build/home.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
