package io.github.ljlies.earthping.alert

import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.provider.GoogleProvider
import io.github.ljlies.earthping.provider.Provider

/**
 * An alert from any source, in the form the alert logic works with (AlertCenter, LocalQuake,
 * AlertHistory). Google's alerts ([GoogleAlert.toAlert]) and events from an earthquake feed such
 * as ShakePing or SeismicPortal are all turned into this, so that the same quake reported by two
 * sources becomes one warning, revised by whichever source is faster.
 *
 * No Android types in here, so that a desktop EarthPing could share it.
 */
data class Alert(
    val source: Source,
    /** Unique across sources: Google's own id, or the feed's event id prefixed with the server. */
    val id: String,
    val kind: Kind,
    /** A test sent by the source itself (Google's test mode): recorded, never shown. */
    val isSourceTest: Boolean = false,
    /**
     * A test earthquake from a feed (ShakePing's SendTest, "test": true): handled like a real one,
     * so the whole path is tried, but marked TEST on screen and in the history.
     */
    val isTestEvent: Boolean = false,
    val quake: Quake?,
    val issuedMs: Long? = null,
    val updatedMs: Long? = null,
    /** Crisis alerts: when the alert ends. */
    val expiresMs: Long? = null,
    /** The source's own revision number, where it has one (feeds); higher is newer. */
    val revision: Int? = null,
    /**
     * How well constrained the source says the estimate is: 1 a first guess, 2 usable, 3 well
     * constrained. Null when the source doesn't say (Google, SeismicPortal).
     */
    val confidence: Int? = null,
    /** The spread of the source's magnitude estimates, where it sends one. */
    val magnitudeMin: Double? = null,
    val magnitudeMax: Double? = null,
    /**
     * The source says the magnitude is probably far too high and the place may be wrong too
     * (ShakePing's "mag_doubtful"). A later revision without it lifts the doubt.
     */
    val magnitudeDoubtful: Boolean = false,
    /** The source's magnitude type ("mb", "gqm" for ShakePing's own), where it says. */
    val magnitudeType: String? = null,
    /** Intensity areas drawn by the source (Google's contours); intensity is otherwise estimated. */
    val contours: List<Contour> = emptyList(),
    /** A place name from the source: a feed's region, or a legacy Google alert's place. */
    val regionName: String? = null,
    /** What a relay such as EarthFeed says about where it got this. */
    val upstream: Upstream? = null,
    /** What Google sent, for what only Google gives: S2 cells, alert areas and texts. */
    val google: GoogleAlert? = null,
) {
    enum class Kind { EARTHQUAKE, PUBLIC_ALERT, SOS_ALERT, OTHER }

    val isEarthquake get() = kind == Kind.EARTHQUAKE || quake != null

    /** Google's headline, area text and issuer (other sources have none). */
    val title get() = google?.title
    val areaText get() = google?.areaText
    val sender get() = google?.sender
    /** Who located it: a feed may relay several agencies. */
    val agency get() = source.provider?.takeIf { source.type == Source.Type.FEED }?.let { source.name + "/" + it.agency(this) } ?: source.name
    /** An automatic estimate, which an agency's report replaces. */
    val automatic get() = source.provider?.automatic(this) ?: true
    val credits get() = source.provider?.credits(this).orEmpty()
    val sourceName get() = google?.sourceName ?: source.name

    /** Every vertex of every area, for "where is this" calculations. */
    fun allRings(): List<List<LatLng>> =
        contours.flatMap { c -> c.rings + c.circles.map { Geo.circle(it.center, it.radiusM / 1000.0, 36) } } +
            google?.areaPolygons.orEmpty()

    /** The area as rings, for drawing: polygons and contours, or else the outlines of Google's S2 cells. */
    fun areaRings(): List<List<LatLng>> = allRings().ifEmpty { google?.cellRings().orEmpty() }

    fun center(): LatLng? = quake?.epicenter ?: google?.center()
}

/** The part of a relayed report that is about the relay's own source. All of it is optional. */
data class Upstream(
    /** The relay's name for its source ("usgs"). */
    val source: String?,
    /** Who located the earthquake. */
    val agency: String?,
    /** The attribution to display. */
    val credit: String?,
    /** Whether this is an early warning rather than a report; null when the relay doesn't say. */
    val warning: Boolean?,
    /** How finely the origin time is given, in seconds. */
    val timePrecisionS: Int?,
)

/** Where an alert came from. Feeds are told apart by [name] (their server's address). */
@ConsistentCopyVisibility
data class Source private constructor(val type: Type, val name: String, val provider: Provider?) {
    enum class Type { GOOGLE, FEED, TEST }

    companion object {
        val GOOGLE = Source(Type.GOOGLE, GoogleProvider.displayName, GoogleProvider)
        val TEST = Source(Type.TEST, "EarthPing test", null)

        fun feed(name: String, provider: Provider) = Source(Type.FEED, name, provider)
    }
}

data class Circle(val center: LatLng, val radiusM: Double)

/** level: 1 = MMI 5+ ("take action"), 2 = MMI 4, 3 = MMI 3 ("be aware"). */
data class Contour(val level: Int, val rings: List<List<LatLng>>, val circles: List<Circle>) {
    val mmi: Int get() = when (level) { 1 -> 5; 2 -> 4; 3 -> 3; else -> 3 }
}

data class Quake(
    val magnitude: Double?,
    val epicenter: LatLng?,
    val depthKm: Double?,
    val originMs: Long?,
    /** Google only: the S-wave speed it used. */
    val waveSpeedMps: Int?,
    val shakingDurationS: Int?,
    val showMagnitude: Boolean?,
)
