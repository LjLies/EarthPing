package io.github.ljlies.earthping.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Offline 1995 geographic IDs. These are recommendation hints, never alert geofences. */
object FlinnEngdahl {
    private data class Run(val start: Int, val id: Int)

    // Indexed by hemisphere, absolute integer latitude and longitude sign. Adjacent
    // cells with the same region form a single rectangle within that latitude band.
    private val rows by lazy {
        requireNotNull(javaClass.getResourceAsStream("/fe1995.txt")).bufferedReader().useLines { lines ->
            lines.map { line ->
                line.split(' ').map {
                    Run(it.substringBefore(':').toInt(), it.substringAfter(':').toInt())
                }.also { row ->
                    check(row.first().start == 0 && row.all { it.id in 1..757 && it.start in 0..180 })
                    check(row.zipWithNext().all { (a, b) -> a.start < b.start })
                }
            }.toList().also { check(it.size == 364) }
        }
    }

    /** ObsPy selects the quadrant before truncating absolute degrees. Both date lines use +180. */
    fun region(point: LatLng): Int {
        require(point.lat in -90.0..90.0 && point.lon in -180.0..180.0)
        val lon = if (point.lon == -180.0) 180.0 else point.lon
        val row = (if (point.lat < 0) 182 else 0) + 2 * abs(point.lat).toInt() + (if (lon < 0) 1 else 0)
        return rows[row].last { it.start <= abs(lon) }.id
    }

    /** All cells touched by a closed disc, including both sides of shared boundaries.
     * [radiusKm] is the caller's search envelope. No extra fringe buffer is applied. */
    fun intersecting(centre: LatLng, radiusKm: Double): Set<Int> {
        require(radiusKm.isFinite() && radiusKm >= 0)
        val ids = mutableSetOf(region(centre))
        val latitude = Math.toRadians(centre.lat)
        val span = Math.toDegrees(radiusKm / Geo.EARTH_RADIUS_KM)
        for ((index, row) in rows.withIndex()) {
            val lat = index / 2 % 91
            val south = if (index < 182) lat else maxOf(-90, -lat - 1)
            val north = if (index < 182) minOf(90, lat + 1) else -lat
            if (south > centre.lat + span + 1e-10 || north < centre.lat - span - 1e-10) continue
            for ((i, run) in row.withIndex()) {
                if (run.id in ids) continue
                val end = row.getOrNull(i + 1)?.start ?: 180
                val west = if (index % 2 == 0) run.start else -end
                val east = if (index % 2 == 0) end else -run.start
                if (centre.lon in west.toDouble()..east.toDouble() && centre.lat in south.toDouble()..north.toDouble()) {
                    ids.add(run.id)
                    continue
                }
                // Closest meridian modulo 360. On it, maximise the dot product
                // sin(lat0) sin(lat) + cos(lat0) cos(deltaLon) cos(lat).
                val lon = when {
                    centre.lon in west.toDouble()..east.toDouble() -> centre.lon
                    cos(Math.toRadians(centre.lon - west)) >= cos(Math.toRadians(centre.lon - east)) -> west.toDouble()
                    else -> east.toDouble()
                }
                val best = Math.toDegrees(atan2(sin(latitude), cos(latitude) * cos(Math.toRadians(centre.lon - lon))))
                fun touches(y: Double) = Geo.distanceKm(centre, LatLng(y, lon)) <= radiusKm + 1e-7
                // For far-side meridians the maximum can be at either endpoint.
                if (touches(south.toDouble()) || touches(north.toDouble()) ||
                    (best in south.toDouble()..north.toDouble() && touches(best))) ids.add(run.id)
            }
        }
        return ids
    }
}
