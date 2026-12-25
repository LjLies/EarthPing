package io.github.ljlies.earthping.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Rect
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Filter
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.alert.QuakeRules
import io.github.ljlies.earthping.geo.Geo

internal class WatchControls(private val activity: Activity, existing: WatchedPlace?) {
    private val warning = activity.findViewById<android.widget.CompoundButton>(R.id.require_warning)
    val requireEarlyWarning get() = warning.isChecked
    private val radius = activity.findViewById<Slider>(R.id.radius)
    private val shaking = Choice(activity.findViewById(R.id.shaking), R.string.watch_shaking)
    private val epicentre = Choice(activity.findViewById(R.id.epicentre), R.string.watch_epicentre)
    private val hint = activity.findViewById<TextView>(R.id.save_error)
    private val hintColors = hint.textColors
    private val errorColor = MaterialColors.getColor(hint, androidx.appcompat.R.attr.colorError)
    private val sizes = listOf(0, 1, 2, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100, 150,
        200, 250, 300, 400, 500, 750, 1000, 1500, 2000)
    private var pulse: ValueAnimator? = null
    private var lastError: Int? = null
    private var lastMagnitude: Double? = null

    init {
        for (id in listOf(R.id.watch_settings, R.id.editor_actions, R.id.rule_messages))
            activity.findViewById<View>(id).visibility = View.VISIBLE
        val initial = existing?.rules ?: QuakeRules(minMmi = 3)
        warning.isChecked = existing?.requireEarlyWarning == true
        radius.valueFrom = 0f
        radius.valueTo = sizes.lastIndex.toFloat()
        radius.value = sizes.indexOf(existing?.radiusKm ?: 0).coerceAtLeast(0).toFloat()
        // The steps aren't even: screen readers should hear the distance, not the step
        radius.setLabelFormatter { activity.getString(R.string.watch_km, sizes[it.toInt()]) }
        // MMI I would wake for every earthquake, as the model floors its estimates at I.
        shaking.setup((2..10).map { "MMI " + Geo.roman(it.toDouble()) + "+" }, initial.minMmi?.minus(1) ?: 0)
        epicentre.setup((0..20).map { "M${it / 2.0}+" }, initial.minMagnitude?.let { (it * 2).toInt() + 1 } ?: 0)
    }

    /** A drop-down with a fixed list, "Off" first. */
    private inner class Choice(val view: AutoCompleteTextView, private val title: Int) {
        private var items = emptyList<String>()
        // From the text, which Android restores by itself after a rotation
        val index get() = items.indexOf(view.text.toString()).coerceAtLeast(0)

        fun setup(choices: List<String>, selected: Int) {
            items = listOf(activity.getString(R.string.chip_off)) + choices
            view.setAdapter(object : ArrayAdapter<String>(activity,
                com.google.android.material.R.layout.m3_auto_complete_simple_item, items) {
                // Always the whole list, whatever is chosen now
                override fun getFilter() = object : Filter() {
                    override fun performFiltering(text: CharSequence?) =
                        FilterResults().apply { values = items; count = items.size }
                    override fun publishResults(text: CharSequence?, results: FilterResults?) = notifyDataSetChanged()
                }
            })
            view.setText(items[selected], false)
            // The text field around it opens the list on touch only, so a remote gets a dialog
            if (Tv.isTv(activity)) view.setOnClickListener {
                MaterialAlertDialogBuilder(activity).setTitle(title)
                    .setSingleChoiceItems(items.toTypedArray(), index) { dialog, i ->
                        view.setText(items[i], false)
                        dialog.dismiss()
                    }.show()
            }
        }
    }

    val radiusKm get() = sizes[radius.value.toInt()]
    val state get() = listOf(radiusKm, shaking.index, epicentre.index, requireEarlyWarning)

    fun watch(change: () -> Unit) {
        warning.setOnCheckedChangeListener { _, _ -> change() }
        radius.addOnChangeListener { _, _, _ -> change() }
        shaking.view.doAfterTextChanged { change() }
        epicentre.view.doAfterTextChanged { change() }
    }

    fun read(): QuakeRules? {
        val mmi = shaking.index.takeIf { it > 0 }?.plus(1)
        val magnitude = epicentre.index.takeIf { it > 0 }?.let { (it - 1) / 2.0 }
        activity.findViewById<TextView>(R.id.radius_label).text =
            activity.getString(R.string.watch_radius, activity.getString(R.string.watch_km, radiusKm))
        val error = when {
            mmi == null && magnitude == null -> R.string.watch_choose_rule
            magnitude != null && radiusKm == 0 -> R.string.watch_need_radius
            else -> null
        }
        if (error != lastError) {
            hint.setText(error ?: R.string.feed_rule_hint)
            hint.setTextColor(if (error == null) hintColors else ColorStateList.valueOf(errorColor))
            pulse?.end()
        }
        // Repeat on each invalid magnitude selection, even if the explanation is unchanged.
        if (error != null && (error != lastError || magnitude != lastMagnitude)) {
            val target = activity.findViewById<View>(
                if (error == R.string.watch_need_radius) R.id.radius_label else R.id.thresholds)
            // Not when the radius itself went to zero: the slider would slip from under the finger
            if (magnitude != lastMagnitude)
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
