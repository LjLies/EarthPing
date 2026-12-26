package io.github.ljlies.earthping

import io.github.ljlies.earthping.feed.planPush
import io.github.ljlies.earthping.feed.FeedRequest
import io.github.ljlies.earthping.alert.QuakeRules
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

    @Test fun missingFixKeepsOneGoogleSlotFreeAndSharesRepeatedCells() {
        val watches = List(5) { WatchedPlace(Place("P$it", it * 5.0, 0.0)) }
        val duplicate = WatchedPlace(watches.first().place.copy(name = "Same cell"))
        val cells = Places.googleCells(null, listOf(duplicate) + watches)
        assertEquals(listOf(duplicate, watches[1], watches[2]).map { it.place }, cells.map { it.place })
        assertTrue(cells.none { it.primary })
    }

    @Test fun pushSharesRoundedLocationsAndReservesHome() {
        val points = List(25) { WatchedPlace(Place("P$it", it.toDouble(), 0.0)) }
        val plan = planPush(LatLng(0.01, 0.02), points)
        assertEquals(points.take(20).map { it.place.lat }, plan.areas.map { it.lat })
        assertEquals(points.drop(20).map { it.id }.toSet(), plan.incomplete)
        assertEquals(points.reversed().take(20).map { it.place.lat },
            planPush(null, points.reversed()).areas.map { it.lat })
    }

    @Test fun dualRulesRoundOutwardsAndRespectPriority() {
        val both = WatchedPlace(Place("Tokyo", 35.677, 139.764), radiusKm = 50, rules = QuakeRules(4, 5.5))
        val areas = planPush(null, listOf(both)).areas
        assertEquals(2, areas.size)
        assertTrue(areas.all { it.lat == 35.7 && it.lon == 139.8 && it.radiusKm == 60.0 })
        assertEquals(4, areas.first().mmi)
        assertNull(areas.first().magnitude)
        assertEquals(5.5, areas.last().magnitude!!, 0.0)
        assertNull(areas.last().mmi)
        val wire = org.json.JSONObject(FeedRequest.register("device", "https://example.org", "pk", "auth",
            areas, null, 1, io.github.ljlies.earthping.provider.ShakePingProvider.PushIntensity(2))).getJSONArray("areas")
        assertEquals(2, wire.length())
        assertFalse(wire.getJSONObject(0).has("mag"))
        assertEquals(4, wire.getJSONObject(0).getInt("mmi"))
        assertFalse(wire.getJSONObject(1).has("mmi"))
        assertEquals(5.5, wire.getJSONObject(1).getDouble("mag"), 0.0)
        val rest = List(19) { WatchedPlace(Place("$it", it.toDouble(), 0.0)) }
        val full = planPush(null, listOf(both) + rest)
        assertEquals(20, full.areas.size)
        assertEquals(setOf(both.id), full.incomplete)
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.watchedPlaces = listOf(both) + rest
        prefs.watchedPlaces = prefs.watchedPlaces.reversed()
        assertEquals(both, prefs.watchedPlaces.last())
    }
}
