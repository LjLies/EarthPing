package io.github.ljlies.earthping.provider

import java.net.URI

object SeismicPortalProvider : Provider {
    const val URL = "wss://www.seismicportal.eu/standing_order/websocket"

    override fun matchesFeed(uri: URI): Boolean =
        (uri.host.equals("www.seismicportal.eu", true) || uri.host.equals("seismicportal.eu", true)) &&
            uri.path == URI(URL).path

    override val id = "seismicportal"
    override val displayName = "SeismicPortal"
    override val products = setOf(Product.RAPID_REPORT)
    override val delivery = mapOf(Transport.WEBSOCKET to SubscriptionShape.WholeStream)
}
