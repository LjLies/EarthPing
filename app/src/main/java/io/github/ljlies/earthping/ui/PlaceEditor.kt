package io.github.ljlies.earthping.ui

import android.app.Activity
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

    private fun field(id: Int) = root.findViewById<TextInputEditText>(id)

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
        val search = field(R.id.search)
        root.findViewById<TextInputLayout>(R.id.search_layout).setEndIconOnClickListener { geocode(search.text.toString()) }
        search.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER ||
                event?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (event == null || (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)) {
                    geocode(search.text.toString())
                }
                true
            } else false
        }
    }

    private fun pickAt(lat: Double, lon: Double) {
        val name = field(R.id.name).text?.toString()?.trim().orEmpty()
        onPick(Place(name.ifEmpty { defaultName() }, lat, lon))
    }

    fun show(p: Place?, hint: String) {
        // The search box belongs to the place being edited: start each one empty.
        root.findViewById<TextView>(R.id.slot_hint).text = hint
        field(R.id.search).setText("")
        field(R.id.name).setText(p?.name ?: "")
        // Preserve the saved coordinates when changing only a name. Decimal inputs reject exponents.
        field(R.id.lat).setText(p?.lat?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty())
        field(R.id.lon).setText(p?.lon?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty())
        p?.let { map.moveTo(it.latLng, animateMs = 600) }
    }

    /** Calls [onChange] whenever the name or coordinates are edited (also by [show]). */
    fun watch(onChange: () -> Unit) {
        val w = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                searchGeneration++ // A manual edit or map pick supersedes a pending search.
                onChange()
            }
        }
        listOf(R.id.name, R.id.lat, R.id.lon).forEach { field(it).addTextChangedListener(w) }
    }

    sealed class Read {
        object Empty : Read()
        object Invalid : Read()
        data class Ok(val place: Place) : Read()
    }

    /** The place in the fields: empty when both coordinates are blank. */
    fun read(): Read {
        val name = field(R.id.name).text?.toString()?.trim().orEmpty()
        val latText = field(R.id.lat).text?.toString()?.replace(',', '.')?.trim().orEmpty()
        val lonText = field(R.id.lon).text?.toString()?.replace(',', '.')?.trim().orEmpty()
        if (latText.isEmpty() && lonText.isEmpty()) return Read.Empty
        val la = latText.toDoubleOrNull()
        val lo = lonText.toDoubleOrNull()
        if (la == null || lo == null || la !in -90.0..90.0 || lo !in -180.0..180.0) return Read.Invalid
        return Read.Ok(Place(name.ifEmpty { defaultName() }, la, lo))
    }

    private var previewRadius = 0
    private var previewPoint: LatLng? = null

    fun frame(point: LatLng) {
        if (previewRadius == 0) map.moveTo(point, 8.0)
        else {
            // Centre on the chosen longitude even when the circle crosses the date line.
            val scale = kotlin.math.cos(Math.toRadians(point.lat)).coerceAtLeast(0.01)
            map.moveTo(point, kotlin.math.log2(9000.0 * scale / previewRadius).coerceIn(1.0, 9.0))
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

    @Suppress("DEPRECATION")
    private fun geocode(q: String) {
        if (q.isBlank()) return
        val generation = ++searchGeneration
        val search = field(R.id.search)
        WindowCompat.getInsetsController(activity.window, search).hide(WindowInsetsCompat.Type.ime())
        if (!Tv.isTv(activity)) {
            // A scroll view can redirect focus straight back to the search field.
            root.findViewById<View>(R.id.editor_actions).apply {
                isFocusableInTouchMode = true
                requestFocus()
            }
        }
        if (!Geocoder.isPresent()) {
            Toast.makeText(activity, R.string.no_geocoder, Toast.LENGTH_LONG).show()
            return
        }
        val ctx = activity.applicationContext
        Thread {
            val res = try { Geocoder(ctx).getFromLocationName(q, 1) } catch (e: Exception) { null }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || generation != searchGeneration || search.text.toString() != q) return@runOnUiThread
                val a = res?.firstOrNull()
                if (a == null) {
                    Toast.makeText(activity, R.string.place_not_found, Toast.LENGTH_SHORT).show()
                } else {
                    onPick(Place(q.trim().replaceFirstChar { it.titlecase(Locale.getDefault()) }, a.latitude, a.longitude))
                    frame(LatLng(a.latitude, a.longitude))
                    if (!Tv.isTv(activity)) {
                        val scroll = root.findViewById<NestedScrollView>(R.id.editor_scroll)
                        val frame = root.findViewById<View>(R.id.map)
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
