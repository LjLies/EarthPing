package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.alert.Alert

object GoogleProvider : Provider {
    const val MAX_CELLS = 4
    override val id = "google"
    override val displayName = "Google"
    override val products = setOf(Product.EARLY_WARNING, Product.PUBLIC_ALERT)
    override val delivery = mapOf(
        Transport.MCS to SubscriptionShape.Areas(
            AreaGeometry.Point, setOf(SubscriptionShape.Filter.PROVIDER_DEFINED),
            limit = MAX_CELLS, usesDecoys = true
        )
    )

    override fun credits(alert: Alert): List<Credit> =
        listOfNotNull(alert.google?.sourceName?.takeIf { it.isNotBlank() }, displayName).distinct().map { Credit(it) }
}
