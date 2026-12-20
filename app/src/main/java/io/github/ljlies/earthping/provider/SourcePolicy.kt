package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.feed.FeedAddress

internal enum class SourceMode { AUTOMATIC, ALWAYS, DISABLED }
internal enum class Reason { WORLD, AREA }

/** Each provider owns its consent. A legacy URL authorises only its original recipient. */
internal class SourcePolicy(private val prefs: Prefs) {
    private val legacy = FeedAddress.url(prefs.feedServer)
    private val previous = legacy?.let { FeedAddress.source(it).provider }
    val approved = Providers.byId.values.mapNotNull { provider ->
        if (Transport.WEBSOCKET !in provider.delivery) return@mapNotNull null
        val address = prefs.raw.getString("source_url_${provider.id}", null)
            ?: legacy?.takeIf { provider == previous } ?: return@mapNotNull null
        provider to address
    }.toMap()

    fun save(provider: Provider, mode: SourceMode, address: String?) {
        val changes = prefs.raw.edit().putString("source_mode_${provider.id}", mode.name)
        if (Transport.WEBSOCKET in provider.delivery) {
            if (previous == provider) changes.remove("feed_server")
            if (mode == SourceMode.DISABLED && provider.endpoint is Endpoint.Editable) {
                approved[provider]?.let { changes.putString("draft_${provider.id}", it) }
            }
            changes.putString("source_url_${provider.id}", address.takeUnless { mode == SourceMode.DISABLED })
        }
        changes.apply()
    }

    fun mode(provider: Provider): SourceMode {
        val saved = prefs.raw.getString("source_mode_${provider.id}", null)
        return SourceMode.entries.find { it.name == saved }
            ?: if (provider in approved) SourceMode.ALWAYS else SourceMode.AUTOMATIC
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

    val activeFeeds by lazy {
        approved.filterKeys { provider ->
            when (mode(provider)) {
                SourceMode.DISABLED -> false
                SourceMode.ALWAYS -> true
                SourceMode.AUTOMATIC -> Product.EARLY_WARNING in provider.products || reason != null
            }
        }
    }

    // One distributor registration today. Never send it to a second recipient.
    val pushServer get() = activeFeeds.filterKeys { Transport.UNIFIED_PUSH in it.delivery }.values.singleOrNull()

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
        if (approved.isNotEmpty() || prefs.feedServer.isNotBlank() || reason == null) return emptyList()
        return catalogues.filter { mode(it) == SourceMode.AUTOMATIC }
    }
}
