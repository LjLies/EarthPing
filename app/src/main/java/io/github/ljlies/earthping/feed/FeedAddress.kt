package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.SeismicPortalProvider
import io.github.ljlies.earthping.provider.ShakePingProvider
import java.net.URI

/**
 * Turns what the user typed into the WebSocket address to connect to:
 *
 * - "www.seismicportal.eu" or "seismicportal.eu": its public feed;
 * - "host" or "host:443": wss://host/realtime_events/v1 (a server behind a TLS proxy);
 * - "host:port" with another port: ws://host:port/realtime_events/v1 (ShakePing itself, at home);
 * - a full ws:// or wss:// address is used as typed, with ShakePing's path if it has none.
 */
object FeedAddress {
    const val PATH = "/realtime_events/v1"
    const val SEISMICPORTAL = SeismicPortalProvider.URL

    fun url(typed: String): String? {
        val t = typed.trim().trimEnd('/')
        if (t.isEmpty()) return null
        if (t.equals("seismicportal.eu", true) || t.equals("www.seismicportal.eu", true)) return SEISMICPORTAL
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
        return if (uri.rawPath.isNullOrEmpty()) withScheme + PATH else withScheme
    }

    /** Both the socket and push receiver must attribute the same configured endpoint alike. */
    fun source(url: String): Source {
        val uri = URI(url)
        val provider = Providers.byId.values.firstOrNull { it.matchesFeed(uri) } ?: ShakePingProvider
        return Source.feed(label(url), provider)
    }

    /** A short name for the server, for logs and notifications: its host (and port, if any). */
    fun label(url: String): String = try {
        URI(url).let { if (it.port > 0) "${it.host}:${it.port}" else it.host }
    } catch (e: Exception) { url }
}
