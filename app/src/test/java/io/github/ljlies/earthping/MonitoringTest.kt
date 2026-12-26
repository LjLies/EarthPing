package io.github.ljlies.earthping

import io.github.ljlies.earthping.feed.FeedConnection
import io.github.ljlies.earthping.feed.planPush
import io.github.ljlies.earthping.provider.*
import io.github.ljlies.earthping.service.ServiceStatus
import io.github.ljlies.earthping.ui.Monitoring
import io.github.ljlies.earthping.ui.warningReason
import io.github.ljlies.earthping.ui.MainActivity
import android.widget.ImageButton
import android.widget.LinearLayout
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowDialog
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MonitoringTest {
    private val prefs = Prefs(RuntimeEnvironment.getApplication()).apply {
        serviceEnabled = true
        manualLocationEnabled = true
        manualLocation = Place("Home", -20.0, 0.0).latLng
    }
    private val watches = List(22) { WatchedPlace(Place("P$it", it * 2.0, 0.0), radiusKm = 50) }

    @Test fun warningPreferenceSurvivesReorderAndReservesHomeInBothPlans() {
        val important = watches.last().copy(requireEarlyWarning = true)
        prefs.watchedPlaces = watches.dropLast(1) + important
        val snapshot = Monitoring(prefs)
        assertEquals(important, snapshot.watches.last())
        val cells = Places.googleCells(snapshot.home, snapshot.watches)
        assertTrue(cells.first().primary)
        assertEquals(listOf(important.place, watches[0].place, watches[1].place), cells.drop(1).map { it.place })
        val push = planPush(snapshot.home!!.latLng, snapshot.watches)
        assertFalse(important.id in push.incomplete)
        assertTrue(watches[18].id in push.incomplete)
        prefs.watchedPlaces = snapshot.watches.reversed()
        assertEquals(important, prefs.watchedPlaces.first())
        assertFalse(prefs.raw.contains("decoy_21_eew") && prefs.raw.getBoolean("decoy_21_eew", false))
    }

    @Test fun onlyConnectedAllocatedWarningsShowWave() {
        prefs.watchedPlaces = watches.take(4)
        SourcePolicy(prefs).save(SeismicPortalProvider, SourceMode.ALWAYS, SeismicPortalProvider.URL)
        ServiceStatus.state = ServiceStatus.State.CONNECTED
        ServiceStatus.topics = listOf("ea.${watches.first().place.token}")
        try {
            val snapshot = Monitoring(prefs) { "connected" }
            val first = snapshot.routes(watches.first())
            assertEquals(R.string.centre_only, first.single { it.earlyWarning }.scope)
            assertFalse(snapshot.routes(watches[1]).any { it.earlyWarning })
            val fourth = snapshot.routes(watches[3])
            assertTrue(fourth.any { it.status == R.string.monitor_no_slot })
            assertEquals(R.string.monitor_circle, fourth.single { it.available }.scope)
            assertFalse(fourth.any { it.earlyWarning })
            assertEquals(R.string.monitor_prioritise, warningReason(fourth, false))
            assertEquals(R.string.monitor_move_up, warningReason(fourth, true))
            assertEquals(R.string.monitor_reconnecting, warningReason(snapshot.routes(watches[1]), false))
            assertNull(warningReason(first, false))
            prefs.feedServer = "localhost:38002"
            assertTrue(Monitoring(prefs) { "connected" }.routes(watches[3]).any { it.earlyWarning })
            assertFalse(Monitoring(prefs) { null }.routes(watches[3]).any { it.earlyWarning })
        } finally {
            ServiceStatus.state = ServiceStatus.State.STOPPED
            ServiceStatus.topics = emptyList()
        }
    }

    @Test fun crossedWaveOpensMonitoringForSavedPlace() {
        prefs.serviceEnabled = false
        prefs.onboardingDone = true
        prefs.disclaimerShown = true
        prefs.watchedPlaces = watches.take(1)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val fragment = io.github.ljlies.earthping.ui.PlacesFragment()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
        val list = fragment.requireView().findViewById<LinearLayout>(R.id.watched_list)
        val button = list.getChildAt(0).findViewById<ImageButton>(R.id.warning_wave)
        assertTrue(button.contentDescription.contains(activity.getString(R.string.monitor_no_warning)))
        assertTrue(button.performClick())
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        dialog.dismiss()
    }

    @Test fun onlyAPlaceWithACircleSaysHowMuchOfItIsChecked() {
        prefs.watchedPlaces = watches.take(1)
        ServiceStatus.state = ServiceStatus.State.CONNECTED
        ServiceStatus.topics = listOf("ea.${watches.first().place.token}", "ea.${Place("Home", -20.0, 0.0).token}")
        try {
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            fun texts(id: String?): List<String> {
                io.github.ljlies.earthping.ui.showMonitoring(activity, prefs, id)
                fun all(view: android.view.View): List<String> = when (view) {
                    is android.widget.TextView -> listOf(view.text.toString())
                    is android.view.ViewGroup -> (0 until view.childCount).flatMap { all(view.getChildAt(it)) }
                    else -> emptyList()
                }
                val dialog = ShadowDialog.getLatestDialog()
                return all(dialog.window!!.decorView).also { dialog.dismiss() }
            }
            val home = texts(null)
            assertTrue(home.contains(activity.getString(R.string.warning_connected)))
            assertNull(Monitoring(prefs).routes(null).first().scope)
            assertFalse(home.contains(activity.getString(R.string.centre_only)))
            assertTrue(texts(watches.first().id).contains(activity.getString(R.string.centre_only)))
        } finally {
            ServiceStatus.state = ServiceStatus.State.STOPPED
            ServiceStatus.topics = emptyList()
        }
    }

    @Test fun sleepingPushNeedsCurrentRegistrationAndEnoughFilters() {
        prefs.watchedPlaces = watches
        prefs.feedServer = "localhost:38002"
        prefs.raw.edit().putBoolean("feed_push", true).apply()
        prefs.pushRegisteredServer = SourcePolicy(prefs).pushServer
        fun covered(watch: WatchedPlace) =
            Monitoring(prefs) { FeedConnection.SLEEPING }.routes(watch).any { it.earlyWarning }
        assertFalse(covered(watches[3]))
        prefs.pushRegisteredUntil = System.currentTimeMillis() + 60_000
        assertTrue(covered(watches[3]))
        assertFalse(covered(watches.last()))
    }
}
