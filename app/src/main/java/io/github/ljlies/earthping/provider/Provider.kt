package io.github.ljlies.earthping.provider

import androidx.annotation.StringRes
import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedMessage
import io.github.ljlies.earthping.feed.FeedParser
import org.json.JSONObject

enum class Product { EARLY_WARNING, RAPID_REPORT, PUBLIC_ALERT, CONTEXT }
enum class Transport { MCS, WEBSOCKET, SSE, UNIFIED_PUSH }

/** What leaves the device for a delivery mode. A whole stream uses no remote slots. */
sealed interface SubscriptionShape {
    object WholeStream : SubscriptionShape

    /** Alternatives for a single wire subscription, independent of its shape. */
    enum class Filter { PROVIDER_DEFINED, SHAKING_MMI, EPICENTRE_MAGNITUDE }

    data class Areas(
        val geometry: AreaGeometry,
        val filters: Set<Filter>,
        val limit: Int? = null,
        val usesDecoys: Boolean = false,
    ) : SubscriptionShape {
        init {
            require(filters.isNotEmpty())
            require(limit == null || limit > 0)
        }
    }
}

/** No endpoint field for a managed transport or a fixed address. An editable
 * suggestion is a hint only. Blank input must never opt someone into a server. */
sealed interface Endpoint {
    object Managed : Endpoint
    data class Fixed(val url: String, val aliases: Set<String> = emptySet()) : Endpoint
    class Editable(
        val suggested: String? = null,
        val acceptsLegacyInput: Boolean = false,
        private val parse: (String) -> String?,
    ) : Endpoint {
        fun resolve(input: String): String? = input.trim().takeIf { it.isNotEmpty() }?.let(parse)
        init {
            require(suggested == null || resolve(suggested) != null)
        }
    }
}

data class Credit(val name: String, val url: String? = null)

/** Shared, stateless metadata. Server addresses and user settings belong to individual instances. */
interface Provider {
    val id: String
    val displayName: String
    val products: Set<Product>
    val delivery: Map<Transport, SubscriptionShape>

    val endpoint: Endpoint get() = Endpoint.Managed

    /** What it carries, whose data it is and any required credit, shown before connecting. */
    @get:StringRes val about: Int? get() = null

    /** Whether to recommend it where it is useful. Off for a second worldwide catalogue. */
    val suggested: Boolean get() = true

    /** The feed's message in EarthPing's terms, or null for anything that isn't about an earthquake. */
    fun parse(message: JSONObject, source: Source): FeedMessage? = FeedParser.standard(message, source)

    /** The [Alert.id] for what a feed in the [standard][FeedParser.standard] format calls [id]. */
    fun eventKey(source: Source, id: String): String = FeedParser.key(source, id)

    /**
     * Who located the earthquake. One feed can relay several agencies, each with its own ID for
     * the same earthquake, while two IDs from one agency are two earthquakes.
     */
    fun agency(alert: Alert): String = id

    /**
     * What [alert] is good for. A feed can mix warnings with reports whose time is too coarse for
     * a countdown. A warning that comes too late for one is notified as a report anyway.
     */
    fun product(alert: Alert): Product =
        if (Product.EARLY_WARNING in products) Product.EARLY_WARNING else Product.RAPID_REPORT

    /** Estimated by a computer within seconds, to be replaced by an agency's report when one comes. */
    fun automatic(alert: Alert): Boolean = product(alert) == Product.EARLY_WARNING

    /** A relay can credit several upstream agencies on one event. */
    fun credits(alert: Alert): List<Credit> = listOf(Credit(displayName))
}

/** Has a connection of its own that EarthPing keeps open to an address. */
val Provider.isFeed get() = Transport.WEBSOCKET in delivery || Transport.SSE in delivery

/** One catalog for settings and for resolving the legacy server preference. */
object Providers {
    val byId = bundledProviders.associateBy { it.id }.also {
        require(it.size == bundledProviders.size) { "Duplicate provider ID" }
    }

    /** The name of the source behind an [io.github.ljlies.earthping.alert.Alert.agency]: "server/provider" and maybe more. */
    fun name(agency: String) = byId[agency.substringAfter('/').substringBefore('/')]?.displayName ?: agency.substringBefore('/')
}
