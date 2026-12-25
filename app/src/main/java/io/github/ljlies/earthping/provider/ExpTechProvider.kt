package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.optDoubleOrNull
import org.json.JSONObject

/**
 * The earthquake reports of Taiwan's Central Weather Administration, relayed by ExpTech
 * (https://exptech.dev/en/docs/api/stream/report/). ExpTech relays CWA's early warnings too, but
 * only under a contract (https://exptech.dev/llms.txt), so EarthPing must not connect to that stream.
 */
object ExpTechProvider : Provider {
    const val URL = "https://api.lb.exptech.dev/api/v1/cwa/sse/report"

    override val id = "exptech"
    override val displayName = "ExpTech (CWA Taiwan)"
    override val endpoint = Endpoint.Fixed(URL)
    override val products = setOf(Product.RAPID_REPORT)
    override val delivery = mapOf(Transport.SSE to SubscriptionShape.WholeStream)
    override val about = R.string.about_exptech

    override fun parse(message: JSONObject, source: Source): FeedMessage? {
        // The same report comes up to four times, with a different "reason".
        val report = message.optJSONObject("data") ?: return null
        val place = report.optString("loc")
        return FeedParser.quake(source, report.optString("id"),
            lat = report.optDoubleOrNull("lat"), lon = report.optDoubleOrNull("lon"),
            magnitude = report.optDoubleOrNull("mag"), depthKm = report.optDoubleOrNull("depth"),
            originMs = report.optDoubleOrNull("time")?.toLong(),
            // "29.9 km ENE of Yilan County Hall (located off eastern Taiwan)": the part in brackets
            region = Regex("[(（]位於(.+?)[)）]").find(place)?.groupValues?.get(1) ?: place)
    }

    override fun credits(alert: Alert) =
        listOf(Credit("Central Weather Administration (CWA)"), Credit("ExpTech Studio (exptech.dev)", "https://exptech.dev"))
}
