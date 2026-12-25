package io.github.ljlies.earthping.ui

import android.app.Activity
import android.content.DialogInterface
import android.location.Geocoder
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.OfflineMap.Companion.pt
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.Property
import org.maplibre.geojson.LineString
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import java.util.Locale

/**
 * The place editor shared by Places and "My location": search (geocoding), name, coordinates
 * and a map where a long press (on a TV: the remote, see [MapRemote]) sets the place. [onPick] receives a place found by search or
 * long press; the caller decides what to do with it (usually [show] it).
 */
class PlaceEditor(
    private val activity: Activity,
    private val root: View,
    private val defaultName: () -> String,
    private val onPick: (Place) -> Unit,
) {
    val map = OfflineMap(activity, root.findViewById(R.id.map), null, inScrollingPage = true)

    private var searchGeneration = 0

    private val name = root.findViewById<TextInputEditText>(R.id.name)
    private val layout = root.findViewById<TextInputLayout>(R.id.search_layout)
    private val coordinates = root.findViewById<TextView>(R.id.coordinates)
    /** The place last shown, with the name it had then. */
    private var placed: Place? = null
    /** [placed] while a search is running: it comes back unless the search finds another. */
    private var beforeSearch: Place? = null
    private val point get() = placed?.latLng
    val state get() = name.text.toString() to (placed ?: beforeSearch)?.latLng

    init {
        map.moveTo(LatLng(20.0, 0.0), 1.5)
        // Let the map take gestures instead of the scroll view
        map.view?.setOnTouchListener { v, e ->
            v.parent.requestDisallowInterceptTouchEvent(e.action != MotionEvent.ACTION_UP && e.action != MotionEvent.ACTION_CANCEL)
            false
        }
        map.withMap { m ->
            m.addOnMapLongClickListener { p ->
                pickAt(p.latitude, p.longitude)
                true
            }
        }
        // TV: no long press; the remote moves the map and OK puts the place at the cross. (The
        // hints that speak of long presses have TV versions in values-*-television.)
        MapRemote.attach(map, root.findViewById(R.id.map)) { pickAt(it.lat, it.lon) }
        map.withStyle { s ->
            map.addIcon(s, MARKER_ICON, R.drawable.ic_marker_place, 36)
            s.addSource(GeoJsonSource(BOUNDARY))
            s.addLayer(LineLayer(BOUNDARY, BOUNDARY).withProperties(lineColor("#1556B0"), lineWidth(3f)))
            s.addSource(GeoJsonSource(MARKERS))
            s.addLayer(SymbolLayer(MARKERS, MARKERS).withProperties(
                iconImage(MARKER_ICON), iconAnchor(Property.ICON_ANCHOR_BOTTOM), iconAllowOverlap(true), iconIgnorePlacement(true)))
        }
        coordinates.setOnClickListener { editCoordinates() }
        layout.setEndIconOnClickListener { geocode(name.text.toString()) }
        name.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER ||
                event?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (event == null || (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)) {
                    if (point == null) geocode(name.text.toString()) else hideKeyboard()
                }
                true
            } else false
        }
    }

    private fun pickAt(lat: Double, lon: Double) {
        onPick(Place(draftName(), lat, lon))
    }

    private fun draftName() = name.text.toString().trim().ifEmpty { defaultName() }

    fun show(p: Place?, text: String = p?.name.orEmpty()) {
        showPlaced(p)
        name.setText(text)
        p?.let { map.moveTo(it.latLng, animateMs = 600) }
    }

    /** Everything but the text in the name field. */
    private fun showPlaced(p: Place?) {
        placed = p
        beforeSearch = null
        layout.hint = activity.getString(if (p == null) R.string.search_place else R.string.place_name)
        name.imeOptions = if (p == null) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_DONE
        coordinates.text = if (p == null) {
            activity.getString(R.string.latitude) + " / " + activity.getString(R.string.longitude)
        } else String.format(Locale.US, "%.5f, %.5f", p.lat, p.lon)
    }

    private fun editCoordinates() {
        hideKeyboard()
        val content = activity.layoutInflater.inflate(R.layout.dialog_coordinates, null)
        fun input(id: Int, value: Double?) = content.findViewById<TextInputEditText>(id).apply {
            setText(value?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty())
        }
        val lat = input(R.id.lat, point?.lat)
        val lon = input(R.id.lon, point?.lon)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            fun parse(field: TextInputEditText, limit: Double): Double? {
                val value = field.text.toString().trim().replace(',', '.').toDoubleOrNull()
                if (value != null && value in -limit..limit) return value
                field.error = activity.getString(R.string.invalid_coords)
                field.requestFocus()
                return null
            }
            val y = parse(lat, 90.0) ?: return@setOnClickListener
            val x = parse(lon, 180.0) ?: return@setOnClickListener
            pickAt(y, x)
            frame(LatLng(y, x))
            dialog.dismiss()
        }
    }

    /** Calls [onChange] whenever the name or coordinates are edited (also by [show]). */
    fun watch(onChange: () -> Unit) {
        val w = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                searchGeneration++ // A manual edit or map pick supersedes a pending search.
                beforeSearch?.let(::showPlaced)
                onChange()
            }
        }
        name.addTextChangedListener(w)
    }

    fun read(): Place? = point?.let { Place(draftName(), it.lat, it.lon) }

    private var previewRadius = 0
    private var previewPoint: LatLng? = null

    fun frame(point: LatLng) {
        if (previewRadius == 0) map.moveTo(point, 8.0)
        else {
            // Centre on the chosen longitude even when the circle crosses the date line.
            val scale = kotlin.math.cos(Math.toRadians(point.lat)).coerceAtLeast(0.01)
            map.moveTo(point, kotlin.math.log2(6500.0 * scale / previewRadius).coerceIn(1.0, 9.0))
        }
    }

    fun preview(place: Place?, radiusKm: Int) {
        val point = place?.latLng
        if (previewPoint == point && previewRadius == radiusKm) return
        val resize = previewRadius != radiusKm
        previewRadius = radiusKm
        previewPoint = point
        if (resize && point != null) frame(point)
        map.withStyle { style ->
            val markers = listOfNotNull(point?.let { Feature.fromGeometry(pt(it)) })
            style.getSourceAs<GeoJsonSource>(MARKERS)?.setGeoJson(FeatureCollection.fromFeatures(markers))
            val lines = mutableListOf<Feature>()
            if (point != null && radiusKm > 0) {
                val ring = Geo.circle(point, radiusKm.toDouble(), 144)
                // Never draw a segment across the entire map at the antimeridian.
                var start = 0
                val closed = ring + ring.first()
                for (i in 1..closed.size) {
                    if (i == closed.size || kotlin.math.abs(closed[i].lon - closed[i - 1].lon) > 180) {
                        if (i - start > 1) lines += Feature.fromGeometry(
                            LineString.fromLngLats(closed.subList(start, i).map { pt(it) }))
                        start = i
                    }
                }
            }
            style.getSourceAs<GeoJsonSource>(BOUNDARY)?.setGeoJson(FeatureCollection.fromFeatures(lines))
        }
    }

    private fun hideKeyboard() {
        WindowCompat.getInsetsController(activity.window, name).hide(WindowInsetsCompat.Type.ime())
        if (!Tv.isTv(activity)) {
            // A scroll view can redirect focus straight back to the search field.
            root.findViewById<View>(R.id.editor).apply {
                isFocusableInTouchMode = true
                requestFocus()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun geocode(q: String) {
        hideKeyboard()
        if (q.isBlank()) return
        if (!Geocoder.isPresent()) {
            Toast.makeText(activity, R.string.no_geocoder, Toast.LENGTH_LONG).show()
            return
        }
        // A new query must not be saved with the previous point while the lookup is pending. If it
        // finds nothing, the place comes back as it was.
        placed?.let {
            show(null, q)
            beforeSearch = it
        }
        val generation = ++searchGeneration
        val ctx = activity.applicationContext
        Thread {
            val res = try { Geocoder(ctx).getFromLocationName(q, 1) } catch (e: Exception) { null }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || generation != searchGeneration || name.text.toString() != q) return@runOnUiThread
                val a = res?.firstOrNull()
                if (a == null) {
                    beforeSearch?.let { show(it) }
                    Toast.makeText(activity, R.string.place_not_found, Toast.LENGTH_SHORT).show()
                } else {
                    onPick(Place(q.trim().replaceFirstChar { it.titlecase(Locale.getDefault()) }, a.latitude, a.longitude))
                    frame(LatLng(a.latitude, a.longitude))
                    if (!Tv.isTv(activity)) {
                        val scroll = root.findViewById<NestedScrollView>(R.id.editor_scroll)
                        val frame = root.findViewById<View>(R.id.map_section)
                        scroll.post {
                            val rect = android.graphics.Rect()
                            frame.getDrawingRect(rect)
                            scroll.offsetDescendantRectToMyCoords(frame, rect)
                            scroll.smoothScrollTo(0, (rect.bottom - scroll.height).coerceIn(0, rect.top))
                        }
                    }
                }
            }
        }.start()
    }

    fun onStart() = map.onStart()
    fun onResume() = map.onResume()
    fun onPause() = map.onPause()
    fun onStop() = map.onStop()
    fun onDestroy() = map.onDestroy()
    fun onLowMemory() = map.onLowMemory()

    private companion object {
        const val BOUNDARY = "watch-boundary"
        const val MARKERS = "place-markers"
        const val MARKER_ICON = "place-marker-icon"
    }
}
