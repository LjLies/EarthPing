package io.github.ljlies.earthping

import io.github.ljlies.earthping.geo.LatLng
import io.github.ljlies.earthping.ui.NoticeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notification map's framing: both points inside the picture, with room around them. */
class NoticeMapTest {
    private val ratio = 2f
    private val w = 360 * ratio
    private val h = 180 * ratio

    private fun inside(p: Pair<Float, Float>) = p.first in w * 0.1f..w * 0.9f && p.second in h * 0.1f..h * 0.9f

    @Test fun framesUserAndEpicentre() {
        // Tonosí alert: Chitré and the epicentre offshore
        val user = LatLng(7.96, -80.43)
        val epi = LatLng(7.35, -80.03)
        val v = NoticeMap.frame(user, epi)
        assertTrue(inside(NoticeMap.pixel(user, v, ratio)))
        assertTrue(inside(NoticeMap.pixel(epi, v, ratio)))
    }

    @Test fun acrossTheDateLine() {
        val user = LatLng(-17.7, 178.0)
        val epi = LatLng(-18.5, -178.5)
        val v = NoticeMap.frame(user, epi)
        assertTrue(inside(NoticeMap.pixel(user, v, ratio)))
        assertTrue(inside(NoticeMap.pixel(epi, v, ratio)))
        assertTrue(v.zoom > 4)
    }

    @Test fun nearbyIsCappedAtZoom8() {
        val user = LatLng(41.9, 12.5)
        val v = NoticeMap.frame(user, LatLng(41.91, 12.51))
        assertEquals(8.0, v.zoom, 1e-9)
        val c = NoticeMap.pixel(v.center, v, ratio)
        assertEquals(w / 2, c.first, 0.5f)
        assertEquals(h / 2, c.second, 0.5f)
    }
}
