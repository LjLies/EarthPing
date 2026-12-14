package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Quake
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.geo.LatLng
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * One message of an earthquake feed in seismicportal.eu's WebSocket format, which ShakePing
 * extends (its docs/realtime-events.md). SeismicPortal sends only [Event]s; ShakePing also sends
 * [Cancel], [Final] and [Hello], and adds revision, confidence and magnitude range to events.
 *
 * No Android types here (org.json exists as a plain Java library too), so that a desktop
 * EarthPing could share it.
 */
sealed class FeedMessage {
    /** create, update, remove: an earthquake, new or revised. */
    data class Event(val action: String, val alert: Alert) : FeedMessage()

    /** The earthquake [id] was withdrawn: "retracted", or "merged" [into] another one. */
    data class Cancel(val id: String, val revision: Int?, val reason: String, val into: String?) : FeedMessage()

    /** The earthquake [id] ended and won't be revised again. */
    data class Final(val id: String, val revision: Int?) : FeedMessage()

    /** First message from a ShakePing server: its name, version, clock and extra features. */
    data class Hello(val server: String, val version: String?, val timeMs: Long?, val features: List<String>) : FeedMessage()
}

object FeedParser {
    /**
     * Parses one message from [source]. Returns null for anything it doesn't understand (other
     * actions, malformed JSON, events without a position): a feed may grow new messages, and
     * one bad message must never stop the others.
     */
    fun parse(text: String, source: Source): FeedMessage? = try {
        parse(JSONObject(text), source)
    } catch (e: org.json.JSONException) {
        null
    }

    private fun parse(o: JSONObject, source: Source): FeedMessage? {
        val action = o.optString("action")
        return when (action) {
            "create", "update", "remove" -> o.optJSONObject("data")?.let { event(it, source) }?.let { FeedMessage.Event(action, it) }
            "cancel" -> o.optString("data").ifEmpty { null }?.let {
                FeedMessage.Cancel(key(source, it), o.optIntOrNull("rev"), o.optString("reason", "retracted"),
                    o.optString("into").ifEmpty { null }?.let { into -> key(source, into) })
            }
            "final" -> o.optString("data").ifEmpty { null }?.let { FeedMessage.Final(key(source, it), o.optIntOrNull("rev")) }
            "hello" -> FeedMessage.Hello(o.optString("data"), o.optString("version").ifEmpty { null }, o.optLongOrNull("time"),
                o.optJSONArray("features")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
            else -> null
        }
    }

    /** Ids are prefixed with the server, so that two feeds' events never share one. */
    fun key(source: Source, id: String) = "${source.name}#$id"

    /** A GeoJSON feature as an [Alert]. The properties win over the geometry when both are present. */
    fun event(f: JSONObject, source: Source): Alert? {
        val p = f.optJSONObject("properties") ?: return null
        val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates")
        val lat = p.optDoubleOrNull("lat") ?: coords?.optDoubleOrNull(1) ?: return null
        val lon = p.optDoubleOrNull("lon") ?: coords?.optDoubleOrNull(0) ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        // GeoJSON's third coordinate is the elevation, so negative for a depth.
        val depth = p.optDoubleOrNull("depth") ?: coords?.optDoubleOrNull(2)?.let { -it }
        val id = p.optString("unid").ifEmpty { f.optString("id") }.ifEmpty { return null }
        val evtype = p.optString("evtype")
        return Alert(
            source = source,
            id = key(source, id),
            // seismicportal.eu marks other events too (explosions, quarry blasts): "ke" is a known earthquake
            kind = if (evtype.isEmpty() || evtype == "earthquake" || evtype == "ke" || evtype == "se") Alert.Kind.EARTHQUAKE else Alert.Kind.OTHER,
            quake = Quake(
                magnitude = p.optDoubleOrNull("mag")?.let { Math.round(it * 10) / 10.0 },
                epicenter = LatLng(lat, lon),
                depthKm = depth?.coerceAtLeast(0.0),
                originMs = p.optString("time").ifEmpty { null }?.let { time(it) },
                waveSpeedMps = null, shakingDurationS = null, showMagnitude = true,
            ),
            // ShakePing sends milliseconds, seismicportal.eu an ISO time.
            updatedMs = p.optLongOrNull("lastupdate") ?: p.optString("lastupdate").ifEmpty { null }?.let { time(it) },
            revision = p.optIntOrNull("rev"),
            confidence = p.optIntOrNull("confidence")?.coerceIn(1, 3),
            magnitudeMin = p.optDoubleOrNull("mag_min"),
            magnitudeMax = p.optDoubleOrNull("mag_max"),
            magnitudeType = p.optString("magtype").ifEmpty { null },
            regionName = p.optString("flynn_region").ifEmpty { null },
        )
    }

    /** "2026-12-14T20:40:30.120Z", with or without the Z and fractions of a second. */
    fun time(s: String): Long? = try {
        Instant.parse(if (s.endsWith("Z") || s.contains('+')) s else s + "Z").toEpochMilli()
    } catch (e: DateTimeParseException) {
        null
    }

    private fun JSONObject.optDoubleOrNull(k: String): Double? =
        if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
    private fun JSONObject.optIntOrNull(k: String): Int? = optDoubleOrNull(k)?.toInt()
    private fun JSONObject.optLongOrNull(k: String): Long? =
        if (has(k) && !isNull(k) && get(k) is Number) getLong(k) else null
    private fun org.json.JSONArray.optDoubleOrNull(i: Int): Double? = optDouble(i).takeIf { !it.isNaN() }
}
