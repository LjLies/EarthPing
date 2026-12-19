package io.github.ljlies.earthping

import io.github.ljlies.earthping.feed.FeedRequest
import io.github.ljlies.earthping.geo.LatLng
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OrderedPlacesTest {
    @Test fun legacyGapsReorderEditAndRemove() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.raw.edit().putString("decoy_0_name", "Home").putString("decoy_2_name", "Tokyo")
            .putLong("decoy_2_lat", 35.677.toRawBits()).putLong("decoy_2_lon", 139.764.toRawBits()).apply()
        val old = prefs.watchedPlaces
        assertEquals(Place("Tokyo", 35.677, 139.764), old.last().place)
        assertEquals(old, Prefs(app).watchedPlaces)
        val more = List(25) { WatchedPlace(Place("Point $it", it.toDouble(), 0.0)) }
        prefs.watchedPlaces = old.reversed() + more
        assertEquals(old.reversed() + more, Prefs(app).watchedPlaces)
        val edited = old.last().copy(place = old.last().place.copy(name = "Tokyo 2"))
        prefs.watchedPlaces = listOf(edited)
        assertEquals(old.last().id, Prefs(app).watchedPlaces.single().id)
        assertFalse(prefs.raw.contains("decoy_26_lat"))
        prefs.watchedPlaces = emptyList()
        assertTrue(Prefs(app).watchedPlaces.isEmpty())
    }

    @Test fun sharedCellsAndPriority() {
        val app = RuntimeEnvironment.getApplication()
        val points = List(6) { Place("Point $it", it * 5.0, 0.0) }
        val prefs = Prefs(app)
        prefs.manualLocation = points.first().latLng
        prefs.manualLocationEnabled = true
        prefs.userDecoys = points
        assertEquals(points.take(4).map { it.token }, Places.subscriptions(app).map { it.token })
        prefs.watchedPlaces = prefs.watchedPlaces.reversed()
        assertEquals(points.reversed().take(3), Places.subscriptions(app).drop(1).map { it.place })
        prefs.userDecoys = points.take(2)
        val subs = Places.subscriptions(app)
        assertEquals(4, subs.map { it.token }.distinct().size)
        assertEquals(2, subs.count { it.automaticDecoy })
    }

    @Test fun pushSharesRoundedLocationsAndReservesHome() {
        val points = List(25) { LatLng(it.toDouble(), 0.0) }
        assertEquals(points.take(20), FeedRequest.pushPoints(LatLng(0.01, 0.02), points))
        assertEquals(points.reversed().take(20), FeedRequest.pushPoints(null, points.reversed()))
    }
}
