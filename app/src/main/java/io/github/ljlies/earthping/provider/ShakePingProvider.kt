package io.github.ljlies.earthping.provider

import java.net.URI

object ShakePingProvider : Provider {
    private const val PATH = "/realtime_events/v1"
    override val endpoint = Endpoint.Editable(acceptsLegacyInput = true, parse = ::serverUrl)

    // Bare hosts and port 443 use TLS. Other explicit ports can be local servers.
    private fun serverUrl(input: String): String? {
        val t = input.trimEnd('/')
        val withScheme = when {
            t.startsWith("ws://", true) || t.startsWith("wss://", true) -> t
            t.startsWith("http://", true) -> "ws://" + t.substring(7)
            t.startsWith("https://", true) -> "wss://" + t.substring(8)
            else -> {
                val port = t.substringBefore('/').substringAfterLast(':', "").toIntOrNull()
                (if (port == null || port == 443) "wss://" else "ws://") + t
            }
        }
        val uri = try { URI(withScheme) } catch (e: Exception) { return null }
        if (uri.host.isNullOrEmpty()) return null
        if (uri.rawPath.isNullOrEmpty()) {
            val suffix = withScheme.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) withScheme.length else it }
            return withScheme.substring(0, suffix) + PATH + withScheme.substring(suffix)
        }
        return withScheme
    }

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
