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

/** One quiet, location-free request. Dismissing it does not change approvals. */
internal object SourceReview {
    private const val ID = 9
    private const val LAST = "source_review_shown"

    @Synchronized
    fun refresh(ctx: Context) {
        val prefs = Prefs(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val pending = if (prefs.serviceEnabled && prefs.onboardingDone) SourcePolicy(prefs).pending else emptyList()
        if (pending.isEmpty()) {
            nm.cancel(ID)
            if (prefs.raw.contains(LAST)) prefs.raw.edit().remove(LAST).apply()
            return
        }
        val signature = pending.map { it.id }.sorted().joinToString(",")
        if (prefs.raw.getString(LAST, null) == signature || !nm.areNotificationsEnabled()) return
        val channel = nm.getNotificationChannel(Notifications.CH_REVIEW) ?: return
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return
        val review = PendingIntent.getActivity(ctx, ID, Intent(ctx, SourcesActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(ctx, Notifications.CH_REVIEW)
            .setSmallIcon(R.drawable.ic_stat_quake)
            .setContentTitle(ctx.getString(R.string.review_sources))
            .setContentText(ctx.getString(R.string.review_summary))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(review).setAutoCancel(true).setOnlyAlertOnce(true)
            .build()
        try {
            nm.notify(ID, notification)
            prefs.raw.edit().putString(LAST, signature).apply()
        } catch (_: SecurityException) {
            // Notification permission changed. The same review remains in Settings.
        }
    }
}
