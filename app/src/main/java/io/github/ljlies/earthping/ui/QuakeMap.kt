package io.github.ljlies.earthping.ui

import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.LocalQuake
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.OfflineMap.Companion.pt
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
import org.maplibre.geojson.Polygon

/**
 * The alert screen's map: the offline map with the intensity areas, the epicentre, the user and
 * the moving P- and S-wave fronts on top.
 */
class QuakeMap(context: Context, container: ViewGroup, savedState: Bundle?) {
    private val base = OfflineMap(context, container, savedState)

    init {
        base.withStyle { s -> addQuakeLayers(s) }
    }

    private fun addQuakeLayers(s: Style) {
        base.addIcon(s, EPICENTRE_ICON, R.drawable.ic_epicenter, 36)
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

    private fun ring(points: List<LatLng>) = (points + points.first()).map { pt(it) }

    /** Contours, epicentre and user for [q]; [fit] frames the user and the epicentre. */
    fun show(q: LocalQuake, fit: Boolean) {
        // Framed before the style loads, so the first tiles read are the ones shown.
        if (fit) base.fit(listOfNotNull(q.user, q.epicenter))
        base.withStyle { s ->
            val features = q.alert.contours.sortedBy { it.mmi }.flatMap { c ->
                (c.rings + c.circles.map { Geo.circle(it.center, it.radiusM / 1000.0) }).map { r ->
                    Feature.fromGeometry(Polygon.fromLngLats(listOf(ring(r)))).also { it.addNumberProperty("mmi", c.mmi) }
                }
            }
            s.getSourceAs<GeoJsonSource>(CONTOURS)?.setGeoJson(FeatureCollection.fromFeatures(features))
            s.getSourceAs<GeoJsonSource>(USER)?.setGeoJson(Feature.fromGeometry(pt(q.user)))
            s.getSourceAs<GeoJsonSource>(EPICENTRE)?.setGeoJson(
                FeatureCollection.fromFeatures(listOfNotNull(q.epicenter?.let { Feature.fromGeometry(pt(it)) })))
        }
    }

    /** Wave fronts as circles of these radii (km) around [epicentre]; null hides one. Ignored until the style has loaded. */
    fun setWaves(epicentre: LatLng, pKm: Double?, sKm: Double?) {
        val features = listOfNotNull(
            pKm?.let { wave(epicentre, it, "p") },
            sKm?.let { wave(epicentre, it, "s") },
        )
        base.map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>(WAVES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun wave(epicentre: LatLng, km: Double, kind: String) =
        Feature.fromGeometry(LineString.fromLngLats(ring(Geo.circle(epicentre, km, 90)))).also { it.addStringProperty("wave", kind) }

    fun onStart() = base.onStart()
    fun onResume() = base.onResume()
    fun onPause() = base.onPause()
    fun onStop() = base.onStop()
    fun onLowMemory() = base.onLowMemory()
    fun onDestroy() = base.onDestroy()
    fun onSaveInstanceState(out: Bundle) = base.onSaveInstanceState(out)

    private companion object {
        const val CONTOURS = "quake-contours"
        const val WAVES = "quake-waves"
        const val EPICENTRE = "quake-epicentre"
        const val USER = "quake-user"
        const val EPICENTRE_ICON = "quake-epicentre-icon"
    }
}
