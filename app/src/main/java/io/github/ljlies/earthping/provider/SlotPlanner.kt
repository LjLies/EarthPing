package io.github.ljlies.earthping.provider

/** Evidence for this specific product and place, supplied by coverage policy. */
internal enum class Evidence { UNKNOWN, FRINGE, OVERLAP, CONFIRMED }

/** One configured delivery instance. A non-null home key is mandatory and allocated first. */
internal data class SlotPool<K : Any>(val id: String, val capacity: Int, val home: K? = null)

/**
 * One eligible source for a place. Keys are already canonical (after rounding).
 * Within the source, prefer the first filter unless another is already subscribed.
 */
internal data class Offer<K : Any>(
    val pool: SlotPool<K>,
    val keys: List<K>,
    val evidence: Evidence = Evidence.UNKNOWN,
    val priority: Int = 0,
    val retained: Boolean = false,
)

internal data class Demand<K : Any>(
    val placeId: String,
    val offers: List<Offer<K>>,
)

internal data class SlotPlan<K : Any>(
    val subscriptions: Map<String, Set<K>>,
    val primary: Map<String, String>,
    val places: Map<String, Map<K, Set<String>>>,
)

/** Plans with identical remaining capacity and reusable keys have identical future choices. */
private data class Remaining<K>(val used: Int, val reusable: Set<K>)
// Share the prefix instead of copying a growing map for every watch in a shared cell.
private class Choice(val place: String, val pool: String, val previous: Choice?)
private class Plan<K>(
    val selected: Map<String, Set<K>>,
    val choices: Choice? = null,
)

/**
 * Call once per group of interchangeable services, after consent and product checks.
 * Preserve the best evidence attainable at each position in user order. Keep tied
 * assignments available for later places, in preference order, until ties can be resolved.
 * Whole streams and automatic decoys do not participate in this matching.
 */
internal fun <K : Any> allocateSlots(pools: List<SlotPool<K>>, demands: List<Demand<K>>): SlotPlan<K> {
    val byId = pools.associateBy { it.id }
    require(byId.size == pools.size)
    require(pools.all { it.capacity >= if (it.home == null) 0 else 1 })
    require(demands.distinctBy { it.placeId }.size == demands.size)
    val order = compareByDescending<Offer<K>> { it.evidence }
        .thenByDescending { it.priority }.thenByDescending { it.retained }.thenBy { it.pool.id }
    val ordered = demands.map { it.copy(offers = it.offers.sortedWith(order)) }
    val lastUse = mutableMapOf<Pair<String, K>, Int>()
    ordered.forEachIndexed { index, demand ->
        require(demand.offers.distinctBy { it.pool.id }.size == demand.offers.size)
        for (offer in demand.offers) {
            require(byId[offer.pool.id] == offer.pool && offer.keys.isNotEmpty())
            for (key in offer.keys) lastUse[offer.pool.id to key] = index
        }
    }

    val reserved = pools.associate { it.id to setOfNotNull(it.home) }
    var plans = listOf(Plan(reserved))
    for ((index, demand) in ordered.withIndex()) {
        val next = linkedMapOf<Map<String, Remaining<K>>, Plan<K>>()
        var best: Evidence? = null
        for (plan in plans) {
            for (offer in demand.offers) {
                if (best != null && offer.evidence < best) break
                val id = offer.pool.id
                val keys = plan.selected.getValue(id)
                val shared = offer.keys.any { it in keys }
                if (!shared && keys.size >= offer.pool.capacity) continue
                if (best != offer.evidence) {
                    best = offer.evidence
                    next.clear()
                }
                val selected = if (shared) plan.selected
                    else plan.selected + (id to (keys + offer.keys.first()))
                val signature = selected.mapValues { (source, used) ->
                    Remaining(used.size, used.filterTo(mutableSetOf()) { (lastUse[source to it] ?: -1) > index })
                }
                next.getOrPut(signature) { Plan(selected, Choice(demand.placeId, id, plan.choices)) }
            }
        }
        // If nobody can serve this watch, leave all prior choices intact.
        if (next.isNotEmpty()) plans = next.values.toList()
    }

    // Only now spend spare slots on additional filters or backup sources.
    val winner = plans.first()
    val selected = winner.selected.mapValues { it.value.toMutableSet() }
    for (demand in ordered) for (offer in demand.offers) {
        val keys = selected.getValue(offer.pool.id)
        for (key in offer.keys) if (keys.size < offer.pool.capacity) keys.add(key)
    }
    // A watch can share a key even when it appeared after the pool filled up.
    val places = selected.mapValues { (_, keys) -> keys.associateWith { mutableSetOf<String>() } }
    for (demand in ordered) for (offer in demand.offers) {
        val ids = places.getValue(offer.pool.id)
        for (key in offer.keys) ids[key]?.add(demand.placeId)
    }
    val primary = generateSequence(winner.choices) { it.previous }.associate { it.place to it.pool }
    return SlotPlan(selected, primary, places)
}
