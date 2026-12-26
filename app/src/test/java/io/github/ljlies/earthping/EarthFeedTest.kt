package io.github.ljlies.earthping

import android.content.DialogInterface
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.FeedRequest
import io.github.ljlies.earthping.provider.*
import io.github.ljlies.earthping.ui.SourcesActivity
import io.github.ljlies.earthping.ui.SourcesFragment
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/** EarthFeed's protocol (docs/protocol in its repository) and how it takes over from ShakePing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EarthFeedTest {
    private val prefs = Prefs(RuntimeEnvironment.getApplication())
    private val source = Source.feed("feed.example", EarthFeedProvider)
    private val shakePingUrl = FeedServer.url("ljlbox:38002")!!
    private val earthFeedUrl = FeedServer.url("feed.example")!!

    private fun event(id: String, from: String, auth: String, vararg extra: Pair<String, Any>): Alert {
        val p = JSONObject().put("unid", id).put("time", "2026-12-18T12:54:48Z").put("lastupdate", "2026-12-18T12:55:17Z")
            .put("lat", 43.7).put("lon", 147.2).put("depth", 10.0).put("mag", 7.1).put("auth", auth).put("source", from)
        extra.forEach { (k, v) -> p.put(k, v) }
        val message = JSONObject().put("action", "create").put("data", JSONObject().put("type", "Feature").put("id", id).put("properties", p))
        return (FeedParser.parse(message.toString(), source) as FeedMessage.Event).alert
    }

    @Test fun eachMessageSaysWhetherItWarns() {
        val warning = event("jma:20261218215508", "p2pquake", "JMA", "kind" to "warning", "credit" to "JMA, via P2PQuake")
        assertEquals(Product.EARLY_WARNING, EarthFeedProvider.product(warning))
        assertTrue(warning.automatic)
        assertEquals(listOf(Credit("JMA, via P2PQuake")), warning.credits)
        val report = event("p2pquake:1", "p2pquake", "JMA", "kind" to "report", "time_precision" to 60)
        assertEquals(Product.RAPID_REPORT, EarthFeedProvider.product(report))
        assertFalse(report.automatic)
        assertNotEquals("the report is about the same earthquake as the warning", warning.agency, report.agency)
        assertEquals("EarthFeed", Providers.name(report.agency))
        // Every addition is optional
        assertEquals(Product.EARLY_WARNING, EarthFeedProvider.product(event("x:1", "", "")))
        assertEquals(Product.RAPID_REPORT, EarthFeedProvider.product(event("x:1", "", "", "time_precision" to 60)))
    }

    @Test fun agenciesBehindOneServerAreToldApart() {
        fun agency(id: String, from: String, auth: String) = event(id, from, auth, "kind" to "report").agency
        assertNotEquals(agency("usgs:us1", "usgs", "USGS"), agency("usgs:nc1", "usgs", "NC"))
        assertNotEquals(agency("usgs:us1", "usgs", "USGS"), agency("seismicportal:1", "seismicportal", "EMSC"))
        assertEquals(agency("seismicportal:1", "seismicportal", "EMSC"), agency("seismicportal:2", "seismicportal", "INGV"))
    }

    @Test fun japaneseWarningsMatchThoseOfDirectSources() {
        assertEquals(JmaWarning.key("20261218215508"), event("jma:20261218215508", "wolfx", "JMA", "kind" to "warning").id)
        assertEquals(FeedMessage.Cancel(JmaWarning.key("20261218215508"), null, "retracted", null),
            FeedParser.parse("""{"action": "delete", "data": "jma:20261218215508", "reason": "retracted"}""", source))
    }

    @Test fun withdrawals() {
        assertEquals(FeedMessage.Cancel("feed.example#shakeping:a", 9, "merged", "feed.example#shakeping:b"),
            FeedParser.parse("""{"action": "delete", "data": "shakeping:a", "rev": 9, "reason": "merged", "into": "shakeping:b"}""", source))
        val portal = FeedAddress.source(SeismicPortalProvider.URL)
        assertEquals(FeedMessage.Cancel("www.seismicportal.eu#20261218_0000156", null, "retracted", null),
            FeedParser.parse("""{"action": "delete", "data": "20261218_0000156"}""", portal))
        for (unknown in listOf("connect", "source", "subscribed"))
            assertNull(FeedParser.parse("""{"action": "$unknown", "data": "wolfx"}""", source))
    }

    @Test fun registersTheWantedIntensityItself() {
        val wire = JSONObject(FeedRequest.register("dev", "https://push.example/x", "pk", "au",
            listOf(FeedRequest.Area(41.9, 12.5, 30.0, mmi = 4)), 6.5, 1, tests = true))
        assertEquals(4, wire.getJSONArray("areas").getJSONObject(0).getInt("mmi"))
        assertFalse(wire.has("intensity_version"))
        assertTrue(wire.getBoolean("tests"))
        assertFalse(JSONObject(FeedRequest.register("dev", "https://push.example/x", "pk", "au", emptyList(), null, 1)).has("tests"))
    }

    @Test fun pushGoesToEarthFeedIfBothAreOn() {
        SourcePolicy(prefs).save(ShakePingProvider, SourceMode.ALWAYS, shakePingUrl)
        assertEquals(shakePingUrl, SourcePolicy(prefs).pushServer)
        SourcePolicy(prefs).save(EarthFeedProvider, SourceMode.ALWAYS, earthFeedUrl)
        val both = SourcePolicy(prefs)
        assertEquals(setOf(shakePingUrl, earthFeedUrl), both.activeFeeds.values.toSet())
        assertEquals(earthFeedUrl, both.pushServer)
        assertSame(EarthFeedProvider, both.source(earthFeedUrl).provider)
        assertSame(ShakePingProvider, both.source(shakePingUrl).provider)
        both.save(EarthFeedProvider, SourceMode.DISABLED, null)
        assertEquals(shakePingUrl, SourcePolicy(prefs).pushServer)
    }

    @Test fun earthFeedCanTakeShakePingsAddress() {
        SourcePolicy(prefs).save(ShakePingProvider, SourceMode.ALWAYS, shakePingUrl)
        SourcePolicy(prefs).save(EarthFeedProvider, SourceMode.ALWAYS, shakePingUrl)
        val policy = SourcePolicy(prefs)
        assertEquals(mapOf<Provider, String>(EarthFeedProvider to shakePingUrl), policy.activeFeeds)
        assertSame(EarthFeedProvider, policy.source(shakePingUrl).provider)
    }

    /** Push was allowed for ShakePing's server only. */
    @Test fun addingEarthFeedStopsPushFromShakePingAndAsksAgain() {
        SourcePolicy(prefs).save(ShakePingProvider, SourceMode.ALWAYS, shakePingUrl)
        prefs.raw.edit().putBoolean("feed_push", true).commit()
        prefs.pushRegisteredServer = shakePingUrl
        prefs.pushEndpoint = "https://example.org/push"
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        fragment.findPreference<Preference>(EarthFeedProvider.id)!!.performClick()
        val editor = ShadowDialog.getLatestDialog() as AlertDialog
        fun input(v: android.view.View): EditText? = v as? EditText
            ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { input(g.getChildAt(it)) } }
        input(editor.window!!.decorView)!!.setText("feed.example")
        editor.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        val consent = ShadowDialog.getLatestDialog() as AlertDialog
        val message = consent.findViewById<android.widget.TextView>(android.R.id.message)!!.text.toString()
        assertTrue(message, "turns off push from ljlbox:38002" in message)
        assertTrue("nothing changes before it is accepted", prefs.feedPush)
        consent.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        ShadowLooper.idleMainLooper()
        assertFalse(prefs.feedPush)
        assertNull(prefs.pushEndpoint)
        assertEquals(earthFeedUrl, SourcePolicy(prefs).pushServer)
        assertEquals(shakePingUrl, SourcePolicy(prefs).activeFeeds[ShakePingProvider])
    }
}
