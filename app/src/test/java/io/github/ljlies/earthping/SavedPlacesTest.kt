package io.github.ljlies.earthping

import android.app.NotificationManager
import android.widget.LinearLayout
import android.widget.TextView
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.alert.AlertDecoder
import io.github.ljlies.earthping.alert.Notifications
import io.github.ljlies.earthping.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedPlacesTest {
    @Test fun sharedCellKeepsBothRoles() {
        val app = RuntimeEnvironment.getApplication()
        val tokyo = Place("Tokyo", 35.677, 139.764)
        Prefs(app).apply {
            onboardingDone = true
            disclaimerShown = true
            manualLocation = tokyo.latLng
            manualLocationEnabled = true
            userDecoys = listOf(Place("Santa Barbara", 34.4221, -119.7027), tokyo, Place("Schinias", 38.15, 24.03))
        }
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val rows = activity.findViewById<LinearLayout>(R.id.areas)
        val titles = (0 until rows.childCount).map {
            rows.getChildAt(it).findViewById<TextView>(R.id.row_title).text.toString()
        }
        assertEquals(listOf(activity.getString(R.string.my_location), "Santa Barbara", "Tokyo", "Schinias"), titles)
        assertEquals(1, Places.subscriptions(app).count { it.token == tokyo.token })
    }

    @Test fun samePlaceNotifiesOnlyWhenChosenByUser() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.autoDecoyIndices = listOf(0, 1, 2)
        Notifications.ensureChannels(app)
        AlertCenter.init(app)
        val raw = Base64.getMimeDecoder().decode(javaClass.classLoader!!
            .getResourceAsStream("quake_panama_20261031_rawdata.b64").readBytes())
        // Moved in time: an old earthquake is only notified the first time.
        val alert = AlertDecoder.decodeBatch(raw).first().toAlert().let {
            it.copy(quake = it.quake!!.copy(originMs = System.currentTimeMillis() - 9_000))
        }
        fun watchedCount(): Int {
            ShadowLooper.idleMainLooper()
            return shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
                .count { it.channelId == Notifications.CH_WATCHED }
        }
        AlertCenter.deliverForWatchedTest(alert)
        assertEquals(0, watchedCount())
        prefs.userDecoys = listOf(Places.AUTO_DECOYS.first())
        AlertCenter.deliverForWatchedTest(alert)
        assertEquals(1, watchedCount())
    }
}
