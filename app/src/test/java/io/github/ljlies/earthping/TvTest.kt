package io.github.ljlies.earthping

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.AlertActivity
import io.github.ljlies.earthping.ui.MainActivity
import io.github.ljlies.earthping.ui.Perms
import io.github.ljlies.earthping.ui.Tv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Android TV: what changes there, and that phones are left as they were. With -Pscreenshots=DIR
 * the TV screens are also rendered to PNGs (1920 × 1080).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TvTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun prefs() = Prefs(app).apply {
        onboardingDone = true
        disclaimerShown = true
        manualLocation = LatLng(41.9028, 12.4964)
        manualLocationEnabled = true
    }

    private fun beTv() = shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)

    private fun fireTest() {
        val p = prefs()
        p.testLeadS = 25
        p.testQuiet = true
        AlertCenter.init(app)
        AlertCenter.fireTest()
        ShadowLooper.idleMainLooper()
    }

    private fun shoot(name: String, activity: Activity) {
        val dir = System.getProperty("screenshots") ?: return
        ShadowLooper.idleMainLooper()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun phoneIsUnchanged() {
        assertFalse(Tv.isTv(app))
        // Every permission as before: battery and location required.
        assertTrue(Perms.items.first { it.key == "battery" }.isRequired(app))
        assertTrue(Perms.items.first { it.key == "battery" }.applies(app))
        assertTrue(Perms.items.first { it.key == "location" }.isRequired(app))
        assertTrue(app.getString(R.string.long_press_hint).startsWith("Long-press"))
        assertEquals(android.media.AudioAttributes.USAGE_ALARM, io.github.ljlies.earthping.alert.AlarmPlayer.usageFor(app))
        assertEquals("Current alarm volume", app.resources.getStringArray(R.array.sound_entries)[1])
        fireTest()
        val a = Robolectric.buildActivity(AlertActivity::class.java).setup().get()
        // The phone layout: a 64dp header
        assertEquals((64 * a.resources.displayMetrics.density).toInt(), a.findViewById<View>(R.id.header).layoutParams.height)
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun tvPermissions() {
        beTv()
        assertTrue(Tv.isTv(app))
        // Battery: listed, only recommended, granted with adb (TVs show no dialog for it).
        val battery = Perms.items.first { it.key == "battery" }
        assertTrue(battery.applies(app))
        assertFalse(battery.isRequired(app))
        assertEquals(R.string.perm_battery_why_tv, battery.whyText(app))
        // No settings page for exact alarms here (nothing resolves in this test): not listed.
        assertFalse(Perms.items.first { it.key == "exact_alarms" }.applies(app))
        // The siren and speech play as media, at the TV's volume.
        assertEquals(android.media.AudioAttributes.USAGE_MEDIA, io.github.ljlies.earthping.alert.AlarmPlayer.usageFor(app))
        assertTrue(app.resources.getStringArray(R.array.sound_entries)[1].contains("TV"))
        // Location can be set by hand on a TV.
        assertFalse(Perms.items.first { it.key == "location" }.isRequired(app))
        // The overlay permission stays listed, with the TV explanation.
        val overlay = Perms.items.first { it.key == "overlay" }
        assertTrue(overlay.applies(app))
        assertEquals(R.string.perm_overlay_why_tv, overlay.whyText(app))
        // Hints speak of the remote, not of long presses.
        assertFalse(app.getString(R.string.long_press_hint).contains("Long-press"))
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun tvAlertScreen() {
        beTv()
        fireTest()
        val a = Robolectric.buildActivity(AlertActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        assertEquals((100 * a.resources.displayMetrics.density).toInt(), a.findViewById<View>(R.id.header).layoutParams.height)
        // OK on the remote stops the alarm at once. (A TV is never in touch mode; this test is,
        // and there only focusable-in-touch-mode views take focus.)
        val stop = a.findViewById<View>(R.id.stop)
        assertTrue(stop.isFocusable && (stop.isFocused || a.window.decorView.isInTouchMode))
        assertTrue(a.findViewById<TextView>(R.id.countdown).text.isNotEmpty())
        shoot("tv-alert", a)
    }

    @Test @Config(qualifiers = "it-w960dp-h540dp-land-television-xhdpi")
    fun tvAlertScreenItalian() {
        beTv()
        fireTest()
        shoot("tv-alert-it", Robolectric.buildActivity(AlertActivity::class.java).setup().get())
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun tvMainScreen() {
        beTv()
        prefs()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shoot("tv-alerts", a)
        a.findViewById<View>(R.id.tab_places).performClick()
        shoot("tv-places", a)
        a.findViewById<View>(R.id.tab_settings).performClick()
        shoot("tv-settings", a)
    }

    /** The main screen refreshes every second; unchanged rows must stay, or the remote's selection jumps. */
    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun refreshKeepsRows() {
        beTv()
        prefs()
        StayAliveTest.seedHistory(app)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val history = a.findViewById<android.widget.LinearLayout>(R.id.history)
        val first = history.getChildAt(0)
        assertNotNull(first)
        a.supportFragmentManager.fragments.filterIsInstance<io.github.ljlies.earthping.ui.StatusFragment>().first().refresh()
        assertTrue(history.getChildAt(0) === first)
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun tvLauncher() {
        // Listed on the TV home screen, with a banner.
        val info = app.packageManager.getApplicationInfo(app.packageName, 0)
        assertNotNull(info)
        assertTrue(info.banner != 0)
    }
}
