package io.github.ljlies.earthping.provider

object ShakePingProvider : Provider {
    const val MAX_AREAS = 20
    val pushGeometry = AreaGeometry.Circle(decimals = 1, paddingKm = 10.0)
    override val id = "shakeping"
    override val displayName = "ShakePing"
    override val products = setOf(Product.EARLY_WARNING, Product.RAPID_REPORT)
    override val delivery = mapOf(
        Transport.WEBSOCKET to SubscriptionShape.WholeStream,
        Transport.UNIFIED_PUSH to SubscriptionShape.Areas(
            pushGeometry,
            setOf(SubscriptionShape.Filter.SHAKING_MMI, SubscriptionShape.Filter.EPICENTRE_MAGNITUDE),
            limit = MAX_AREAS
        )
    )
}
