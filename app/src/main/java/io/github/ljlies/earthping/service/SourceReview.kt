package io.github.ljlies.earthping.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Notifications
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.ui.SourcesActivity

/**
 * One location-free request. It is quiet, unless no enabled source is known to give early warnings
 * where the user is and a new one could. Dismissing it does not change approvals.
 */
internal object SourceReview {
    private const val ID = 9
    private const val LAST = "source_review_shown"
    private const val SOUNDED = "source_review_sounded"

    /** Going back and forth across the edge of a region must not sound each time. */
    private const val SOUND_EVERY_MS = 24 * 3600_000L

    /** The next review is as the first one, sound included. */
    fun forget(ctx: Context) = Prefs(ctx).raw.edit().remove(LAST).remove(SOUNDED).apply()

    @Synchronized
    fun refresh(ctx: Context) {
        val prefs = Prefs(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val policy = SourcePolicy(prefs)
        val pending = if (prefs.serviceEnabled && prefs.onboardingDone) policy.pending else emptyList()
        if (pending.isEmpty()) {
            nm.cancel(ID)
            if (prefs.raw.contains(LAST)) prefs.raw.edit().remove(LAST).apply()
            return
        }
        val missing = policy.missingWarnings
        val signature = (if (missing.isEmpty()) "" else "!") + pending.map { it.id }.sorted().joinToString(",")
        if (prefs.raw.getString(LAST, null) == signature || !nm.areNotificationsEnabled()) return
        val now = System.currentTimeMillis()
        val sound = missing.isNotEmpty() && now - prefs.raw.getLong(SOUNDED, 0L) !in 0 until SOUND_EVERY_MS
        val channelId = if (sound) Notifications.CH_NO_WARNING else Notifications.CH_REVIEW
        val channel = nm.getNotificationChannel(channelId) ?: return
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return
        val review = PendingIntent.getActivity(ctx, ID, Intent(ctx, SourcesActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = if (missing.isEmpty()) ctx.getString(R.string.review_summary) else
            ctx.getString(R.string.no_warning_text, missing.joinToString(", ") { it.displayName })
        val notification = Notification.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.ic_stat_quake)
            .setContentTitle(ctx.getString(if (missing.isEmpty()) R.string.review_sources else R.string.no_warning_here))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(review).setAutoCancel(true).setOnlyAlertOnce(!sound)
            .build()
        try {
            nm.notify(ID, notification)
            prefs.raw.edit().putString(LAST, signature).apply { if (sound) putLong(SOUNDED, now) }.apply()
        } catch (_: SecurityException) {
            // Notification permission changed. The same review remains in Settings.
        }
    }
}
