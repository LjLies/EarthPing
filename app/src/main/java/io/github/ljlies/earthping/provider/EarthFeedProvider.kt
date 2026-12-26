package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedParser

/**
 * An EarthFeed server (https://github.com/LjLies/EarthFeed, docs/protocol): it relays several
 * sources and says for each message where it is from and whether it is a warning or a report.
 */
object EarthFeedProvider : Provider {
    override val id = "earthfeed"
    override val displayName = "EarthFeed"
    override val endpoint = Endpoint.Editable(parse = FeedServer::url)
    override val products = setOf(Product.EARLY_WARNING, Product.RAPID_REPORT)
    override val delivery = mapOf(
        Transport.WEBSOCKET to SubscriptionShape.WholeStream,
        Transport.UNIFIED_PUSH to FeedServer.pushAreas
    )
    override val about = R.string.about_earthfeed

    /** JMA's warnings are the same ones that Wolfx and P2PQuake send when connected directly. */
    override fun eventKey(source: Source, id: String) =
        if (id.startsWith("jma:")) JmaWarning.key(id.substringAfter(':')) else FeedParser.key(source, id)

    /** Without a kind, a time that is too coarse for a countdown can only be a report's. */
    override fun product(alert: Alert): Product {
        val warning = alert.upstream?.warning ?: ((alert.upstream?.timePrecisionS ?: 0) < 60)
        return if (warning) Product.EARLY_WARNING else Product.RAPID_REPORT
    }

    // Several sources can relay one agency's warnings under the same IDs. A report that follows a
    // warning has another ID but is the same earthquake, so the two don't count as one agency.
    override fun agency(alert: Alert): String {
        val from = alert.upstream
        return when {
            product(alert) == Product.EARLY_WARNING -> "$id/${from?.agency}/warning"
            // One catalogue with one ID for each earthquake, whichever agency it takes it from
            from?.source == SeismicPortalProvider.id -> "$id/${from.source}"
            else -> "$id/${from?.source}/${from?.agency}"
        }
    }

    override fun credits(alert: Alert) = listOf(Credit(alert.upstream?.credit ?: displayName))
}
