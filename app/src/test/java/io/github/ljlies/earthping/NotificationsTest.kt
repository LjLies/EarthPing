package io.github.ljlies.earthping

import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.Uri
import io.github.ljlies.earthping.alert.Notifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationsTest {
    @Test fun channelsAndGroups() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        // Before onboarding, without DND access, the warning channel waits.
        Notifications.ensureChannels(app)
        assertFalse(nm.notificationChannels.any { it.id == Notifications.CH_QUAKE })
        Prefs(app).onboardingDone = true
        Notifications.ensureChannels(app)
        val byGroup = nm.notificationChannels.groupBy({ it.group }, { it.id })
        assertEquals(setOf("quakes", "public", "status"), byGroup.keys)
        assertEquals(setOf(Notifications.CH_QUAKE, Notifications.CH_ALERT_SHOWN, Notifications.CH_NOTICE, Notifications.CH_WATCHED, Notifications.CH_UPDATES), byGroup["quakes"]!!.toSet())
        assertEquals(setOf(Notifications.CH_CRISIS, Notifications.CH_WATCHED_PUBLIC), byGroup["public"]!!.toSet())
        assertTrue(Notifications.noticeChannelAudible(app))
        // Deleting a channel also removes its notifications and brings back its old settings.
        assertTrue(nm.notificationChannels.none { it.id in Notifications.OBSOLETE_IDS })
    }

    // Watched places used to have Android's default sound, on a channel whose sound the app can't
    // change. One test each: a channel deleted and created again gets its old settings back.
    private fun upgraded(importance: Int = NotificationManager.IMPORTANCE_DEFAULT, setup: NotificationChannel.() -> Unit = {}): NotificationChannel {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("watched", "Watched", importance).apply(setup))
        Notifications.ensureChannels(app)
        assertNull(nm.getNotificationChannel("watched"))
        return nm.getNotificationChannel(Notifications.CH_WATCHED)
    }

    @Test fun watchedPlacesHaveTheChime() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)
        Notifications.ensureChannels(app)
        assertNotNull(nm.getNotificationChannel(Notifications.CH_NOTICE).sound)
        assertEquals(nm.getNotificationChannel(Notifications.CH_NOTICE).sound, nm.getNotificationChannel(Notifications.CH_WATCHED).sound)
    }

    @Test fun defaultSoundBecomesTheChime() = assertTrue(upgraded().sound.toString().startsWith("android.resource://"))

    @Test fun ownSoundIsKept() {
        val own = Uri.parse("content://media/internal/audio/media/7")
        assertEquals(own, upgraded { setSound(own, null) }.sound)
    }

    @Test fun noSoundIsKept() = assertNull(upgraded { setSound(null, null) }.sound)

    @Test fun blockedStaysBlocked() =
        assertEquals(NotificationManager.IMPORTANCE_NONE, upgraded(NotificationManager.IMPORTANCE_NONE).importance)
}
