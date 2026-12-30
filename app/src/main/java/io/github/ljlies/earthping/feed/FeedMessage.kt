package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Quake
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.alert.Upstream
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.ShakePingProvider
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * One message of an earthquake feed in seismicportal.eu's WebSocket format, which ShakePing
 * (its docs/realtime-events.md) and EarthFeed (its docs/protocol) extend. SeismicPortal sends
 * [Event]s and [Cancel]s. The other two also send [Final] and [Hello], and add revision and
 * confidence to events.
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

    /**
     * First message from an EarthFeed or ShakePing server: its name, version, clock and extra features. With
     * "push" among them, [vapid] is the key the server signs its pushes with.
     */
    data class Hello(val server: String, val version: String?, val timeMs: Long?, val features: List<String>,
                     val vapid: String? = null, val intensityVersion: Int? = null) : FeedMessage()

    /** Answer to our [FeedRequest.register]: accepted until [expiresMs], or refused with [error]. */
    data class Registered(val device: String, val expiresMs: Long?, val error: String?, val reason: String?) : FeedMessage()
}

object FeedParser {
    /**
     * Parses one message from [source]. Returns null for anything it doesn't understand (other
     * actions, malformed JSON, events without a position): a feed may grow new messages, and
     * one bad message must never stop the others.
     */
    fun parse(text: String, source: Source): FeedMessage? = try {
        val message = JSONObject(text)
        val provider = source.provider
        if (provider != null) provider.parse(message, source) else standard(message, source)
    } catch (e: org.json.JSONException) {
        null
    }

    /** seismicportal.eu's format with ShakePing's and EarthFeed's extensions. */
    fun standard(o: JSONObject, source: Source): FeedMessage? {
        val action = o.optString("action")
        return when (action) {
            "create", "update", "remove" -> o.optJSONObject("data")?.let { event(it, source) }?.let { FeedMessage.Event(action, it) }
            // ShakePing says "cancel" for what SeismicPortal and EarthFeed call "delete".
            "delete", "cancel" -> o.optString("data").ifEmpty { null }?.let {
                FeedMessage.Cancel(eventKey(source, it), o.optIntOrNull("rev"), o.optString("reason", "retracted"),
                    o.optString("into").ifEmpty { null }?.let { into -> eventKey(source, into) })
            }
            "final" -> o.optString("data").ifEmpty { null }?.let { FeedMessage.Final(eventKey(source, it), o.optIntOrNull("rev")) }
            "hello" -> FeedMessage.Hello(o.optString("data"), o.optString("version").ifEmpty { null }, o.optLongOrNull("time"),
                o.optJSONArray("features")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
                o.optString("vapid").ifEmpty { null },
                (o.opt("intensity_version") as? Number)?.toDouble()?.let { n ->
                    n.toInt().takeIf { it > 0 && it.toDouble() == n }
                })
            "registered" -> FeedMessage.Registered(o.optString("data"), o.optLongOrNull("expires"),
                o.optString("error").ifEmpty { null }, o.optString("reason").ifEmpty { null })
            else -> null
        }
    }

    /** Ids are prefixed with the server, so that two feeds' events never share one. */
    fun key(source: Source, id: String) = "${source.name}#$id"

    private fun eventKey(source: Source, id: String) = source.provider?.eventKey(source, id) ?: key(source, id)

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
            id = eventKey(source, id),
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
            magnitudeDoubtful = p.optBoolean("mag_doubtful", false),
            magnitudeType = p.optString("magtype").ifEmpty { null },
            isTestEvent = p.optBoolean("test", false),
            regionName = p.optString("flynn_region").ifEmpty { null },
            upstream = Upstream(p.textOrNull("source"), p.textOrNull("auth"), p.textOrNull("credit"),
                when (p.optString("kind")) { "warning" -> true; "report" -> false; else -> null },
                p.optIntOrNull("time_precision")),
        )
    }

    /** "2026-12-14T20:40:30.120Z", with or without the Z and fractions of a second. */
    fun time(s: String): Long? = try {
        Instant.parse(if (s.endsWith("Z") || s.contains('+')) s else s + "Z").toEpochMilli()
    } catch (e: DateTimeParseException) {
        null
    }

    private fun JSONObject.textOrNull(k: String): String? = optString(k).ifEmpty { null }
    private fun JSONObject.optIntOrNull(k: String): Int? = optDoubleOrNull(k)?.toInt()
    private fun JSONObject.optLongOrNull(k: String): Long? =
        if (has(k) && !isNull(k) && get(k) is Number) getLong(k) else null
    private fun org.json.JSONArray.optDoubleOrNull(i: Int): Double? = optDouble(i).takeIf { !it.isNaN() }

    /**
     * An earthquake from a provider with its own format. Null without a usable position, magnitude
     * and time: agencies send placeholders (-200, -1) until they have located an earthquake.
     */
    fun quake(source: Source, id: String, lat: Double?, lon: Double?, magnitude: Double?, depthKm: Double?,
              originMs: Long?, updatedMs: Long? = null, revision: Int? = null, confidence: Int? = null,
              region: String? = null, earthquake: Boolean = true): FeedMessage? =
        if (id.isEmpty()) null else quakeWithKey(source, key(source, id), lat, lon, magnitude, depthKm,
            originMs, updatedMs, revision, confidence, region, earthquake)

    /** As [quake], with an ID that is already unique, such as one that several relays share. */
    fun quakeWithKey(source: Source, key: String, lat: Double?, lon: Double?, magnitude: Double?, depthKm: Double?,
                     originMs: Long?, updatedMs: Long? = null, revision: Int? = null, confidence: Int? = null,
                     region: String? = null, earthquake: Boolean = true): FeedMessage? {
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (magnitude == null || magnitude !in -5.0..10.0 || originMs == null) return null
        return FeedMessage.Event("update", Alert(
            source = source,
            id = key,
            kind = if (earthquake) Alert.Kind.EARTHQUAKE else Alert.Kind.OTHER,
            quake = Quake(Math.round(magnitude * 10) / 10.0, LatLng(lat, lon), depthKm?.takeIf { it >= 0 },
                originMs, waveSpeedMps = null, shakingDurationS = null, showMagnitude = true),
            updatedMs = updatedMs, revision = revision, confidence = confidence, regionName = region?.ifEmpty { null },
        ))
    }

    /** "2026/12/18 20:14:26" or "2026-12-18 20:14:26.0", on a clock [offsetHours] ahead of UTC. */
    fun localTime(s: String, offsetHours: Int): Long? =
        time(s.trim().replace('/', '-').replace(' ', 'T'))?.minus(offsetHours * 3600_000L)
}

/** Also reads a number sent as text. */
internal fun JSONObject.optDoubleOrNull(k: String): Double? =
    if (has(k) && !isNull(k)) optDouble(k).takeIf { it.isFinite() } else null

/** What the app sends to an EarthFeed or ShakePing server (seismicportal.eu takes nothing). */
object FeedRequest {
    /** An area to be woken for: within [radiusKm] of a point, from an expected intensity or a magnitude. */
    data class Area(val lat: Double, val lon: Double, val radiusKm: Double, val mmi: Int? = null, val magnitude: Double? = null)

    /**
     * Asks the server to push the first message of each earthquake that matches [areas], or reaches
     * [worldMagnitude] anywhere, to [endpoint], encrypted for [p256dh] and [auth] (RFC 8291).
     * Positions are rounded to 0.1° (about 10 km): the server needs no more.
     *
     * [intensity] is for ShakePing, which estimates the shaking and may do it differently. EarthFeed
     * takes the wanted intensities as they are, and leaves tests out unless asked for [tests].
     */
    fun register(device: String, endpoint: String, p256dh: String, auth: String, areas: List<Area>,
                 worldMagnitude: Double?, minConfidence: Int, intensity: ShakePingProvider.PushIntensity? = null,
                 tests: Boolean = false): String = JSONObject().apply {
        intensity?.version?.let { put("intensity_version", it) }
        put("action", "register")
        put("device", device)
        put("endpoint", endpoint)
        put("p256dh", p256dh)
        put("auth", auth)
        put("areas", org.json.JSONArray().apply {
            areas.forEach { a ->
                put(JSONObject().apply {
                    put("lat", Math.round(a.lat * 10) / 10.0)
                    put("lon", Math.round(a.lon * 10) / 10.0)
                    put("r", a.radiusKm)
                    a.mmi?.let { put("mmi", intensity?.threshold(it) ?: it) }
                    a.magnitude?.let { put("mag", it) }
                })
            }
        })
        // "Every magnitude" is stored as -10; servers accept 0 to 10, and 0 already means every quake.
        worldMagnitude?.let { put("world", it.coerceIn(0.0, 10.0)) }
        put("min_confidence", minConfidence)
        if (tests) put("tests", true)
    }.toString()

    /** The whole stream, as without asking, but with EarthFeed's test earthquakes in it. */
    fun subscribeWithTests(): String = JSONObject().put("action", "subscribe").put("tests", true).toString()

    fun unregister(device: String): String = JSONObject().put("action", "unregister").put("device", device).toString()
}
