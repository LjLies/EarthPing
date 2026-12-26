package io.github.ljlies.earthping.provider

import java.net.URI

/** What the servers that people run themselves (EarthFeed, ShakePing) have in common. */
internal object FeedServer {
    private const val PATH = "/realtime_events/v1"

    const val MAX_AREAS = 20
    val pushGeometry = AreaGeometry.Circle(decimals = 1, paddingKm = 10.0)
    val pushAreas = SubscriptionShape.Areas(
        pushGeometry,
        setOf(SubscriptionShape.Filter.SHAKING_MMI, SubscriptionShape.Filter.EPICENTRE_MAGNITUDE),
        limit = MAX_AREAS
    )

    // Bare hosts and port 443 use TLS. Other explicit ports can be local servers.
    fun url(input: String): String? {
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
}
