package io.github.ljlies.earthping

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.CheckBox
import io.github.ljlies.earthping.service.ServiceStatus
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Sharing the diagnostics: as a file or as text, without private data unless it is chosen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogShareTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun share(button: Int, places: Boolean = false, ids: Boolean = false): LogActivity {
        val activity = Robolectric.buildActivity(LogActivity::class.java).setup().get()
        activity.findViewById<View>(R.id.share).performClick()
        ShadowLooper.idleMainLooper()
        val dialog = ShadowDialog.getLatestDialog()
        dialog.findViewById<CheckBox>(R.id.with_places).apply { if (isChecked != places) performClick() }
        dialog.findViewById<CheckBox>(R.id.with_ids).apply { if (isChecked != ids) performClick() }
        dialog.findViewById<View>(button).performClick()
        return activity
    }

    @Suppress("DEPRECATION")
    private fun sent(activity: LogActivity): Intent {
        val chooser = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        return chooser.getParcelableExtra(Intent.EXTRA_INTENT)!!
    }

    @Suppress("DEPRECATION")
    @Test fun sharesAFile() {
        val old = File(app.cacheDir, "shared/old.txt").apply { parentFile!!.mkdirs(); writeText("old"); setLastModified(1_000_000L) }
        EventLog.log("a line for the shared file")
        val send = sent(share(R.id.as_file))
        assertEquals("text/plain", send.type)
        assertFalse(send.hasExtra(Intent.EXTRA_TEXT))
        assertNotEquals(0, send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        assertTrue(uri.lastPathSegment!!.matches(Regex("earthping-diagnostics-[0-9]{4}-[0-9]{2}-[0-9]{2}-[0-9]{6}\\.txt")))
        val text = app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        assertTrue(text.startsWith("App ${BuildConfig.VERSION_NAME}"))
        assertTrue(text.contains("a line for the shared file"))
        assertFalse(old.exists())
    }

    @Test fun privateDataOnlyWhenChosen() {
        ServiceStatus.androidId = 0xabc123
        ServiceStatus.topics = listOf("ea.132f61")
        ServiceStatus.locationInfo = "41.903, 12.496 (network)"
        EventLog.log("Registered identity abc123")
        EventLog.log("Subscriptions changed: ea.132f61")
        try {
            val none = sent(share(R.id.as_text)).getStringExtra(Intent.EXTRA_TEXT)!!
            for (s in listOf("abc123", "132f61", "41.903")) assertFalse(s, none.contains(s))
            val all = sent(share(R.id.as_text, places = true, ids = true)).getStringExtra(Intent.EXTRA_TEXT)!!
            for (s in listOf("identity: abc123", "identity abc123", "changed: ea.132f61", "41.903")) assertTrue(s, all.contains(s))
            assertTrue(Prefs(app).shareLogPlaces && Prefs(app).shareLogIds)
        } finally {
            ServiceStatus.androidId = 0
            ServiceStatus.topics = emptyList()
            ServiceStatus.locationInfo = null
        }
    }
}
