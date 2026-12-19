package io.github.ljlies.earthping

import io.github.ljlies.earthping.provider.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class SlotPlannerTest {
    private val a = SlotPool<String>("a", 1)
    private val b = SlotPool<String>("b", 1)

    @Test fun reassignTokyoOnlyAmongEquallyGoodSources() {
        fun plan(evidence: Evidence): SlotPlan<String> {
            val tokyo = Demand("Tokyo", listOf(
                Offer(a, listOf("t"), Evidence.CONFIRMED),
                Offer(b, listOf("t"), evidence, priority = if (evidence == Evidence.CONFIRMED) -1 else 100)))
            val schinias = Demand("Schinias", listOf(Offer(a, listOf("s"), Evidence.CONFIRMED)))
            return allocateSlots(listOf(a, b), listOf(tokyo, schinias))
        }
        assertEquals(mapOf("Tokyo" to "b", "Schinias" to "a"), plan(Evidence.CONFIRMED).primary)
        for (weak in listOf(Evidence.OVERLAP, Evidence.FRINGE, Evidence.UNKNOWN)) {
            assertEquals(mapOf("Tokyo" to "a"), plan(weak).primary)
        }
    }

    @Test fun threeProvidersCoverNineBeforeBackups() {
        val pools = listOf("c", "a", "b").map { SlotPool<String>(it, 3) }
        val requests = (1..10).map { n ->
            Demand("p$n", pools.map { Offer(it, listOf("k$n")) })
        }
        val plan = allocateSlots(pools, requests)
        assertEquals(requests.take(9).map { it.placeId }.toSet(), plan.primary.keys)
        assertTrue(plan.subscriptions.values.all { it.size == 3 })
        assertEquals("a", plan.primary["p1"])
        assertEquals(plan, allocateSlots(pools.reversed(), requests.map { it.copy(offers = it.offers.reversed()) }))
        assertFalse("p1" in allocateSlots(pools, requests.reversed()).primary)
    }

    @Test fun protectEveryHomeAndCountEachWireKeyOnce() {
        val pools = listOf(a.copy(home = "home"), b.copy(home = "home", capacity = 2))
        fun watch(id: String, key: String) = Demand(id, pools.map { Offer(it, listOf(key)) })
        val plan = allocateSlots(pools, listOf(watch("first", "x"), watch("overflow", "y"),
            watch("same", "x"), watch("nearby", "home")))
        assertEquals(setOf("home"), plan.subscriptions["a"])
        assertEquals(listOf("home", "x"), plan.subscriptions.getValue("b").toList())
        assertEquals(setOf("first", "same"), plan.places.getValue("b")["x"])
        assertTrue(plan.places.values.all { it["home"] == setOf("nearby") })
        assertFalse("overflow" in plan.primary)
    }

    @Test fun retentionBreaksTiesAndBackupsUseSpareCapacity() {
        val offers = listOf(Offer(a, listOf("x")), Offer(b, listOf("x"), retained = true))
        val plan = allocateSlots(listOf(a, b), listOf(Demand("watch", offers)))
        assertEquals("b", plan.primary["watch"])
        assertTrue(plan.subscriptions.values.all { it == setOf("x") })
        val faster = offers.first().copy(priority = 1)
        assertEquals("a", allocateSlots(listOf(a, b),
            listOf(Demand("watch", listOf(faster, offers.last())))).primary["watch"])
    }

    @Test fun otherPlacesComeBeforeSecondaryFilters() {
        val push = a.copy(capacity = 3, home = "home")
        val plan = allocateSlots(listOf(push), listOf(
            Demand("dual", listOf(Offer(push, listOf("mmi", "mag")))),
            Demand("home", listOf(Offer(push, listOf("other", "home")))),
            Demand("last", listOf(Offer(push, listOf("last"))))))
        assertEquals(listOf("home", "mmi", "last"), plan.subscriptions.getValue("a").toList())
    }

    @Test fun matchExhaustiveCoverageForSmallSharedKeyProblems() {
        val random = Random(23)
        repeat(150) {
            val pools = listOf(a, b, SlotPool<String>("c", 2))
            val demands = List(5) { n ->
                Demand("p$n", pools.filter { random.nextBoolean() }.map {
                    Offer(it, listOf(random.nextInt(3).toString()), Evidence.entries.random(random), random.nextInt(10))
                })
            }
            // Base five encodes the evidence vector in place order, with zero for no source.
            fun best(i: Int, used: Set<Pair<String, String>>): Int {
                if (i == demands.size) return 0
                val weight = listOf(625, 125, 25, 5, 1)[i]
                var score = best(i + 1, used)
                for (offer in demands[i].offers) {
                    val next = used + (offer.pool.id to offer.keys.single())
                    if (next.count { it.first == offer.pool.id } <= offer.pool.capacity) {
                        score = maxOf(score, (offer.evidence.ordinal + 1) * weight + best(i + 1, next))
                    }
                }
                return score
            }
            val plan = allocateSlots(pools, demands)
            val actual = demands.fold(0) { score, demand ->
                val source = plan.primary[demand.placeId]
                val evidence = demand.offers.find { it.pool.id == source }?.evidence
                score * 5 + (evidence?.ordinal ?: -1) + 1
            }
            assertEquals(best(0, emptySet()), actual)
        }
    }
}
