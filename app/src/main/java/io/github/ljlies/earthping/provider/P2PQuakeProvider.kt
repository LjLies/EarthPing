package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.optDoubleOrNull
import org.json.JSONObject

/**
 * JMA's public early warnings (code 556) and earthquake reports (code 551), relayed by P2PQuake
 * (https://www.p2pquake.net/develop/json_api_v2/). It gives no guarantee for the warnings and
 * advises against relying on them, which [about] says. Code 554 only tells that a warning was
 * announced. It allows two connections per IP address.
 */
object P2PQuakeProvider : Provider {
    const val URL = "wss://api.p2pquake.net/v2/ws"

    override val id = "p2pquake"
    override val displayName = "P2PQuake"
    override val endpoint = Endpoint.Fixed(URL)
    override val products = setOf(Product.EARLY_WARNING, Product.RAPID_REPORT)
    override val delivery = mapOf(Transport.WEBSOCKET to SubscriptionShape.WholeStream)
    override val about = R.string.about_p2pquake

    override fun parse(message: JSONObject, source: Source): FeedMessage? = when (message.optInt("code")) {
        551 -> report(message, source)
        556 -> warning(message, source)
        else -> null
    }

    private fun warning(message: JSONObject, source: Source): FeedMessage? {
        if (message.optBoolean("test")) return null
        val issue = message.optJSONObject("issue") ?: return null
        val key = JmaWarning.key(issue.optString("eventId").ifEmpty { return null })
        if (message.optBoolean("cancelled")) return FeedMessage.Cancel(key, null, "retracted", null)
        val quake = message.optJSONObject("earthquake") ?: return null
        val hypocentre = quake.optJSONObject("hypocenter") ?: return null
        // Issued from shaking at a station or two: the position and magnitude are placeholders.
        if ("仮定震源要素" in quake.optString("condition")) return null
        // The serial counts the public warnings only, unlike Wolfx's, which counts the forecasts too.
        return FeedParser.quakeWithKey(source, key,
            lat = hypocentre.optDoubleOrNull("latitude"), lon = hypocentre.optDoubleOrNull("longitude"),
            magnitude = hypocentre.optDoubleOrNull("magnitude")?.takeIf { it > -1 },
            depthKm = hypocentre.optDoubleOrNull("depth"),
            originMs = FeedParser.localTime(quake.optString("originTime"), 9),
            updatedMs = FeedParser.localTime(issue.optString("time"), 9),
            confidence = 3, region = hypocentre.optString("name"))
    }

    private fun report(message: JSONObject, source: Source): FeedMessage? {
        val quake = message.optJSONObject("earthquake") ?: return null
        val hypocentre = quake.optJSONObject("hypocenter") ?: return null
        val time = quake.optString("time")
        val name = hypocentre.optString("name")
        // Each bulletin has an ID of its own. What stays the same for an earthquake is its time, to
        // the minute, and the area's name. Unknown values are -200 and -1.
        return FeedParser.quake(source, "$time $name",
            lat = hypocentre.optDoubleOrNull("latitude"), lon = hypocentre.optDoubleOrNull("longitude"),
            magnitude = hypocentre.optDoubleOrNull("magnitude")?.takeIf { it > -1 },
            depthKm = hypocentre.optDoubleOrNull("depth"),
            originMs = FeedParser.localTime(time, 9),
            updatedMs = message.optJSONObject("issue")?.optString("time")?.let { FeedParser.localTime(it, 9) },
            region = name)
    }

    /** A report gives the time to the minute, which is no use for a countdown. */
    override fun product(alert: Alert) =
        if (JmaWarning.isKey(alert.id)) Product.EARLY_WARNING else Product.RAPID_REPORT

    // The report that follows a warning has an ID of its own, but is the same earthquake.
    override fun agency(alert: Alert) = "$id/${product(alert)}"

    override fun credits(alert: Alert) =
        listOf(Credit("Japan Meteorological Agency"), Credit("P2P地震情報", "https://www.p2pquake.net"))
}
