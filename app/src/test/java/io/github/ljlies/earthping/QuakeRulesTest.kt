package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.geo.Geo
import org.junit.Assert.*
import org.junit.Test

class QuakeRulesTest {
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
