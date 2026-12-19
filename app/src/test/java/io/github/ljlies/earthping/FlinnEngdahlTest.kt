package io.github.ljlies.earthping

import io.github.ljlies.earthping.geo.FlinnEngdahl
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class FlinnEngdahlTest {
    private val tokyo = LatLng(35.677, 139.764)

    @Test fun matchesObspyAtEveryCellCentreAndGridVertex() {
        // Independent ObsPy 1.5.1 get_number(lon, lat) results, south to north,
        // west to east, encoded as unsigned big-endian two-byte geographic IDs.
        fun digest(latitudes: IntRange, longitudes: IntRange, offset: Double): String {
            val hash = MessageDigest.getInstance("SHA-256")
            for (lat in latitudes) for (lon in longitudes) {
                val id = FlinnEngdahl.region(LatLng(lat + offset, lon + offset))
                hash.update((id shr 8).toByte())
                hash.update(id.toByte())
            }
            return hash.digest().joinToString("") { "%02x".format(it) }
        }
        assertEquals("35b8fbe5df004853dfed9d4940c68d80577b2bc482845cd98eb203c06781c8b4",
            digest(-90..89, -180..179, 0.5))
        assertEquals("d71b8a89d4bb25fe1c66804a7ef3ebe010c6837cc088e599a9b20da11b3995e6",
            digest(-90..90, -180..180, 0.0))
    }

    @Test fun tokyoAndDistantOffshoreOrigins() {
        assertEquals(setOf(230), FlinnEngdahl.intersecting(tokyo, 0.0))
        assertEquals(228, FlinnEngdahl.region(LatLng(38.322, 142.369)))
        assertEquals(229, FlinnEngdahl.region(LatLng(37.0, 144.0)))
        val broad = FlinnEngdahl.intersecting(tokyo, 1300.0)
        assertTrue(broad.containsAll(listOf(230, 228, 229, 663, 241)))
        assertFalse(663 in FlinnEngdahl.intersecting(tokyo, 500.0))
    }

    @Test fun includesTouchedCellsWithoutRequiringTheirCentres() {
        // Find an equatorial edge where the two adjacent IDs differ.
        val lon = (1..179).first {
            FlinnEngdahl.region(LatLng(0.5, it - 0.1)) != FlinnEngdahl.region(LatLng(0.5, it + 0.1))
        }.toDouble()
        val west = LatLng(0.5, lon - 0.01)
        val edge = LatLng(0.5, lon)
        val left = FlinnEngdahl.region(west)
        val right = FlinnEngdahl.region(edge)
        assertEquals(setOf(left), FlinnEngdahl.intersecting(west, 0.1))
        assertEquals(setOf(left, right), FlinnEngdahl.intersecting(edge, 0.0))
        assertEquals(setOf(left, right), FlinnEngdahl.intersecting(west, Geo.distanceKm(west, edge)))
    }

    @Test fun wrapAndPolesIncludeEverySampledBearing() {
        for (lat in listOf(-89.5, -23.5, 0.1, 45.0, 89.5)) {
            val centre = LatLng(lat, -180.0)
            val ids = FlinnEngdahl.intersecting(centre, 350.0)
            assertEquals(ids, FlinnEngdahl.intersecting(centre.copy(lon = 180.0), 350.0))
            for (p in Geo.circle(centre, 350.0, 360)) assertTrue(FlinnEngdahl.region(p) in ids)
        }
    }

    @Test fun invalidInput() {
        assertThrows(IllegalArgumentException::class.java) { FlinnEngdahl.region(LatLng(91.0, 0.0)) }
        assertThrows(IllegalArgumentException::class.java) { FlinnEngdahl.intersecting(tokyo, Double.NaN) }
    }
}
