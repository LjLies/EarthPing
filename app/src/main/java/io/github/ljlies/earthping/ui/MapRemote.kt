package io.github.ljlies.earthping.ui

import android.graphics.PointF
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.geo.LatLng
import org.maplibre.android.camera.CameraUpdateFactory

/**
 * Moving a map with a TV remote. The map can be selected like a button; OK then lets the arrows
 * move it, with a cross in the middle. In a place editor ([onPick] set) a second OK puts the place
 * at the cross; Back, or OK on a map that is only looked at, gives the arrows back to moving
 * between controls. Zoom buttons sit in a corner, and channel, page or +/- keys zoom as well.
 *
 * Only used on TVs ([Tv.isTv]); on phones and tablets maps stay touch-only, as before.
 */
class MapRemote(
    private val map: OfflineMap,
    private val container: FrameLayout,
    private val onPick: ((LatLng) -> Unit)?,
) {
    private val ctx = container.context
    private var panning = false
    private val cross = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_crosshair)
        visibility = View.GONE
        isFocusable = false
    }
    private val hint = TextView(ctx).apply {
        setBackgroundResource(R.drawable.legend_background)
        setTextColor(0xFFFFFFFF.toInt())
        textSize = 16f
        val p = Tv.dp(ctx, 8f)
        setPadding(p + p / 2, p, p + p / 2, p)
        visibility = View.GONE
        isFocusable = false
    }

    init {
        map.view?.isFocusable = false
        map.view?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val size = Tv.dp(ctx, 40f)
        container.addView(cross, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        container.addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = Tv.dp(ctx, 12f) })
        val zoom = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        zoom.addView(zoomButton("+", R.string.zoom_in, 1.0))
        zoom.addView(zoomButton("−", R.string.zoom_out, -1.0))
        container.addView(zoom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END).apply { val m = Tv.dp(ctx, 8f); setMargins(m, m, m, m) })

        container.isFocusable = true
        container.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        container.contentDescription = ctx.getString(R.string.map_remote_idle)
        container.setOnFocusChangeListener { _, has ->
            if (!has) setPanning(false)
            showHint(has)
        }
        container.setOnKeyListener { _, code, e -> onKey(code, e) }
    }

    private fun zoomButton(label: String, description: Int, by: Double) =
        MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label
            textSize = 22f
            contentDescription = ctx.getString(description)
            minWidth = 0; minimumWidth = 0
            val s = Tv.dp(ctx, 52f)
            layoutParams = LinearLayout.LayoutParams(s, s)
            setPadding(0, 0, 0, 0)
            setBackgroundColor(ctx.getColor(R.color.surface))
            setOnClickListener { zoom(by) }
        }

    private fun zoom(by: Double) = map.withMap { it.animateCamera(CameraUpdateFactory.zoomBy(by), 250) }

    private fun pan(dx: Float, dy: Float) = map.withMap { m ->
        val v = map.view ?: return@withMap
        val target = m.projection.fromScreenLocation(PointF(v.width / 2f + dx * v.width, v.height / 2f + dy * v.height))
        m.animateCamera(CameraUpdateFactory.newLatLng(target), 150)
    }

    private fun center(): LatLng? {
        val t = map.map?.cameraPosition?.target ?: return null
        return LatLng(t.latitude, t.longitude)
    }

    private fun setPanning(on: Boolean) {
        panning = on
        cross.visibility = if (on) View.VISIBLE else View.GONE
        showHint(container.hasFocus())
    }

    private fun showHint(focused: Boolean) {
        hint.visibility = if (focused && container.isFocused) View.VISIBLE else View.GONE
        hint.setText(when {
            !panning -> R.string.map_remote_idle
            onPick != null -> R.string.map_remote_pick
            else -> R.string.map_remote_view
        })
    }

    private fun onKey(code: Int, e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        when (code) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD,
            KeyEvent.KEYCODE_ZOOM_IN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) zoom(1.0); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT,
            KeyEvent.KEYCODE_ZOOM_OUT, KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) zoom(-1.0); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (e.action != KeyEvent.ACTION_UP) return true
                if (!panning) setPanning(true)
                else {
                    val at = center()
                    if (onPick != null && at != null) onPick.invoke(at)
                    setPanning(false)
                }
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                if (!panning) return false
                if (e.action == KeyEvent.ACTION_UP) setPanning(false)
                return true
            }
        }
        if (!panning) return false
        val step = 0.2f
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) pan(-step, 0f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) pan(step, 0f)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) pan(0f, -step)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) pan(0f, step)
            else -> return false
        }
        return true
    }

    companion object {
        /** Adds remote control to [map] on TVs; does nothing elsewhere. */
        fun attach(map: OfflineMap, container: FrameLayout, onPick: ((LatLng) -> Unit)? = null): MapRemote? =
            if (map.view != null && Tv.isTv(container.context)) MapRemote(map, container, onPick) else null
    }
}
