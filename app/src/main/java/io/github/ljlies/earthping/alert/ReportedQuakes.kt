package io.github.ljlies.earthping.alert

import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng

/**
 * An earthquake the user was told about, and every report of it. It has one notification and one
 * history entry, both under [key], whichever sources report it.
 */
class ReportedQuake(val key: String, private val test: Boolean = false) {
    /** [alert] is null when only the ID is known: after a restart, or when [awaited] as the target of a merge. */
    private class Report(val agency: String, val alert: Alert?, val awaited: Boolean = false)
    private val reports = LinkedHashMap<String, Report>()

    /** The report being shown; null when it was merged away and its successor hasn't arrived. */
    var shown: String? = null
        private set
    private var epicenter: LatLng? = null
    private var originMs: Long? = null

    /** The highest magnitude the user was notified of. */
    var toldMagnitude: Double? = null
        private set
    /** The highest intensity the user was notified of, and the place it was for. */
    var toldMmi: Double? = null
        private set
    var toldPlace: String? = null
        private set

    /**
     * The magnitude the user was told before a correction took the quake below their rules, or its
     * source withdrew it. Null while there is nothing to correct, or it matches again.
     */
    var correctedFrom: Double? = null
    /** Nobody reports the quake any more. */
    var withdrawn = false

    /** What the log last said of it, so that a repeated report isn't logged again. */
    var logged: String? = null

    /** Who reported it first. */
    var firstAgency: String? = null
        private set

    val ids: Set<String> get() = reports.keys
    /** Event IDs and who located each, to recognise them after a restart. */
    val agencies: Map<String, String> get() = reports.mapValues { it.value.agency }

    /** Adds or revises a report. Returns whether it is the one to show now. */
    fun add(a: Alert): Boolean {
        reports.remove(a.id)
        // ShakePing may merge two detections into each other, and the quake comes back under a new ID.
        reports.values.removeAll { it.awaited && it.agency == a.agency }
        reports[a.id] = Report(a.agency, a)
        if (firstAgency == null) firstAgency = a.agency
        // An agency's report replaces an automatic estimate and older reports. Automatic estimates
        // don't take turns, but a clearly stronger one is never held back.
        val takes = shown == null || a.id == shown || !a.automatic || isStronger(a)
        if (takes) show(a)
        return takes
    }

    private fun show(a: Alert) {
        shown = a.id
        a.quake?.epicenter?.let { epicenter = it }
        a.quake?.originMs?.let { originMs = it }
    }

    /** Whether the shaking expected at the [place] the user was told about is at least a level higher, and can be felt. */
    fun shakesHarder(mmi: Double?, place: String?): Boolean {
        val told = toldMmi ?: return false
        return mmi != null && place == toldPlace && mmi - told >= 1.0 && Math.round(mmi) >= AlertCenter.FEED_MIN_MMI
    }

    fun isStronger(a: Alert): Boolean {
        val told = toldMagnitude ?: return false
        // Magnitudes have one decimal: the margin is for how those are stored.
        return (a.quake?.magnitude ?: return false) - told >= STRONGER - 1e-6
    }

    /**
     * Whether [a], which no longer matches the user's rules, is far enough from what they were told
     * to say so: as much weaker as [isStronger] and [shakesHarder] want it stronger. Shaking at the
     * user's own location is left out: a warning for it reports its own revisions.
     */
    fun isWeaker(a: Alert, mmi: Double?): Boolean {
        if (toldPlace == "my location") return false
        val drop = toldMagnitude?.let { told -> a.quake?.magnitude?.let { told - it } }
        val less = toldMmi?.let { told -> mmi?.let { told - it } }
        return (drop != null && drop >= STRONGER - 1e-6) || (less != null && less >= 1.0)
    }

    /** The user was told of a correction: what comes next is compared with [a], not with the old report. */
    fun corrected(a: Alert, mmi: Double?) {
        correctedFrom = toldMagnitude
        toldMagnitude = a.quake?.magnitude
        if (toldPlace != null) toldMmi = mmi
    }

    fun told(magnitude: Double?, mmi: Double?, place: String?) {
        if (magnitude != null) toldMagnitude = maxOf(magnitude, toldMagnitude ?: magnitude)
        if (mmi != null) {
            toldMmi = if (place == toldPlace) maxOf(mmi, toldMmi ?: mmi) else mmi
            toldPlace = place
        }
    }

    /** Another ID the same source now uses for the report [id]. */
    fun continuesAs(id: String, into: String) {
        val r = reports[id] ?: return
        if (into !in reports) reports[into] = Report(r.agency, null, awaited = true)
    }

    /** Removes a withdrawn report. If it was being shown, returns the one to show instead, if any. */
    fun remove(id: String): Alert? {
        reports.remove(id)
        if (id != shown) return null
        shown = null
        val left = reports.values.mapNotNull { it.alert }
        return (left.lastOrNull { !it.automatic } ?: left.firstOrNull())?.also { show(it) }
    }

    /**
     * How far apart this and [a] are, below 1 if they can be the same quake; null if they can't.
     * Two IDs from one agency are two quakes, but an automatic system may detect one twice.
     */
    fun distanceTo(a: Alert): Double? {
        if (a.isTestEvent != test) return null
        if (!a.automatic && reports.values.any { it.agency == a.agency }) return null
        val km = Geo.distanceKm(epicenter ?: return null, a.quake?.epicenter ?: return null)
        val ms = kotlin.math.abs((originMs ?: return null) - (a.quake.originMs ?: return null))
        return maxOf(km / SAME_QUAKE_KM, ms.toDouble() / SAME_QUAKE_MS).takeIf { it < 1 }
    }

    companion object {
        /** Reports from different sources closer than this in place and time are about one quake. */
        const val SAME_QUAKE_KM = 150
        const val SAME_QUAKE_MS = 90_000L
        /** A magnitude higher by this much is worth another sound. */
        private const val STRONGER = 0.5

        fun restore(e: HistoryEntry) = ReportedQuake(e.event, test = e.note == "Test").apply {
            e.reports.forEach { (id, agency) -> reports[id] = Report(agency, null) }
            shown = e.id.takeIf { it in reports }
            epicenter = e.position
            originMs = e.originMs
            toldMagnitude = e.toldMagnitude
            toldMmi = e.toldMmi
            toldPlace = e.toldPlace
            firstAgency = e.firstAgency
            correctedFrom = e.correctedFrom
        }
    }
}

/** The earthquakes the user was told about, newest last. Not synchronised: AlertCenter's lock guards it. */
class ReportedQuakes {
    private val quakes = ArrayList<ReportedQuake>()

    fun restore(entries: List<HistoryEntry>) {
        quakes.clear()
        entries.asReversed().filter { it.reports.isNotEmpty() }.mapTo(quakes) { ReportedQuake.restore(it) }
    }

    fun byId(id: String) = quakes.lastOrNull { id in it.ids }

    /** The quake [a] is about: by its ID, or else the closest match in place and time. */
    fun find(a: Alert): ReportedQuake? = byId(a.id) ?: if (a.source.type == Source.Type.TEST) null else
        quakes.mapNotNull { q -> q.distanceTo(a)?.let { q to it } }.minByOrNull { it.second }?.first

    fun create(a: Alert, key: String = a.id) = ReportedQuake(key, a.isTestEvent).also {
        it.add(a)
        quakes += it
        while (quakes.size > MAX) quakes.removeAt(0)
    }

    fun remove(q: ReportedQuake) { quakes.remove(q) }
    fun remove(key: String) { quakes.removeAll { it.key == key } }

    private companion object { const val MAX = 300 }
}
