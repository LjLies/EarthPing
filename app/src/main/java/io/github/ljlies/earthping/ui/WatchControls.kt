package io.github.ljlies.earthping.ui

import android.app.Activity
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.geo.Geo

/** A zero radius keeps a point. Zero on either rule slider disables that rule. */
internal class WatchControls(private val activity: Activity, existing: WatchedPlace?) {
    private val radius = activity.findViewById<SeekBar>(R.id.radius)
    private val shaking = activity.findViewById<SeekBar>(R.id.shaking)
    private val epicentre = activity.findViewById<SeekBar>(R.id.epicentre)
    private val sizes = listOf(0, 1, 2, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100, 150,
        200, 250, 300, 400, 500, 750, 1000, 1500, 2000)
    private val sliders = listOf(radius, shaking, epicentre)

    init {
        activity.findViewById<View>(R.id.watch_settings).visibility = View.VISIBLE
        val initial = existing?.rules ?: QuakeRules(minMmi = 3)
        radius.max = sizes.lastIndex
        radius.progress = sizes.indexOf(existing?.radiusKm ?: 0)
        // MMI I would wake for every earthquake, as the model floors its estimates at I.
        shaking.max = 9
        shaking.progress = initial.minMmi?.minus(1) ?: 0
        epicentre.max = 21
        epicentre.progress = initial.minMagnitude?.let { (it * 2).toInt() + 1 } ?: 0
        sliders.forEach { it.keyProgressIncrement = 1 }
    }

    val radiusKm get() = sizes[radius.progress]
    private val mmi get() = shaking.progress.takeIf { it > 0 }?.plus(1)
    private val magnitude get() = epicentre.progress.takeIf { it > 0 }?.let { (it - 1) / 2.0 }
    val state get() = sliders.map { it.progress }

    fun watch(change: () -> Unit) {
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = change()
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        }
        sliders.forEach { it.setOnSeekBarChangeListener(listener) }
    }

    fun read(): QuakeRules? {
        val off = activity.getString(R.string.chip_off)
        fun label(view: Int, format: Int, value: String) {
            activity.findViewById<TextView>(view).text = activity.getString(format, value)
        }
        label(R.id.radius_label, R.string.watch_radius, activity.getString(R.string.watch_km, radiusKm))
        label(R.id.shaking_label, R.string.watch_shaking, mmi?.let { "MMI " + Geo.roman(it.toDouble()) + "+" } ?: off)
        label(R.id.epicentre_label, R.string.watch_epicentre, magnitude?.let { "M$it+" } ?: off)
        val error = when {
            mmi == null && magnitude == null -> R.string.watch_choose_rule
            magnitude != null && radiusKm == 0 -> R.string.watch_need_radius
            else -> null
        }
        activity.findViewById<TextView>(R.id.rule_error).apply {
            visibility = if (error == null) View.GONE else View.VISIBLE
            if (error != null) setText(error)
        }
        return if (error == null) QuakeRules(mmi, magnitude) else null
    }
}
