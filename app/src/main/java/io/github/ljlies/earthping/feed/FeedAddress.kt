package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.provider.Endpoint
import io.github.ljlies.earthping.provider.Provider
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.isFeed
import java.net.URI

/** Compatibility bridge for the single free-form server preference. New source
 * editors already know the provider and can use its endpoint directly. */
object FeedAddress {
    private val feeds = Providers.byId.values.filter { it.isFeed }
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

    /** The provider that this address belongs to, whoever it was typed for. */
    fun fixedProvider(url: String): Provider? {
        val uri = URI(url)
        return fixed.firstOrNull { (_, endpoint) ->
            val canonical = URI(endpoint.url)
            (uri.host.equals(canonical.host, true) || endpoint.aliases.any { uri.host.equals(it, true) }) &&
                uri.path == canonical.path
        }?.first
    }

    /**
     * What the address alone tells. Nothing in it distinguishes one kind of self-hosted server from
     * another, so use SourcePolicy.source for a configured one.
     */
    fun source(url: String): Source = Source.feed(label(url), fixedProvider(url) ?: legacy)

    /** Shorten only if saving the shorthand preserves TLS, path and all other details. */
    fun forEditing(endpoint: Endpoint.Editable, url: String): String =
        label(url).takeIf { endpoint.resolve(it) == url } ?: url

    /** A short name for the server, for logs and notifications: its host (and port, if any). */
    fun label(url: String): String = try {
        URI(url).let { if (it.port > 0) "${it.host}:${it.port}" else it.host }
    } catch (e: Exception) { url }
}
