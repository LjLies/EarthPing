package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import io.github.ljlies.earthping.alert.AlertHistory
import io.github.ljlies.earthping.alert.Notifications
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Loud-vs-notice decisions, revisions and tests, end to end through AlertCenter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlertLogicTest {
    private fun fire(): io.github.ljlies.earthping.alert.LocalQuake {
        AlertCenter.fireTest()
        ShadowLooper.idleMainLooper()
        return AlertCenter.active!!
    }

    @Test fun decisions() {
        val app = RuntimeEnvironment.getApplication()
        val p = Prefs(app)
        p.manualLocation = LatLng(45.48, 9.16)
        p.manualLocationEnabled = true
        p.testQuiet = true
        p.testLeadS = 25          // M5.8 about 115 km away: estimated intensity ~3.8
        p.testMagnitude = 5.8f
        p.testUpdate = 0.4f       // at +0.5 the epicentre's random shift could already reach V
        AlertCenter.init(app)

        // "Any alert for my area": loud
        p.raw.edit().putString("loud_min_mmi", "0").commit()
        val first = fire()
        assertTrue("any alert must be loud", first.loud)
        AlertCenter.silence()

        // A second test shortly after is a new alert, never a revision of the first
        val second = fire()
        assertNotSame(first, second)
        assertTrue(second.loud)
        assertFalse(second.dismissed)
        AlertCenter.silence()

        // Threshold V: starts as a notice...
        p.raw.edit().putString("loud_min_mmi", "5").commit()
        val third = fire()
        assertFalse("M5.8 at 115 km is below V", third.loud)
        // ...and the simulated revision (M6.2) is still below V: stays a notice
        ShadowLooper.idleMainLooper(12, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(EventLog.snapshot().takeLast(8).joinToString("\n"), 1, third.revision)
        assertFalse(third.loud)

        // Threshold V, M6.2 (shown as IV): the M6.6 revision (shown as V) turns into a full alarm
        p.raw.edit().putString("loud_min_mmi", "5").commit()
        p.testMagnitude = 6.2f
        val fourth = fire()
        assertFalse(fourth.loud)
        ShadowLooper.idleMainLooper(12, java.util.concurrent.TimeUnit.SECONDS)
        assertTrue("crossing the threshold must escalate", fourth.loud)
        AlertCenter.silence()

        // A big quake close by: the strong-shaking siren takes over (quiet tests excepted)
        p.testQuiet = false
        p.testMagnitude = 7.6f
        p.testLeadS = 5
        p.raw.edit().putString("siren_min_mmi", "7").commit()
        val big = fire()
        assertTrue(big.loud)
        assertTrue("expected ${big.effectiveMmi}", big.siren)
        AlertCenter.silence()
    }

    /** Google may deliver an alert hours late: only one whose shaking may still come is a warning. */
    @Test fun alertsAfterTheShakingAreNotWarnings() {
        val app = RuntimeEnvironment.getApplication()
        val p = Prefs(app)
        val user = LatLng(45.48, 9.16)
        p.manualLocation = user
        p.manualLocationEnabled = true
        p.alarmSound = Prefs.SOUND_NONE
        p.raw.edit().putString("loud_min_mmi", "0").putBoolean("tts", false).commit()
        AlertCenter.init(app)
        AlertHistory.clear(app)
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        nm.cancelAll()
        fun google(id: String, ageMs: Long, mag: Double = 6.0) = StayAliveTest.quake(id, mag, 45.6, 9.5, 10.0).let {
            it.copy(quake = it.quake!!.copy(originMs = System.currentTimeMillis() + p.clockOffsetMs - ageMs))
        }
        val hour = 3600_000L

        // 31 hours late: listed, with an ordinary notification, but no warning
        val before = AlertCenter.active
        AlertCenter.deliverForScreenshot(google("late", 31 * hour), user)
        ShadowLooper.idleMainLooper()
        assertSame(before, AlertCenter.active)
        assertEquals("late", AlertHistory.list().single().id)
        val posted = nm.activeNotifications.single().notification
        assertEquals(Notifications.CH_NOTICE, posted.channelId)
        assertNull(posted.fullScreenIntent)
        assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, posted.groupAlertBehavior)
        fun text() = nm.activeNotifications.single().notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)
            .toString().replace('\u00a0', ' ')
        assertTrue(text(), text().startsWith("Old report: 31 hr ago · "))
        for ((minutes, age) in listOf(91 to "91 min", 140 to "2 hr, 20 min", 77 * 60 to "3 days, 5 hr", 431 * 60 to "18 days")) {
            nm.cancelAll()
            AlertCenter.deliverForScreenshot(google("late-$minutes", minutes * 60_000L), user)
            assertTrue(text(), text().startsWith("Old report: $age ago · "))
        }

        // The legacy format has no origin or position: the time it was issued decides
        val legacy = google("legacy", 0).copy(quake = null, issuedMs = System.currentTimeMillis() - 31 * hour)
        AlertCenter.deliverForScreenshot(legacy, user)
        assertSame(before, AlertCenter.active)

        // A current one is a full warning, and a late one doesn't take it over
        AlertCenter.deliverForScreenshot(google("now", 5_000), user)
        val current = AlertCenter.active!!
        assertEquals("now", current.alert.id)
        assertTrue(current.loud)
        AlertCenter.deliverForScreenshot(google("late2", 31 * hour, 7.5), user)
        assertSame(current, AlertCenter.active)
        AlertCenter.silence()

        // With no times at all it counts as current: better a late warning than a missed one
        AlertCenter.deliverForScreenshot(legacy.copy(id = "undated", issuedMs = null), user)
        assertTrue(AlertCenter.active!!.loud)
        AlertCenter.silence()

        // A clock hours wrong, corrected by Google's time, doesn't hide a current alert
        p.clockOffsetMs = -5 * hour
        AlertCenter.deliverForScreenshot(google("skewed", 5_000), user)
        assertEquals("skewed", AlertCenter.active!!.alert.id)
        assertTrue(AlertCenter.active!!.loud)
        AlertCenter.silence()
    }

    /** A stronger revision once the shaking is over updates the notice, but raises no alarm. */
    @Test fun lateRevisionDoesNotEscalate() {
        val app = RuntimeEnvironment.getApplication()
        val p = Prefs(app)
        p.raw.edit().putString("loud_min_mmi", "8").putBoolean("tts", false).commit()
        p.alarmSound = Prefs.SOUND_NONE
        AlertCenter.init(app)
        val user = LatLng(45.48, 9.16)
        val a = StayAliveTest.quake("rev", 5.0, 45.6, 9.5, 10.0)
        AlertCenter.deliverForScreenshot(a.copy(quake = a.quake!!.copy(originMs = System.currentTimeMillis() - 5_000)), user)
        val q = AlertCenter.active!!
        assertFalse(q.loud)
        p.raw.edit().putString("loud_min_mmi", "0").commit()
        AlertCenter.deliverForScreenshot(a.copy(quake = a.quake!!.copy(magnitude = 7.0, originMs = System.currentTimeMillis() - 300_000)), user)
        assertSame(q, AlertCenter.active)
        assertEquals(7.0, q.magnitude!!, 0.0)
        assertFalse(q.loud)
    }

    @Test fun oldThirdLevelMigratesToAny() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        p.raw.edit().putString("loud_min_mmi", "3").commit()
        p.migrate()
        assertEquals(0, p.loudMinMmi)
    }
}
