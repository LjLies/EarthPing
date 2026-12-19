package io.github.ljlies.earthping.provider

import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** One geographic selector per filter. A point only represents the centre. */
sealed interface WireArea {
    data class Point(val centre: LatLng) : WireArea
    data class Circle(val centre: LatLng, val radiusKm: Double) : WireArea

    /** Inclusive bounds. West > east represents a single box across the date line. */
    data class Box(val south: Double, val west: Double, val north: Double, val east: Double) : WireArea
}

/**
 * Translate an already chosen filter footprint. Any allowance for distant origins belongs
 * to filter planning, before this step. Always match incoming events against the original watch.
 */
sealed interface AreaGeometry {
    // Decimal precision here is for the wire, independent of the stored coordinates.
    fun translate(centre: LatLng, radiusKm: Double): WireArea

    object Point : AreaGeometry {
        override fun translate(centre: LatLng, radiusKm: Double) = WireArea.Point(centre)
    }

    /** Fixed padding avoids disclosing the exact displacement of the rounded centre. */
    data class Circle(val decimals: Int, val paddingKm: Double) : AreaGeometry {
        private val scale = scaleFor(decimals)

        init {
            // Half a grid step on each axis. A spherical path along the coordinate
            // diagonal is at most as long as it would be in an equatorial grid.
            val maxShift = Geo.EARTH_RADIUS_KM * Math.toRadians(0.5 / scale) * kotlin.math.sqrt(2.0)
            require(paddingKm.isFinite() && paddingKm >= maxShift)
        }

        override fun translate(centre: LatLng, radiusKm: Double): WireArea.Circle {
            require(radiusKm.isFinite() && radiusKm >= 0)
            fun rounded(value: Double) = Math.round(value * scale) / scale
            return WireArea.Circle(LatLng(rounded(centre.lat), rounded(centre.lon)), radiusKm + paddingKm)
        }
    }

    data class Rectangle(val decimals: Int, val supportsWrap: Boolean) : AreaGeometry {
        private val scale = scaleFor(decimals)

        override fun translate(centre: LatLng, radiusKm: Double): WireArea.Box {
            require(radiusKm.isFinite() && radiusKm >= 0)
            require(centre.lat in -90.0..90.0 && centre.lon in -180.0..180.0)
            fun lower(value: Double) = floor(value * scale) / scale
            fun upper(value: Double) = ceil(value * scale) / scale
            val angle = radiusKm / Geo.EARTH_RADIUS_KM
            val latitudeSpan = Math.toDegrees(angle)
            val south = lower(centre.lat - latitudeSpan).coerceAtLeast(-90.0)
            val north = upper(centre.lat + latitudeSpan).coerceAtMost(90.0)
            fun allLongitudes() = WireArea.Box(south, -180.0, north, 180.0)
            if (centre.lat - latitudeSpan <= -90 || centre.lat + latitudeSpan >= 90) return allLongitudes()

            // The extreme longitudes are tangencies, generally not the due east/west destinations.
            val ratio = sin(angle) / cos(Math.toRadians(centre.lat))
            val longitudeSpan = Math.toDegrees(asin(ratio.coerceAtMost(1.0)))
            val west = centre.lon - longitudeSpan
            val east = centre.lon + longitudeSpan
            if (!supportsWrap && (west < -180 || east > 180)) return allLongitudes()
            return WireArea.Box(south, lower(if (west < -180) west + 360 else west),
                north, upper(if (east > 180) east - 360 else east))
        }
    }
}

private fun scaleFor(decimals: Int): Double {
    require(decimals in 0..9)
    return 10.0.pow(decimals)
}
