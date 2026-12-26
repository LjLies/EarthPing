package io.github.ljlies.earthping

import io.github.ljlies.earthping.geo.FlinnEngdahl
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoverageTest {
    private val regions = 1..757
    private fun CoverageLayer.candidates() = regions.filter { this[it] != Indication.UNKNOWN }.toSet()

    @Test fun researchColumnsAreSeparateAndNotNewPlugins() {
        val wolfx = bundledCoverage("wolfx")
        assertEquals(listOf(33, 53, 7, 4, 2), wolfx.map { it.candidates().size })
        val jma = wolfx.single { it.id.source == "wolfx_jma_eew" }
        assertEquals(Scope.ORIGIN, jma.id.scope)
        assertEquals(Indication.OVERLAP, jma[FlinnEngdahl.region(LatLng(35.677, 139.764))])
        assertEquals(Indication.FRINGE, jma[229])
        assertEquals(Indication.UNKNOWN, jma[663])
        assertEquals(Indication.UNKNOWN, jma[241])
        assertEquals(setOf(Product.EARLY_WARNING, Product.RAPID_REPORT, Product.CONTEXT),
            bundledCoverage("p2pquake").map { it.id.product }.toSet())
        val google = bundledCoverage(GoogleProvider.id)
        assertEquals(578, google.single { it.id.source == "aea_help_list" }.candidates().size)
        assertEquals(604, google.flatMap { it.candidates() }.toSet().size)
        assertTrue(bundledCoverage("no-file").isEmpty())
    }

    @Test fun potentialWorldwideCoverageIsNotConfirmation() {
        val portal = bundledCoverage(SeismicPortalProvider.id).single()
        assertEquals(Product.RAPID_REPORT, portal.id.product)
        assertTrue(regions.all { portal[it] == Indication.CATALOGUE })
        val shake = bundledCoverage(ShakePingProvider.id)
        assertEquals(ShakePingProvider.products, shake.map { it.id.product }.toSet())
        assertTrue(shake.all { layer -> regions.all { layer[it] == Indication.UNVERIFIED } })
    }

    @Test fun replacementsAreAtomicAndScopedToInstanceProductAndSource() {
        val a = InstanceCoverage(ShakePingProvider, "a")
        val b = InstanceCoverage(ShakePingProvider, "b")
        val id = a.layers(0).keys.single { it.product == Product.EARLY_WARNING }
        fun publish(revision: Long, ids: List<Int>, expiry: Long = 100) =
            a.publish("a", 1, id, revision, expiry, ids, 10)
        val input = mutableListOf(230, 229)
        assertTrue(publish(2, input))
        input.clear()
        assertFalse(publish(1, listOf(1)))
        assertFalse(publish(2, listOf(1)))
        assertFalse(publish(3, listOf(1, 758)))
        assertFalse(publish(3, listOf(0)))
        assertFalse(publish(3, listOf(1, 1)))
        assertFalse(publish(3, listOf(1), expiry = 10))
        assertFalse(a.publish("b", 1, id, 3, 100, listOf(1), 10))
        assertFalse(a.publish("a", 2, id, 3, 100, listOf(1), 10))
        assertFalse(a.publish("a", 1, id.copy(product = Product.CONTEXT), 3, 100, listOf(1), 10))
        assertEquals(setOf(230, 229), a.layers(11).getValue(id).candidates())
        assertEquals(Indication.CLAIMED, a.layers(11).getValue(id)[230])
        assertEquals(Indication.UNVERIFIED, b.layers(11).getValue(id)[230])
        assertEquals(Indication.UNVERIFIED, a.layers(11).getValue(id.copy(product = Product.RAPID_REPORT))[230])
        assertEquals(Indication.UNVERIFIED, a.layers(100).getValue(id)[230])
        assertFalse(a.publish("a", 1, id, 2, 200, listOf(1), 101))
        assertTrue(a.publish("a", 1, id, 3, 200, listOf(1), 101))
        assertEquals(setOf(1), a.layers(102).getValue(id).candidates())
        val relay = id.copy(source = "agency", scope = Scope.DESTINATION)
        assertTrue(a.publish("a", 1, relay, 1, 150, listOf(230), 102))
        assertEquals(Indication.CLAIMED, a.layers(103).getValue(relay)[230])
        assertNull(a.layers(150)[relay])
    }
}
