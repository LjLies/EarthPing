package io.github.ljlies.earthping.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.LocalQuake
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.geo.LatLng
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.tan

/**
 * A still picture of the offline map for the "earthquake nearby" notification: the intensity
 * areas, the epicentre and the user, as on the alert screen but without the moving waves.
 */
object NoticeMap {
    /** Size in dp; the notification shows big pictures at about 2:1. */
    private const val W = 360
    private const val H = 180
    private const val TILE = 512.0
    /** Kept until their picture is ready, so they aren't collected while rendering. */
    private val running = HashSet<MapSnapshotter>()

    /** Renders on the main thread and calls [done] there, with null if MapLibre can't. */
    fun render(ctx: Context, q: LocalQuake, done: (Bitmap?) -> Unit) = Handler(Looper.getMainLooper()).post {
        try {
            val app = ctx.applicationContext
            val ratio = app.resources.displayMetrics.density.coerceIn(1.5f, 3f)
            val epi = q.epicenter
            val view = frame(q.user, epi)
            if (!OfflineMap.supported(app)) { done(null); return@post }
            MapLibre.getInstance(app)
            val options = MapSnapshotter.Options(W, H)
                .withStyleBuilder(Style.Builder().fromUri("asset://map/style.json"))
                .withCameraPosition(CameraPosition.Builder().target(OfflineMap.ll(view.center)).zoom(view.zoom).build())
                .withPixelRatio(ratio)
                .withLogo(false)
            val snapshotter = MapSnapshotter(app, options)
            running += snapshotter
            snapshotter.start({ snap ->
                running -= snapshotter
                val bmp = try {
                    snap.bitmap.copy(Bitmap.Config.ARGB_8888, true).also { draw(app, Canvas(it), q, view, ratio) }
                } catch (e: Exception) {
                    EventLog.log("Notification map failed: $e"); null
                }
                done(bmp)
            }, { err ->
                running -= snapshotter
                EventLog.log("Notification map failed: $err")
                done(null)
            })
        } catch (e: Throwable) {
            EventLog.log("Notification map unavailable: $e")
            done(null)
        }
    }

    class View(val center: LatLng, val zoom: Double)

    /** Frames the user and the epicentre, with room around them; nearby, zoom 8. */
    fun frame(user: LatLng, epi: LatLng?): View {
        if (epi == null) return View(user, 8.0)
        val e = LatLng(epi.lat, user.lon + wrap(epi.lon - user.lon))
        val x1 = worldX(user.lon); val x2 = worldX(e.lon)
        val y1 = worldY(user.lat); val y2 = worldY(e.lat)
        val dx = kotlin.math.abs(x1 - x2).coerceAtLeast(1e-9)
        val dy = kotlin.math.abs(y1 - y2).coerceAtLeast(1e-9)
        // The two points fill at most 60% of the width and height.
        val zoom = log2(minOf(W * 0.6 / dx, H * 0.6 / dy)).coerceIn(1.0, 8.0)
        val cx = (x1 + x2) / 2
        val cy = (y1 + y2) / 2
        return View(LatLng(latOfWorldY(cy), lonOfWorldX(cx)), zoom)
    }

    private fun wrap(d: Double) = ((d + 540) % 360) - 180

    // Web Mercator at zoom 0, in MapLibre's 512-px tiles.
    private fun worldX(lon: Double) = (lon + 180) / 360 * TILE
    private fun worldY(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return (1 - ln(tan(r) + 1 / kotlin.math.cos(r)) / PI) / 2 * TILE
    }
    private fun lonOfWorldX(x: Double) = x / TILE * 360 - 180
    private fun latOfWorldY(y: Double) = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * y / TILE))))

    /** Position in the picture's pixels of [p], for [view] at [ratio] pixels per dp. */
    fun pixel(p: LatLng, view: View, ratio: Float): Pair<Float, Float> {
        val scale = Math.pow(2.0, view.zoom) * ratio
        val lon = view.center.lon + wrap(p.lon - view.center.lon)
        val x = (worldX(lon) - worldX(view.center.lon)) * scale + W * ratio / 2
        val y = (worldY(p.lat) - worldY(view.center.lat)) * scale + H * ratio / 2
        return x.toFloat() to y.toFloat()
    }

    private fun draw(ctx: Context, c: Canvas, q: LocalQuake, view: View, ratio: Float) {
        // Intensity areas, weakest first: III yellow, IV orange, V+ red (as on the alert screen)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * ratio }
        for (contour in q.alert.contours.sortedBy { it.mmi }) {
            val rgb = when { contour.mmi >= 5 -> 0xD32F2F; contour.mmi == 4 -> 0xFF9800; else -> 0xFFEB3B }
            fill.color = 0x55000000 or rgb
            line.color = 0xFF000000.toInt() or rgb
            val rings = contour.rings + contour.circles.map { Geo.circle(it.center, it.radiusM / 1000.0) }
            for (r in rings) {
                if (r.size < 3) continue
                val path = Path()
                r.forEachIndexed { i, p ->
                    val (x, y) = pixel(p, view, ratio)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                c.drawPath(path, fill)
                c.drawPath(path, line)
            }
        }
        // The user: a blue dot with a white ring
        val (ux, uy) = pixel(q.user, view, ratio)
        c.drawCircle(ux, uy, 9f * ratio, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        c.drawCircle(ux, uy, 6.5f * ratio, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E88E5.toInt() })
        // The epicentre
        q.epicenter?.let { e ->
            val (ex, ey) = pixel(e, view, ratio)
            ContextCompat.getDrawable(ctx, R.drawable.ic_epicenter)?.let { d ->
                val half = (14 * ratio).toInt()
                d.setBounds(ex.toInt() - half, ey.toInt() - half, ex.toInt() + half, ey.toInt() + half)
                d.draw(c)
            }
        }
    }
}
