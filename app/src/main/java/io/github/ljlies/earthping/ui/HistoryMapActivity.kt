package io.github.ljlies.earthping.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.AlertHistory
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.alert.HistoryEntry
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.OfflineMap.Companion.pt
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.symbolZOrder
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.fillOutlineColor
import org.maplibre.geojson.Polygon
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import java.util.Date
import java.util.Locale

/** Recent alerts on a map, each with the latest parameters Google sent for it. */
class HistoryMapActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_EVENT = "event"
        private const val ALERTS = "history-alerts"
        private const val AREA = "history-area"
        private const val YOU = "history-you"
        private const val PLACES = "history-places"
        private const val YOU_ICON = "history-you-icon"
        private const val PLACE_ICON = "history-place-icon"
    }

    private lateinit var map: OfflineMap
    private lateinit var entries: List<HistoryEntry>
    private var selected = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history_map)
        setTitle(R.string.history_map_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(!Tv.isTv(this))
        AlertHistory.init(this)
        entries = AlertHistory.list().filter { it.position != null }
        map = OfflineMap(this, findViewById(R.id.map), savedInstanceState)
        map.withStyle { s -> addLayers(s); drawMarkers() }
        map.withMap { m ->
            m.addOnMapClickListener { at ->
                val hit = m.queryRenderedFeatures(m.projection.toScreenLocation(at), ALERTS).firstOrNull()
                val i = hit?.getNumberProperty("i")?.toInt() ?: return@addOnMapClickListener false
                select(i, move = false)
                true
            }
        }
        MapRemote.attach(map, findViewById(R.id.map))
        // The list is newest first: "older" moves down it.
        findViewById<Button>(R.id.previous).setOnClickListener { if (selected < entries.size - 1) select(selected + 1, move = true) }
        findViewById<Button>(R.id.next).setOnClickListener { if (selected > 0) select(selected - 1, move = true) }

        val wanted = intent.getStringExtra(EXTRA_EVENT)
        val start = entries.indexOfFirst { it.event == wanted }
        if (start >= 0) {
            select(start, move = false)
            map.moveTo(entries[start].position!!, 7.0)
        } else {
            select(if (entries.isEmpty()) -1 else 0, move = false)
            fitAll()
        }
        // TV: start on the older/newer buttons rather than on the map.
        if (Tv.isTv(this)) listOf(R.id.previous, R.id.next).map { findViewById<Button>(it) }.firstOrNull { it.isEnabled }?.requestFocus()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onStart() { super.onStart(); map.onStart() }
    override fun onResume() { super.onResume(); map.onResume() }
    override fun onPause() { super.onPause(); map.onPause() }
    override fun onStop() { super.onStop(); map.onStop() }
    override fun onDestroy() { map.onDestroy(); super.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); map.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); map.onSaveInstanceState(outState) }

    private fun fitAll() {
        val pts = entries.mapNotNull { it.position } + listOfNotNull(Prefs(this).effectiveLocation())
        map.fit(pts, padFraction = 0.15, singleZoom = 6.0)
    }

    private fun select(i: Int, move: Boolean) {
        selected = i
        findViewById<Button>(R.id.previous).isEnabled = i in 0 until entries.size - 1
        findViewById<Button>(R.id.next).isEnabled = i > 0
        val title = findViewById<TextView>(R.id.detail_title)
        val body = findViewById<TextView>(R.id.detail_body)
        if (i < 0) {
            title.setText(R.string.history_map_title)
            body.setText(R.string.history_map_empty)
        } else {
            val e = entries[i]
            title.text = title(e)
            body.text = details(e)
            if (move) map.moveTo(e.position!!, animateMs = 600)
        }
        drawMarkers()
    }

    private fun title(e: HistoryEntry): String = if (e.isEarthquake) {
        e.magnitude?.let { getString(R.string.history_quake_title, String.format(Locale.getDefault(), "%.1f", it)) } ?: getString(R.string.kind_earthquake)
    } else {
        StatusFragment.kindLabel(this, e.kind)
    }

    private fun details(e: HistoryEntry): String {
        val df = DateFormat.getMediumDateFormat(this)
        val tf = DateFormat.getTimeFormat(this)
        fun at(ms: Long) = "${df.format(Date(ms))} ${tf.format(Date(ms))}"
        val where = if (e.where == "my location") getString(R.string.my_location) else e.where
        val lines = ArrayList<String>()
        if (!e.isEarthquake) lines += e.summary
        e.expiresMs?.let { lines += getString(R.string.history_until, at(it)) }
        val origin = e.originMs
        val delay = e.delayMs
        if (origin != null && delay != null) {
            lines += unsplit(getString(R.string.history_occurred_received, at(origin), formatDelay(delay, resources.configuration.locales[0])))
        } else {
            // Missing origin or clock skew. Never describe a negative delay as "later".
            origin?.let { lines += getString(R.string.history_occurred, at(it)) }
            lines += getString(R.string.history_received, at(e.timeMs))
        }
        e.position?.let { p ->
            val coords = String.format(Locale.US, "%.2f, %.2f", p.lat, p.lon)
            lines += if (e.isEarthquake) {
                e.depthKm?.let { getString(R.string.history_epicentre_depth, coords, Math.round(it).toString()) }
                    ?: getString(R.string.history_epicentre, coords)
            } else getString(R.string.history_area_centre, coords)
        }
        if (e.where != "?") {
            val parts = listOfNotNull(
                e.distanceKm?.let {
                    if (e.where == "my location") getString(R.string.history_km_from_you, Math.round(it).toString())
                    else getString(R.string.km_from, Math.round(it).toString(), where)
                },
                e.intensityLabel(this))
            if (parts.isNotEmpty()) lines += unsplit(parts.joinToString(" · "))
        }
        if (e.revisions > 0 && e.updatedMs != null) {
            lines += resources.getQuantityString(R.plurals.history_updated, e.revisions, e.revisions, tf.format(Date(e.updatedMs)))
        }
        e.shownAgency?.let { Providers.name(it) }?.let { source ->
            val first = e.firstAgency?.let { Providers.name(it) }?.takeIf { it != source }
            lines += unsplit(listOfNotNull(getString(R.string.history_source, source),
                first?.let { getString(R.string.history_first_source, it) }).joinToString(" · "))
        }
        val was = e.correctedFrom
        if (was != null && e.magnitude != null && e.note != "Withdrawn") {
            fun m(x: Double) = "M" + String.format(resources.configuration.locales[0], "%.1f", x)
            lines += getString(R.string.notif_corrected, m(e.magnitude), m(was))
        }
        e.note?.let { lines += StatusFragment.noteLabel(this, it) }
        return lines.joinToString("\n")
    }

    /** If "a · b" needs two lines, it breaks after the dot, as long as b fits on a line of the card. */
    private fun unsplit(line: String): String {
        val cut = line.lastIndexOf(" · ").takeIf { it >= 0 }?.plus(3) ?: return line
        val rest = line.substring(cut).replace(' ', '\u00a0')
        // The card's margins and padding take 48dp.
        val room = (resources.configuration.screenWidthDp - 48) * resources.displayMetrics.density
        return if (findViewById<TextView>(R.id.detail_body).paint.measureText(rest) <= room) line.substring(0, cut) + rest else line
    }

    /** Fill colour from the estimated intensity, as on the warning screen. */
    private fun color(e: HistoryEntry): Int = when {
        !e.isEarthquake -> 0xFF7E57C2.toInt()
        e.mmi == null -> 0xFF9E9E9E.toInt()
        Math.round(e.mmi) >= 5 -> 0xFFD32F2F.toInt()
        Math.round(e.mmi) >= 4 -> 0xFFFF9800.toInt()
        Math.round(e.mmi) >= 3 -> 0xFFFDD835.toInt()
        else -> 0xFF90A4AE.toInt()
    }

    private fun addLayers(s: Style) {
        map.addIcon(s, YOU_ICON, R.drawable.ic_you, 26)
        map.addIcon(s, PLACE_ICON, R.drawable.ic_marker_place, 36)
        for (id in listOf(AREA, PLACES, YOU, ALERTS)) s.addSource(GeoJsonSource(id))
        // The selected crisis alert's area, under the markers
        s.addLayer(FillLayer(AREA, AREA).withProperties(
            fillColor(Expression.get("color")), fillOpacity(0.25f), fillOutlineColor(Expression.get("color"))))
        s.addLayer(SymbolLayer(PLACES, PLACES).withProperties(
            iconImage(PLACE_ICON), iconAnchor(Property.ICON_ANCHOR_BOTTOM), iconAllowOverlap(true), iconIgnorePlacement(true)))
        s.addLayer(SymbolLayer(YOU, YOU).withProperties(iconImage(YOU_ICON), iconAllowOverlap(true), iconIgnorePlacement(true)))
        // Each alert has its own icon; drawn in the order of the features (later on top).
        s.addLayer(SymbolLayer(ALERTS, ALERTS).withProperties(
            iconImage(Expression.get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true),
            symbolZOrder(Property.SYMBOL_Z_ORDER_SOURCE)))
    }

    private fun drawMarkers() = map.withStyle { s ->
        val density = resources.displayMetrics.density
        s.getSourceAs<GeoJsonSource>(YOU)?.setGeoJson(FeatureCollection.fromFeatures(
            listOfNotNull(Prefs(this).effectiveLocation()?.let { Feature.fromGeometry(pt(it)) })))
        val places = Prefs(this).userDecoys
        s.getSourceAs<GeoJsonSource>(PLACES)?.setGeoJson(FeatureCollection.fromFeatures(
            places.map { Feature.fromGeometry(pt(LatLng(it.lat, it.lon))) }))
        // Oldest first so newer alerts are drawn on top; the selected one last of all.
        val order = entries.indices.reversed().filter { it != selected } + listOfNotNull(selected.takeIf { it >= 0 })
        val features = order.map { i ->
            val e = entries[i]
            val isSel = i == selected
            val sizeDp = if (e.isEarthquake) (10 + 5 * ((e.magnitude ?: 4.0) - 3.0)).coerceIn(10.0, 36.0) else 16.0
            val px = (sizeDp * density).toInt()
            val dot = GradientDrawable().apply {
                shape = if (e.isEarthquake) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                setColor(color(e) and 0x00FFFFFF or (if (isSel) 0xF0000000 else 0xB0000000).toInt())
                setStroke(((if (isSel) 3f else 1.5f) * density).toInt(), if (isSel) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            }
            val icon = "alert-$i-${if (isSel) "s" else "n"}"
            map.addIcon(s, icon, dot, px, px)
            Feature.fromGeometry(pt(e.position!!)).also {
                it.addStringProperty("icon", icon)
                it.addNumberProperty("i", i)
            }
        }
        s.getSourceAs<GeoJsonSource>(ALERTS)?.setGeoJson(FeatureCollection.fromFeatures(features))
        val area = entries.getOrNull(selected)?.let { e ->
            val hex = String.format("#%06X", color(e) and 0xFFFFFF)
            e.area.orEmpty().filter { it.size >= 3 }.map { r ->
                Feature.fromGeometry(Polygon.fromLngLats(listOf((r + r.first()).map { pt(it) })))
                    .also { it.addStringProperty("color", hex) }
            }
        }.orEmpty()
        s.getSourceAs<GeoJsonSource>(AREA)?.setGeoJson(FeatureCollection.fromFeatures(area))
    }
}

/** The maximum is for the watched circle, which may exclude the epicentre. */
internal fun HistoryEntry.intensityLabel(ctx: Context): String? {
    val centre = mmi?.let(Geo::roman) ?: return null
    val maximum = areaMmi?.let(Geo::roman)
    return if (maximum != null && maximum != centre)
        ctx.getString(R.string.est_intensity_max, centre, maximum)
    else ctx.getString(R.string.est_intensity, centre)
}

/** Seconds matter up to ten minutes, and minutes up to ten hours; hours are used from two. */
internal fun receiptDelay(ms: Long): List<Measure> {
    val seconds = Math.round(ms / 1000.0)
    val parts = if (seconds < 600) {
        listOf(Measure(seconds / 60, MeasureUnit.MINUTE), Measure(seconds % 60, MeasureUnit.SECOND))
    } else {
        val minutes = Math.round(ms / 60_000.0)
        when {
            minutes < 120 -> listOf(Measure(minutes, MeasureUnit.MINUTE))
            minutes < 600 -> listOf(Measure(minutes / 60, MeasureUnit.HOUR), Measure(minutes % 60, MeasureUnit.MINUTE))
            else -> listOf(Measure(Math.round(ms / 3_600_000.0), MeasureUnit.HOUR))
        }
    }
    return parts.filter { it.number.toLong() != 0L }.ifEmpty { parts.takeLast(1) }
}

/** With the script spelled out, so that zh-TW always gets traditional characters. */
internal fun formatDelay(ms: Long, locale: Locale): String =
    MeasureFormat.getInstance(ULocale.addLikelySubtags(ULocale.forLocale(locale)), MeasureFormat.FormatWidth.SHORT)
        .formatMeasures(*receiptDelay(ms).toTypedArray())
