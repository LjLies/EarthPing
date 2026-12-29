package io.github.ljlies.earthping.alert

import android.content.Context
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.Subscription
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import org.json.JSONArray
import org.json.JSONObject

data class HistoryEntry(
    /** When the first alert for this event arrived. */
    val timeMs: Long,
    val id: String,
    val kind: String,
    val summary: String,
    val where: String,
    val magnitude: Double?,
    val distanceKm: Double?,
    val note: String?,
    /** Alerts that revise each other share this key (the first alert's id). */
    val event: String = id,
    val lat: Double? = null,
    val lon: Double? = null,
    val depthKm: Double? = null,
    val originMs: Long? = null,
    /** Estimated intensity at [where]. */
    val mmi: Double? = null,
    /** How many revisions arrived after the first alert, and when the last one did. */
    val revisions: Int = 0,
    val updatedMs: Long? = null,
    /** Crisis alerts: when the alert ends. */
    val expiresMs: Long? = null,
    /** Crisis alerts: the area, as rings of points, to draw on the map. */
    val area: List<List<LatLng>>? = null,
    /** Where the alert came from, when not Google: an earthquake feed's server. */
    val source: String? = null,
    /** Highest estimate inside the matched watch at receipt, independent of later edits. */
    val areaMmi: Double? = null,
    /** The point [where] names, to estimate again when a revision arrives. Null on older entries. */
    val at: LatLng? = null,
    /** What to add to [timeMs] for the true time, as this device's clock may be wrong. */
    val clockOffsetMs: Long = 0,
    /** Every report of the earthquake the user was told about: event IDs and who located each. */
    val reports: Map<String, String> = emptyMap(),
    /** The highest magnitude the user was notified of. */
    val toldMagnitude: Double? = null,
    /** The highest intensity the user was notified of, and the place it was for. */
    val toldMmi: Double? = null,
    val toldPlace: String? = null,
    /** Who reported the earthquake first, as in [reports]. */
    val firstAgency: String? = null,
    /** The magnitude the user was told before a correction below their rules. */
    val correctedFrom: Double? = null,
) {
    /** From the earthquake to the first alert; null if unknown, or negative because of a wrong clock. */
    val delayMs: Long? get() = originMs?.let { timeMs + clockOffsetMs - it }?.takeIf { it >= 0 }

    val position: LatLng? get() = if (lat != null && lon != null) LatLng(lat, lon) else null
    /** Who the values shown come from. */
    val shownAgency: String? get() = reports[id]
    val isEarthquake get() = kind == "earthquake"
}

/**
 * The last alerts received (kept on the device only). Revisions of an alert update its entry,
 * so each entry shows the latest parameters.
 */
object AlertHistory {
    private const val MAX = 100
    private val entries = ArrayList<HistoryEntry>()
    private var loaded = false
    private lateinit var file: java.io.File

    @Synchronized
    fun init(ctx: Context) {
        val f = java.io.File(io.github.ljlies.earthping.Storage.of(ctx).filesDir, "history.json")
        // Normally once per process; tests get a new app (and data directory) each time.
        if (loaded && f == file) return
        file = f
        entries.clear()
        loaded = true
        try {
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    fun d(k: String) = if (o.has(k)) o.getDouble(k) else null
                    fun l(k: String) = if (o.has(k)) o.getLong(k) else null
                    val id = o.getString("id")
                    entries += HistoryEntry(o.getLong("t"), id, o.getString("k"), o.getString("s"), o.getString("w"),
                        d("m"), d("d"), o.optString("n").ifEmpty { null },
                        event = o.optString("e").ifEmpty { id }, lat = d("lat"), lon = d("lon"), depthKm = d("z"),
                        originMs = l("o"), mmi = d("i"), areaMmi = d("areaMmi"), revisions = o.optInt("r", 0), updatedMs = l("u"), expiresMs = l("x"),
                        area = o.optJSONArray("a")?.let { readArea(it) }, source = o.optString("src").ifEmpty { null },
                        at = d("wlat")?.let { lat -> d("wlon")?.let { LatLng(lat, it) } }, clockOffsetMs = o.optLong("c", 0),
                        reports = o.optJSONObject("ids")?.let { r -> r.keys().asSequence().associateWith { r.getString(it) } }.orEmpty(),
                        toldMagnitude = d("told"),
                        toldMmi = d("toldi"), toldPlace = o.optString("toldw").ifEmpty { null }, firstAgency = o.optString("first").ifEmpty { null },
                        correctedFrom = d("was"))
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * Records an alert. [event] groups revisions (defaults to the alert id); [at] is where the
     * alert matters to the user, for the intensity estimate.
     */
    @Synchronized
    fun add(ctx: Context, a: Alert, sub: Subscription?, note: String? = null, local: Boolean = false,
            distanceKm: Double? = null, event: String? = null, at: LatLng? = null, where: String? = null,
            areaMmi: Double? = null) {
        init(ctx)
        val kind = when {
            a.isEarthquake -> "earthquake"
            a.kind == Alert.Kind.PUBLIC_ALERT -> "public alert"
            a.kind == Alert.Kind.SOS_ALERT -> "SOS alert"
            else -> "alert"
        }
        val q = a.quake
        val summary = q?.let {
            listOfNotNull(it.magnitude?.let { m -> String.format(java.util.Locale.US, "M%.1f", m) }, it.depthKm?.let { d -> "depth ${Math.round(d)} km" }).joinToString(" · ")
        }?.ifEmpty { null } ?: listOfNotNull(a.title ?: a.regionName, a.areaText).joinToString(" · ").ifEmpty { a.id }
        val where = when {
            local || sub?.primary == true -> "my location"
            sub != null -> sub.place.name
            else -> where ?: "?"
        }
        val center = a.center()
        val place = at ?: sub?.place?.latLng
        val mmi = if (q?.magnitude != null && q.epicenter != null && place != null)
            Geo.shakingMmi(q.magnitude, Geo.distanceKm(place, q.epicenter), q.depthKm) else null
        val now = System.currentTimeMillis()
        val key = event ?: a.id
        val fresh = HistoryEntry(now, a.id, kind, summary, where, q?.magnitude, distanceKm, note,
            event = key, lat = center?.lat, lon = center?.lon, depthKm = q?.depthKm, originMs = q?.originMs, mmi = mmi,
            areaMmi = areaMmi,
            expiresMs = a.expiresMs.takeIf { !a.isEarthquake },
            area = a.areaRings().takeIf { !a.isEarthquake && it.isNotEmpty() },
            source = a.source.name.takeIf { a.source.type == Source.Type.FEED },
            at = place, clockOffsetMs = Prefs(ctx).clockOffsetMs)
        // An earthquake may be revised days later. Crisis alerts are issued again under the same id.
        val i = entries.indexOfFirst { it.event == key && (a.isEarthquake || now - it.timeMs < 24 * 3600_000L) }
        if (i >= 0) {
            val old = entries[i]
            // The entry stays about the place it names, unless the revision is about another one.
            // An alert for the user's own location is never handed over to a watched place.
            val keep = old.where != "?" && (mmi == null || (old.where == "my location" && where != "my location"))
            val again = old.at?.takeIf { keep }?.let { p -> q?.epicenter?.let { Geo.distanceKm(p, it) } }
            val mmiAgain = if (again != null && q?.magnitude != null) Geo.shakingMmi(q.magnitude, again, q.depthKm) else null
            entries[i] = fresh.copy(timeMs = old.timeMs, clockOffsetMs = old.clockOffsetMs,
                // Reported again: no longer withdrawn.
                note = if (old.note == "Withdrawn") note else old.note,
                where = if (keep) old.where else where,
                at = if (keep) old.at else fresh.at,
                distanceKm = when {
                    !keep -> distanceKm ?: old.distanceKm
                    again != null -> again
                    // Distance and intensity belong to the same place: don't take one without the other.
                    old.mmi != null -> old.distanceKm
                    else -> distanceKm ?: old.distanceKm
                },
                mmi = if (keep) mmiAgain ?: old.mmi else mmi,
                // The circle isn't kept, so its maximum can't be estimated again.
                areaMmi = if (!keep) areaMmi else old.areaMmi.takeIf { mmiAgain == null },
                lat = fresh.lat ?: old.lat, lon = fresh.lon ?: old.lon, expiresMs = fresh.expiresMs ?: old.expiresMs,
                area = fresh.area ?: old.area, source = fresh.source ?: old.source,
                revisions = old.revisions + 1, updatedMs = now,
                reports = old.reports, toldMagnitude = old.toldMagnitude, toldMmi = old.toldMmi,
                toldPlace = old.toldPlace, firstAgency = old.firstAgency, correctedFrom = old.correctedFrom)
        } else {
            entries.add(0, fresh)
        }
        while (entries.size > MAX) entries.removeAt(entries.size - 1)
        save()
    }

    /** Adds a note ("Withdrawn") to the entry of [event], if there is one. */
    @Synchronized
    fun annotate(ctx: Context, event: String, note: String) {
        init(ctx)
        val i = entries.indexOfFirst { it.event == event || it.id == event }
        if (i < 0) return
        entries[i] = entries[i].copy(note = note)
        save()
    }

    /** Keeps what [q] knows with its entry, for after a restart. */
    @Synchronized
    fun remember(ctx: Context, q: ReportedQuake) {
        init(ctx)
        val i = entries.indexOfFirst { it.event == q.key }
        if (i < 0) return
        val e = entries[i].copy(reports = q.agencies, toldMagnitude = q.toldMagnitude, toldMmi = q.toldMmi,
            toldPlace = q.toldPlace, firstAgency = q.firstAgency, correctedFrom = q.correctedFrom)
        if (e == entries[i]) return
        entries[i] = e
        save()
    }

    /** Removes the entry of an [event] that was merged into another listed one. */
    @Synchronized
    fun remove(ctx: Context, event: String) {
        init(ctx)
        if (entries.removeAll { it.event == event }) save()
    }

    /** Whether the alert [id] is listed, itself or as part of an [HistoryEntry.event]. */
    @Synchronized
    fun has(id: String): Boolean = entries.any { it.event == id || it.id == id }

    @Synchronized
    fun list(): List<HistoryEntry> = entries.toList()

    @Synchronized
    fun clear(ctx: Context) {
        init(ctx)
        entries.clear()
        save()
    }

    /** Rings as [[lat, lon, lat, lon, …], …], to 4 decimals (about 10 m). */
    private fun writeArea(rings: List<List<LatLng>>) = JSONArray().apply {
        rings.forEach { r ->
            put(JSONArray().apply { r.forEach { p -> put(Math.round(p.lat * 1e4) / 1e4); put(Math.round(p.lon * 1e4) / 1e4) } })
        }
    }

    private fun readArea(arr: JSONArray): List<List<LatLng>> = (0 until arr.length()).map { i ->
        val r = arr.getJSONArray(i)
        (0 until r.length() / 2).map { k -> LatLng(r.getDouble(2 * k), r.getDouble(2 * k + 1)) }
    }

    private fun save() {
        try {
            val arr = JSONArray()
            entries.forEach { e ->
                arr.put(JSONObject().apply {
                    put("t", e.timeMs); put("id", e.id); put("k", e.kind); put("s", e.summary); put("w", e.where)
                    e.magnitude?.let { put("m", it) }; e.distanceKm?.let { put("d", it) }; e.note?.let { put("n", it) }
                    if (e.event != e.id) put("e", e.event)
                    e.lat?.let { put("lat", it) }; e.lon?.let { put("lon", it) }; e.depthKm?.let { put("z", it) }
                    e.originMs?.let { put("o", it) }; e.mmi?.let { put("i", it) }
                    e.areaMmi?.let { put("areaMmi", it) }
                    if (e.revisions > 0) put("r", e.revisions); e.updatedMs?.let { put("u", it) }
                    e.expiresMs?.let { put("x", it) }
                    e.area?.let { put("a", writeArea(it)) }
                    e.source?.let { put("src", it) }
                    e.at?.let { put("wlat", it.lat); put("wlon", it.lon) }
                    if (e.clockOffsetMs != 0L) put("c", e.clockOffsetMs)
                    if (e.reports.isNotEmpty()) put("ids", JSONObject(e.reports))
                    e.toldMagnitude?.let { put("told", it) }
                    e.toldMmi?.let { put("toldi", it) }; e.toldPlace?.let { put("toldw", it) }
                    e.firstAgency?.let { put("first", it) }
                    e.correctedFrom?.let { put("was", it) }
                })
            }
            file.writeText(arr.toString())
        } catch (_: Exception) {}
    }
}
