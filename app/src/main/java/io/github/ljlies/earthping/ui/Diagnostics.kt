package io.github.ljlies.earthping.ui

import android.content.Context
import android.os.Build
import io.github.ljlies.earthping.BuildConfig
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.LogPrivacy
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.service.ServiceStatus

/** What the Diagnostics screen shows and shares. */
class Diagnostics(private val context: Context) {
    /** Diagnostics are always in English, whatever the app's language, to be useful in reports. */
    private val en by lazy {
        context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) })
    }

    private fun ago(ms: Long): String {
        if (ms <= 0) return "—"
        val s = (System.currentTimeMillis() - ms) / 1000
        return when {
            s < 0 -> "in ${-s} s"
            s < 90 -> "$s s ago"
            s < 5400 -> "${s / 60} min ago"
            else -> "${s / 3600} h ago"
        }
    }

    fun details(withPlaces: Boolean = true, withIds: Boolean = true): String {
        val s = ServiceStatus
        val leftOut = "(left out)"
        return listOf(
            en.getString(R.string.diag_state, s.state.name.lowercase()),
            en.getString(R.string.diag_since, ago(s.connectedSinceMs)),
            en.getString(R.string.last_traffic, ago(s.lastRxMs)),
            en.getString(R.string.messages_count, s.messages, s.reconnects),
            en.getString(R.string.identity, if (!withIds) leftOut else if (s.androidId != 0L) java.lang.Long.toHexString(s.androidId) else "—"),
            en.getString(R.string.diag_topics, if (!withPlaces) leftOut else s.topics.joinToString(", ").ifEmpty { "—" }),
            en.getString(R.string.diag_location, if (!withPlaces) leftOut else s.locationInfo ?: "—"),
        ).joinToString("\n") + (s.lastError?.let { "\n" + en.getString(R.string.last_error, it) } ?: "")
    }

    /** The first lines of what is shared, the same in all of LjL's apps. */
    fun header() = "EarthPing ${BuildConfig.VERSION_NAME}\nAndroid ${Build.VERSION.RELEASE}\n${Build.MANUFACTURER} ${Build.MODEL}"

    /** Build, settings and permissions: what is needed to understand a report. */
    fun technical(): String {
        val p = Prefs(context)
        val am = context.getSystemService(android.media.AudioManager::class.java)
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        val engine = try { android.provider.Settings.Secure.getString(context.contentResolver, "tts_default_synth") } catch (e: Exception) { null }
        return listOf(
            "Version code ${BuildConfig.VERSION_CODE}, SDK ${Build.VERSION.SDK_INT}, build ${Build.DISPLAY}",
            "Permissions: " + Perms.applicable(context).joinToString(", ") { "${it.key}=${if (it.granted(context)) "yes" else "NO"}" },
            "Settings: alerts=${p.serviceEnabled}, loud>=${p.loudMinMmi}, siren>=${p.sirenMinMmi}, notice=${p.noticeSound}, tone=${p.alarmTone}, volume=${p.alarmSound}, override=${p.overrideSilence}, " +
                "tts=${p.ttsEnabled} (${p.ttsLanguage.ifEmpty { "app" }}, engine $engine), heartbeat=${p.heartbeatMinutes} min, manual location=${p.manualLocationEnabled}",
            "Audio: ringer=${am.ringerMode}, alarm volume=${am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM)}, media volume=${am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}${if (am.isVolumeFixed) " (fixed)" else ""}, TV=${Tv.isTv(context)}, DND filter=${nm.currentInterruptionFilter}",
            "Clock offset to Google: ${p.clockOffsetMs} ms",
        ).joinToString("\n")
    }

    /** The text to share: private data is left out unless asked for. */
    fun report(withPlaces: Boolean, withIds: Boolean): String {
        val privacy = LogPrivacy.of(context)
        var log = details(withPlaces, withIds) + "\n\n" + EventLog.snapshot().joinToString("\n")
        log = LogPrivacy.withoutSecrets(log)
        if (!withPlaces) log = privacy.withoutPlaces(log)
        if (!withIds) log = privacy.withoutIds(log)
        return header() + "\n\n" + technical() + "\n\n" + log
    }
}
