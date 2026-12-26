package io.github.ljlies.earthping

import android.content.Intent
import android.net.Uri
import android.view.View
import io.github.ljlies.earthping.ui.LogActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Diagnostics are shared as a text file, not as text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogShareTest {
    @Suppress("DEPRECATION")
    @Test fun sharesAFile() {
        val app = RuntimeEnvironment.getApplication()
        val old = File(app.cacheDir, "shared/old.txt").apply { parentFile!!.mkdirs(); writeText("old"); setLastModified(1_000_000L) }
        EventLog.log("a line for the shared file")
        val activity = Robolectric.buildActivity(LogActivity::class.java).setup().get()
        activity.findViewById<View>(R.id.share).performClick()

        val chooser = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("text/plain", send.type)
        assertFalse(send.hasExtra(Intent.EXTRA_TEXT))
        assertNotEquals(0, send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        assertTrue(uri.lastPathSegment!!.endsWith(".txt"))
        val text = app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        assertTrue(text.contains("App ${BuildConfig.VERSION_NAME}"))
        assertTrue(text.contains("a line for the shared file"))
        assertFalse(old.exists())
    }
}
