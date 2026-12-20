package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.provider.Endpoint
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.Transport
import java.net.URI

/** Compatibility bridge for the single free-form server preference. New source
 * editors already know the provider and can use its endpoint directly. */
object FeedAddress {
    private val feeds = Providers.byId.values.filter { Transport.WEBSOCKET in it.delivery }
    private val fixed = feeds.mapNotNull { provider ->
        (provider.endpoint as? Endpoint.Fixed)?.let { provider to it }
    }
    private val legacy = feeds.single { (it.endpoint as? Endpoint.Editable)?.acceptsLegacyInput == true }
    val editor = legacy.endpoint as Endpoint.Editable

    fun url(typed: String): String? {
        val input = typed.trim().trimEnd('/')
        if (input.isEmpty()) return null
        for ((_, endpoint) in fixed) {
            if (endpoint.aliases.any { it.equals(input, ignoreCase = true) }) return endpoint.url
        }
        return editor.resolve(input)
    }

    /** Socket and push must attribute the same configured endpoint alike. */
    fun source(url: String): Source {
        val uri = URI(url)
        val provider = fixed.firstOrNull { (_, endpoint) ->
            val canonical = URI(endpoint.url)
            (uri.host.equals(canonical.host, true) || endpoint.aliases.any { uri.host.equals(it, true) }) &&
                uri.path == canonical.path
        }?.first ?: legacy
        return Source.feed(label(url), provider)
    }

    /** Shorten only if saving the shorthand preserves TLS, path and all other details. */
    fun forEditing(endpoint: Endpoint.Editable, url: String): String =
        label(url).takeIf { endpoint.resolve(it) == url } ?: url

    /** A short name for the server, for logs and notifications: its host (and port, if any). */
    fun label(url: String): String = try {
        URI(url).let { if (it.port > 0) "${it.host}:${it.port}" else it.host }
    } catch (e: Exception) { url }
}
