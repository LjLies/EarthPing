package io.github.ljlies.earthping.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.Notifications
import io.github.ljlies.earthping.service.ListenerService

/**
 * First-run onboarding and permission review: explains each permission, shows whether it is
 * granted and opens the right system screen. Required items must be granted to continue.
 */
class OnboardingActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_REVIEW = "review"
    }

    private lateinit var prefs: Prefs
    private val review get() = intent.getBooleanExtra(EXTRA_REVIEW, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.activity_onboarding)
        setTitle(if (review) R.string.permissions else R.string.welcome_short)
        if (review) supportActionBar?.setDisplayHomeAsUpEnabled(true)
        findViewById<View>(R.id.intro).visibility = if (review) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.continue_btn).setOnClickListener { finishOnboarding() }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onResume() {
        super.onResume()
        // Creates the warning channel as soon as DND access is granted, so it can override DND.
        Notifications.ensureChannels(this)
        render()
        main.postDelayed(recheck, 2000)
    }

    override fun onPause() {
        main.removeCallbacks(recheck)
        super.onPause()
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** What [render] last showed: which items were granted. */
    private var shownStates: List<Boolean> = emptyList()

    private fun states() = Perms.applicable(this).map { it.granted(this) }

    /**
     * A permission granted from a computer (adb, as on a TV) sends the app no notice: look again
     * every couple of seconds, and redraw only when something changed (redrawing would move the
     * remote's selection).
     */
    private val recheck = object : Runnable {
        override fun run() {
            if (states() != shownStates) {
                Notifications.ensureChannels(this@OnboardingActivity)
                render()
                ListenerService.refresh(this@OnboardingActivity)
            }
            main.postDelayed(this, 2000)
        }
    }

    private fun render() {
        shownStates = states()
        val rows = findViewById<LinearLayout>(R.id.permissions)
        rows.removeAllViews()
        for (item in Perms.applicable(this)) {
            val ok = item.granted(this)
            val v = layoutInflater.inflate(R.layout.permission_row, rows, false)
            v.findViewById<TextView>(R.id.permission_title).setText(item.title)
            v.findViewById<TextView>(R.id.permission_why).setText(item.whyText(this@OnboardingActivity))
            val (label, bg, fg) = when {
                ok -> Triple(R.string.perm_ok, R.color.chip_ok_bg, R.color.chip_ok_fg)
                item.isRequired(this@OnboardingActivity) -> Triple(R.string.perm_required, R.color.chip_error_bg, R.color.chip_error_fg)
                else -> Triple(R.string.perm_recommended, R.color.chip_warn_bg, R.color.chip_warn_fg)
            }
            v.findViewById<TextView>(R.id.permission_status).apply {
                setText(label)
                backgroundTintList = ColorStateList.valueOf(getColor(bg))
                setTextColor(getColor(fg))
            }
            v.findViewById<Button>(R.id.permission_button).apply {
                // Allowed: no button, and the text takes the whole width.
                visibility = if (ok) View.GONE else View.VISIBLE
                setOnClickListener { item.request(this@OnboardingActivity) }
            }
            rows.addView(v)
        }
        val missing = Perms.missingRequired(this)
        findViewById<Button>(R.id.continue_btn).apply {
            isEnabled = missing.isEmpty()
            setText(if (missing.isEmpty()) (if (review) R.string.done else R.string.continue_btn) else R.string.grant_required_first)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
        ListenerService.refresh(this)
    }

    private fun finishOnboarding() {
        if (!prefs.onboardingDone) {
            // Alerts come on at the end of the first onboarding, after the notice.
            Disclaimer.ensure(this, { completeOnboarding(alerts = true) }, { completeOnboarding(alerts = false) })
        } else {
            completeOnboarding(alerts = false)
        }
    }

    private fun completeOnboarding(alerts: Boolean) {
        val first = !prefs.onboardingDone
        prefs.onboardingDone = true
        Notifications.ensureChannels(this)
        if (first) prefs.serviceEnabled = alerts
        if (prefs.serviceEnabled) {
            ListenerService.start(this, "onboarding")
            ListenerService.refresh(this)
        }
        if (first) startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
