package io.github.ljlies.earthping.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.geo.Geo

internal class WatchControls(private val activity: Activity, existing: WatchedPlace?) {
    private val warning = activity.findViewById<android.widget.CompoundButton>(R.id.require_warning)
    val requireEarlyWarning get() = warning.isChecked
    private val radius = activity.findViewById<SeekBar>(R.id.radius)
    private val shaking = activity.findViewById<Spinner>(R.id.shaking)
    private val epicentre = activity.findViewById<Spinner>(R.id.epicentre)
    private val hint = activity.findViewById<TextView>(R.id.save_error)
    private val errorColor = MaterialColors.getColor(hint, androidx.appcompat.R.attr.colorError)
    private val sizes = listOf(0, 1, 2, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100, 150,
        200, 250, 300, 400, 500, 750, 1000, 1500, 2000)
    private var pulse: ValueAnimator? = null
    private var lastError: Int? = null
    private var lastMagnitude: Double? = null

    init {
        activity.findViewById<View>(R.id.watch_settings).visibility = View.VISIBLE
        val initial = existing?.rules ?: QuakeRules(minMmi = 3)
        warning.isChecked = existing?.requireEarlyWarning == true
        radius.max = sizes.lastIndex
        radius.progress = sizes.indexOf(existing?.radiusKm ?: 0)
        radius.keyProgressIncrement = 1
        fun setup(view: Spinner, choices: List<String>, index: Int) {
            val items = listOf(activity.getString(R.string.chip_off)) + choices
            view.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_item, items).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            view.setSelection(index)
        }
        // MMI I would wake for every earthquake, as the model floors its estimates at I.
        setup(shaking, (2..10).map { "MMI " + Geo.roman(it.toDouble()) + "+" }, initial.minMmi?.minus(1) ?: 0)
        setup(epicentre, (0..20).map { "M${it / 2.0}+" }, initial.minMagnitude?.let { (it * 2).toInt() + 1 } ?: 0)
    }

    val radiusKm get() = sizes[radius.progress]
    val state get() = listOf(radius.progress, shaking.selectedItemPosition, epicentre.selectedItemPosition, requireEarlyWarning)

    fun watch(change: () -> Unit) {
        warning.setOnCheckedChangeListener { _, _ -> change() }
        radius.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = change()
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) = change()
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
        shaking.onItemSelectedListener = listener
        epicentre.onItemSelectedListener = listener
    }

    fun read(): QuakeRules? {
        val mmi = shaking.selectedItemPosition.takeIf { it > 0 }?.plus(1)
        val magnitude = epicentre.selectedItemPosition.takeIf { it > 0 }?.let { (it - 1) / 2.0 }
        activity.findViewById<TextView>(R.id.radius_label).text =
            activity.getString(R.string.watch_radius, activity.getString(R.string.watch_km, radiusKm))
        val error = when {
            mmi == null && magnitude == null -> R.string.watch_choose_rule
            magnitude != null && radiusKm == 0 -> R.string.watch_need_radius
            else -> null
        }
        if (error != lastError) {
            hint.visibility = if (error == null) View.GONE else View.VISIBLE
            if (error != null) hint.setText(error)
            pulse?.end()
        }
        // Repeat on each invalid magnitude selection, even if the explanation is unchanged.
        if (error != null && (error != lastError || magnitude != lastMagnitude)) {
            val target = activity.findViewById<View>(
                if (error == R.string.watch_need_radius) R.id.radius_label else R.id.thresholds)
            target.post { target.requestRectangleOnScreen(Rect(0, 0, target.width, target.height)) }
            pulse?.end()
            pulse = ValueAnimator.ofArgb((errorColor and 0x00ffffff) or 0x60000000, errorColor and 0x00ffffff).apply {
                duration = 900
                addUpdateListener { target.setBackgroundColor(it.animatedValue as Int) }
                start()
            }
        }
        lastError = error
        lastMagnitude = magnitude
        return if (error == null) QuakeRules(mmi, magnitude) else null
    }
}
