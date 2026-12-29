package io.github.ljlies.earthping

import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.CompoundButton
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import io.github.ljlies.earthping.service.ServiceStatus
import io.github.ljlies.earthping.ui.LogActivity
import io.github.ljlies.earthping.ui.MainActivity
import io.github.ljlies.earthping.ui.ShareLogActivity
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
import java.text.SimpleDateFormat
import java.util.Locale

/** Sharing the diagnostics: as a file or as text, without private data unless it is chosen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogShareTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun share(button: Int, places: Boolean = false, ids: Boolean = false): Activity {
        val activity = Robolectric.buildActivity(ShareLogActivity::class.java).setup().get()
        for ((row, on) in listOf(R.id.with_places to places, R.id.with_ids to ids)) activity.findViewById<View>(row).apply {
            if (findViewById<CompoundButton>(R.id.row_switch).isChecked != on) performClick()
        }
        activity.findViewById<View>(button).performClick()
        return activity
    }

    @Suppress("DEPRECATION")
    private fun sent(activity: Activity): Intent {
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
        assertTrue(text, text.startsWith("EarthPing ${BuildConfig.VERSION_NAME}\nAndroid ${Build.VERSION.RELEASE}\n${Build.MANUFACTURER} ${Build.MODEL}\n\n"))
        assertTrue(text, Regex("\n[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9:]{8}\\.[0-9]{3}  a line for the shared file").containsMatchIn(text))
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
            for (s in listOf("abc123", "132f61", "41.903, 12.496")) assertFalse(s, none.contains(s))
            val all = sent(share(R.id.as_text, places = true, ids = true)).getStringExtra(Intent.EXTRA_TEXT)!!
            for (s in listOf("identity: abc123", "identity abc123", "changed: ea.132f61", "41.903, 12.496")) assertTrue(s, all.contains(s))
            assertTrue(Prefs(app).shareLogPlaces && Prefs(app).shareLogIds)
        } finally {
            ServiceStatus.androidId = 0
            ServiceStatus.topics = emptyList()
            ServiceStatus.locationInfo = null
        }
    }

    @Test fun shareIconOpensTheShareScreen() {
        val controller = Robolectric.buildActivity(LogActivity::class.java).setup().visible()
        shadowOf(controller.get()).clickMenuItem(R.id.share)
        assertEquals(ShareLogActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity.component!!.className)
    }

    @Test fun clearAsksFirst() {
        EventLog.log("something")
        val activity = Robolectric.buildActivity(LogActivity::class.java).setup().get()
        activity.findViewById<View>(R.id.clear).performClick()
        assertTrue(EventLog.snapshot().isNotEmpty())
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(EventLog.snapshot().isEmpty())
        assertFalse(activity.findViewById<View>(R.id.clear).isEnabled)
        assertEquals("Nothing yet", activity.findViewById<TextView>(R.id.log_empty).takeIf { it.isShown }?.text.toString())
    }

    @Test fun oldLinesGetTheirYear() {
        val now = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse("2027-01-03")!!
        assertEquals("2027-01-02 13:16:15.933  x", EventLog.withYear("01-02 13:16:15.933  x", now))
        assertEquals("2026-12-30 13:16:15.933  x", EventLog.withYear("12-30 13:16:15.933  x", now))
        assertEquals("2026-12-30 13:16:15.933  x", EventLog.withYear("2026-12-30 13:16:15.933  x", now))
        assertEquals("    at a.b(C.kt:1)", EventLog.withYear("    at a.b(C.kt:1)", now))
    }

    @Suppress("DEPRECATION")
    private fun statusBarMatches(light: Boolean) {
        for (cls in listOf(MainActivity::class.java, LogActivity::class.java, ShareLogActivity::class.java)) {
            val activity = Robolectric.buildActivity(cls).create().get()
            assertEquals(cls.simpleName, activity.getColor(R.color.surface), activity.window.statusBarColor)
            val value = TypedValue()
            assertTrue(activity.theme.resolveAttribute(android.R.attr.windowLightStatusBar, value, true))
            assertEquals(light, value.data != 0)
        }
    }

    @Test @Config(sdk = [34]) fun statusBar() = statusBarMatches(light = true)
    @Test @Config(sdk = [34], qualifiers = "night") fun statusBarAtNight() = statusBarMatches(light = false)
}
