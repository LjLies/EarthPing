package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.provider.SeismicPortalProvider
import io.github.ljlies.earthping.provider.ShakePingProvider
import io.github.ljlies.earthping.feed.FeedRequest
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.FeedTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The feed format (ShakePing's docs/realtime-events.md, seismicportal.eu), addresses and de-duplication. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeedTest {
    private val src = FeedAddress.source("ws://ljlbox:38002/realtime_events/v1")

    companion object {
        fun shakePing(rev: Int, mag: Double = 5.4, confidence: Int = 2, lat: Double = 42.351, lon: Double = 13.398, id: String = "3f1c",
                      time: String = "2026-12-14T20:40:30.120Z") = """
            {"action": "update", "data": {"type": "Feature", "id": "$id",
              "geometry": {"type": "Point", "coordinates": [$lon, $lat, -10.2]},
              "properties": {"unid": "$id", "time": "$time", "lastupdate": 1765741234567,
                "lat": $lat, "lon": $lon, "depth": 10.2, "mag": $mag, "magtype": "gqm",
                "auth": "ShakePing", "source_id": "ShakePing_$id", "source_catalog": "ShakePing",
                "evtype": "earthquake", "flynn_region": "CENTRAL ITALY", "quality": "detection",
                "rev": $rev, "confidence": $confidence, "mag_min": 5.3, "mag_max": 5.5,
                "gq_quality": {"class": "B", "err_time": 2.1, "err_depth": 14.0, "err_ns": 7.0, "err_ew": 9.0,
                               "stations": 11, "pct": 84.0}}}}"""
    }

    @Test fun shakePingEvent() {
        val m = FeedParser.parse(shakePing(7), src) as FeedMessage.Event
        assertEquals("update", m.action)
        val a = m.alert
        assertEquals("ljlbox:38002#3f1c", a.id)
        assertEquals(src, a.source)
        assertEquals(Alert.Kind.EARTHQUAKE, a.kind)
        assertEquals(5.4, a.quake!!.magnitude!!, 1e-9)
        assertEquals(42.351, a.quake!!.epicenter!!.lat, 1e-9)
        assertEquals(10.2, a.quake!!.depthKm!!, 1e-9)
        assertEquals(java.time.Instant.parse("2026-12-14T20:40:30.120Z").toEpochMilli(), a.quake!!.originMs)
        assertEquals(1765741234567L, a.updatedMs)
        assertEquals(7, a.revision)
        assertEquals(2, a.confidence)
        assertEquals(5.3, a.magnitudeMin!!, 1e-9)
        assertEquals(5.5, a.magnitudeMax!!, 1e-9)
        assertEquals("gqm", a.magnitudeType)
        assertEquals("CENTRAL ITALY", a.regionName)
    }

    /** As seismicportal.eu sends it: no ShakePing properties, an ISO update time, its own event types. */
    @Test fun seismicPortalEvent() {
        val text = """{"action":"create","data":{"type":"Feature","geometry":{"type":"Point","coordinates":[26.21,38.93,-7.0]},
            "id":"20261214_0000123","properties":{"source_id":"1785543","source_catalog":"EMSC-RTS","lastupdate":"2026-12-14T10:22:05.0Z",
            "time":"2026-12-14T10:15:07.9Z","flynn_region":"NEAR THE COAST OF WESTERN TURKEY","lat":38.93,"lon":26.21,"depth":7.0,
            "evtype":"ke","auth":"KOERI","mag":3.1,"magtype":"ml","unid":"20261214_0000123"}}}"""
        val a = (FeedParser.parse(text, FeedAddress.source(SeismicPortalProvider.URL)) as FeedMessage.Event).alert
        assertEquals("www.seismicportal.eu#20261214_0000123", a.id)
        assertEquals(Alert.Kind.EARTHQUAKE, a.kind)
        assertEquals(3.1, a.quake!!.magnitude!!, 1e-9)
        assertEquals(7.0, a.quake!!.depthKm!!, 1e-9)
        assertEquals(java.time.Instant.parse("2026-12-14T10:15:07.900Z").toEpochMilli(), a.quake!!.originMs)
        assertEquals(java.time.Instant.parse("2026-12-14T10:22:05Z").toEpochMilli(), a.updatedMs)
        assertNull(a.revision)
        assertNull(a.confidence)
        // A quarry blast is not an earthquake
        val blast = FeedParser.parse(text.replace("\"ke\"", "\"qb\""), src) as FeedMessage.Event
        assertFalse(blast.alert.isEarthquake.and(blast.alert.kind == Alert.Kind.EARTHQUAKE))
    }

    @Test fun otherMessages() {
        val retracted = FeedParser.parse("""{"action": "cancel", "data": "3f1c", "rev": 9, "reason": "retracted"}""", src) as FeedMessage.Cancel
        assertEquals(FeedMessage.Cancel("ljlbox:38002#3f1c", 9, "retracted", null), retracted)
        val merged = FeedParser.parse("""{"action": "cancel", "data": "3f1c", "rev": 9, "reason": "merged", "into": "a2b7"}""", src)
        assertEquals(FeedMessage.Cancel("ljlbox:38002#3f1c", 9, "merged", "ljlbox:38002#a2b7"), merged)
        assertEquals(FeedMessage.Final("ljlbox:38002#3f1c", 12), FeedParser.parse("""{"action": "final", "data": "3f1c", "rev": 12}""", src))
        val hello = FeedParser.parse("""{"action": "hello", "data": "ShakePing", "version": "v0.11.0_build-60", "time": 1765741234567, "features": ["eew"]}""", src)
        assertEquals(FeedMessage.Hello("ShakePing", "v0.11.0_build-60", 1765741234567L, listOf("eew")), hello)
        // Unknown actions and broken messages are skipped, never fatal
        assertNull(FeedParser.parse("""{"action": "register", "data": {}}""", src))
        assertNull(FeedParser.parse("""{"action": "update", "data": {"type": "Feature"}}""", src))
        assertNull(FeedParser.parse("not json", src))
    }

    @Test fun push() {
        val hello = FeedParser.parse("""{"action": "hello", "data": "ShakePing", "features": ["eew", "push"], "vapid": "BKey"}""", src) as FeedMessage.Hello
        assertEquals("BKey", hello.vapid)
        assertEquals(FeedMessage.Registered("dev1", 1765741234567L, null, null),
            FeedParser.parse("""{"action": "registered", "data": "dev1", "expires": 1765741234567}""", src))
        assertEquals(FeedMessage.Registered("dev1", null, "too_many_devices", "full"),
            FeedParser.parse("""{"action": "registered", "data": "dev1", "error": "too_many_devices", "reason": "full"}""", src))
        val r = org.json.JSONObject(io.github.ljlies.earthping.feed.FeedRequest.register("dev1", "https://push.example.org/x", "pk", "au",
            listOf(io.github.ljlies.earthping.feed.FeedRequest.Area(45.4642, 9.1900, 10.0, mmi = 3)), null, 1, ShakePingProvider.PushIntensity(2)))
        assertEquals("register", r.getString("action"))
        assertEquals("dev1", r.getString("device"))
        val area = r.getJSONArray("areas").getJSONObject(0)
        assertEquals(45.5, area.getDouble("lat"), 1e-9) // rounded to 0.1°
        assertEquals(9.2, area.getDouble("lon"), 1e-9)
        assertEquals(3, area.getInt("mmi"))
        assertFalse(area.has("mag"))
        assertFalse("no worldwide threshold", r.has("world"))
        // "Every magnitude" (stored as -10) goes out as 0, the lowest ShakePing accepts
        val every = org.json.JSONObject(io.github.ljlies.earthping.feed.FeedRequest.register("dev1", "https://push.example.org/x", "pk", "au",
            emptyList(), -10.0, 1, ShakePingProvider.PushIntensity(null)))
        assertEquals(0.0, every.getDouble("world"), 1e-9)
    }

    @Test fun negotiatePushIntensity() {
        val areas = listOf(FeedRequest.Area(0.0, 0.0, 10.0, mmi = 4),
            FeedRequest.Area(0.0, 0.0, 10.0, mmi = 1),
            FeedRequest.Area(0.0, 0.0, 10.0, magnitude = 4.5))
        fun check(field: String, expected: Int?, threshold: Double) {
            val hello = FeedParser.parse("""{"action":"hello","data":"ShakePing"$field}""", src) as FeedMessage.Hello
            val wire = org.json.JSONObject(FeedRequest.register("dev", "endpoint", "pk", "auth",
                areas, 6.0, 2, ShakePingProvider.PushIntensity(hello.intensityVersion)))
            assertEquals(expected, wire.opt("intensity_version"))
            val filters = wire.getJSONArray("areas")
            assertEquals(threshold, filters.getJSONObject(0).getDouble("mmi"), 0.0)
            assertEquals(1, filters.getJSONObject(1).getInt("mmi"))
            assertEquals(4.5, filters.getJSONObject(2).getDouble("mag"), 0.0)
            assertFalse(filters.getJSONObject(2).has("mmi"))
            assertEquals(6.0, wire.getDouble("world"), 0.0)
            assertEquals(2, wire.getInt("min_confidence"))
            assertEquals(4, areas.first().mmi)
        }
        check("", null, 3.0)
        check(""","intensity_version":0""", null, 3.0)
        check(""","intensity_version":1.5""", null, 3.0)
        check(""","intensity_version":1""", 1, 3.5)
        check(""","intensity_version":2""", 2, 4.0)
        check(""","intensity_version":3""", 2, 4.0)
    }

    @Test fun addresses() {
        assertEquals("ws://ljlbox:38002/realtime_events/v1", FeedAddress.url("ljlbox:38002"))
        assertEquals("ws://192.168.1.5:38002/realtime_events/v1", FeedAddress.url(" 192.168.1.5:38002/ "))
        assertEquals("wss://quake.example.org/realtime_events/v1", FeedAddress.url("quake.example.org"))
        assertEquals("wss://quake.example.org:443/realtime_events/v1", FeedAddress.url("quake.example.org:443"))
        assertEquals("wss://quake.example.org/feed", FeedAddress.url("wss://quake.example.org/feed"))
        assertEquals("wss://quake.example.org/realtime_events/v1", FeedAddress.url("https://quake.example.org"))
        assertEquals(SeismicPortalProvider.URL, FeedAddress.url("www.seismicportal.eu"))
        assertNull(FeedAddress.url(""))
        assertEquals("ljlbox:38002", FeedAddress.label("ws://ljlbox:38002/realtime_events/v1"))
        assertEquals("www.seismicportal.eu", FeedAddress.label(SeismicPortalProvider.URL))
    }

    @Test fun tracker() {
        var now = 1_000_000L
        val t = FeedTracker { now }
        fun ev(rev: Int, mag: Double = 5.4, confidence: Int = 2) = (FeedParser.parse(shakePing(rev, mag, confidence), src) as FeedMessage.Event).alert
        assertTrue("new", t.accept(ev(1)))
        assertFalse("older", t.accept(ev(1)))
        now += 300
        assertFalse("nothing visible changed", t.accept(ev(2)))
        assertTrue("magnitude changed", t.accept(ev(3, mag = 5.6)))
        assertTrue("confidence changed", t.accept(ev(4, mag = 5.6, confidence = 3)))
        now += FeedTracker.QUIET_MS
        assertTrue("unchanged, but a while later", t.accept(ev(5, mag = 5.6, confidence = 3)))
        assertTrue(t.end("ljlbox:38002#3f1c"))
        assertFalse("already ended", t.end("ljlbox:38002#3f1c"))
        assertFalse("ended events stay ended", t.accept(ev(9, mag = 6.0)))
    }
}
