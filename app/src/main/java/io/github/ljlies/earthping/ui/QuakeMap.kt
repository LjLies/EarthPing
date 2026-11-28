package io.github.ljlies.earthping.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.LocalQuake
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOutlineColor
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/**
 * The alert screen's map: MapLibre drawing the offline world map that ships in the APK
 * (assets/map, see tools/map), with the intensity areas, the epicentre, the user and the moving
 * P- and S-wave fronts on top. Nothing is downloaded.
 *
 * If MapLibre can't start (its native library missing, as in unit tests), the map area stays
 * empty and everything else works.
 */
class QuakeMap(private val context: Context, container: ViewGroup, savedState: Bundle?) {
    private val view: MapView?
    private var map: MapLibreMap? = null
    private var style: Style? = null
    /** Applied once the style has loaded. */
    private var pending: (() -> Unit)? = null
    /** Points to frame once the map exists and has its size. */
    private var toFrame: List<LatLng>? = null
    private var waitingForLayout = false

    init {
        view = try {
            MapLibre.getInstance(context)
            MapView(context).also {
                container.addView(it, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                it.onCreate(savedState)
            }
        } catch (e: Throwable) {
            EventLog.log("Map unavailable: $e")
            null
        }
        view?.getMapAsync { m ->
            map = m
            // Placed before the style loads, so the first tiles read are the ones shown (not
            // the whole world at zoom 0, the default view).
            frameWhenReady()
            m.uiSettings.apply {
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                isCompassEnabled = false
                isLogoEnabled = false
            }
            m.setStyle(Style.Builder().fromUri("asset://map/style.json")) { s ->
                addQuakeLayers(s)
                style = s
                pending?.invoke()
                pending = null
            }
        }
    }

    private fun addQuakeLayers(s: Style) {
        ContextCompat.getDrawable(context, R.drawable.ic_epicenter)?.let { d ->
            val size = (36 * context.resources.displayMetrics.density).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size); d.draw(Canvas(bmp))
            s.addImage(EPICENTRE_ICON, bmp)
        }
        s.addSource(GeoJsonSource(CONTOURS))
        s.addSource(GeoJsonSource(WAVES))
        s.addSource(GeoJsonSource(EPICENTRE))
        s.addSource(GeoJsonSource(USER))
        // Intensity areas, weakest first: III yellow, IV orange, V+ red (as before)
        s.addLayer(FillLayer(CONTOURS, CONTOURS).withProperties(
            fillColor(Expression.match(Expression.get("mmi"), Expression.literal("#55FFEB3B"),
                Expression.stop(5, "#55D32F2F"), Expression.stop(4, "#55FF9800"))),
            fillOutlineColor(Expression.match(Expression.get("mmi"), Expression.literal("#FFFFEB3B"),
                Expression.stop(5, "#FFD32F2F"), Expression.stop(4, "#FFFF9800"))),
        ))
        s.addLayer(LineLayer(WAVES, WAVES).withProperties(
            lineWidth(3f),
            lineColor(Expression.match(Expression.get("wave"), Expression.literal("#E53935"),
                Expression.stop("p", "#42A5F5"))),
        ))
        s.addLayer(CircleLayer(USER, USER).withProperties(
            circleRadius(8f), circleColor("#1E88E5"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f),
        ))
        s.addLayer(SymbolLayer(EPICENTRE, EPICENTRE).withProperties(
            iconImage(EPICENTRE_ICON), iconAllowOverlap(true), iconIgnorePlacement(true),
        ))
    }

    private fun pt(l: LatLng) = Point.fromLngLat(l.lon, l.lat)
    private fun ring(points: List<LatLng>) = (points + points.first()).map { pt(it) }

    /** Contours, epicentre and user for [q]; [fit] frames the user and the epicentre. */
    fun show(q: LocalQuake, fit: Boolean) {
        val apply = {
            val s = style!!
            val features = q.alert.contours.sortedBy { it.mmi }.flatMap { c ->
                (c.rings + c.circles.map { Geo.circle(it.center, it.radiusM / 1000.0) }).map { r ->
                    Feature.fromGeometry(Polygon.fromLngLats(listOf(ring(r)))).also { it.addNumberProperty("mmi", c.mmi) }
                }
            }
            s.getSourceAs<GeoJsonSource>(CONTOURS)?.setGeoJson(FeatureCollection.fromFeatures(features))
            s.getSourceAs<GeoJsonSource>(USER)?.setGeoJson(Feature.fromGeometry(pt(q.user)))
            val epi = q.epicenter
            s.getSourceAs<GeoJsonSource>(EPICENTRE)?.setGeoJson(
                FeatureCollection.fromFeatures(listOfNotNull(epi?.let { Feature.fromGeometry(pt(it)) })))
        }
        if (fit) { toFrame = listOfNotNull(q.user, q.epicenter); frameWhenReady() }
        if (style != null) apply() else pending = apply
    }

    private fun frameWhenReady() {
        val v = view ?: return
        if (map == null || toFrame == null || waitingForLayout) return
        if (v.width > 0 && v.height > 0) { toFrame?.let { frame(it) }; toFrame = null; return }
        waitingForLayout = true
        v.addOnLayoutChangeListener(object : android.view.View.OnLayoutChangeListener {
            override fun onLayoutChange(lv: android.view.View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                lv.removeOnLayoutChangeListener(this)
                waitingForLayout = false
                frameWhenReady()
            }
        })
    }

    private fun frame(points: List<LatLng>) {
        val m = map ?: return
        val v = view ?: return
        if (points.size < 2 || v.width < 120 || v.height < 120) {
            m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder()
                .target(org.maplibre.android.geometry.LatLng(points.first().lat, points.first().lon)).zoom(7.0).build()))
            return
        }
        val bounds = LatLngBounds.Builder().apply {
            points.forEach { include(org.maplibre.android.geometry.LatLng(it.lat, it.lon)) }
        }.build()
        val pad = minOf(v.width, v.height) / 5
        m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad))
    }

    /** Wave fronts as circles of these radii (km) around [epicentre]; null hides one. */
    fun setWaves(epicentre: LatLng, pKm: Double?, sKm: Double?) {
        val s = style ?: return
        val features = listOfNotNull(
            pKm?.let { wave(epicentre, it, "p") },
            sKm?.let { wave(epicentre, it, "s") },
        )
        s.getSourceAs<GeoJsonSource>(WAVES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun wave(epicentre: LatLng, km: Double, kind: String) =
        Feature.fromGeometry(LineString.fromLngLats(ring(Geo.circle(epicentre, km, 90)))).also { it.addStringProperty("wave", kind) }

    fun onStart() = view?.onStart()
    fun onResume() = view?.onResume()
    fun onPause() = view?.onPause()
    fun onStop() = view?.onStop()
    fun onLowMemory() = view?.onLowMemory()
    fun onDestroy() = view?.onDestroy()
    fun onSaveInstanceState(out: Bundle) = view?.onSaveInstanceState(out)

    private companion object {
        const val CONTOURS = "quake-contours"
        const val WAVES = "quake-waves"
        const val EPICENTRE = "quake-epicentre"
        const val USER = "quake-user"
        const val EPICENTRE_ICON = "quake-epicentre-icon"
    }
}
