package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.geo.Geo
import org.junit.Assert.*
import org.junit.Test

class QuakeRulesTest {
    @Test fun shallowShockInsideLargeWatch() {
        val rules = QuakeRules(minMmi = 3, minMagnitude = 4.0)
        // Synthetic epicentre within a 500 km circle, as in the Santa Barbara report.
        for (z in listOf(null, -1.0, 0.0, 0.01, 3.0)) {
            assertFalse(rules.evaluate(440.0, 500.0, 1.6, z).matches)
        }
        assertTrue(rules.evaluate(440.0, 500.0, 2.5, 3.0).shaking)
        assertTrue(QuakeRules(minMagnitude = 1.5).evaluate(440.0, 500.0, 1.6, 0.0).epicentre)
        assertNull(Geo.radiusForMmi(1.6, 0.0, 2.5))
        val r = Geo.radiusForMmi(4.0, 0.0, 3.0)!!
        assertEquals(3.0, Geo.shakingMmi(4.0, r, 0.0), 1e-8)
    }

    @Test fun tinyEventLimitPreservesNearbyFeltEventsAndExplicitWatches() {
        val usual = QuakeRules(minMmi = 3)
        for (m in 0..20) {
            assertFalse(usual.evaluate(0.0, 0.0, m / 10.0, 0.0).matches)
            assertFalse(usual.evaluate(440.0, 500.0, m / 10.0, 3.0).matches)
        }
        assertTrue(QuakeRules(minMmi = 2).evaluate(0.0, 0.0, 1.6, 3.0).matches)
        assertTrue(usual.evaluate(0.0, 0.0, 2.1, 0.0).matches)
        assertTrue(usual.evaluate(0.0, 0.0, 2.6, 3.0).matches)
        assertNull(Geo.radiusForMmi(2.0, 0.0, 2.5))
        assertEquals(2.428729, Geo.shakingMmi(2.0, 0.0, 0.0), 1e-6)
        assertEquals(2.619089, Geo.shakingMmi(2.1, 0.0, 0.0), 1e-6)
    }

    @Test fun sameShakingLimitsAsShakePing() {
        assertEquals(1.857367, Geo.shakingMmi(1.6, 0.0, 0.0), 1e-6)
        assertEquals(1.857367, Geo.shakingMmi(1.6, 0.0, 3.0), 1e-6)
        assertEquals(1.141437, Geo.shakingMmi(1.6, 0.0, null), 1e-6)
        assertEquals(5.532373, Geo.shakingMmi(4.0, 0.0, 0.1), 1e-6)
        assertEquals(6.892698, Geo.shakingMmi(4.5, 0.0, 0.0), 1e-6)
        assertEquals(8.192815, Geo.shakingMmi(5.0, 0.0, 0.0), 1e-6)
        assertEquals(7.248808, Geo.shakingMmi(6.0, 0.0, 10.0), 1e-6)
        assertEquals(8.31, Geo.shakingMmi(9.0, 0.0, 0.0), 1e-6)
        assertEquals(6.808453, Geo.shakingMmi(9.0, 0.0, 350.0), 1e-6)
        assertEquals(Geo.shakingMmi(5.0, 3.0, 1.0), Geo.shakingMmi(5.0, 3.0, 0.0), 0.0)
        assertEquals(0.0, Geo.hypocentralKm(0.0, 0.0), 0.0) // no extra countdown time
        for (boundary in listOf(2.0, 2.5, 4.0, 5.0, 7.9)) {
            assertEquals(Geo.shakingMmi(boundary - 1e-8, 0.0, 0.0),
                Geo.shakingMmi(boundary + 1e-8, 0.0, 0.0), 1e-6)
        }
    }

    @Test fun shakingOutsideCircle() {
        val rules = QuakeRules(minMmi = 4, minMagnitude = 5.0)
        val result = rules.evaluate(510.0, 500.0, 6.0, 10.0)
        assertTrue(result.matches)
        assertTrue(result.shaking)
        assertFalse(result.epicentre)
        assertFalse(rules.evaluate(510.0, 0.0, 6.0, 10.0).matches)
    }

    @Test fun epicentreIncludesEdgeAndThreshold() {
        val rules = QuakeRules(minMmi = 9, minMagnitude = 4.0)
        val result = rules.evaluate(50.0, 50.0, 4.0, 100.0)
        assertTrue(result.matches)
        assertTrue(result.epicentre)
        assertFalse(result.shaking)
        assertFalse(rules.evaluate(50.01, 50.0, 4.0, 100.0).matches)
        assertFalse(rules.evaluate(49.0, 50.0, 3.99, 100.0).matches)
    }

    @Test fun insideCircleUsesDepthOnly() {
        val result = QuakeRules(minMagnitude = 7.0).evaluate(10.0, 100.0, 6.0, 15.0)
        assertEquals(Geo.estimateMmi(6.0, 15.0), result.mmi, 0.0)
        assertFalse(result.matches)
    }

    @Test fun existingPointsKeepRoundingAndDefaultDepth() {
        val rules = QuakeRules(minMmi = 3)
        val edge = Geo.radiusForMmi(5.0, 10.0, 2.5)!!
        assertTrue(rules.evaluate(edge - 0.1, 0.0, 5.0, null).matches)
        assertFalse(rules.evaluate(edge + 0.1, 0.0, 5.0, null).matches)
    }
}
