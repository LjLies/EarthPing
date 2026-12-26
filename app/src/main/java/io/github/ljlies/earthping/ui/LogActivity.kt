package io.github.ljlies.earthping.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.service.ServiceStatus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Connection details and the diagnostic log (kept on the device only). */
class LogActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 2000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)
        setTitle(R.string.diagnostics)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        findViewById<TextView>(R.id.share).setOnClickListener { shareFile() }
        findViewById<TextView>(R.id.copy).setOnClickListener {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newPlainText(getString(R.string.app_name), report()))
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
        }
        findViewById<TextView>(R.id.clear).setOnClickListener { EventLog.clear(); refresh() }
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
    override fun onResume() { super.onResume(); ticker.run() }
    override fun onPause() { handler.removeCallbacks(ticker); super.onPause() }

    /** Diagnostics are always in English, whatever the app's language, to be useful in reports. */
    private val en by lazy {
        createConfigurationContext(android.content.res.Configuration(resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) })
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

    private fun details(): String {
        val s = ServiceStatus
        return listOf(
            en.getString(R.string.diag_state, s.state.name.lowercase()),
            en.getString(R.string.diag_since, ago(s.connectedSinceMs)),
            en.getString(R.string.last_traffic, ago(s.lastRxMs)),
            en.getString(R.string.messages_count, s.messages, s.reconnects),
            en.getString(R.string.identity, if (s.androidId != 0L) java.lang.Long.toHexString(s.androidId) else "—"),
            en.getString(R.string.diag_topics, s.topics.joinToString(", ").ifEmpty { "—" }),
            en.getString(R.string.diag_location, s.locationInfo ?: "—"),
        ).joinToString("\n") + (s.lastError?.let { "\n" + en.getString(R.string.last_error, it) } ?: "")
    }

    /** Device, settings and permissions: what is needed to understand a report. */
    private fun technical(): String {
        val p = io.github.ljlies.earthping.Prefs(this)
        val am = getSystemService(android.media.AudioManager::class.java)
        val nm = getSystemService(android.app.NotificationManager::class.java)
        val engine = try { android.provider.Settings.Secure.getString(contentResolver, "tts_default_synth") } catch (e: Exception) { null }
        return listOf(
            "App ${io.github.ljlies.earthping.BuildConfig.VERSION_NAME} (${io.github.ljlies.earthping.BuildConfig.VERSION_CODE})",
            "Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, ${android.os.Build.DISPLAY}",
            "Permissions: " + Perms.applicable(this).joinToString(", ") { "${it.key}=${if (it.granted(this)) "yes" else "NO"}" },
            "Settings: alerts=${p.serviceEnabled}, loud>=${p.loudMinMmi}, siren>=${p.sirenMinMmi}, notice=${p.noticeSound}, tone=${p.alarmTone}, volume=${p.alarmSound}, override=${p.overrideSilence}, " +
                "tts=${p.ttsEnabled} (${p.ttsLanguage.ifEmpty { "app" }}, engine $engine), heartbeat=${p.heartbeatMinutes} min, manual location=${p.manualLocationEnabled}",
            "Audio: ringer=${am.ringerMode}, alarm volume=${am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM)}, media volume=${am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}${if (am.isVolumeFixed) " (fixed)" else ""}, TV=${Tv.isTv(this)}, DND filter=${nm.currentInterruptionFilter}",
            "Clock offset to Google: ${p.clockOffsetMs} ms",
        ).joinToString("\n")
    }

    private fun report() = details() + "\n\n" + technical() + "\n\n" + EventLog.snapshot().joinToString("\n")

    /**
     * Shares the report as a .txt file: some apps (KDE Connect) can't cope with this much plain
     * text. The file stays in the cache for a day, since the receiving app may read it late.
     */
    private fun shareFile() {
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val now = Date()
        dir.listFiles()?.filter { it.lastModified() < now.time - 24 * 3_600_000L }?.forEach { it.delete() }
        val file = File(dir, "earthping-diagnostics-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.ROOT).format(now) + ".txt")
        file.writeText(report())
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri) // what carries the permission through the chooser
        startActivity(Intent.createChooser(send, null))
    }

    private fun refresh() {
        findViewById<TextView>(R.id.details).text = details() + "\n\n" + technical()
        findViewById<TextView>(R.id.log).text = EventLog.snapshot().reversed().joinToString("\n").ifEmpty { "—" }
    }
}
