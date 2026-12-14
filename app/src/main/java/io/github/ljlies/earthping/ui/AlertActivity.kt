package io.github.ljlies.earthping.ui

import androidx.appcompat.app.AppCompatActivity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.alert.LocalQuake

/**
 * The full-screen warning: seconds until the S-wave, and a map with the epicentre, the user,
 * Google's intensity contours, and the expanding P- and S-wave fronts.
 */
class AlertActivity : AppCompatActivity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var header: TextView
    private lateinit var countdown: TextView
    private lateinit var info: TextView
    private lateinit var countdownLabel: TextView
    private lateinit var map: QuakeMap
    private lateinit var stopBtn: Button
    private lateinit var closeBtn: Button
    private var tv = false
    private var shown: LocalQuake? = null
    private var shownAlertId: String? = null
    private var shownRevision = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlertCenter.init(this)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        tv = Tv.isTv(this)
        // A TV has its own layout, readable from across the room.
        setContentView(if (tv) R.layout.activity_alert_tv else R.layout.activity_alert)
        header = findViewById(R.id.header)
        countdown = findViewById(R.id.countdown)
        countdownLabel = findViewById(R.id.countdown_label)
        info = findViewById(R.id.info)
        map = QuakeMap(this, findViewById(R.id.map), savedInstanceState)
        stopBtn = findViewById<Button>(R.id.stop).apply { setOnClickListener { AlertCenter.silence() } }
        closeBtn = findViewById<Button>(R.id.close).apply { setOnClickListener { AlertCenter.silence(); finish() } }
        // Remote: OK at once stops the alarm.
        if (tv) stopBtn.requestFocus()
    }

    override fun onStart() { super.onStart(); map.onStart() }
    override fun onStop() { super.onStop(); map.onStop() }
    override fun onDestroy() { map.onDestroy(); super.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); map.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); map.onSaveInstanceState(outState) }

    override fun onResume() {
        super.onResume()
        map.onResume()
        AlertCenter.onAlertScreen(true)
        frame.run()
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        AlertCenter.onAlertScreen(false)
        main.removeCallbacks(frame)
    }

    private val frame = object : Runnable {
        override fun run() {
            update()
            main.postDelayed(this, 100)
        }
    }

    /** A revision changed this text: show it in a highlight colour for two seconds. */
    private fun flashIfChanged(view: android.widget.TextView, text: String, normal: Int) {
        val old = view.text?.toString()
        if (old == text) return
        view.text = text
        if (old.isNullOrEmpty()) { view.setTextColor(getColor(normal)); return }
        view.setTextColor(getColor(R.color.alert_changed))
        view.removeCallbacks(view.tag as? Runnable)
        val reset = Runnable { view.setTextColor(getColor(normal)) }
        view.tag = reset
        view.postDelayed(reset, 2000)
    }

    private fun update() {
        val q = AlertCenter.active ?: run { header.text = getString(R.string.no_active_alert); return }
        if (q !== shown || q.alert.id != shownAlertId || q.revision != shownRevision) {
            // A revision redraws the overlays without moving the user's view.
            val keepView = q === shown
            shown = q; shownAlertId = q.alert.id; shownRevision = q.revision
            map.show(q, fit = !keepView)
        }
        flashIfChanged(header, AlertCenter.localTitle(q, this), R.color.alert_text)
        val headerColor = getColor(if (q.isTest) R.color.alert_header_test else R.color.alert_header)
        header.setBackgroundColor(headerColor)
        window.statusBarColor = headerColor
        flashIfChanged(info, AlertCenter.localText(q, this), R.color.alert_text_soft)
        stopBtn.isEnabled = AlertCenter.player.isPlaying
        // Remote: once the alarm is stopped (its button disabled), keep a button selected.
        if (tv && !stopBtn.isEnabled && currentFocus?.isEnabled != true) closeBtn.requestFocus()

        val now = q.now() // Google-clock time
        val s = q.sArrivalMs
        countdownLabel.setText(if (s == null) R.string.no_countdown else R.string.strong_shaking_in)
        countdown.text = when {
            s == null -> "—"
            s > now -> getString(R.string.seconds_left, Math.ceil((s - now) / 1000.0).toInt())
            else -> getString(R.string.seconds_left, 0)
        }
        countdown.setTextColor(getColor(if (s != null && s - now < 10_000) R.color.alert_urgent else R.color.alert_text))

        val epi = q.epicenter
        val origin = q.originMs
        if (epi != null && origin != null) {
            val elapsedS = (now - origin) / 1000.0
            // Wavefront on the surface: radius where the hypocentral distance equals speed × t.
            fun radiusKm(speed: Double): Double? {
                val r = speed * elapsedS
                val d = q.quake?.depthKm ?: 10.0
                return if (r > d) kotlin.math.sqrt(r * r - d * d) else null
            }
            map.setWaves(epi, radiusKm(q.pSpeedKms)?.takeIf { it <= 2500 }, radiusKm(q.sSpeedKms)?.takeIf { it <= 2500 })
        }
    }
}
