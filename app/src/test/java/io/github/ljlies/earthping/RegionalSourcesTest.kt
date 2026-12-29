package io.github.ljlies.earthping

import android.app.NotificationManager
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.alert.AlertHistory
import io.github.ljlies.earthping.alert.Quake
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.EventStream
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedClient
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.*
import io.github.ljlies.earthping.ui.Monitoring
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.time.Instant
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/** Wolfx, P2PQuake, USGS and ExpTech. The messages are from EarthFeed's captures, shortened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RegionalSourcesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = Prefs(app).apply { manualLocationEnabled = true }
    private fun source(url: String) = FeedAddress.source(url)
    private fun parse(url: String, text: String) = FeedParser.parse(text, source(url))
    private fun alert(url: String, text: String) = (parse(url, text) as FeedMessage.Event).alert
    private fun at(s: String) = Instant.parse(s).toEpochMilli()

    private val jma = """{"type":"jma_eew","Title":"緊急地震速報（予報）","CodeType":"Ｍ、最大予測震度及び主要動到達予測時刻の緊急地震速報",
        "Issue":{"Source":"東京","Status":"通常"},"EventID":"20261218201435","Serial":2,"AnnouncedTime":"2026/12/18 20:14:45",
        "OriginTime":"2026/12/18 20:14:26","Hypocenter":"根室半島南東沖","Latitude":43.1,"Longitude":145.8,"Magunitude":3.7,
        "Magnitude":3.7,"Depth":40,"Accuracy":{"Epicenter":"IPF 法（5 点以上）"},"isTraining":false,"isAssumption":false,
        "isWarn":false,"isFinal":false,"isCancel":false}"""
    private val report551 = """{"_id":"6b24","code":551,"earthquake":{"hypocenter":{"depth":10,"latitude":32.3,"longitude":130.5,
        "magnitude":2.8,"name":"熊本県天草・芦北地方"},"maxScale":10,"time":"2026/12/18 12:40:00"},
        "issue":{"source":"気象庁","time":"2026/12/18 12:43:01","type":"DetailScale"}}"""
    private val warning556 = """{"code":556,"cancelled":false,"areas":[{"name":"根室地方南部","kindCode":"10","scaleFrom":40,"scaleTo":45}],
        "earthquake":{"arrivalTime":"2026/12/18 21:55:08","condition":"","originTime":"2026/12/18 21:54:48","hypocenter":{"depth":10,
        "latitude":43.7,"longitude":147.2,"magnitude":7.1,"name":"北海道東方沖"}},
        "issue":{"eventId":"20261218215508","serial":"1","time":"2026/12/18 21:55:17"}}"""
    private val pdl = """{"action":"broadcast","notification":{"id":2540557,"product":{"id":{"code":"ci41590288","source":"ci",
        "type":"origin","updateTime":"2026-12-17T17:10:43.980000Z"},"properties":{"latitude":"32.80600","longitude":"-115.46500",
        "eventtime":"2026-12-15T02:40:09.120Z","title":"8 km W of Holtville, CA","eventsource":"ci","eventsourcecode":"41590288",
        "magnitude":"1.76","event-type":"earthquake","depth":"12.26"},"status":"UPDATE"}}}"""
    private val cwa = """{"data":{"depth":10.1,"id":"115000-2026-1220-164421","lat":24.86,"list":{},
        "loc":"宜蘭縣政府東北東方  29.9  公里 (位於臺灣東部海域)","lon":122.02,"mag":3.7,"time":1797756261000},"reason":0}"""

    @Test fun wolfxWarningsRevisionsAndCancellations() {
        val a = alert(WolfxProvider.URL, jma)
        assertEquals("jma#jma_eew:20261218201435", a.id)
        assertEquals(LatLng(43.1, 145.8), a.quake!!.epicenter)
        assertEquals(3.7, a.quake!!.magnitude!!, 0.0)
        assertEquals(40.0, a.quake!!.depthKm!!, 0.0)
        assertEquals(at("2026-12-18T11:14:26Z"), a.quake!!.originMs)
        assertEquals(at("2026-12-18T11:14:45Z"), a.updatedMs)
        assertEquals(2, a.revision)
        assertEquals(2, a.confidence)
        assertEquals(listOf("Japan Meteorological Agency", "Wolfx Project"), a.credits.map { it.name })
        assertEquals(3, alert(WolfxProvider.URL, jma.replace("\"isWarn\":false", "\"isWarn\":true")).confidence)
        assertEquals(1, alert(WolfxProvider.URL, jma.replace("5 点以上", "1 点")).confidence)
        assertEquals(1, alert(WolfxProvider.URL,
            jma.replace("IPF 法（5 点以上）", "P 波／S 波レベル超え、IPF 法（1 点）、または仮定震源要素")).confidence)
        assertEquals(2, alert(WolfxProvider.URL, jma.replace("5 点以上", "3 点／4 点")).confidence)
        val cancel = parse(WolfxProvider.URL, jma.replace("\"isCancel\":false", "\"isCancel\":true")) as FeedMessage.Cancel
        assertEquals(a.id, cancel.id)
    }

    @Test fun wolfxDrillsAndPlaceholdersAreNeverWarnings() {
        for ((from, to) in listOf("\"isTraining\":false" to "\"isTraining\":true", "（予報）" to "（訓練）", "通常" to "訓練",
            "\"isAssumption\":false" to "\"isAssumption\":true", "Ｍ、最大予測震度及び主要動到達予測時刻の" to "最大予測震度のみの",
            "\"Latitude\":43.1" to "\"Latitude\":null", "jma_eew" to "jma_eqlist")) {
            assertTrue(from, from in jma)
            assertNull(to, parse(WolfxProvider.URL, jma.replace(from, to)))
        }
        assertNull(parse(WolfxProvider.URL, """{"type":"heartbeat","ver":29,"id":"476501","timestamp":1798226941639}"""))
    }

    @Test fun wolfxChineseIssuersUseChinaTimeAndNoRating() {
        val text = """{"ID":31,"type":"sc_eew","EventID":"20261214.1","ReportTime":"2026-12-14 20:40:40","ReportNum":3,
            "OriginTime":"2026-12-14 20:40:30","HypoCenter":"四川宜宾","Latitude":28.4,"Longitude":104.9,"Magunitude":4.4,"Depth":null,"MaxIntensity":5}"""
        val a = alert(WolfxProvider.URL, text)
        assertEquals(at("2026-12-14T12:40:30Z"), a.quake!!.originMs)
        assertEquals(4.4, a.quake!!.magnitude!!, 0.0)
        assertNull(a.quake!!.depthKm)
        assertNull(a.confidence)
        assertEquals(3, a.revision)
        assertNotEquals(a.agency, alert(WolfxProvider.URL, jma).agency)
        assertNull(parse(WolfxProvider.URL, text.replace("四川宜宾", "四川宜宾（演练）")))
    }

    @Test fun p2pquakeReportsKeepOneIdAndSkipUnlocated() {
        val a = alert(P2PQuakeProvider.URL, report551)
        assertEquals(at("2026-12-18T03:40:00Z"), a.quake!!.originMs)
        assertEquals("熊本県天草・芦北地方", a.regionName)
        assertEquals(a.id, alert(P2PQuakeProvider.URL, report551.replace("6b24", "6b25").replace("12:43:01", "12:45:00")).id)
        assertNull(parse(P2PQuakeProvider.URL, report551.replace("32.3", "-200").replace("130.5", "-200")))
        assertNull(parse(P2PQuakeProvider.URL, report551.replace("\"magnitude\":2.8", "\"magnitude\":-1")))
        assertNull(alert(P2PQuakeProvider.URL, report551.replace("\"depth\":10", "\"depth\":-1")).quake!!.depthKm)
        for (code in listOf(552, 554, 555)) assertNull(parse(P2PQuakeProvider.URL, report551.replace("551", "$code")))
        assertEquals(Product.RAPID_REPORT, P2PQuakeProvider.product(a))
    }

    @Test fun p2pquakeWarningsShareJmasIdWithWolfx() {
        val a = alert(P2PQuakeProvider.URL, warning556)
        assertEquals(Product.EARLY_WARNING, P2PQuakeProvider.product(a))
        assertEquals(LatLng(43.7, 147.2), a.quake!!.epicenter)
        assertEquals(7.1, a.quake!!.magnitude!!, 0.0)
        assertEquals(10.0, a.quake!!.depthKm!!, 0.0)
        assertEquals(at("2026-12-18T12:54:48Z"), a.quake!!.originMs)
        assertEquals(at("2026-12-18T12:55:17Z"), a.updatedMs)
        assertEquals(3, a.confidence)
        assertEquals(a.id, alert(WolfxProvider.URL, jma.replace("20261218201435", "20261218215508")).id)
        assertNotEquals(a.agency, alert(P2PQuakeProvider.URL, report551).agency)
        val cancel = """{"code":556,"cancelled":true,"issue":{"eventId":"20261218215508","serial":"2","time":"2026/12/18 21:56:00"}}"""
        assertEquals(a.id, (parse(P2PQuakeProvider.URL, cancel) as FeedMessage.Cancel).id)
        assertNull(parse(P2PQuakeProvider.URL, cancel.replace("\"code\"", "\"test\":true,\"code\"")))
        for ((from, to) in listOf("\"code\":556" to "\"code\":556,\"test\":true", "\"condition\":\"\"" to "\"condition\":\"仮定震源要素\"",
            "43.7" to "-200", "7.1" to "-1", "20261218215508" to "")) {
            assertTrue(from, from in warning556)
            assertNull(to, parse(P2PQuakeProvider.URL, warning556.replace(from, to)))
        }
    }

    @Test fun usgsOriginsOnly() {
        val a = alert(UsgsProvider.URL, pdl)
        assertEquals("earthquake.usgs.gov#ci:41590288", a.id)
        assertEquals(1.8, a.quake!!.magnitude!!, 0.0)
        assertEquals(12.26, a.quake!!.depthKm!!, 0.0)
        assertEquals(at("2026-12-15T02:40:09.120Z"), a.quake!!.originMs)
        assertEquals("8 km W of Holtville, CA", a.regionName)
        assertEquals(a.id, (parse(UsgsProvider.URL, pdl.replace("UPDATE", "DELETE")) as FeedMessage.Cancel).id)
        assertEquals(Alert.Kind.OTHER, alert(UsgsProvider.URL, pdl.replace("\"earthquake\"", "\"quarry blast\"")).kind)
        for (type in listOf("shake-alert", "phase-data", "heartbeat"))
            assertNull(parse(UsgsProvider.URL, pdl.replace("\"origin\"", "\"$type\"")))
    }

    @Test fun cwaReports() {
        val a = alert(ExpTechProvider.URL, cwa)
        assertEquals("api.lb.exptech.dev#115000-2026-1220-164421", a.id)
        assertEquals("臺灣東部海域", a.regionName)
        assertEquals(1797756261000L, a.quake!!.originMs)
        assertEquals("Central Weather Administration (CWA)", a.credits.first().name)
        assertNull(parse(ExpTechProvider.URL, """{"location":"lb-tpe1"}"""))
    }

    @Test fun eventStreamDeliversPackedAndPlainMessagesAndReportsTheEnd() {
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(cwa.toByteArray()) } }
        val body = "retry: 3000\n\nevent: info\ndata: {\"location\":\"x\"}\n\n: ping 1\n\nevent: report\ndata: " +
            Base64.getEncoder().encodeToString(packed.toByteArray()) + "\n\ndata: not json\n\ndata: " + cwa.replace("\n", "").replace("164421", "2") + "\n\n"
        ServerSocket(0).use { server ->
            Thread {
                server.accept().use { s ->
                    s.getInputStream().bufferedReader().let { r -> while (!r.readLine().isNullOrEmpty()) Unit }
                    s.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n$body".toByteArray())
                        flush()
                    }
                }
            }.start()
            val events = LinkedBlockingQueue<String>()
            var activity = 0
            EventStream("http://localhost:${server.localPort}/", { events += "open" }, { activity++ }, { events += it },
                { events += "closed: $it" }).open()
            fun next() = events.poll(10, TimeUnit.SECONDS)!!
            assertEquals("open", next())
            assertTrue("location" in next())
            assertTrue("164421" in next())
            assertTrue("1220-2" in next())
            assertEquals("closed: closed by the server", next())
            assertTrue(activity > 8)
        }
    }

    @Test fun clientReconnectsAnEventStreamAndNeverPingsIt() {
        ServerSocket(0).use { server ->
            val accepted = LinkedBlockingQueue<java.net.Socket>()
            Thread {
                try { while (true) accepted += server.accept() } catch (_: java.io.IOException) {}
            }.start()
            fun answer() = accepted.poll(10, TimeUnit.SECONDS)!!.apply {
                getInputStream().bufferedReader().let { r -> while (!r.readLine().isNullOrEmpty()) Unit }
                getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n: ping\n\n".toByteArray()); flush()
                }
            }
            val states = LinkedBlockingQueue<Boolean>()
            var now = 1_000_000L
            val client = FeedClient("http://localhost:${server.localPort}/", object : FeedClient.Listener {
                override fun onMessage(client: FeedClient, message: FeedMessage) = Unit
                override fun onState(client: FeedClient, connected: Boolean) { states += connected }
            }, clock = { now }) {}
            try {
                assertTrue(client.connecting)
                client.start()
                val first = answer()
                assertEquals(true, states.poll(10, TimeUnit.SECONDS))
                assertFalse(client.send("x"))
                val alive = LinkedBlockingQueue<Boolean>()
                now += EventStream.SILENCE_MS / 2
                client.heartbeat(50) { alive += it }
                assertEquals(true, alive.poll(10, TimeUnit.SECONDS))
                now += EventStream.SILENCE_MS
                client.heartbeat(50) { alive += it }
                assertEquals(false, alive.poll(10, TimeUnit.SECONDS))
                assertEquals(false, states.poll(10, TimeUnit.SECONDS))
                assertFalse(client.connecting) // It failed, and will retry
                client.reconnect()
                assertEquals(false, states.poll(10, TimeUnit.SECONDS))
                val second = answer()
                assertEquals(true, states.poll(10, TimeUnit.SECONDS))
                first.close(); second.close()
            } finally {
                client.stop()
            }
        }
    }

    @Test fun clientReportsItsFirstFailure() {
        val port = ServerSocket(0).use { it.localPort } // Nothing listens there any more
        val states = LinkedBlockingQueue<Boolean>()
        val client = FeedClient("http://localhost:$port/", object : FeedClient.Listener {
            override fun onMessage(client: FeedClient, message: FeedMessage) = Unit
            override fun onState(client: FeedClient, connected: Boolean) { states += connected }
        }, clock = { 0L }) {}
        try {
            assertTrue(client.connecting)
            client.start()
            assertEquals(false, states.poll(10, TimeUnit.SECONDS))
            assertFalse(client.connecting)
        } finally { client.stop() }
    }

    // ---- automatic selection

    private fun approve(provider: Provider, mode: SourceMode = SourceMode.AUTOMATIC) =
        SourcePolicy(prefs).save(provider, mode, (provider.endpoint as Endpoint.Fixed).url)
    private val regional = listOf(ExpTechProvider, P2PQuakeProvider, WolfxProvider)
    private val rome = LatLng(41.9, 12.5)
    private val tokyo = LatLng(35.68, 139.77)
    private val taipei = LatLng(25.03, 121.56)

    @Test fun regionalSourcesAreSuggestedOnlyWhereTheyMatter() {
        fun suggested(at: LatLng): Set<Provider> {
            prefs.manualLocation = at
            return SourcePolicy(prefs).pending.toSet()
        }
        assertEquals(emptySet<Provider>(), suggested(rome))
        assertEquals(emptySet<Provider>(), suggested(LatLng(-33.4, -70.6)))
        assertEquals(emptySet<Provider>(), suggested(LatLng(34.05, -118.24)))
        assertEquals(setOf(P2PQuakeProvider, WolfxProvider), suggested(tokyo))
        assertEquals(regional.toSet(), suggested(taipei))
        assertEquals(setOf(WolfxProvider), suggested(LatLng(30.66, 104.07))) // Chengdu
        assertEquals(Reason.HERE, SourcePolicy(prefs).reasonFor(WolfxProvider))
        assertTrue(SourcePolicy(prefs).activeFeeds.isEmpty())
        SourcePolicy(prefs).save(WolfxProvider, SourceMode.DISABLED, null)
        assertFalse(WolfxProvider in suggested(tokyo))
        // A watched place counts like the location.
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Osaka", 34.69, 135.5)))
        assertTrue(P2PQuakeProvider in suggested(rome))
        assertEquals(Reason.WATCHED, SourcePolicy(prefs).reasonFor(P2PQuakeProvider))
        assertEquals("Osaka", SourcePolicy(prefs).watchedFor(P2PQuakeProvider)?.place?.name)
        // The location takes precedence, and its sources come first
        suggested(LatLng(30.66, 104.07)) // Chengdu
        SourcePolicy(prefs).reset()
        assertEquals(listOf(WolfxProvider, P2PQuakeProvider), SourcePolicy(prefs).pending)
        assertEquals(Reason.HERE, SourcePolicy(prefs).reasonFor(WolfxProvider))
    }

    @Test fun automaticFollowsThePlacesAndAlwaysDoesNot() {
        regional.forEach { approve(it) }
        fun active() = SourcePolicy(prefs).activeFeeds.keys
        prefs.manualLocation = rome
        assertEquals(emptySet<Provider>(), active())
        prefs.manualLocation = taipei
        assertEquals(regional.toSet(), active())
        prefs.manualLocation = tokyo
        assertEquals(setOf(P2PQuakeProvider, WolfxProvider), active())
        // Without any place a warning source stays on. A report could not match anything.
        prefs.manualLocation = null
        assertEquals(setOf(P2PQuakeProvider, WolfxProvider), active())
        prefs.manualLocation = rome
        approve(ExpTechProvider, SourceMode.ALWAYS)
        assertEquals(setOf<Provider>(ExpTechProvider), active())
        // A worldwide threshold needs a worldwide source.
        prefs.raw.edit().putString("feed_world", "5").apply()
        assertEquals(setOf<Provider>(ExpTechProvider), active())
        assertEquals(listOf<Provider>(SeismicPortalProvider), SourcePolicy(prefs).pending)
        approve(UsgsProvider)
        assertTrue(UsgsProvider in active())
        assertTrue(SourcePolicy(prefs).pending.isEmpty())
    }

    @Test fun aRegionalWarningSourceIsNoCoverElsewhere() {
        prefs.serviceEnabled = true
        prefs.manualLocation = rome
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Tokyo", tokyo.lat, tokyo.lon)))
        approve(WolfxProvider)
        val monitoring = Monitoring(prefs) { "connected" }
        assertTrue(monitoring.routes(monitoring.watches.single()).any { it.provider == WolfxProvider && it.earlyWarning })
        assertFalse(monitoring.routes(null).any { it.provider == WolfxProvider })
    }

    @Test fun distancesMatchLightShakingFromStrongAndGreatEarthquakes() {
        assertEquals(Geo.radiusForMmi(7.0, 20.0, 3.5)!!, SourcePolicy.NEAR_KM.toDouble(), 50.0)
        assertEquals(Geo.radiusForMmi(8.0, 20.0, 3.5)!!, SourcePolicy.REACH_KM.toDouble(), 50.0)
    }

    @Test fun anApprovedSourceStaysOnFurtherOutThanItIsSuggested() {
        prefs.manualLocation = LatLng(10.3, 123.9) // Cebu
        assertFalse(WolfxProvider in SourcePolicy(prefs).pending)
        approve(WolfxProvider)
        assertTrue(WolfxProvider in SourcePolicy(prefs).activeFeeds)
        prefs.manualLocation = LatLng(-33.9, 151.2) // Sydney
        assertFalse(WolfxProvider in SourcePolicy(prefs).activeFeeds)
    }

    @Test fun earlyWarningDependsOnThePlace() {
        prefs.serviceEnabled = true
        val places = mapOf("Tokyo" to tokyo, "Rome" to rome, "Athens" to LatLng(37.98, 23.73), "LA" to LatLng(34.05, -118.24))
        prefs.watchedPlaces = places.map { (name, at) -> WatchedPlace(Place(name, at.lat, at.lon)) }
        prefs.manualLocation = rome
        for (p in listOf(P2PQuakeProvider, UsgsProvider)) approve(p, SourceMode.ALWAYS)
        val monitoring = Monitoring(prefs) { "connected" }
        fun warning(name: String) = monitoring.routes(monitoring.watches.single { it.place.name == name })
            .filter { it.warning }.map { it.provider }.toSet()
        // Google isn't known to send warnings in Japan. USGS relays ShakeAlert's, for the West Coast only.
        assertEquals(setOf<Provider>(P2PQuakeProvider), warning("Tokyo"))
        assertEquals(setOf<Provider>(GoogleProvider), warning("Athens"))
        assertEquals(setOf(GoogleProvider, UsgsProvider), warning("LA"))
        assertTrue(monitoring.routes(null).single { it.provider == UsgsProvider }.available)
    }

    @Test fun usgsInAutomaticNeedsAReasonOrTheWestCoast() {
        approve(UsgsProvider)
        prefs.manualLocation = rome
        assertFalse(UsgsProvider in SourcePolicy(prefs).activeFeeds)
        prefs.manualLocation = LatLng(34.05, -118.24)
        assertTrue(UsgsProvider in SourcePolicy(prefs).activeFeeds)
        assertFalse(UsgsProvider in SourcePolicy(prefs).pending)
    }

    // ---- one warning per earthquake

    private fun quakeNear(url: String, id: String, mag: Double, issued: Long, origin: Long): Alert {
        val s = source(url)
        return Alert(s, id, Alert.Kind.EARTHQUAKE, updatedMs = issued, confidence = 3,
            quake = Quake(mag, LatLng(36.5, 141.5), 20.0, origin, null, null, true))
    }

    @Test fun relaysOfOneJmaWarningReviseAndCancelIt() {
        AlertCenter.init(app)
        AlertHistory.clear(app)
        prefs.manualLocation = tokyo
        val now = System.currentTimeMillis()
        val id = JmaWarning.key("1")
        fun send(url: String, mag: Double, issued: Long) = AlertCenter.onFeedEvent(quakeNear(url, id, mag, issued, now - 10_000))
        send(WolfxProvider.URL, 6.8, now - 5000)
        val q = AlertCenter.active!!
        send(P2PQuakeProvider.URL, 7.1, now - 5000) // Wolfx was as recent
        assertEquals(6.8, q.magnitude!!, 0.0)
        send(P2PQuakeProvider.URL, 7.2, now - 3000)
        assertEquals(7.2, q.magnitude!!, 0.0)
        send(WolfxProvider.URL, 6.9, now - 4000) // late
        assertEquals(7.2, q.magnitude!!, 0.0)
        send(WolfxProvider.URL, 7.3, now - 2000)
        assertEquals(7.3, q.magnitude!!, 0.0)
        assertSame(q, AlertCenter.active)
        // Either relay's cancellation is JMA's, and the other's late copies don't bring it back.
        AlertCenter.onFeedCancel(id, "retracted", null, source(P2PQuakeProvider.URL))
        assertTrue(q.withdrawn)
        send(WolfxProvider.URL, 7.3, now - 1000)
        AlertCenter.onFeedCancel(id, "retracted", null, source(WolfxProvider.URL))
        assertSame(q, AlertCenter.active)
        assertTrue(q.withdrawn)
    }

    @Test fun aReportToTheMinuteNeverStartsOrMovesACountdown() {
        AlertCenter.init(app)
        AlertHistory.clear(app)
        prefs.manualLocation = tokyo
        val now = System.currentTimeMillis()
        AlertCenter.onFeedEvent(quakeNear(P2PQuakeProvider.URL, "api.p2pquake.net#time name", 7.0, now, now - 10_000))
        assertNull(AlertCenter.active)
        AlertCenter.onFeedEvent(quakeNear(P2PQuakeProvider.URL, JmaWarning.key("2"), 7.0, now, now - 10_000))
        val q = AlertCenter.active!!
        AlertCenter.onFeedEvent(quakeNear(P2PQuakeProvider.URL, "api.p2pquake.net#time name", 7.8, now, now - 40_000))
        assertEquals(7.0, q.magnitude!!, 0.0)
        assertEquals(now - 10_000, q.originMs)
        // USGS sends exact times, so what arrives before the shaking is a warning.
        assertEquals(Product.EARLY_WARNING, UsgsProvider.product(alert(UsgsProvider.URL, pdl)))
    }

    // ---- one notification per earthquake

    @Test fun agenciesReportingOneQuakeNotifyOnce() {
        AlertCenter.init(app)
        AlertHistory.clear(app)
        prefs.manualLocation = rome
        prefs.raw.edit().putString("feed_world", "5").commit()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        val now = System.currentTimeMillis()
        fun report(url: String, id: String, mag: Double, epi: LatLng = LatLng(-33.0, -72.0), origin: Long = now - 600_000): String {
            val s: Source = source(url)
            val a = Alert(s, FeedParser.key(s, id), Alert.Kind.EARTHQUAKE,
                quake = Quake(mag, epi, 20.0, origin, null, null, true))
            AlertCenter.onFeedEvent(a)
            return a.id
        }
        val first = report(UsgsProvider.URL, "us:1", 6.0)
        report(SeismicPortalProvider.URL, "a", 6.1, LatLng(-33.3, -72.2), now - 604_000)
        report(UsgsProvider.URL, "at:1", 6.2)
        assertEquals(1, nm.activeNotifications.size)
        assertEquals(first, AlertHistory.list().single().event)
        assertEquals(6.2, AlertHistory.list().single().magnitude!!, 0.0)
        // Elsewhere, later, or another event of the same agency: other earthquakes
        report(UsgsProvider.URL, "at:2", 5.5, LatLng(-36.0, -72.0))
        report(UsgsProvider.URL, "at:3", 5.5, origin = now - 300_000)
        report(UsgsProvider.URL, "at:4", 5.6, origin = now - 301_000)
        assertEquals(4, nm.activeNotifications.size)
        // Only once every agency has withdrawn it does the notification say so.
        AlertCenter.onFeedCancel("earthquake.usgs.gov#at:1", "retracted", null, source(UsgsProvider.URL))
        assertEquals(6.1, AlertHistory.list().single { it.event == first }.magnitude!!, 0.0)
        AlertCenter.onFeedCancel(first, "retracted", null, source(UsgsProvider.URL))
        assertEquals(4, nm.activeNotifications.size)
        AlertCenter.onFeedCancel("www.seismicportal.eu#a", "retracted", null, source(SeismicPortalProvider.URL))
        assertEquals(4, nm.activeNotifications.size)
        assertEquals(1, nm.activeNotifications.count {
            it.notification.extras.getCharSequence("android.title").toString() == app.getString(R.string.notif_withdrawn) })
        assertEquals("Withdrawn", AlertHistory.list().single { it.event == first }.note)
    }
}
