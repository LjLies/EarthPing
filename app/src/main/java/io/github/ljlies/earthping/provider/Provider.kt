package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.alert.Alert
import java.net.URI

enum class Product { EARLY_WARNING, RAPID_REPORT, PUBLIC_ALERT, CONTEXT }
enum class Transport { MCS, WEBSOCKET, UNIFIED_PUSH }

/** What leaves the device for a delivery mode. A whole stream uses no remote slots. */
sealed interface SubscriptionShape {
    object WholeStream : SubscriptionShape

    enum class Geometry { POINT, CIRCLE, RECTANGLE }
    /** Alternatives for a single wire subscription, independent of its shape. */
    enum class Filter { PROVIDER_DEFINED, SHAKING_MMI, EPICENTRE_MAGNITUDE }

    data class Areas(
        val geometry: Geometry,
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

data class Credit(val name: String, val url: String? = null)

/** Shared, stateless metadata. Server addresses and user settings belong to individual instances. */
interface Provider {
    val id: String
    val displayName: String
    val products: Set<Product>
    val delivery: Map<Transport, SubscriptionShape>

    /** Recognise a known endpoint in the existing free-form server setting. */
    fun matchesFeed(uri: URI): Boolean = false

    /** A relay can credit several upstream agencies on one event. */
    fun credits(alert: Alert): List<Credit> = listOf(Credit(displayName))
}

/** One catalog for settings and for resolving the legacy server preference. */
object Providers {
    val byId = bundledProviders.associateBy { it.id }.also {
        require(it.size == bundledProviders.size) { "Duplicate provider ID" }
    }
}
