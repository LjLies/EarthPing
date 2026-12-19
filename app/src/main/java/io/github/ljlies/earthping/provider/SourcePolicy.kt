package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.feed.FeedAddress

internal enum class SourceMode { AUTOMATIC, ALWAYS, DISABLED }
internal enum class Reason { WORLD, AREA }

/**
 * Today there is one WebSocket transport slot alongside MCS. The saved URL is the
 * approved recipient. Never choose a different server just because it is available.
 */
internal class SourcePolicy(private val prefs: Prefs) {
    val server = FeedAddress.url(prefs.feedServer)
    val selected = server?.let { FeedAddress.source(it).provider }

    fun mode(provider: Provider): SourceMode {
        val saved = prefs.raw.getString("source_mode_${provider.id}", null)
        return SourceMode.entries.find { it.name == saved }
            ?: if (provider == selected) SourceMode.ALWAYS else SourceMode.AUTOMATIC
    }

    val googleEnabled = mode(GoogleProvider) != SourceMode.DISABLED

    // The existing personal EEW and public alert sources have no safe geographic
    // exclusion. Never stop them on a missing fix or an uncertain F-E boundary.
    val reason: Reason? by lazy {
        val watches = prefs.watchedPlaces
        when {
            prefs.feedWorldMinMag != null -> Reason.WORLD
            watches.any { it.radiusKm > 0 } -> Reason.AREA
            watches.isEmpty() -> null
            !googleEnabled -> Reason.AREA
            else -> {
                val me = prefs.effectiveLocation()?.let { Place("", it.lat, it.lon) }
                val cells = Places.googleCells(me, watches).map { it.token }.toSet()
                if (watches.any { it.place.token !in cells }) Reason.AREA else null
            }
        }
    }

    val activeServer: String? get() {
        val provider = selected ?: return null
        return when (mode(provider)) {
            SourceMode.DISABLED -> null
            SourceMode.ALWAYS -> server
            SourceMode.AUTOMATIC -> server.takeIf { Product.EARLY_WARNING in provider.products || reason != null }
        }
    }

    private companion object {
        // Bundled metadata is immutable. Avoid reading resources on each location callback.
        val catalogues by lazy {
            Providers.byId.values.filter { provider ->
                provider.endpoint is Endpoint.Fixed &&
                    provider.delivery[Transport.WEBSOCKET] == SubscriptionShape.WholeStream &&
                    Product.RAPID_REPORT in provider.products &&
                    bundledCoverage(provider.id).any { layer ->
                        layer.id.product == Product.RAPID_REPORT && layer.default == Indication.CATALOGUE
                    }
            }
        }
    }

    /** Only recommend configured, addressable products. A blank editable server
     * is not a configured source. A refusal persists until changed in Sources. */
    val pending: List<Provider> get() {
        if (selected != null || prefs.feedServer.isNotBlank() || reason == null) return emptyList()
        return catalogues.filter { mode(it) == SourceMode.AUTOMATIC }
    }
}
