package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.alert.Alert

enum class Product { EARLY_WARNING, RAPID_REPORT, PUBLIC_ALERT, CONTEXT }
enum class Transport { MCS, WEBSOCKET, UNIFIED_PUSH }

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

    /** A relay can credit several upstream agencies on one event. */
    fun credits(alert: Alert): List<Credit> = listOf(Credit(displayName))
}

/** One catalog for settings and for resolving the legacy server preference. */
object Providers {
    val byId = bundledProviders.associateBy { it.id }.also {
        require(it.size == bundledProviders.size) { "Duplicate provider ID" }
    }
}
