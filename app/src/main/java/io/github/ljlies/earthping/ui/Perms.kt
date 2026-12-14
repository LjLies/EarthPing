package io.github.ljlies.earthping.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Notifications

/** Every permission or system setting the app depends on, with how to obtain it. */
class PermItem(
    val key: String,
    val title: Int,
    val why: Int,
    val required: Boolean,
    val applies: (Context) -> Boolean = { true },
    val granted: (Context) -> Boolean,
    val request: (Activity) -> Unit,
    /** On a TV: required or only recommended. */
    val requiredOnTv: Boolean = required,
    /** On a TV: a different explanation. */
    val whyTv: Int? = null,
) {
    fun isRequired(c: Context) = if (Tv.isTv(c)) requiredOnTv else required
    fun whyText(c: Context) = if (Tv.isTv(c)) whyTv ?: why else why
}

object Perms {
    const val REQ_NOTIF = 1
    const val REQ_LOC = 2
    const val REQ_BG_LOC = 3

    private fun has(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun open(a: Activity, intent: Intent) {
        try {
            a.startActivity(intent)
        } catch (e: Exception) {
            try {
                a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
            } catch (_: Exception) {}
        }
    }

    /** TV: a permission without a settings page, granted from a computer with [command]. */
    private fun adbSteps(a: Activity, title: Int, steps: Int, command: String) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle(title)
            .setMessage(a.getString(steps, command))
            .setPositiveButton(android.R.string.ok, null)
            // Look again once it is closed: the grant sends the app no notice.
            .setOnDismissListener { (a as? OnboardingActivity)?.recheck() }
            .show()
    }

    private fun pkg(c: Context) = Uri.parse("package:${c.packageName}")
    @SuppressLint("BatteryLife")
    private fun batteryIntent(c: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg(c))
    private fun dataIntent(c: Context) = Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, pkg(c))
    private fun dndIntent() = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
    private fun channelIntent(c: Context) = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, Notifications.CH_QUAKE)
    private fun overlayIntent(c: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg(c))

    /**
     * TVs leave out many of the phone's settings pages. There, an item whose page is missing
     * isn't listed, since nothing could be done about it. Phones list every item as before.
     */
    private fun onTvOnlyIf(c: Context, intent: () -> Intent) = !Tv.isTv(c) || Tv.canOpen(c, intent())

    @SuppressLint("BatteryLife")
    val items: List<PermItem> = listOf(
        PermItem("notifications", R.string.perm_notif, R.string.perm_notif_why, required = true,
            applies = { _ -> Build.VERSION.SDK_INT >= 33 },
            granted = { c -> Build.VERSION.SDK_INT < 33 || has(c, Manifest.permission.POST_NOTIFICATIONS) },
            request = { a -> if (Build.VERSION.SDK_INT >= 33) a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF) }),
        // TVs often have no location provider at all; the location can be set by hand instead.
        PermItem("location", R.string.perm_loc, R.string.perm_loc_why, required = true, requiredOnTv = false,
            granted = { c -> has(c, Manifest.permission.ACCESS_COARSE_LOCATION) && has(c, Manifest.permission.ACCESS_FINE_LOCATION) },
            request = { a -> a.requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), REQ_LOC) }),
        PermItem("bg_location", R.string.perm_bgloc, R.string.perm_bgloc_why, required = false,
            applies = { _ -> Build.VERSION.SDK_INT >= 29 },
            granted = { c -> Build.VERSION.SDK_INT < 29 || has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
            request = { a ->
                if (Build.VERSION.SDK_INT >= 29) {
                    if (!has(a, Manifest.permission.ACCESS_COARSE_LOCATION)) {
                        a.requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), REQ_LOC)
                    } else {
                        a.requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BG_LOC)
                    }
                }
            }),
        // A TV runs on mains power, where deep sleep doesn't apply: only recommended there. TVs
        // don't show Android's dialog for it (even where the page seems to exist): adb steps.
        PermItem("battery", R.string.perm_battery, R.string.perm_battery_why, required = true, requiredOnTv = false,
            whyTv = R.string.perm_battery_why_tv,
            granted = { c -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) },
            request = { a ->
                if (Tv.isTv(a)) adbSteps(a, R.string.perm_battery, R.string.perm_battery_tv_steps, "adb shell dumpsys deviceidle whitelist +${a.packageName}")
                else open(a, batteryIntent(a))
            }),
        PermItem("background_data", R.string.perm_data, R.string.perm_data_why, required = true,
            applies = { c -> onTvOnlyIf(c) { dataIntent(c) } },
            granted = { c -> c.getSystemService(ConnectivityManager::class.java).restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED },
            request = { a -> open(a, dataIntent(a)) }),
        PermItem("dnd", R.string.perm_dnd, R.string.perm_dnd_why, required = false,
            applies = { c -> onTvOnlyIf(c) { dndIntent() } },
            granted = { c -> c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted },
            request = { a -> open(a, dndIntent()) }),
        // The warning channel can only be told to override DND when it is created. If DND access
        // came later, the user switches it on in the channel's settings (the app can't).
        PermItem("dnd_channel", R.string.perm_dnd_channel, R.string.perm_dnd_channel_why, required = false,
            applies = { c -> Notifications.quakeChannelMissesDndBypass(c) && onTvOnlyIf(c) { channelIntent(c) } },
            granted = { c -> !Notifications.quakeChannelMissesDndBypass(c) },
            request = { a ->
                com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                    .setTitle(R.string.perm_dnd_channel)
                    .setMessage(R.string.perm_dnd_channel_steps)
                    .setPositiveButton(R.string.open_settings) { _, _ ->
                        open(a, channelIntent(a))
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }),
        PermItem("fullscreen", R.string.perm_fullscreen, R.string.perm_fullscreen_why, required = false,
            applies = { c -> Build.VERSION.SDK_INT >= 34 && onTvOnlyIf(c) { Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg(c)) } },
            granted = { c -> Build.VERSION.SDK_INT < 34 || c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() },
            request = { a -> if (Build.VERSION.SDK_INT >= 34) open(a, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${a.packageName}"))) }),
        // On a TV this is what brings the warning over the programme being watched, and many
        // TVs have no settings page for it: then say how to grant it with adb.
        PermItem("overlay", R.string.perm_overlay, R.string.perm_overlay_why, required = false, whyTv = R.string.perm_overlay_why_tv,
            granted = { c -> Settings.canDrawOverlays(c) },
            request = { a ->
                if (Tv.isTv(a) && !Tv.canOpen(a, overlayIntent(a))) {
                    adbSteps(a, R.string.perm_overlay, R.string.perm_overlay_tv_steps, "adb shell appops set ${a.packageName} SYSTEM_ALERT_WINDOW allow")
                } else open(a, overlayIntent(a))
            }),
        PermItem("exact_alarms", R.string.perm_alarms, R.string.perm_alarms_why, required = false,
            applies = { c -> Build.VERSION.SDK_INT >= 31 && onTvOnlyIf(c) { Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg(c)) } },
            granted = { c -> Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() },
            request = { a -> if (Build.VERSION.SDK_INT >= 31) open(a, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${a.packageName}"))) }),
    )

    fun applicable(c: Context) = items.filter { it.applies(c) }
    fun missing(c: Context) = applicable(c).filter { !it.granted(c) }
    fun missingRequired(c: Context) = missing(c).filter { it.isRequired(c) }
}
