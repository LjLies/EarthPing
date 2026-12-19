package io.github.ljlies.earthping.alert

import io.github.ljlies.earthping.geo.Geo

/** Local rules for a watched circle. Either enabled rule can match the event. */
data class QuakeRules(val minMmi: Int? = null, val minMagnitude: Double? = null) {
    init {
        require(minMmi != null || minMagnitude != null)
        require(minMmi == null || minMmi in 1..10)
        require(minMagnitude == null || minMagnitude.isFinite())
    }

    /** [distanceKm] is surface distance from the centre to the epicentre. */
    fun evaluate(distanceKm: Double, radiusKm: Double, magnitude: Double, depthKm: Double?): Match {
        require(radiusKm.isFinite() && radiusKm >= 0)
        // ShakePing uses the closest point in the circle and rounds MMI before comparing.
        val nearest = (distanceKm - radiusKm).coerceAtLeast(0.0)
        val mmi = Geo.estimateMmi(magnitude, Geo.hypocentralKm(nearest, depthKm))
        return Match(
            mmi,
            minMmi != null && Math.round(mmi) >= minMmi,
            minMagnitude != null && distanceKm <= radiusKm && magnitude >= minMagnitude,
        )
    }

    data class Match(val mmi: Double, val shaking: Boolean, val epicentre: Boolean) {
        val matches get() = shaking || epicentre
    }
}
