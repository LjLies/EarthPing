package io.github.ljlies.earthping.ui

import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import io.github.ljlies.earthping.R

/**
 * A whole number chosen with Material 3's slider: androidx.preference only has the old SeekBar.
 * Saved when the finger lifts, or at each step of a remote or keyboard.
 */
class SliderPreference(context: Context, attrs: AttributeSet) : Preference(context, attrs) {
    private val from: Int
    private val to: Int
    private var value = 0

    init {
        layoutResource = R.layout.pref_slider
        isSelectable = false // The slider is what takes the focus
        context.obtainStyledAttributes(attrs, R.styleable.SliderPreference).apply {
            from = getInt(R.styleable.SliderPreference_android_valueFrom, 0)
            to = getInt(R.styleable.SliderPreference_android_valueTo, 100)
            recycle()
        }
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any = a.getInt(index, 0)

    override fun onSetInitialValue(defaultValue: Any?) {
        value = getPersistedInt(defaultValue as? Int ?: from).coerceIn(from, to)
    }

    private fun save(new: Int) {
        if (new == value || !callChangeListener(new)) return
        value = new
        persistInt(new)
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        // The library greys the title of anything that isn't tappable as a whole
        (holder.findViewById(android.R.id.title) as TextView).setTextColor(
            MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface))
        val label = holder.findViewById(R.id.slider_value) as TextView
        (holder.findViewById(R.id.slider) as Slider).apply {
            clearOnChangeListeners()
            clearOnSliderTouchListeners()
            contentDescription = title
            valueFrom = from.toFloat()
            valueTo = to.toFloat()
            value = this@SliderPreference.value.toFloat()
            label.text = value.toInt().toString()
            var touched = false
            addOnChangeListener { _, v, byUser ->
                label.text = v.toInt().toString()
                if (byUser && !touched) save(v.toInt())
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) { touched = true }
                override fun onStopTrackingTouch(slider: Slider) { touched = false; save(slider.value.toInt()) }
            })
        }
    }
}
