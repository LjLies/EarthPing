package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.feed.FeedRequest.Area
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.Demand
import io.github.ljlies.earthping.provider.Offer
import io.github.ljlies.earthping.provider.ShakePingProvider
import io.github.ljlies.earthping.provider.SlotPool
import io.github.ljlies.earthping.provider.allocateSlots

/** The IDs in [incomplete] need a live stream for at least one of their rules. */
data class PushPlan(val areas: List<Area>, val incomplete: Set<String>)

/**
 * The server ORs filters and permits exactly one criterion per filter. Give every
 * watch a first filter in priority order before allocating optional second filters.
 * Round before deduplication and include 10 km to cover the rounding displacement.
 * The phone always checks the exact centre, radius and thresholds on receipt.
 */
fun planPush(primary: LatLng?, watches: List<WatchedPlace>): PushPlan {
    fun area(point: LatLng, radiusKm: Int, mmi: Int? = null, mag: Double? = null): Area {
        val circle = ShakePingProvider.pushGeometry.translate(point, radiusKm.toDouble())
        return Area(circle.centre.lat, circle.centre.lon, circle.radiusKm, mmi, mag)
    }

    val pool = SlotPool(ShakePingProvider.id, ShakePingProvider.MAX_AREAS,
        primary?.let { area(it, 0, mmi = AlertCenter.FEED_MIN_MMI) })
    val requested = Places.warningOrder(watches).associate { watch ->
        val point = watch.place.latLng
        watch.id to listOfNotNull(
            watch.rules.minMmi?.let { area(point, watch.radiusKm, mmi = it) },
            watch.rules.minMagnitude?.let { area(point, watch.radiusKm, mag = it) },
        )
    }
    val demands = requested.map { (id, filters) -> Demand(id, listOf(Offer(pool, filters))) }
    val selected = allocateSlots(listOf(pool), demands).subscriptions.getValue(pool.id)
    return PushPlan(selected.toList(), requested.filterValues { !selected.containsAll(it) }.keys)
}
