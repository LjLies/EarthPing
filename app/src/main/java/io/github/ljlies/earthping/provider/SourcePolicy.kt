package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.geo.FlinnEngdahl
import io.github.ljlies.earthping.geo.LatLng

internal enum class SourceMode { AUTOMATIC, ALWAYS, DISABLED }
internal enum class Reason { WORLD, AREA, HERE, WATCHED }

/** Each provider owns its consent. A legacy URL authorises only its original recipient. */
internal class SourcePolicy(private val prefs: Prefs) {
    private val legacy = FeedAddress.url(prefs.feedServer)
    private val previous = legacy?.let { FeedAddress.source(it).provider }
    val approved = Providers.byId.values.mapNotNull { provider ->
        if (!provider.isFeed) return@mapNotNull null
        val address = prefs.raw.getString("source_url_${provider.id}", null)
            ?: legacy?.takeIf { provider == previous } ?: return@mapNotNull null
        provider to address
    }.toMap()

    fun save(provider: Provider, mode: SourceMode, address: String?) {
        val changes = prefs.raw.edit().putString("source_mode_${provider.id}", mode.name)
        if (provider.isFeed) {
            if (previous == provider) changes.remove("feed_server")
            if (mode == SourceMode.DISABLED && provider.endpoint is Endpoint.Editable) {
                approved[provider]?.let { changes.putString("draft_${provider.id}", it) }
            }
            changes.putString("source_url_${provider.id}", address.takeUnless { mode == SourceMode.DISABLED })
        }
        changes.apply()
    }

    /** Forgets every choice and approval, as after installing. A typed address remains as a draft. */
    fun reset() {
        val changes = prefs.raw.edit().remove("feed_server")
        for (provider in Providers.byId.values) {
            changes.remove("source_mode_${provider.id}").remove("source_url_${provider.id}")
            if (provider.endpoint is Endpoint.Editable) approved[provider]?.let { changes.putString("draft_${provider.id}", it) }
        }
        changes.apply()
    }

    fun mode(provider: Provider): SourceMode {
        val saved = prefs.raw.getString("source_mode_${provider.id}", null)
        return SourceMode.entries.find { it.name == saved }
            ?: if (provider in approved) SourceMode.ALWAYS else SourceMode.AUTOMATIC
    }

    val googleEnabled = mode(GoogleProvider) != SourceMode.DISABLED

    /** Where the user wants to know about earthquakes: their location and the watched places. */
    private val points by lazy {
        listOfNotNull(prefs.effectiveLocation()?.let { it to 0 }) +
            prefs.watchedPlaces.map { it.place.latLng to it.radiusKm }
    }

    fun regional(provider: Provider) = provider in regions

    /** Whether an earthquake that [provider] would report could matter within [radiusKm] of [point]. */
    fun covers(provider: Provider, point: LatLng, radiusKm: Int = 0, reachKm: Int = NEAR_KM): Boolean {
        val origins = regions[provider] ?: return true
        return nearby(point, radiusKm + reachKm).any { it in origins }
    }

    /** Whether [provider] is known or claimed to send early warnings for earthquakes near [point]. */
    fun warns(provider: Provider, point: LatLng, radiusKm: Int = 0, reachKm: Int = NEAR_KM): Boolean {
        if (Product.EARLY_WARNING !in provider.products) return false
        val origins = warningRegions[provider] ?: return true
        return nearby(point, radiusKm + reachKm).any { it in origins }
    }

    // Never stop a warning source for a missing location.
    private fun couldWarn(provider: Provider) = Product.EARLY_WARNING in provider.products &&
        (points.isEmpty() || points.any { (point, radius) -> warns(provider, point, radius, REACH_KM) })

    /** A source limited to a region, with that region away from every place. */
    private fun outOfRegion(provider: Provider) =
        provider in regions && points.isNotEmpty() &&
            points.none { (point, radius) -> covers(provider, point, radius, REACH_KM) }

    // Why a worldwide catalogue would be useful.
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
                // A warning source with no known limits has no safe geographic exclusion at all.
                SourceMode.AUTOMATIC -> couldWarn(provider) || when {
                    provider in regions -> points.isNotEmpty() && !outOfRegion(provider)
                    else -> reason != null
                }
            }
        }.let { active ->
            // ShakePing's old address can now be EarthFeed's: one server, and EarthFeed as chosen last.
            val earthFeed = active[EarthFeedProvider]
            if (earthFeed == null) active else active.filter { (provider, url) -> provider == EarthFeedProvider || url != earthFeed }
        }
    }

    /** Tells apart the self-hosted servers, which their address alone can't. */
    fun source(url: String): Source =
        activeFeeds.entries.firstOrNull { it.value == url }?.let { Source.feed(FeedAddress.label(url), it.key) }
            ?: FeedAddress.source(url)

    // One distributor registration, for one recipient. EarthFeed takes it over from ShakePing.
    val pushServer get() = activeFeeds[EarthFeedProvider]
        ?: activeFeeds.filterKeys { Transport.UNIFIED_PUSH in it.delivery }.values.singleOrNull()

    companion object {
        /**
         * How far from a place a regional source's earthquakes are for it to be recommended and to
         * count as cover: about where the app's estimate reaches light shaking (IV) at magnitude 7.
         */
        const val NEAR_KM = 500

        /**
         * An approved source is only disconnected beyond this: the same for magnitude 8. It errs
         * towards staying connected, and a trip near the edge doesn't keep switching it.
         */
        const val REACH_KM = 1500

        /**
         * Google sends alerts in the countries it serves, so its regions must be at the place itself,
         * not within reach of an earthquake. The margin is for the regions' whole-degree borders.
         */
        const val COUNTRY_KM = 100

        /**
         * One region from Japan to California, listed for sources that cover some part of it. It
         * would make Japan's sources useful in Los Angeles. The seas near a coast have their own.
         */
        private const val NORTH_PACIFIC = 611

        /** The regions whose earthquakes a source reports. Absent for a source without such a limit. */
        private val regions: Map<Provider, Set<Int>> by lazy {
            limits(Providers.byId.values.filter { it.isFeed }) { it in products }
        }

        /** The regions it sends early warnings for, which can be fewer. */
        private val warningRegions: Map<Provider, Set<Int>> by lazy {
            limits(Providers.byId.values) { it == Product.EARLY_WARNING }
        }

        private fun limits(providers: Collection<Provider>, wanted: Provider.(Product) -> Boolean) =
            providers.mapNotNull { provider ->
                val layers = bundledCoverage(provider.id).filter { provider.wanted(it.id.product) }
                if (layers.isEmpty() || layers.any { it.default != Indication.UNKNOWN }) return@mapNotNull null
                provider to ((1..757) - NORTH_PACIFIC).filterTo(mutableSetOf()) { id -> layers.any { it[id] != Indication.UNKNOWN } }
            }.toMap()

        // Policies are created for every message, while the places rarely change.
        private val nearbyCache = object : LinkedHashMap<Pair<LatLng, Int>, Set<Int>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<LatLng, Int>, Set<Int>>?) = size > 200
        }

        private fun nearby(point: LatLng, radiusKm: Int): Set<Int> = synchronized(nearbyCache) {
            nearbyCache.getOrPut(point to radiusKm) { FlinnEngdahl.intersecting(point, radiusKm.toDouble()) }
        }

        // Bundled metadata is immutable. Avoid reading resources on each location callback.
        private val catalogues by lazy {
            Providers.byId.values.filter { provider ->
                provider.suggested && provider.endpoint is Endpoint.Fixed &&
                    provider.delivery[Transport.WEBSOCKET] == SubscriptionShape.WholeStream &&
                    Product.RAPID_REPORT in provider.products &&
                    bundledCoverage(provider.id).any { layer ->
                        layer.id.product == Product.RAPID_REPORT && layer.default == Indication.CATALOGUE
                    }
            }
        }
    }

    /** Those for the user's own location come first, and warnings before reports.
     * Only recommend configured, addressable products. A blank editable server
     * is not a configured source. A refusal persists until changed in Sources. */
    val pending: List<Provider> get() {
        // One worldwide source is enough, including a server address that can't be read.
        val worldwide = approved.keys.any { it !in regions } || prefs.feedServer.isNotBlank()
        val regional = regions.keys.filter { provider ->
            provider.suggested && provider.endpoint is Endpoint.Fixed && provider !in approved &&
                points.any { (point, radius) -> covers(provider, point, radius) }
        }
        return ((if (worldwide || reason == null) emptyList() else catalogues) + regional)
            .filter { mode(it) == SourceMode.AUTOMATIC }
            .sortedWith(compareBy({ reasonFor(it) != Reason.HERE }, { Product.EARLY_WARNING !in it.products }))
    }

    /**
     * The [pending] sources that could warn at the user's own location, while no enabled source is
     * known or claimed to. Empty when there is one, or without a location.
     */
    val missingWarnings: List<Provider> get() {
        val here = prefs.effectiveLocation() ?: return emptyList()
        if (googleEnabled && warns(GoogleProvider, here, reachKm = COUNTRY_KM)) return emptyList()
        if (activeFeeds.keys.any { warns(it, here) }) return emptyList()
        return pending.filter { warns(it, here) }
    }

    /** Why [provider] is among the [pending]. */
    fun reasonFor(provider: Provider): Reason? {
        if (provider !in regions) return reason
        val here = prefs.effectiveLocation()
        return if (here != null && covers(provider, here)) Reason.HERE else Reason.WATCHED
    }

    /** The first watched place that a regional [provider] would be useful for. */
    fun watchedFor(provider: Provider) =
        prefs.watchedPlaces.firstOrNull { covers(provider, it.place.latLng, it.radiusKm) }
}
