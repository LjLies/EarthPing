package io.github.ljlies.earthping

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.AlertActivity
import io.github.ljlies.earthping.ui.MainActivity
import io.github.ljlies.earthping.ui.OnboardingActivity
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Renders the screens to PNGs for a look; only when -Pscreenshots=DIR is given. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenshotTest {
    private fun prefs(onboarded: Boolean = true) = Prefs(RuntimeEnvironment.getApplication()).apply {
        onboardingDone = onboarded
        disclaimerShown = onboarded
        manualLocation = LatLng(41.9028, 12.4964)
        manualLocationEnabled = true
        userDecoys = listOf(Place("Napoli", 40.85, 14.27))
    }

    private fun <T : Activity> shoot(name: String, cls: Class<T>, height: Int = 1782, prepare: (T) -> Unit = {}) {
        val dir = System.getProperty("screenshots")
        assumeTrue(dir != null)
        val activity = Robolectric.buildActivity(cls).setup().get()
        prepare(activity)
        ShadowLooper.idleMainLooper()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(822, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 822, height)
        val bitmap = Bitmap.createBitmap(822, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir!!).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun alerts() { prefs(); shoot("alerts", MainActivity::class.java) }

    @Test @Config(qualifiers = "it-w411dp-h891dp-night-xhdpi")
    fun alertsItalianNight() {
        prefs()
        // Recent alerts: an earthquake and a crisis alert (recorded ones), to see both icons in dark mode
        val app = RuntimeEnvironment.getApplication()
        fun fixture(name: String) = java.util.Base64.getMimeDecoder().decode(javaClass.classLoader!!.getResourceAsStream(name).readBytes())
        for (f in listOf("crisis_hurricane_simon_rawdata.b64", "quake_panama_20261031_rawdata.b64")) {
            io.github.ljlies.earthping.alert.AlertHistory.add(app, io.github.ljlies.earthping.alert.AlertDecoder.decodeBatch(fixture(f), "it").first().toAlert(), null, local = true)
        }
        shoot("alerts-it-night", MainActivity::class.java)
    }

    @Test fun alertsOff() { prefs().serviceEnabled = false; shoot("alerts-off", MainActivity::class.java) }

    @Test fun tests() { prefs(); shoot("tests", io.github.ljlies.earthping.ui.TestActivity::class.java) }

    @Test fun diagnostics() { prefs(); shoot("diagnostics", io.github.ljlies.earthping.ui.LogActivity::class.java) }

    @Test @Config(qualifiers = "it-w411dp-h891dp-night-xhdpi")
    fun diagnosticsItalianNight() { prefs(); shoot("diagnostics-it-night", io.github.ljlies.earthping.ui.LogActivity::class.java) }

    @Test fun diagnosticsShare() { prefs(); shoot("diagnostics-share", io.github.ljlies.earthping.ui.ShareLogActivity::class.java) }

    @Test @Config(qualifiers = "el-w411dp-h891dp-night-xhdpi")
    fun diagnosticsShareGreek() { prefs(); shoot("diagnostics-share-el", io.github.ljlies.earthping.ui.ShareLogActivity::class.java) }

    @Test fun location() { prefs(); shoot("location", io.github.ljlies.earthping.ui.LocationActivity::class.java) }

    @Test fun places() { prefs(); shoot("places", MainActivity::class.java) { it.findViewById<View>(R.id.tab_places).performClick() } }

    @Test fun sources() {
        prefs().manualLocation = LatLng(35.68, 139.77)
        shoot("sources", io.github.ljlies.earthping.ui.SourcesActivity::class.java)
    }

    @Test fun settings() { prefs(); shoot("settings", MainActivity::class.java) { it.findViewById<View>(R.id.tab_settings).performClick() } }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun settingsItalian() { prefs(); shoot("settings-it", MainActivity::class.java) { it.findViewById<View>(R.id.tab_settings).performClick() } }

    @Test fun onboarding() { prefs(onboarded = false); shoot("onboarding", OnboardingActivity::class.java) }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun alertScreen() {
        val p = prefs()
        p.testLeadS = 25
        p.testQuiet = true
        AlertCenter.init(RuntimeEnvironment.getApplication())
        AlertCenter.fireTest()
        ShadowLooper.idleMainLooper()
        shoot("alert-it", AlertActivity::class.java)
    }

    /** A crisis alert selected on the alert map: its area is drawn (map tiles aren't loaded here). */
    @Test fun historyMapCrisisArea() {
        prefs()
        val app = RuntimeEnvironment.getApplication()
        val raw = java.util.Base64.getMimeDecoder().decode(javaClass.classLoader!!.getResourceAsStream("crisis_hurricane_simon_rawdata.b64").readBytes())
        io.github.ljlies.earthping.alert.AlertHistory.add(app, io.github.ljlies.earthping.alert.AlertDecoder.decodeBatch(raw, "en").first().toAlert(), null, local = true)
        shoot("history-map-crisis", io.github.ljlies.earthping.ui.HistoryMapActivity::class.java)
    }

    @Test fun historyMap() {
        prefs()
        val app = RuntimeEnvironment.getApplication()
        StayAliveTest.seedHistory(app)
        shoot("history-map", io.github.ljlies.earthping.ui.HistoryMapActivity::class.java)
        shoot("alerts-history", MainActivity::class.java)
    }

    @Test fun disclaimer() {
        prefs().disclaimerShown = false
        val dir = System.getProperty("screenshots")
        assumeTrue(dir != null)
        Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val root = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(740, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1700, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, 740, root.measuredHeight)
        val bitmap = Bitmap.createBitmap(740, root.measuredHeight, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir, "disclaimer.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "zh-rTW-w411dp-h891dp-xhdpi")
    fun settingsChinese() { prefs(); shoot("settings-zh-TW", MainActivity::class.java) { it.findViewById<View>(R.id.tab_settings).performClick() } }

    @Test @Config(qualifiers = "el-w411dp-h891dp-xhdpi")
    fun alertScreenGreek() {
        val p = prefs()
        p.testLeadS = 25
        p.testQuiet = true
        AlertCenter.init(RuntimeEnvironment.getApplication())
        AlertCenter.fireTest()
        ShadowLooper.idleMainLooper()
        shoot("alert-el", AlertActivity::class.java)
    }
}
