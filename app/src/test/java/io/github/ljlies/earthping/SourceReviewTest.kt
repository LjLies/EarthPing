package io.github.ljlies.earthping

import android.app.NotificationManager
import android.content.DialogInterface
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import io.github.ljlies.earthping.alert.Notifications
import io.github.ljlies.earthping.provider.*
import io.github.ljlies.earthping.service.SourceReview
import io.github.ljlies.earthping.ui.SourcesActivity
import io.github.ljlies.earthping.ui.SourcesFragment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceReviewTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = Prefs(app).apply {
        onboardingDone = true
        disclaimerShown = true
        serviceEnabled = false
    }

    @Test fun pushStatusTracksOnlyTheApprovedServerWhileSourcesIsOpen() {
        prefs.feedServer = "localhost:38002"
        val recipient = SourcePolicy(prefs).pushServer!!
        SourcePolicy(prefs).save(SeismicPortalProvider, SourceMode.ALWAYS, SeismicPortalProvider.URL)
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        fun checkStatus(expected: Int) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            val source = fragment.findPreference<Preference>(ShakePingProvider.id)!!
            val catalogue = fragment.findPreference<Preference>(SeismicPortalProvider.id)!!
            assertTrue(source.summary.toString().contains(activity.getString(expected)))
            assertFalse(catalogue.summary.toString().contains("UnifiedPush"))
        }
        checkStatus(R.string.source_push_off)
        prefs.raw.edit().putBoolean("feed_push", true).apply()
        checkStatus(R.string.source_push_unregistered)
        prefs.pushRegisteredServer = "wss://previous.example"
        prefs.pushRegisteredUntil = System.currentTimeMillis() + 60_000
        checkStatus(R.string.source_push_unregistered)
        prefs.pushRegisteredServer = recipient
        checkStatus(R.string.source_push_registered)
        prefs.pushRegisteredUntil = System.currentTimeMillis() - 1
        checkStatus(R.string.source_push_unregistered)
        prefs.pushRegisteredUntil = System.currentTimeMillis() + 60_000
        io.github.ljlies.earthping.push.PushSetup.forget(app)
        checkStatus(R.string.source_push_unregistered)
    }

    @Test fun aNewSourceIsConnectingUntilAnAttemptFails() {
        prefs.serviceEnabled = true
        SourcePolicy(prefs).save(SeismicPortalProvider, SourceMode.ALWAYS, SeismicPortalProvider.URL)
        // The service is running but hasn't opened this connection yet
        io.github.ljlies.earthping.feed.FeedConnection.instance = io.github.ljlies.earthping.feed.FeedConnections(app)
        try {
            val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
            val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
            fun summary() = fragment.findPreference<Preference>(SeismicPortalProvider.id)!!.summary.toString()
            assertTrue(summary(), summary().contains(activity.getString(R.string.state_connecting)))
            io.github.ljlies.earthping.feed.FeedConnection.instance = null
            io.github.ljlies.earthping.service.ServiceStatus.changed()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertTrue(summary(), summary().contains(activity.getString(R.string.feed_not_connected)))
        } finally { io.github.ljlies.earthping.feed.FeedConnection.instance = null }
    }

    @Test fun modeOnlyEditKeepsConsentAndEndpoint() {
        prefs.feedServer = "ljlbox:38002"
        val recipient = SourcePolicy(prefs).pushServer!!
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        val row = fragment.findPreference<Preference>(ShakePingProvider.id)!!
        for (mode in listOf(SourceMode.AUTOMATIC, SourceMode.ALWAYS)) {
            row.performClick()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            dialog.listView.performItemClick(null, mode.ordinal, mode.ordinal.toLong())
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(mode, SourcePolicy(prefs).mode(ShakePingProvider))
            assertEquals(recipient, SourcePolicy(prefs).pushServer)
        }
    }

    @Test fun shortenOnlyRoundTrippableAddresses() {
        val endpoint = ShakePingProvider.endpoint
        fun edit(url: String) = io.github.ljlies.earthping.feed.FeedAddress.forEditing(endpoint, url)
        assertEquals("ljlbox:38002", edit(endpoint.resolve("ljlbox:38002")!!))
        for (url in listOf("wss://ljlbox:38002/realtime_events/v1", "wss://example.org/custom?filter=x")) {
            assertEquals(url, edit(url))
        }
    }

    @Test fun publicKeyIsScopedToCurrentRecipientWithoutEnablingPush() {
        prefs.feedServer = "localhost:38002"
        val url = io.github.ljlies.earthping.feed.FeedAddress.url(prefs.feedServer)!!
        io.github.ljlies.earthping.push.PushSetup.onServerKey(app, url, "public")
        assertEquals("$url public", prefs.feedVapid)
        assertFalse(prefs.feedPush)
        assertNull(prefs.pushEndpoint)
        io.github.ljlies.earthping.push.PushSetup.onServerKey(app, "wss://previous.example", "other")
        assertEquals("$url public", prefs.feedVapid)
    }

    @Test fun migratedFeedStaysActiveAndIsNeverReplacedAutomatically() {
        for (address in listOf("localhost:38002", "seismicportal.eu")) {
            prefs.feedServer = address
            val policy = SourcePolicy(prefs)
            assertEquals(SourceMode.ALWAYS, policy.mode(policy.approved.keys.single()))
            assertEquals(policy.approved, policy.activeFeeds)
            prefs.raw.edit().putString("feed_world", "all").apply()
            assertTrue(SourcePolicy(prefs).pending.isEmpty())
        }
    }

    @Test fun addingAndRemovingCataloguePreservesLegacyRecipientAndPush() {
        prefs.feedServer = "localhost:38002"
        val recipient = SourcePolicy(prefs).pushServer!!
        prefs.raw.edit().putBoolean("feed_push", true).apply()
        prefs.pushRegisteredServer = recipient
        prefs.pushEndpoint = "https://example.org/push"
        prefs.raw.edit().putString("feed_world", "5").apply()
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        val row = fragment.findPreference<Preference>("seismicportal")!!
        for (mode in listOf(SourceMode.AUTOMATIC, SourceMode.DISABLED)) {
            row.performClick()
            if (mode == SourceMode.DISABLED) {
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                dialog.listView.performItemClick(null, mode.ordinal, mode.ordinal.toLong())
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            }
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            val policy = SourcePolicy(prefs)
            assertEquals(mode == SourceMode.AUTOMATIC, SeismicPortalProvider in policy.activeFeeds)
            assertEquals(recipient, policy.pushServer)
            assertEquals(recipient, prefs.pushRegisteredServer)
            assertEquals("https://example.org/push", prefs.pushEndpoint)
            assertTrue(prefs.feedPush)
        }
    }

    @Test fun areaNeedsAndTravelRecomputeWithoutAuthorisingAConnection() {
        val places = List(4) { WatchedPlace(Place("Watch $it", it * 5.0, 0.0)) }
        prefs.watchedPlaces = places
        prefs.manualLocationEnabled = true
        prefs.manualLocation = places.first().place.latLng
        assertNull(SourcePolicy(prefs).reason)
        prefs.manualLocation = Place("Away", -30.0, 0.0).latLng
        assertEquals(Reason.AREA, SourcePolicy(prefs).reason)
        prefs.watchedPlaces = listOf(places.first().copy(radiusKm = 50))
        assertEquals(listOf(SeismicPortalProvider), SourcePolicy(prefs).pending)
        assertNull(SourcePolicy(prefs).activeFeeds[SeismicPortalProvider])
        prefs.raw.edit().putString("source_mode_seismicportal", "DISABLED").apply()
        assertTrue(SourcePolicy(prefs).pending.isEmpty())
    }

    @Test fun reviewRequiresConfirmationAndAutomaticStopsWhenNoLongerRelevant() {
        prefs.raw.edit().putString("feed_world", "5").apply()
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        val row = fragment.findPreference<Preference>("seismicportal")!!
        fun accept() {
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        row.performClick()
        assertNull(SourcePolicy(prefs).activeFeeds[SeismicPortalProvider])
        accept()
        assertEquals("", prefs.feedServer)
        assertEquals(SeismicPortalProvider.URL, SourcePolicy(prefs).activeFeeds[SeismicPortalProvider])
        prefs.raw.edit().putString("feed_world", "0").apply()
        assertNull(SourcePolicy(prefs).activeFeeds[SeismicPortalProvider])
        prefs.raw.edit().putString("feed_world", "all").apply()
        assertEquals(SeismicPortalProvider.URL, SourcePolicy(prefs).activeFeeds[SeismicPortalProvider])
        assertFalse(prefs.feedPush)
    }

    @Test fun notificationDoesNotExposePlacesAndDismissalNeverApproves() {
        prefs.serviceEnabled = true
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Private", 40.0, 10.0), radiusKm = 50))
        Notifications.ensureChannels(app)
        val nm = app.getSystemService(NotificationManager::class.java)
        SourceReview.refresh(app)
        val notification = nm.activeNotifications.single { it.notification.channelId == Notifications.CH_REVIEW }
        assertFalse(notification.notification.extras.toString().contains("Private"))
        nm.cancel(notification.id)
        SourceReview.refresh(app)
        assertTrue(nm.activeNotifications.none { it.notification.channelId == Notifications.CH_REVIEW })
        assertNull(SourcePolicy(prefs).activeFeeds[SeismicPortalProvider])
        assertTrue(SourcePolicy(prefs).pending.isNotEmpty())
    }

    @Test fun arrivingWithoutAnyEarlyWarningSounds() {
        prefs.serviceEnabled = true
        prefs.manualLocationEnabled = true
        Notifications.ensureChannels(app)
        val nm = app.getSystemService(NotificationManager::class.java)
        val tokyo = Place("Tokyo", 35.68, 139.77)
        val athens = Place("Athens", 37.98, 23.73)
        fun channel(): String? {
            SourceReview.refresh(app)
            return nm.activeNotifications.singleOrNull()?.notification?.channelId
        }
        prefs.manualLocation = athens.latLng
        assertNull(channel())
        // Only a watched place there: an extra, so quiet
        prefs.watchedPlaces = listOf(WatchedPlace(tokyo))
        assertEquals(Notifications.CH_REVIEW, channel())
        // Travelling there, the same suggestions become the only early warning
        prefs.manualLocation = tokyo.latLng
        assertEquals(Notifications.CH_NO_WARNING, channel())
        val extras = nm.activeNotifications.single().notification.extras.toString()
        assertTrue("Wolfx" in extras)
        assertFalse("Tokyo" in extras)
        // Dismissed: not repeated. Back again within a day: quiet
        nm.cancelAll()
        assertNull(channel())
        prefs.watchedPlaces = emptyList()
        prefs.manualLocation = athens.latLng
        assertNull(channel())
        prefs.manualLocation = tokyo.latLng
        assertEquals(Notifications.CH_REVIEW, channel())
        // With one of them approved, the other is an extra
        SourcePolicy(prefs).save(WolfxProvider, SourceMode.AUTOMATIC, WolfxProvider.URL)
        assertTrue(SourcePolicy(prefs).missingWarnings.isEmpty())
        assertTrue(SourcePolicy(prefs).pending.isNotEmpty())
    }

    @Test fun resetForgetsSourcesAndReviewsButKeepsPlaces() {
        prefs.serviceEnabled = true
        prefs.manualLocationEnabled = true
        prefs.manualLocation = Place("Tokyo", 35.68, 139.77).latLng
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Athens", 37.98, 23.73)))
        prefs.feedServer = "localhost:38002"
        val server = SourcePolicy(prefs).pushServer
        prefs.raw.edit().putBoolean("feed_push", true).apply()
        prefs.pushRegisteredServer = server
        SourcePolicy(prefs).save(WolfxProvider, SourceMode.ALWAYS, WolfxProvider.URL)
        SourcePolicy(prefs).save(P2PQuakeProvider, SourceMode.DISABLED, null)
        SourcePolicy(prefs).save(GoogleProvider, SourceMode.DISABLED, null)
        Notifications.ensureChannels(app)
        val nm = app.getSystemService(NotificationManager::class.java)
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        repeat(2) {
            nm.cancelAll()
            fragment.findPreference<Preference>("reset_sources")!!.performClick()
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            val policy = SourcePolicy(prefs)
            assertTrue(policy.approved.isEmpty())
            assertTrue(policy.googleEnabled)
            assertTrue(Providers.byId.values.all { policy.mode(it) == SourceMode.AUTOMATIC })
            assertEquals(setOf(P2PQuakeProvider, WolfxProvider), policy.pending.toSet())
            assertFalse(prefs.feedPush)
            assertNull(prefs.pushRegisteredServer)
            // It sounds again each time
            assertTrue(nm.activeNotifications.any { it.notification.channelId == Notifications.CH_NO_WARNING })
        }
        assertEquals(server, prefs.raw.getString("draft_shakeping", null))
        assertEquals("Athens", prefs.watchedPlaces.single().place.name)
        assertTrue(prefs.disclaimerShown)
    }

    private fun inTokyo() {
        prefs.manualLocationEnabled = true
        prefs.manualLocation = Place("Tokyo", 35.68, 139.77).latLng
    }
    private fun press(button: Int) {
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(button).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
    }
    private fun title() = (ShadowDialog.getLatestDialog() as AlertDialog).let { dialog ->
        dialog.findViewById<android.widget.TextView>(androidx.appcompat.R.id.alertTitle)!!.text.toString().takeIf { dialog.isShowing }
    }
    private fun group(row: Preference) = row.parent!!.title.toString()

    @Test fun theNotificationLeadsThroughTheRecommendedSources() {
        inTokyo()
        prefs.serviceEnabled = true
        Notifications.ensureChannels(app)
        SourceReview.refresh(app)
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.single().notification.contentIntent.send()
        val intent = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        val controller = Robolectric.buildActivity(SourcesActivity::class.java, intent).setup()
        val fragment = controller.get().supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        val p2p = fragment.findPreference<Preference>(P2PQuakeProvider.id)!!
        val wolfx = fragment.findPreference<Preference>(WolfxProvider.id)!!
        assertEquals("Recommended", group(p2p))
        assertEquals("Early warning for your location", wolfx.summary.toString())
        assertEquals("P2PQuake (1 of 2)", title())
        assertTrue(SourcePolicy(prefs).approved.isEmpty())
        press(DialogInterface.BUTTON_POSITIVE)
        assertEquals(setOf<Provider>(P2PQuakeProvider), SourcePolicy(prefs).activeFeeds.keys)
        assertEquals("Early warning", group(p2p))
        assertEquals("Wolfx (2 of 2)", title())
        press(DialogInterface.BUTTON_NEUTRAL)
        assertNull(title())
        assertEquals(SourceMode.DISABLED, SourcePolicy(prefs).mode(WolfxProvider))
        assertFalse(WolfxProvider in SourcePolicy(prefs).approved)
        assertEquals("Early warning", group(wolfx))
        assertFalse(wolfx.parent!!.parent!!.run { (0 until preferenceCount).map { getPreference(it) } }
            .single { it.title == "Recommended" }.isVisible)
    }

    @Test fun theGuideSurvivesRotationAndLeavesOnBack() {
        inTokyo()
        val controller = Robolectric.buildActivity(SourcesActivity::class.java, SourcesActivity.guide(app)).setup()
        press(DialogInterface.BUTTON_NEGATIVE)
        assertEquals("Wolfx (2 of 2)", title())
        controller.recreate()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals("Wolfx (2 of 2)", title())
        (ShadowDialog.getLatestDialog() as AlertDialog).cancel()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        controller.pause().resume()
        assertNull(title())
        // "Not now" and Back change nothing
        assertEquals(2, SourcePolicy(prefs).pending.size)
        assertTrue(SourcePolicy(prefs).approved.isEmpty())
    }

    private fun installDistributor() {
        val pm = org.robolectric.Shadows.shadowOf(app.packageManager)
        val receiver = android.content.ComponentName("org.example.distributor", "Receiver")
        pm.addOrUpdateReceiver(android.content.pm.ActivityInfo().apply {
            packageName = receiver.packageName
            name = receiver.className
            exported = true
        })
        pm.addIntentFilterForReceiver(receiver, android.content.IntentFilter("org.unifiedpush.android.distributor.REGISTER"))
    }

    /** Accepts EarthFeed at [address] in Sources, up to and including its own consent. */
    private fun connectEarthFeed(address: String): org.robolectric.android.controller.ActivityController<SourcesActivity> {
        val controller = Robolectric.buildActivity(SourcesActivity::class.java).setup()
        val fragment = controller.get().supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        fragment.findPreference<Preference>(EarthFeedProvider.id)!!.performClick()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        fun input(view: View): android.widget.EditText? = view as? android.widget.EditText ?:
            (view as? android.view.ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { input(group.getChildAt(it)) } }
        input(dialog.window!!.decorView)!!.setText(address)
        dialog.listView.performItemClick(null, SourceMode.ALWAYS.ordinal, SourceMode.ALWAYS.ordinal.toLong())
        press(DialogInterface.BUTTON_POSITIVE)
        assertEquals("EarthFeed", title())
        press(DialogInterface.BUTTON_POSITIVE)
        return controller
    }

    @Test fun aSourceThatTakesOverPushOffersItAgain() {
        installDistributor()
        prefs.feedServer = "localhost:38002"
        prefs.raw.edit().putBoolean("feed_push", true).apply()
        val controller = connectEarthFeed("localhost:38003")
        assertEquals("Prefer push delivery", title())
        assertFalse(prefs.feedPush)
        controller.recreate()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals("Prefer push delivery", title())
        press(DialogInterface.BUTTON_POSITIVE)
        assertNull(title())
        assertTrue(prefs.feedPush)
        assertEquals(SourcePolicy(prefs).approved[EarthFeedProvider], SourcePolicy(prefs).pushServer)
    }

    @Test fun decliningPushKeepsTheSource() {
        installDistributor()
        val controller = connectEarthFeed("localhost:38003")
        assertEquals("Prefer push delivery", title())
        press(DialogInterface.BUTTON_NEGATIVE)
        controller.pause().resume()
        assertNull(title())
        assertFalse(prefs.feedPush)
        assertTrue(EarthFeedProvider in SourcePolicy(prefs).activeFeeds)
    }

    @Test fun pushIsNotOfferedWithoutADistributor() {
        connectEarthFeed("localhost:38003")
        assertNull(title())
        assertTrue(EarthFeedProvider in SourcePolicy(prefs).activeFeeds)
    }

    @Test fun unacceptedSourcesDoNotLookEnabled() {
        prefs.watchedPlaces = listOf(WatchedPlace(Place("Osaka", 34.69, 135.5)))
        prefs.manualLocationEnabled = true
        prefs.manualLocation = Place("Rome", 41.9, 12.5).latLng
        val activity = Robolectric.buildActivity(SourcesActivity::class.java).setup().get()
        assertNull(ShadowDialog.getLatestDialog())
        val fragment = activity.supportFragmentManager.fragments.filterIsInstance<SourcesFragment>().single()
        fun row(provider: Provider) = fragment.findPreference<Preference>(provider.id)!!
        assertEquals("Early warning for a watched place: Osaka", row(WolfxProvider).summary.toString())
        for (p in listOf(ExpTechProvider, UsgsProvider, ShakePingProvider)) assertEquals("Not enabled", row(p).summary.toString())
        // One that isn't recommended asks for consent directly too, without a way to refuse it for good
        row(UsgsProvider).performClick()
        assertEquals("USGS", title())
        assertEquals(View.GONE, (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_NEUTRAL).visibility)
        press(DialogInterface.BUTTON_POSITIVE)
        assertTrue(UsgsProvider in SourcePolicy(prefs).approved)
        assertTrue(row(UsgsProvider).summary.toString().startsWith("Automatic"))
    }
}
