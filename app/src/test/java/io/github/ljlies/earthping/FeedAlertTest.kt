package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.alert.AlertHistory
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.feed.planPush
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import android.icu.util.MeasureUnit
import io.github.ljlies.earthping.ui.formatDelay
import io.github.ljlies.earthping.ui.intensityLabel
import io.github.ljlies.earthping.ui.receiptDelay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Instant

/** Earthquakes from a feed, end to end through AlertCenter: warnings, confidence, withdrawal, merging. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeedAlertTest {
    private val src = FeedAddress.source("ws://ljlbox:38002/realtime_events/v1")
    private val user = LatLng(42.35, 13.40) // L'Aquila

    private fun event(rev: Int, mag: Double, confidence: Int, epicenter: LatLng, id: String = "3f1c", ageS: Int = 5) =
        (FeedParser.parse(FeedTest.shakePing(rev, mag, confidence, epicenter.lat, epicenter.lon, id,
            Instant.ofEpochMilli(System.currentTimeMillis() - ageS * 1000L).toString()), src) as FeedMessage.Event).alert

    private fun setUp(): Prefs {
        val app = RuntimeEnvironment.getApplication()
        val p = Prefs(app)
        p.manualLocation = user
        p.manualLocationEnabled = true
        p.alarmSound = Prefs.SOUND_NONE
        p.raw.edit().putString("loud_min_mmi", "0").putBoolean("tts", false).putString("feed_confidence", "2").commit()
        AlertCenter.init(app)
        AlertHistory.clear(app)
        return p
    }

    @Test fun pushMarginCannotTriggerAnEpicentreNotification() {
        val prefs = setUp()
        val point = Place("Watch", -20.0, -50.0)
        prefs.watchedPlaces = listOf(WatchedPlace(point, radiusKm = 50, rules = QuakeRules(minMagnitude = 4.5)))
        val area = planPush(null, prefs.watchedPlaces).areas.single()
        assertEquals(60.0, area.radiusKm, 0.0)
        val outside = Geo.destination(point.latLng, 90.0, 55.0)
        AlertCenter.onFeedEvent(event(1, 5.0, 3, outside, id = "margin"))
        assertTrue(AlertHistory.list().isEmpty())
        val inside = Geo.destination(point.latLng, 90.0, 45.0)
        AlertCenter.onFeedEvent(event(1, 4.4, 3, inside, id = "small"))
        assertTrue(AlertHistory.list().isEmpty())
        AlertCenter.onFeedEvent(event(1, 4.5, 3, inside, id = "threshold"))
        assertEquals("Watch", AlertHistory.list().single().where)
    }

    @Test fun historyReceiptDelayIsExact() {
        fun check(ms: Long, vararg parts: Pair<Long, MeasureUnit>) =
            assertEquals(parts.toList(), receiptDelay(ms).map { it.number.toLong() to it.unit })
        check(250, 0L to MeasureUnit.SECOND)
        check(12_400, 12L to MeasureUnit.SECOND)
        check(59_600, 1L to MeasureUnit.MINUTE)
        check(200_000, 3L to MeasureUnit.MINUTE, 20L to MeasureUnit.SECOND)
        check(599_600, 10L to MeasureUnit.MINUTE)
        check(90 * 60_000L, 90L to MeasureUnit.MINUTE)
        check(2 * 3_600_000L - 1000, 2L to MeasureUnit.HOUR)
        check(150 * 60_000L, 2L to MeasureUnit.HOUR, 30L to MeasureUnit.MINUTE)
        check((9 * 60 + 59) * 60_000L, 9L to MeasureUnit.HOUR, 59L to MeasureUnit.MINUTE)
        check(10 * 3_600_000L - 20_000, 10L to MeasureUnit.HOUR)
        check((30 * 60 + 58) * 60_000L, 31L to MeasureUnit.HOUR)
        assertEquals("2 hr, 30 min", formatDelay(150 * 60_000L, java.util.Locale.US))
        assertTrue("小時" in formatDelay(150 * 60_000L, java.util.Locale.TAIWAN))
    }

    @Test fun historyDelayAllowsForThisDevicesClock() {
        val prefs = setUp()
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Watch", -20.0, -50.0), rules = QuakeRules(3, null)))
        prefs.clockOffsetMs = -10_000 // this device is 10 s fast
        AlertCenter.onFeedEvent(event(1, 6.0, 3, LatLng(-20.1, -50.0), id = "clock", ageS = 22))
        assertEquals(12_000.0, AlertHistory.list().single().delayMs!!.toDouble(), 900.0)
        // The clock is put right before a revision: the first receipt keeps its own correction.
        prefs.clockOffsetMs = 0
        AlertCenter.onFeedEvent(event(2, 6.1, 3, LatLng(-20.1, -50.0), id = "clock", ageS = 22))
        val e = AlertHistory.list().single()
        assertEquals(1, e.revisions)
        assertEquals(12_000.0, e.delayMs!!.toDouble(), 900.0)
        // A receipt before the earthquake means a wrong clock, not a delay.
        assertEquals(null, e.copy(clockOffsetMs = -60_000).delayMs)
    }

    @Test fun historyKeepsMyLocationWhenALateRevisionMatchesAWatchedPlace() {
        val prefs = setUp()
        endWarning()
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Rome", 41.9, 12.5), radiusKm = 100, rules = QuakeRules(3, null)))
        AlertCenter.onFeedEvent(event(1, 5.5, 3, LatLng(42.5, 13.3), id = "late"))
        assertEquals("my location", AlertHistory.list().single().where)
        endWarning()
        val moved = LatLng(42.6, 13.3)
        AlertCenter.onFeedEvent(event(2, 5.7, 3, moved, id = "late", ageS = 900))
        val e = AlertHistory.list().single()
        assertEquals("my location", e.where)
        assertEquals(1, e.revisions)
        assertEquals(Geo.distanceKm(user, moved), e.distanceKm!!, 0.001)
        assertEquals(Geo.shakingMmi(5.7, e.distanceKm!!, e.depthKm), e.mmi!!, 0.001)
        assertEquals(null, e.areaMmi)
    }

    @Test fun historyKeepsTheWatchedPlaceWhenARevisionNoLongerMatchesIt() {
        val prefs = setUp()
        prefs.raw.edit().putString("feed_world", "2").commit()
        val place = Place("Santa Barbara", 34.42213, -119.70267)
        prefs.watchedPlaces = listOf(WatchedPlace(place, radiusKm = 100, rules = QuakeRules(3, null)))
        AlertCenter.onFeedEvent(event(1, 5.0, 3, LatLng(34.0, -119.0), id = "shrunk"))
        assertTrue(AlertHistory.list().single().areaMmi != null)
        val moved = LatLng(34.0, -118.0)
        AlertCenter.onFeedEvent(event(2, 2.5, 3, moved, id = "shrunk"))
        val e = AlertHistory.list().single()
        assertEquals("Santa Barbara", e.where)
        assertEquals(1, e.revisions)
        assertEquals(Geo.distanceKm(place.latLng, moved), e.distanceKm!!, 0.001)
        assertEquals("est. intensity I", e.intensityLabel(RuntimeEnvironment.getApplication()))
    }

    /** As when the warning is over (it would take ten minutes). */
    private fun endWarning() {
        AlertCenter::class.java.getDeclaredField("active").apply { isAccessible = true }.set(AlertCenter, null)
    }

    @Test fun historyDistinguishesTheCentreFromTheWatchedMaximum() {
        val prefs = setUp()
        val app = RuntimeEnvironment.getApplication()
        val place = Place("Santa Barbara", 34.42213, -119.70267)
        prefs.watchedPlaces = listOf(WatchedPlace(place, radiusKm = 500, rules = QuakeRules(3, 4.0)))
        val portal = FeedAddress.source(io.github.ljlies.earthping.provider.SeismicPortalProvider.URL)
        val quake = event(1, 2.9, 3, LatLng(33.5809, -118.3748))
        val report = quake.copy(source = portal, id = "portal#san-pedro", quake = quake.quake!!.copy(depthKm = 10.0))
        AlertCenter.onFeedEvent(report)
        val entry = AlertHistory.list().single()
        assertEquals(154.0, entry.distanceKm!!, 0.1)
        assertEquals(1.0, entry.mmi!!, 0.001)
        assertEquals(2.998, entry.areaMmi!!, 0.001)
        assertEquals("est. intensity I (max III)", entry.intensityLabel(app)!!.replace('\u00a0', ' '))
        val stored = org.json.JSONArray(java.io.File(Storage.of(app).filesDir, "history.json").readText())
        assertEquals(entry.areaMmi!!, stored.getJSONObject(0).getDouble("areaMmi"), 0.0)

        // Legacy entries and equal rounded estimates keep the short label.
        assertEquals("est. intensity I", entry.copy(areaMmi = null).intensityLabel(app))
        assertEquals("est. intensity I", entry.copy(areaMmi = 1.4).intensityLabel(app))

        // A revision matching a point must not inherit the previous circle's maximum.
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Channel", 33.5809, -118.3748)))
        AlertCenter.onFeedEvent(report.copy(revision = 2))
        val revised = AlertHistory.list().single()
        assertEquals("Channel", revised.where)
        assertEquals("est. intensity III", revised.intensityLabel(app))
        assertTrue(revised.areaMmi == null)
    }

    @Test fun watchedCircleMatchesShakingBeyondEdgeWithoutPersonalWarning() {
        val prefs = setUp()
        val point = Place("Watch", -20.0, -50.0)
        val watch = WatchedPlace(point, radiusKm = 500, rules = QuakeRules(4))
        prefs.watchedPlaces = listOf(watch)
        val epi = Geo.destination(point.latLng, 90.0, 510.0)
        val before = AlertCenter.active
        AlertCenter.onFeedEvent(event(1, 6.0, 3, epi, id = "outside"))
        assertEquals("Watch", AlertHistory.list().first().where)
        assertSame(before, AlertCenter.active)
    }

    @Test fun rapidReportMatchesWatchButCannotStartOrRevisePersonalWarning() {
        val prefs = setUp()
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Home", user.lat, user.lon)))
        val portal = FeedAddress.source(io.github.ljlies.earthping.provider.SeismicPortalProvider.URL)
        val report = event(1, 6.0, 3, user).copy(source = portal, id = "portal#1")
        val before = AlertCenter.active
        AlertCenter.onFeedEvent(report)
        assertSame(before, AlertCenter.active)
        assertEquals("Home", AlertHistory.list().single().where)
        AlertCenter.onFeedEvent(event(1, 5.5, 2, user))
        val warning = AlertCenter.active!!
        val original = warning.alert
        AlertCenter.onFeedEvent(report.copy(revision = 2))
        assertSame(original, warning.alert)
        assertFalse(report.id in warning.otherIds)
    }

    /** SeismicPortal revises old earthquakes: one that first matches when old is not shown. */
    @Test fun oldReportsAreHiddenUnlessAlreadyListed() {
        val prefs = setUp()
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        nm.cancelAll()
        val watch = LatLng(-20.0, -50.0)
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Watch", watch.lat, watch.lon), radiusKm = 50, rules = QuakeRules(minMagnitude = 4.5)))
        prefs.raw.edit().putString("feed_world", "5").commit()
        val portal = FeedAddress.source(io.github.ljlies.earthping.provider.SeismicPortalProvider.URL)
        fun report(id: String, ageMin: Int, mag: Double = 4.6, at: LatLng = watch) =
            AlertCenter.onFeedEvent(event(1, mag, 3, at, id = id, ageS = ageMin * 60).copy(source = portal))

        // Never seen before, for a watched place and worldwide
        report("unseen", 4 * 60 + 1)
        report("world", 18 * 24 * 60, 5.5, LatLng(-33.4, -70.6))
        // Seen while fresh, but below the threshold until it was old
        report("below", 5, 4.4)
        report("below", 31 * 60, 4.5)
        assertTrue(AlertHistory.list().isEmpty())
        assertEquals(0, nm.activeNotifications.size)

        // Up to 90 minutes it is an ordinary notification
        report("slow", 89)
        assertTrue(nm.activeNotifications.single().notification.groupAlertBehavior != android.app.Notification.GROUP_ALERT_SUMMARY)
        assertEquals(1, AlertHistory.list().size)
        // Then silent, with its age, up to four hours
        nm.cancelAll()
        report("late", 140)
        fun shown() = nm.activeNotifications.single().notification
        fun text() = shown().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().replace('\u00a0', ' ')
        assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, shown().groupAlertBehavior)
        assertTrue(text(), text().startsWith("Old report: 2 hr, 20 min ago · "))
        report("late", 200, 4.7)
        assertTrue(text(), text().startsWith("Old report: 3 hr, 20 min ago · "))
        nm.cancelAll()
        AlertHistory.clear(app)
        report("timely", 5)
        // Revised when old: the same entry, and the notification still showing is updated silently
        report("timely", 43 * 60, 4.8)
        assertEquals(4.8, AlertHistory.list().single().magnitude!!, 0.0)
        assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, nm.activeNotifications.single().notification.groupAlertBehavior)
        // but once dismissed it doesn't come back
        nm.cancelAll()
        report("timely", 44 * 60, 4.9)
        assertEquals(4.9, AlertHistory.list().single().magnitude!!, 0.0)
        assertEquals(0, nm.activeNotifications.size)
    }

    @Test fun nearbyQuakeWarnsFromTheChosenConfidence() {
        setUp()
        val epi = Geo.destination(user, 90.0, 80.0)
        AlertCenter.onFeedEvent(event(1, 5.5, confidence = 1, epicenter = epi))
        ShadowLooper.idleMainLooper()
        val q = AlertCenter.active!!
        assertEquals("ljlbox:38002#3f1c", q.alert.id)
        assertFalse("a first guess is only a notice", q.loud)
        AlertCenter.onFeedEvent(event(2, 5.6, confidence = 2, epicenter = epi))
        assertSame(q, AlertCenter.active)
        assertTrue("a usable estimate is a full warning", q.loud)
        assertEquals("ljlbox:38002", AlertHistory.list().first().source)

        // A retraction stops the warning and says so
        AlertCenter.onFeedCancel("ljlbox:38002#3f1c", "retracted", null, src)
        assertTrue(q.withdrawn)
        assertTrue(q.dismissed)
        assertEquals("Withdrawn", AlertHistory.list().first().note)
    }

    @Test fun aDoubtfulMagnitudeIsNotShown() {
        setUp()
        val epi = Geo.destination(user, 90.0, 80.0)
        val json = org.json.JSONObject(FeedTest.shakePing(1, 6.0, 1, epi.lat, epi.lon, "doubt",
            Instant.ofEpochMilli(System.currentTimeMillis() - 5000).toString()))
        json.getJSONObject("data").getJSONObject("properties").put("mag_doubtful", true)
        val doubtful = (FeedParser.parse(json.toString(), src) as FeedMessage.Event).alert
        AlertCenter.onFeedEvent(doubtful)
        ShadowLooper.idleMainLooper()
        val q = AlertCenter.active!!
        assertEquals("ljlbox:38002#doubt", q.alert.id)
        assertEquals("Earthquake", AlertCenter.localTitle(q))
        assertEquals("Magnitude and location uncertain", AlertCenter.localText(q))

        // The same estimate without the mark lifts the doubt, and must get past the tracker
        val sure = doubtful.copy(magnitudeDoubtful = false, revision = 2)
        val tracker = io.github.ljlies.earthping.feed.FeedTracker()
        assertTrue(tracker.accept(doubtful))
        assertTrue(tracker.accept(sure))
        AlertCenter.onFeedEvent(sure)
        assertSame(q, AlertCenter.active)
        assertEquals("Earthquake M6.0", AlertCenter.localTitle(q))
        assertTrue(AlertCenter.localText(q).contains("80 km"))
    }

    /** Only a warning may be based on a first guess: it was once M6.0 for an M3.2. */
    @Test fun firstGuessesAreHeldBackUnlessTheyWarn() {
        val prefs = setUp()
        val nm = RuntimeEnvironment.getApplication().getSystemService(android.app.NotificationManager::class.java)
        nm.cancelAll()
        val watch = LatLng(-20.0, -50.0)
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Watch", watch.lat, watch.lon), radiusKm = 50, rules = QuakeRules(minMagnitude = 4.5)))
        prefs.raw.edit().putString("feed_world", "6").commit()
        val alaska = LatLng(63.0, -150.0)
        fun send(rev: Int, mag: Double, confidence: Int, at: LatLng, id: String) = AlertCenter.onFeedEvent(event(rev, mag, confidence, at, id))
        fun logged(text: String) = io.github.ljlies.earthping.EventLog.snapshot().any { it.contains(text) }

        // A wrong first guess is never notified, but logged
        send(1, 6.0, 1, alaska, "wrong")
        send(2, 3.3, 1, LatLng(61.0, -149.7), "wrong")
        assertEquals(0, nm.activeNotifications.size)
        assertTrue(AlertHistory.list().isEmpty())
        assertTrue(logged("confidence 1, held -> anywhere"))
        assertTrue(logged("never notified"))

        // Anywhere and at a watched place, it's notified once it is surer
        send(1, 6.1, 1, LatLng(-33.4, -70.6), "world")
        send(1, 5.0, 1, watch, "watched")
        assertTrue(AlertHistory.list().isEmpty())
        send(2, 6.1, 2, LatLng(-33.4, -70.6), "world")
        send(2, 5.0, 2, watch, "watched")
        assertEquals(2, nm.activeNotifications.size)
        assertEquals(listOf("Watch"), AlertHistory.list().map { it.where }.filter { it == "Watch" })

        // A guess about a quake already notified doesn't change it
        send(1, 7.5, 1, watch, "again")
        assertEquals(5.0, AlertHistory.list().first { it.where == "Watch" }.magnitude!!, 0.0)

        // A source that doesn't rate its reports isn't held
        AlertCenter.onFeedEvent(event(1, 6.5, 1, LatLng(35.0, 140.0), "unrated").copy(confidence = null))
        assertEquals(3, AlertHistory.list().size)
    }

    @Test fun distantOrOldQuakesAreNotWarnings() {
        val p = setUp()
        AlertCenter.silence()
        val before = AlertCenter.active
        // Far away: too weak here, and no worldwide notifications asked for
        AlertCenter.onFeedEvent(event(1, 4.0, 3, Geo.destination(user, 0.0, 800.0), id = "far"))
        assertSame(before, AlertCenter.active)
        assertTrue(AlertHistory.list().none { it.id.endsWith("#far") })
        // Close, but the shaking passed minutes ago: not a warning
        AlertCenter.onFeedEvent(event(1, 5.0, 3, Geo.destination(user, 0.0, 30.0), id = "old", ageS = 600))
        assertSame(before, AlertCenter.active)
        // With "magnitude 5 and above anywhere", a distant M6 is listed with its region
        p.raw.edit().putString("feed_world", "5").commit()
        AlertCenter.onFeedEvent(event(1, 6.1, 3, LatLng(-33.4, -70.6), id = "chile"))
        val e = AlertHistory.list().first { it.id.endsWith("#chile") }
        assertEquals("Central Italy", e.where)
        // "Every magnitude" (for testing): even a small distant quake is listed
        p.raw.edit().putString("feed_world", "all").commit()
        AlertCenter.onFeedEvent(event(1, 2.1, 2, LatLng(35.7, 139.7), id = "tiny"))
        assertTrue(AlertHistory.list().any { it.id.endsWith("#tiny") })
    }

    @Test fun googleLeadsOnceItHasTheQuake() {
        setUp()
        val epi = Geo.destination(user, 180.0, 60.0)
        AlertCenter.onFeedEvent(event(1, 5.8, 3, epi, id = "g1"))
        val q = AlertCenter.active!!
        // Google's alert for the same quake (same place, same time) revises the same warning
        val g = StayAliveTest.quake("google-1", 6.0, epi.lat, epi.lon, 10.0).let {
            it.copy(quake = it.quake!!.copy(originMs = q.originMs))
        }
        AlertCenter.deliverForScreenshot(g, user)
        assertSame(q, AlertCenter.active)
        assertEquals(Source.GOOGLE, q.alert.source)
        // Later feed revisions no longer change it, and the feed can't withdraw it
        AlertCenter.onFeedEvent(event(5, 5.2, 3, epi, id = "g1"))
        assertEquals(6.0, q.magnitude!!, 1e-9)
        AlertCenter.onFeedCancel("ljlbox:38002#g1", "retracted", null, src)
        assertFalse(q.withdrawn)
    }

    @Test fun sameQuakeWindow() {
        setUp()
        val epi = Geo.destination(user, 270.0, 60.0)
        AlertCenter.onFeedEvent(event(1, 5.8, 3, epi, id = "n1"))
        val q = AlertCenter.active!!
        // Google's epicentre 200 km away: beyond the 150 km window
        val far = Geo.destination(epi, 0.0, 200.0)
        val g = StayAliveTest.quake("google-far", 5.9, far.lat, far.lon, 10.0).let { it.copy(quake = it.quake!!.copy(originMs = q.originMs)) }
        AlertCenter.deliverForScreenshot(g, user)
        assertTrue("a separate warning", AlertCenter.active !== q)
        // 100 s apart at the same place: also separate
        val q2 = AlertCenter.active!!
        AlertCenter.onFeedEvent(event(1, 5.8, 3, far, id = "n2", ageS = 5 + 100))
        assertFalse(AlertCenter.active!!.alert.id == "ljlbox:38002#n2" || "ljlbox:38002#n2" in q2.otherIds)
        assertTrue(AlertHistory.list().any { it.id == "ljlbox:38002#n2" })
    }

    /** ShakePing's test earthquakes take the real path, marked as tests. */
    @Test fun serverTestQuake() {
        setUp()
        val epi = Geo.destination(user, 45.0, 50.0)
        val text = FeedTest.shakePing(1, 5.5, 3, epi.lat, epi.lon, "t1", Instant.ofEpochMilli(System.currentTimeMillis() - 3000).toString())
            .replace("\"rev\": 1,", "\"rev\": 1, \"test\": true,")
        val a = (FeedParser.parse(text, src) as FeedMessage.Event).alert
        assertTrue(a.isTestEvent)
        AlertCenter.onFeedEvent(a)
        val q = AlertCenter.active!!
        assertEquals(a.id, q.alert.id)
        assertTrue(q.isTest)
        assertEquals("Test", AlertHistory.list().first { it.id == a.id }.note)
        // The same test sent again a few seconds later is a new event at the same place: it
        // revises the same warning, as a duplicate detection of a real quake would
        val again = (FeedParser.parse(text.replace("t1", "t2").replace(Instant.ofEpochMilli(0).toString(), ""), src) as FeedMessage.Event).alert
        AlertCenter.onFeedEvent(again)
        assertTrue(AlertCenter.active === q)
        assertEquals("the first event leads", a.id, q.alert.id)
        // The duplicate's revisions don't alternate with the leader's
        AlertCenter.onFeedEvent(again.copy(revision = 2, quake = again.quake!!.copy(magnitude = 6.3)))
        assertEquals(5.5, q.magnitude!!, 1e-9)
        // When the leader is withdrawn, the duplicate carries on the warning instead
        AlertCenter.onFeedCancel(a.id, "retracted", null, src)
        assertFalse(q.withdrawn)
        assertEquals(again.id, q.alert.id)
        assertEquals(6.3, q.magnitude!!, 1e-9)
        // and only its own withdrawal ends it
        AlertCenter.onFeedCancel(again.id, "retracted", null, src)
        assertTrue(q.withdrawn)
        // A real event at the same place is a new warning, never merged into a test
        AlertCenter.onFeedEvent(event(1, 5.5, 3, epi, id = "real"))
        assertTrue(AlertCenter.active !== q)
        AlertCenter.silence()
    }

    /**
     * Two quakes at once (LjL's test: a far M6.2 felt weakly, then a near M5.5 felt more):
     * the stronger shaking leads, and the other's revisions don't take the warning back.
     */
    @Test fun twoQuakesDontTakeTurns() {
        setUp()
        val far = Geo.destination(user, 300.0, 250.0)
        val near = Geo.destination(user, 90.0, 40.0)
        AlertCenter.onFeedEvent(event(1, 6.0, 2, far, id = "far"))
        val qFar = AlertCenter.active!!
        assertEquals("ljlbox:38002#far", qFar.alert.id)
        assertEquals(3L, Math.round(qFar.effectiveMmi!!))
        AlertCenter.onFeedEvent(event(1, 5.5, 3, near, id = "near"))
        val qNear = AlertCenter.active!!
        assertTrue("stronger shaking here takes over", qNear !== qFar)
        assertEquals("ljlbox:38002#near", qNear.alert.id)
        // The far quake's revision updates it quietly
        AlertCenter.onFeedEvent(event(2, 6.2, 2, far, id = "far"))
        assertSame(qNear, AlertCenter.active)
        assertEquals(6.2, qFar.magnitude!!, 1e-9)
        // and its withdrawal doesn't touch the warning
        AlertCenter.onFeedCancel("ljlbox:38002#far", "retracted", null, src)
        assertFalse(qNear.withdrawn)
        assertTrue(qFar.withdrawn)
        // A new weaker quake meanwhile doesn't interrupt either
        AlertCenter.onFeedEvent(event(1, 6.0, 2, Geo.destination(user, 200.0, 250.0), id = "other"))
        assertSame(qNear, AlertCenter.active)
        assertTrue(AlertHistory.list().any { it.id == "ljlbox:38002#other" })
        // but a revision that makes it shake harder here than the warning does takes over
        AlertCenter.onFeedEvent(event(2, 7.8, 2, Geo.destination(user, 200.0, 250.0), id = "other"))
        assertEquals("ljlbox:38002#other", AlertCenter.active!!.alert.id)
        AlertCenter.silence()
    }
}
