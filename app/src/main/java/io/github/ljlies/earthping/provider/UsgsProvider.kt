package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import io.github.ljlies.earthping.feed.optDoubleOrNull
import org.json.JSONObject

/**
 * The USGS catalogue as it is updated, from its Product Distribution Layer
 * (https://earthquake.usgs.gov/pdl/east/products/notifications shows the format). US regional
 * networks send their own locations through it, each with its own event IDs. ShakeAlert is one of
 * them ("ew"): its detections have come about half a minute after the earthquake.
 */
object UsgsProvider : Provider {
    const val URL = "wss://earthquake.usgs.gov/pdl/east/products/notifications/subscribe"

    override val id = "usgs"
    override val displayName = "USGS"
    override val endpoint = Endpoint.Fixed(URL)
    override val products = setOf(Product.EARLY_WARNING, Product.RAPID_REPORT)
    override val delivery = mapOf(Transport.WEBSOCKET to SubscriptionShape.WholeStream)
    override val about = R.string.about_usgs

    // Worldwide like SeismicPortal, but with a message about every 40 seconds.
    override val suggested = false

    override fun parse(message: JSONObject, source: Source): FeedMessage? {
        val product = message.optJSONObject("notification")?.optJSONObject("product") ?: return null
        val identity = product.optJSONObject("id") ?: return null
        // Other products are maps, felt reports and the like. "shake-alert" comes minutes after the warning.
        if (identity.optString("type") != "origin") return null
        val p = product.optJSONObject("properties") ?: return null
        val network = p.optString("eventsource").ifEmpty { return null }
        val code = p.optString("eventsourcecode").ifEmpty { return null }
        val id = "$network:$code"
        if (product.optString("status").equals("DELETE", true))
            return FeedMessage.Cancel(FeedParser.key(source, id), null, "retracted", null)
        return FeedParser.quake(source, id,
            lat = p.optDoubleOrNull("latitude"), lon = p.optDoubleOrNull("longitude"),
            magnitude = p.optDoubleOrNull("magnitude"), depthKm = p.optDoubleOrNull("depth")?.coerceAtLeast(0.0),
            originMs = FeedParser.time(p.optString("eventtime")),
            updatedMs = FeedParser.time(identity.optString("updateTime")),
            region = p.optString("title"),
            earthquake = p.optString("event-type", "earthquake") == "earthquake")
    }

    private fun network(alert: Alert) = alert.id.substringAfter('#').substringBefore(':')
    override fun agency(alert: Alert) = "$id/${network(alert)}"
    override fun automatic(alert: Alert) = network(alert) == "ew"
}
