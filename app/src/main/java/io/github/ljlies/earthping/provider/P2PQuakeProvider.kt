package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.optDoubleOrNull
import org.json.JSONObject

/**
 * JMA's earthquake reports, relayed by P2PQuake (https://www.p2pquake.net/develop/json_api_v2/).
 * It relays JMA's early warnings too (code 556), but advises against using them as such, so only
 * the reports (code 551) are read. It allows two connections per IP address.
 */
object P2PQuakeProvider : Provider {
    const val URL = "wss://api.p2pquake.net/v2/ws"

    override val id = "p2pquake"
    override val displayName = "P2PQuake"
    override val endpoint = Endpoint.Fixed(URL)
    override val products = setOf(Product.RAPID_REPORT)
    override val delivery = mapOf(Transport.WEBSOCKET to SubscriptionShape.WholeStream)
    override val about = R.string.about_p2pquake

    override fun parse(message: JSONObject, source: Source): FeedMessage? {
        if (message.optInt("code") != 551) return null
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

    override fun credits(alert: Alert) =
        listOf(Credit("Japan Meteorological Agency"), Credit("P2P地震情報", "https://www.p2pquake.net"))
}
