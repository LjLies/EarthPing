package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.*
import org.junit.Assert.*
import org.junit.Test

class AreaGeometryTest {
    private val tokyo = LatLng(35.677, 139.764)
    private val rectangle = AreaGeometry.Rectangle(decimals = 2, supportsWrap = true)

    @Test fun pointTakesOneCentreAndLiveNeedsNoArea() {
        val google = GoogleProvider.delivery.getValue(Transport.MCS)
        assertEquals(WireArea.Point(tokyo), google.geometry.translate(tokyo, 2000.0))
        assertSame(SubscriptionShape.WholeStream, ShakePingProvider.delivery.getValue(Transport.WEBSOCKET))
    }

    @Test fun pushKeepsItsFixedAllowanceEvenOnTheGrid() {
        val push = ShakePingProvider.pushGeometry
        assertEquals(WireArea.Circle(LatLng(35.7, 139.8), 60.0), push.translate(tokyo, 50.0))
        for (lat in listOf(-89.95, -0.05, 0.0, 0.05, 89.95)) {
            val p = LatLng(lat, 179.95)
            val circle = push.translate(p, 0.0)
            assertEquals(10.0, circle.radiusKm, 0.0)
            assertTrue(Geo.distanceKm(p, circle.centre) <= circle.radiusKm)
        }
        assertThrows(IllegalArgumentException::class.java) { AreaGeometry.Circle(1, 7.0) }
    }

    @Test fun roundsEachEdgeOutwards() {
        assertEquals(WireArea.Box(35.67, 139.76, 35.68, 139.77), rectangle.translate(tokyo, 0.0))
        assertEquals(WireArea.Box(-35.68, -139.77, -35.67, -139.76),
            rectangle.translate(LatLng(-tokyo.lat, -tokyo.lon), 0.0))
    }

    @Test fun dateLineAndPolesKeepOneBox() {
        for (lon in listOf(-179.9, 179.9)) {
            val centre = LatLng(0.0, lon)
            val wrapped = rectangle.translate(centre, 100.0)
            assertTrue(wrapped.west > wrapped.east)
            assertEquals(wrapped.copy(west = -180.0, east = 180.0),
                rectangle.copy(supportsWrap = false).translate(centre, 100.0))
        }
        assertEquals(WireArea.Box(87.92, -180.0, 90.0, 180.0), rectangle.translate(LatLng(89.0, 5.0), 120.0))
        assertEquals(WireArea.Box(-90.0, -180.0, -87.92, 180.0), rectangle.translate(LatLng(-89.0, 5.0), 120.0))
    }

    @Test fun sphericalBoundsIncludeTheWholeRim() {
        for (lat in listOf(-89.0, -72.0, 0.0, 63.0, 89.5)) {
            for (lon in listOf(-179.9, 0.0, 179.9)) {
                val centre = LatLng(lat, lon)
                for (radius in listOf(1.0, 100.0, 500.0, 2000.0)) {
                    val box = rectangle.copy(decimals = 6).translate(centre, radius)
                    for (p in Geo.circle(centre, radius, 720)) {
                        assertTrue(p.lat in box.south..box.north)
                        assertTrue(if (box.west > box.east) p.lon >= box.west || p.lon <= box.east
                            else p.lon in box.west..box.east)
                    }
                }
            }
        }
    }

    @Test fun boxCornerIsNotAnEpicentreMatchButMayCauseShaking() {
        val box = rectangle.translate(tokyo, 50.0)
        val distance = Geo.distanceKm(tokyo, LatLng(box.north, box.east))
        val match = QuakeRules(minMmi = 3, minMagnitude = 5.0).evaluate(distance, 50.0, 7.0, 10.0)
        assertFalse(match.epicentre)
        assertTrue(match.shaking)
    }
}
