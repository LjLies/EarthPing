package io.github.ljlies.earthping.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.R

/** Connection details and the diagnostic log (kept on the device only). */
class LogActivity : AppCompatActivity() {
    private val diagnostics by lazy { Diagnostics(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 2000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)
        setTitle(R.string.diagnostics)
        supportActionBar?.setDisplayHomeAsUpEnabled(!Tv.isTv(this))
        findViewById<View>(R.id.clear).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.clear_log_title)
                .setMessage(R.string.clear_log_message)
                .setPositiveButton(R.string.clear_log) { _, _ -> EventLog.clear(); refresh() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, R.id.share, Menu.NONE, R.string.share_log).apply {
            setIcon(R.drawable.ic_share)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.share) return super.onOptionsItemSelected(item)
        startActivity(Intent(this, ShareLogActivity::class.java))
        return true
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
    override fun onResume() { super.onResume(); ticker.run() }
    override fun onPause() { handler.removeCallbacks(ticker); super.onPause() }

    private fun refresh() {
        val log = EventLog.snapshot()
        findViewById<TextView>(R.id.details).text = diagnostics.details() + "\n\n" + diagnostics.header() + "\n" + diagnostics.technical()
        findViewById<TextView>(R.id.log).text = log.reversed().joinToString("\n")
        findViewById<View>(R.id.log_empty).isVisible = log.isEmpty()
        findViewById<View>(R.id.clear).isEnabled = log.isNotEmpty()
    }
}
