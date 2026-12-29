package io.github.ljlies.earthping

import android.app.Notification
import android.app.NotificationManager
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.alert.AlertHistory
import io.github.ljlies.earthping.alert.Notifications
import io.github.ljlies.earthping.alert.Quake
import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.alert.ReportedQuakes
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.SeismicPortalProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** One notification and one history entry per earthquake, whichever sources report it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReportedQuakesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val shakePing = FeedAddress.source("ws://ljlbox:38002/realtime_events/v1")
    private val emsc = FeedAddress.source(SeismicPortalProvider.URL)
    private val now = System.currentTimeMillis()

    /** ShakePing's and EMSC's first positions for the earthquake of 24 December 2026, 23:00:23 UTC. */
    private val estimated = LatLng(35.40, 139.30)
    private val located = LatLng(35.4, 139.5)

    @Before fun setUp() {
        val prefs = Prefs(app)
        prefs.manualLocation = LatLng(45.48, 9.16)
        prefs.manualLocationEnabled = true
        prefs.alarmSound = Prefs.SOUND_NONE
        prefs.raw.edit().putBoolean("tts", false).commit()
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Tokyo", 35.68, 139.77), radiusKm = 100, rules = QuakeRules(minMagnitude = 4.0)))
        Notifications.ensureChannels(app)
        AlertCenter.init(app)
        AlertHistory.clear(app)
        nm.cancelAll()
    }

    private fun alert(source: Source, id: String, mag: Double, at: LatLng, ageS: Int = 54, depth: Double = 100.0) =
        Alert(source, FeedParser.key(source, id), Alert.Kind.EARTHQUAKE,
            quake = Quake(mag, at, depth, now - ageS * 1000L, null, null, true))
    private fun report(source: Source, id: String, mag: Double, at: LatLng, ageS: Int = 54) =
        AlertCenter.onFeedEvent(alert(source, id, mag, at, ageS))
    private fun cancel(id: String, into: String? = null, source: Source = shakePing) = AlertCenter.onFeedCancel(
        FeedParser.key(source, id), if (into == null) "retracted" else "merged", into?.let { FeedParser.key(source, it) }, source)

    private fun shown() = nm.activeNotifications.single().notification
    private fun title() = shown().extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun silent() = shown().groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY
    private fun entry() = AlertHistory.list().single()

    @Test fun agencyReplacesTheEstimateSilently() {
        report(shakePing, "a", 4.6, estimated)
        assertFalse(silent())
        report(emsc, "a", 4.3, located)
        assertEquals("Earthquake near Tokyo M4.3", title())
        assertTrue(silent())
        // The estimate no longer counts, the agency's revisions do.
        report(shakePing, "a", 4.5, estimated)
        assertEquals("Earthquake near Tokyo M4.3", title())
        report(emsc, "a", 4.8, located)
        assertEquals("Earthquake near Tokyo M4.8", title())
        assertTrue(silent())
        assertEquals(4.8, entry().magnitude!!, 0.0)
        assertEquals("www.seismicportal.eu", entry().source)
    }

    @Test fun soundsAgainOnlyWhenClearlyStronger() {
        report(shakePing, "a", 4.6, estimated)
        report(emsc, "a", 5.0, located)
        assertTrue(silent())
        // Small steps add up from the magnitude that sounded.
        report(emsc, "a", 5.1, located)
        assertFalse(silent())
        assertEquals(Notifications.CH_UPDATES, shown().channelId)
        report(emsc, "a", 5.2, located)
        assertTrue(silent())
        // An estimate this much stronger isn't held back, even after an agency's report.
        report(shakePing, "b", 5.9, estimated)
        assertEquals("Earthquake near Tokyo M5.9", title())
        assertFalse(silent())
        assertEquals(1, AlertHistory.list().size)
    }

    @Test fun retractedReportLeavesTheOthers() {
        report(shakePing, "a", 4.6, estimated)
        report(emsc, "a", 4.3, located)
        cancel("a")
        assertEquals("Earthquake near Tokyo M4.3", title())
        cancel("a", source = emsc)
        assertEquals("Earthquake report withdrawn", title())
        assertFalse(silent())
        assertEquals("Withdrawn", entry().note)
        // Reported again after that, it is news, in the same place.
        report(emsc, "b", 4.4, located)
        assertEquals("Earthquake near Tokyo M4.4", title())
        assertFalse(silent())
        assertEquals(null, entry().note)
    }

    @Test fun retractionFallsBackToTheEstimate() {
        report(shakePing, "a", 4.6, estimated)
        report(emsc, "a", 4.3, located)
        cancel("a", source = emsc)
        assertEquals("Earthquake near Tokyo M4.6", title())
        assertTrue(silent())
        assertEquals(4.6, entry().magnitude!!, 0.0)
    }

    @Test fun doubleDetectionIsOneQuake() {
        report(shakePing, "a", 4.6, estimated)
        report(shakePing, "b", 4.4, located)
        assertEquals("Earthquake near Tokyo M4.6", title())
        cancel("a", into = "b")
        assertEquals("Earthquake near Tokyo M4.4", title())
        assertTrue(silent())
        assertEquals(1, AlertHistory.list().size)
        // Further apart, they are two.
        report(shakePing, "c", 4.4, located, ageS = 200)
        assertEquals(2, nm.activeNotifications.size)
    }

    @Test fun mergedIntoAnEventNotSeenYet() {
        report(shakePing, "a", 4.6, estimated)
        cancel("a", into = "b")
        assertEquals("Earthquake near Tokyo M4.6", title())
        report(shakePing, "b", 4.7, estimated)
        assertEquals("Earthquake near Tokyo M4.7", title())
        assertTrue(silent())
        cancel("b")
        assertEquals("Earthquake report withdrawn", title())
        assertEquals("Withdrawn", entry().note)
    }

    /** ShakePing may merge two detections into each other: both are cancelled, and the quake may return. */
    @Test fun mergedIntoEachOther() {
        report(shakePing, "a", 4.6, estimated)
        report(shakePing, "b", 4.4, located)
        cancel("a", into = "b")
        cancel("b", into = "a")
        assertEquals(1, nm.activeNotifications.size)
        assertEquals(null, entry().note)
        report(shakePing, "c", 4.7, located)
        assertEquals("Earthquake near Tokyo M4.7", title())
        assertTrue(silent())
        cancel("c")
        assertEquals("Earthquake report withdrawn", title())
        assertEquals("Withdrawn", entry().note)
    }

    @Test fun warningMergedIntoEachOther() {
        Prefs(app).manualLocation = LatLng(35.68, 139.77)
        report(shakePing, "a", 6.0, estimated, ageS = 5)
        report(shakePing, "b", 5.9, located, ageS = 6)
        val warning = AlertCenter.active!!
        cancel("a", into = "b")
        cancel("b", into = "a")
        assertFalse(warning.withdrawn)
        report(shakePing, "c", 6.2, located, ageS = 5)
        assertEquals(warning, AlertCenter.active)
        assertEquals(6.2, entry().magnitude!!, 0.0)
        cancel("c")
        assertTrue(warning.withdrawn)
    }

    @Test fun soundsAgainWhenShakingIsExpectedToBeStronger() {
        val tokyo = LatLng(35.68, 139.77)
        Prefs(app).watchedPlaces = listOf(WatchedPlace(Place("Tokyo", tokyo.lat, tokyo.lon), radiusKm = 0, rules = QuakeRules(minMmi = 2)))
        fun at(epicenter: LatLng) = AlertCenter.onFeedEvent(alert(emsc, "a", 5.0, epicenter, depth = 10.0))
        val far = LatLng(35.68, 139.10)
        at(far)
        assertEquals(Notifications.CH_WATCHED, shown().channelId)
        at(tokyo)
        assertEquals(Notifications.CH_UPDATES, shown().channelId)
        assertFalse(silent())
        // Back and forth doesn't sound each time.
        at(far)
        at(tokyo)
        assertTrue(silent())
    }

    @Test fun shakingTooWeakToFeelDoesNotSoundAgain() {
        report(emsc, "a", 4.0, LatLng(35.68, 138.80))
        report(emsc, "a", 4.4, LatLng(35.68, 139.77))
        assertTrue(entry().toldMmi!! < 2.5)
        assertTrue(silent())
    }

    @Test fun blockedUpdatesStayInPlaceSilently() {
        report(shakePing, "a", 4.6, estimated)
        nm.deleteNotificationChannel(Notifications.CH_UPDATES)
        nm.createNotificationChannel(android.app.NotificationChannel(Notifications.CH_UPDATES, "x", NotificationManager.IMPORTANCE_NONE))
        report(emsc, "a", 5.4, located)
        assertEquals("Earthquake near Tokyo M5.4", title())
        assertEquals(Notifications.CH_WATCHED, shown().channelId)
        assertTrue(silent())
    }

    @Test fun remembersWhoReportedItFirst() {
        report(shakePing, "a", 4.6, estimated)
        report(emsc, "a", 4.3, located)
        restart()
        report(emsc, "a", 4.4, located)
        assertEquals("ShakePing", Providers.name(entry().firstAgency!!))
        assertEquals(SeismicPortalProvider.displayName, Providers.name(entry().shownAgency!!))
        assertEquals("Google", Providers.name(Source.GOOGLE.name))
    }

    @Test fun mergedIntoAnotherNotifiedQuake() {
        report(shakePing, "a", 4.6, estimated, ageS = 54)
        report(shakePing, "b", 4.4, located, ageS = 200)
        assertEquals(2, nm.activeNotifications.size)
        cancel("b", into = "a")
        assertEquals("Earthquake near Tokyo M4.6", title())
        assertEquals(4.6, entry().magnitude!!, 0.0)
    }

    @Test fun googleAndAFeedForAWatchedPlace() {
        fun google(mag: Double) = AlertCenter.deliverForWatchedTest(alert(Source.GOOGLE, "g", mag, located))
        google(5.0)
        google(5.1)
        assertEquals("Earthquake near Tokyo M5.1", title())
        assertTrue(silent())
        report(emsc, "a", 4.9, located)
        assertEquals("Earthquake near Tokyo M4.9", title())
        google(5.2)
        assertEquals("Earthquake near Tokyo M4.9", title())
        assertEquals(1, AlertHistory.list().size)
    }

    @Test fun revisedBelowTheThreshold() {
        // On its own such a quake isn't notified.
        report(emsc, "small", 3.4, located, ageS = 600)
        assertEquals(0, nm.activeNotifications.size)
        report(shakePing, "a", 4.2, estimated)
        report(emsc, "a", 3.4, located)
        assertEquals("Corrected: M3.4, first reported as M4.2", title())
        assertFalse(silent())
        assertEquals("Tokyo", entry().where)
        // Said once.
        report(emsc, "a", 2.7, located)
        assertEquals("Corrected: M2.7, first reported as M4.2", title())
        assertTrue(silent())
        restart()
        report(emsc, "a", 3.5, located)
        assertEquals("Corrected: M3.5, first reported as M4.2", title())
        assertTrue(silent())
        // Within the rules again, and clearly stronger than what was said last
        report(emsc, "a", 4.3, located)
        assertEquals("Earthquake near Tokyo M4.3", title())
        assertFalse(silent())
    }

    @Test fun googlesRevisionsAreCorrectionsToo() {
        fun google(mag: Double) = AlertCenter.deliverForWatchedTest(alert(Source.GOOGLE, "g", mag, located))
        google(5.0)
        google(4.4)
        assertEquals("Earthquake near Tokyo M4.4", title())
        assertTrue(silent())
        google(3.4)
        assertEquals("Corrected: M3.4, first reported as M5.0", title())
        assertFalse(silent())
    }

    @Test fun smallDecreasesAreSilent() {
        report(shakePing, "a", 4.2, estimated)
        // Below the threshold, but not by much; then much weaker, but still within the rules
        report(emsc, "a", 3.9, located)
        assertEquals("Earthquake near Tokyo M3.9", title())
        assertTrue(silent())
        report(shakePing, "b", 6.0, estimated, ageS = 300)
        report(emsc, "b", 5.0, located, ageS = 300)
        assertTrue(nm.activeNotifications.all { it.notification.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY })
    }

    @Test fun correctionsAndWithdrawalsReachThoseWhoDismissedTheReport() {
        report(shakePing, "a", 5.0, estimated)
        nm.cancelAll()
        report(emsc, "a", 3.4, located)
        assertEquals("Corrected: M3.4, first reported as M5.0", title())
        assertFalse(silent())
        nm.cancelAll()
        // They know already.
        cancel("a")
        cancel("a", source = emsc)
        assertEquals(0, nm.activeNotifications.size)
        report(shakePing, "b", 5.0, estimated, ageS = 300)
        nm.cancelAll()
        cancel("b")
        assertEquals("Earthquake report withdrawn", title())
        assertFalse(silent())
    }

    @Test fun reportAfterAWithdrawalCorrectsIt() {
        report(shakePing, "a", 5.0, estimated)
        cancel("a")
        report(emsc, "a", 3.4, located)
        assertEquals("Corrected: M3.4, first reported as M5.0", title())
        assertTrue(silent())
        assertEquals(null, entry().note)
    }

    @Test fun neverNotifiedIsNeverCorrected() {
        val guess = alert(shakePing, "a", 6.0, estimated)
        AlertCenter.onFeedEvent(guess.copy(confidence = 1))
        AlertCenter.onFeedEvent(guess.copy(confidence = 2, quake = guess.quake!!.copy(magnitude = 3.3)))
        cancel("a")
        assertEquals(0, nm.activeNotifications.size)
        // Corrected, but still within the rules: an ordinary notification
        val other = alert(shakePing, "b", 6.0, estimated, ageS = 300)
        AlertCenter.onFeedEvent(other.copy(confidence = 1))
        AlertCenter.onFeedEvent(other.copy(confidence = 2, quake = other.quake!!.copy(magnitude = 4.5)))
        assertEquals("Earthquake near Tokyo M4.5", title())
    }

    @Test fun dismissedStaysAwayUnlessClearlyStronger() {
        report(shakePing, "a", 4.6, estimated)
        nm.cancelAll()
        report(shakePing, "a", 4.8, estimated)
        report(emsc, "a", 4.7, located)
        assertEquals(0, nm.activeNotifications.size)
        assertEquals(4.7, entry().magnitude!!, 0.0)
        report(emsc, "a", 5.2, located)
        assertFalse(silent())
    }

    @Test fun rememberedAfterARestart() {
        report(shakePing, "a", 4.6, estimated)
        restart()
        report(shakePing, "a", 4.7, estimated)
        assertTrue(silent())
        report(emsc, "a", 4.3, located)
        assertEquals("Earthquake near Tokyo M4.3", title())
        restart()
        // The estimate still doesn't take the agency's place.
        report(shakePing, "a", 4.8, estimated)
        assertEquals("Earthquake near Tokyo M4.3", title())
        report(emsc, "a", 5.1, located)
        assertFalse(silent())
        assertEquals(1, AlertHistory.list().size)
    }

    /** What a new process knows: the history file. */
    private fun restart() {
        AlertHistory::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(AlertHistory, false)
        AlertHistory.init(app)
        val reported = AlertCenter::class.java.getDeclaredField("reported").apply { isAccessible = true }.get(AlertCenter)
        (reported as ReportedQuakes).restore(AlertHistory.list())
    }

    @Test fun reportAfterAWarningIsNotNews() {
        Prefs(app).manualLocation = LatLng(35.68, 139.77)
        report(shakePing, "a", 6.0, estimated, ageS = 5)
        assertEquals("my location", entry().where)
        endWarning()
        nm.cancelAll()
        report(emsc, "a", 6.1, located, ageS = 5)
        assertEquals(0, nm.activeNotifications.size)
        assertEquals(6.1, entry().magnitude!!, 0.0)
        assertEquals("my location", entry().where)
    }

    @Test fun warningReplacesTheReport() {
        report(shakePing, "a", 4.2, LatLng(36.3, 139.3), ageS = 5)
        assertEquals("Earthquake near Tokyo M4.2", title())
        Prefs(app).manualLocation = LatLng(35.68, 139.77)
        report(shakePing, "a", 6.5, estimated, ageS = 5)
        assertEquals(Notifications.ID_LOCAL_QUAKE, nm.activeNotifications.single().id)
        assertEquals("my location", entry().where)
    }

    @Test fun testNotificationIsUpdated() {
        fun run(change: Float): String {
            nm.cancelAll()
            Prefs(app).testMagnitude = 5f
            Prefs(app).testUpdate = change
            AlertCenter.fireTestNotification()
            ShadowLooper.idleMainLooper()
            assertEquals("TEST Earthquake near Tokyo M5.0", title())
            assertEquals(Notifications.CH_WATCHED, shown().channelId)
            ShadowLooper.idleMainLooper(10, java.util.concurrent.TimeUnit.SECONDS)
            return title() + " " + shown().channelId + " " + silent()
        }
        assertEquals("TEST Earthquake near Tokyo M5.5 ${Notifications.CH_UPDATES} false", run(0.5f))
        assertEquals("TEST Earthquake near Tokyo M5.1 ${Notifications.CH_WATCHED} true", run(0.1f))
        assertEquals("TEST Earthquake near Tokyo M4.9 ${Notifications.CH_WATCHED} true", run(-0.1f))
        assertEquals("TEST Corrected: M4.0, first reported as M5.0 ${Notifications.CH_UPDATES} false", run(-1f))
    }

    private fun endWarning() {
        AlertCenter::class.java.getDeclaredField("active").apply { isAccessible = true }.set(AlertCenter, null)
    }
}
