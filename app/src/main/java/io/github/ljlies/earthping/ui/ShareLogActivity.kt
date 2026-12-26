package io.github.ljlies.earthping.ui

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CompoundButton
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shares the diagnostics, as a file or as text, with the private data the user turns on. The
 * screen is the same in all of LjL's apps: "Sharing logs" in LjL-Droid's docs/app-guidelines.md.
 */
class ShareLogActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_share_log)
        setTitle(R.string.share_log_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(!Tv.isTv(this))
        val prefs = Prefs(this)
        row(R.id.with_places, R.string.share_log_places, R.string.share_log_places_summary, prefs.shareLogPlaces) { prefs.shareLogPlaces = it }
        row(R.id.with_ids, R.string.share_log_ids, R.string.share_log_ids_summary, prefs.shareLogIds) { prefs.shareLogIds = it }
        fun report() = Diagnostics(this).report(prefs.shareLogPlaces, prefs.shareLogIds)
        findViewById<View>(R.id.as_file).setOnClickListener { shareFile(report()) }
        findViewById<View>(R.id.as_text).setOnClickListener {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report()), null))
        }
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    /** A list item with a switch: the whole row changes it, and screen readers take it as the switch. */
    private fun row(id: Int, headline: Int, supporting: Int, on: Boolean, save: (Boolean) -> Unit) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.headline).setText(headline)
        row.findViewById<TextView>(R.id.supporting).setText(supporting)
        val switch = row.findViewById<CompoundButton>(R.id.row_switch)
        switch.isSaveEnabled = false // both rows have the same IDs; the choice is in the settings
        switch.isChecked = on
        row.setOnClickListener { switch.toggle(); save(switch.isChecked) }
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                info.isChecked = switch.isChecked
            }
        }
    }

    /**
     * Shares the report as a .txt file: some apps (KDE Connect) can't cope with this much plain
     * text. The file stays in the cache for a day, since the receiving app may read it late.
     */
    private fun shareFile(text: String) {
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val now = Date()
        dir.listFiles()?.filter { it.lastModified() < now.time - 24 * 3_600_000L }?.forEach { it.delete() }
        val file = File(dir, "earthping-diagnostics-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.ROOT).format(now) + ".txt")
        file.writeText(text)
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri) // what carries the permission through the chooser
        startActivity(Intent.createChooser(send, null))
    }
}
