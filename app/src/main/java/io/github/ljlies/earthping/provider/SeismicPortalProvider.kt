package io.github.ljlies.earthping.provider

object SeismicPortalProvider : Provider {
    const val URL = "wss://www.seismicportal.eu/standing_order/websocket"

    override val endpoint = Endpoint.Fixed(URL, setOf("www.seismicportal.eu", "seismicportal.eu"))

    override val id = "seismicportal"
    override val displayName = "SeismicPortal"
    override val products = setOf(Product.RAPID_REPORT)
    override val delivery = mapOf(Transport.WEBSOCKET to SubscriptionShape.WholeStream)
}
