package io.github.ljlies.earthping.provider

object ShakePingProvider : Provider {
    override val endpoint = Endpoint.Editable(acceptsLegacyInput = true, parse = FeedServer::url)

    // Versions describe complete shaking policies, independent of the app and server builds.
    const val INTENSITY_VERSION = 2

    class PushIntensity(serverMax: Int?) {
        val version = serverMax?.takeIf { it > 0 }?.coerceAtMost(INTENSITY_VERSION)

        // Legacy servers truncate fractions. Keep the phone's own thresholds unchanged.
        fun threshold(mmi: Int): Number = when {
            version == null -> (mmi - 1).coerceAtLeast(1)
            version < INTENSITY_VERSION && mmi > 1 -> mmi - 0.5
            else -> mmi
        }
    }

    override val id = "shakeping"
    override val displayName = "ShakePing"
    override val products = setOf(Product.EARLY_WARNING, Product.RAPID_REPORT)
    override val delivery = mapOf(
        Transport.WEBSOCKET to SubscriptionShape.WholeStream,
        Transport.UNIFIED_PUSH to FeedServer.pushAreas
    )
}
