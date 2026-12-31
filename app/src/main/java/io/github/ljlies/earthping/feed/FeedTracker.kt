package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.geo.Geo

/**
 * Remembers the events a feed has sent, to pass on only what is new:
 *
 * - a message older than one already seen is dropped (a lower revision, or for feeds without
 *   revisions an older update time), as is the same event sent again after a reconnection;
 * - ShakePing may revise a young event several times a second, so a revision is passed on only
 *   when something visible changed (magnitude, place, depth, time, confidence, doubt) or every few
 *   seconds otherwise. That keeps the alarm, the speech and the history from churning.
 *
 * No Android types here. [now] is replaceable for tests.
 */
class FeedTracker(private val now: () -> Long = System::currentTimeMillis) {
    private class Seen(var last: Alert, var deliveredAt: Long, var ended: Boolean = false)

    private val events = object : LinkedHashMap<String, Seen>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>?) = size > 500
    }

    /** Whether to pass this event message on. */
    @Synchronized
    fun accept(a: Alert): Boolean {
        val seen = events[a.id]
        if (seen == null) { events[a.id] = Seen(a, now()); return true }
        if (seen.ended) return false
        val old = seen.last
        if (a.revision != null && old.revision != null) {
            if (a.revision <= old.revision) return false
        } else if (a.updatedMs != null && old.updatedMs != null && a.updatedMs <= old.updatedMs) {
            return false
        }
        if (!changed(old, a) && now() - seen.deliveredAt < QUIET_MS) return false
        seen.last = a
        seen.deliveredAt = now()
        return true
    }

    /** Marks the event as over (cancelled or final); returns whether it was known and still going. */
    @Synchronized
    fun end(id: String): Boolean {
        val seen = events[id] ?: return false
        if (seen.ended) return false
        seen.ended = true
        return true
    }

    @Synchronized
    fun last(id: String): Alert? = events[id]?.last

    private fun changed(old: Alert, new: Alert): Boolean {
        val a = old.quake; val b = new.quake
        if (a == null || b == null) return a != b
        fun differ(x: Double?, y: Double?, by: Double) = (x == null) != (y == null) || (x != null && y != null && kotlin.math.abs(x - y) >= by)
        val moved = a.epicenter != null && b.epicenter != null && Geo.distanceKm(a.epicenter, b.epicenter) >= 2
        return differ(a.magnitude, b.magnitude, 0.1) || moved || differ(a.depthKm, b.depthKm, 5.0) ||
            differ(a.originMs?.toDouble(), b.originMs?.toDouble(), 1000.0) || old.confidence != new.confidence ||
            old.magnitudeDoubtful != new.magnitudeDoubtful
    }

    companion object {
        /** An unchanged revision is still passed on after this long, so the "updated" time moves. */
        const val QUIET_MS = 5_000L
    }
}
