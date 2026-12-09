package io.github.ljlies.earthping.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.geo.LatLng
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Point

/**
 * A MapLibre map of the offline world map that ships in the APK (assets/map, see tools/map),
 * added to [container]. Nothing is downloaded. The screens that use it add their own sources and
 * layers once the style has loaded ([withStyle]).
 *
 * If MapLibre can't start (its native library missing, as in unit tests), the map area stays
 * empty and everything else works.
 */
class OfflineMap(
    private val context: Context,
    container: ViewGroup,
    savedState: Bundle?,
    /** Draw into a TextureView, which scrolls cleanly inside a scrolling page (a bit slower). */
    inScrollingPage: Boolean = false,
) {
    val view: MapView?
    var map: MapLibreMap? = null
        private set
    private var style: Style? = null
    private val styleWaiters = ArrayList<(Style) -> Unit>()
    private val mapWaiters = ArrayList<(MapLibreMap) -> Unit>()

    init {
        view = try {
            if (!supported(context)) throw UnsupportedOperationException("needs OpenGL ES 3.0")
            MapLibre.getInstance(context)
            MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(inScrollingPage)).also {
                container.addView(it, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                it.onCreate(savedState)
            }
        } catch (e: Throwable) {
            EventLog.log("Map unavailable: $e")
            null
        }
        view?.getMapAsync { m ->
            map = m
            m.uiSettings.apply {
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                isCompassEnabled = false
                isLogoEnabled = false
            }
            m.setMinZoomPreference(1.0)
            // The map has detail up to zoom 7; closer than this it is only magnified.
            m.setMaxZoomPreference(12.0)
            // Camera moves asked for now come before the style, so the first tiles read are the
            // ones shown, not the default view of the whole world.
            mapWaiters.toList().also { mapWaiters.clear() }.forEach { it(m) }
            m.setStyle(Style.Builder().fromUri("asset://map/style.json")) { s ->
                style = s
                styleWaiters.toList().also { styleWaiters.clear() }.forEach { it(s) }
            }
        }
    }

    /** Runs [block] once the style has loaded (now, if it has). */
    fun withStyle(block: (Style) -> Unit) {
        val s = style
        if (s != null) block(s) else if (view != null) styleWaiters += block
    }

    /** Runs [block] once the map exists and the view has its size. */
    fun withMap(block: (MapLibreMap) -> Unit) {
        val v = view ?: return
        val m = map
        if (m == null) { mapWaiters += { withMap(block) }; return }
        if (v.width > 0 && v.height > 0) { block(m); return }
        v.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(lv: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (lv.width == 0 || lv.height == 0) return
                lv.removeOnLayoutChangeListener(this)
                block(m)
            }
        })
    }

    fun move(update: (MapLibreMap, View) -> CameraUpdate, animateMs: Int = 0) = withMap { m ->
        val u = update(m, view!!)
        if (animateMs > 0) m.animateCamera(u, animateMs) else m.moveCamera(u)
    }

    /** Centres on [at], at [zoom] or the current zoom. */
    fun moveTo(at: LatLng, zoom: Double? = null, animateMs: Int = 0) = move({ m, _ ->
        CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(ll(at)).zoom(zoom ?: m.cameraPosition.zoom).build())
    }, animateMs)

    /** Shows all [points] with a margin of [padFraction] of the view's smaller side; one point at [singleZoom]. */
    fun fit(points: List<LatLng>, padFraction: Double = 0.2, singleZoom: Double = 7.0) {
        when {
            points.isEmpty() -> return
            points.size == 1 -> moveTo(points[0], singleZoom)
            else -> move({ _, v ->
                val bounds = LatLngBounds.Builder().apply { points.forEach { include(ll(it)) } }.build()
                CameraUpdateFactory.newLatLngBounds(bounds, (minOf(v.width, v.height) * padFraction).toInt())
            })
        }
    }

    /** Adds a drawable resource as an icon of [sizeDp] for symbol layers. */
    fun addIcon(s: Style, name: String, drawable: Int, sizeDp: Int) {
        val d = ContextCompat.getDrawable(context, drawable) ?: return
        val px = (sizeDp * context.resources.displayMetrics.density).toInt()
        addIcon(s, name, d, px, px)
    }

    /** Adds [d], drawn at [width] × [height] px, as an icon for symbol layers (replacing one of the same name). */
    fun addIcon(s: Style, name: String, d: Drawable, width: Int, height: Int) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, width, height); d.draw(Canvas(bmp))
        s.addImage(name, bmp)
    }

    fun onStart() = view?.onStart()
    fun onResume() = view?.onResume()
    fun onPause() = view?.onPause()
    fun onStop() = view?.onStop()
    fun onLowMemory() = view?.onLowMemory()
    fun onDestroy() = view?.onDestroy()
    fun onSaveInstanceState(out: Bundle) = view?.onSaveInstanceState(out)

    companion object {
        /**
         * MapLibre draws with OpenGL ES 3.0. Older devices (e.g. the 2012 Nexus 7) only have 2.0,
         * and the map would crash the app there, so it's left out instead.
         */
        fun supported(context: Context): Boolean {
            val info = context.getSystemService(android.app.ActivityManager::class.java)?.deviceConfigurationInfo
            return (info?.reqGlEsVersion ?: 0) >= 0x30000
        }

        fun ll(l: LatLng) = org.maplibre.android.geometry.LatLng(l.lat, l.lon)
        fun pt(l: LatLng): Point = Point.fromLngLat(l.lon, l.lat)
    }
}
