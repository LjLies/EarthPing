package io.github.ljlies.earthping.ui

import android.app.Activity
import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import io.github.ljlies.earthping.R

/**
 * Android TV and Google TV, driven by a remote. Everything here changes the
 * app only on such devices; phones and tablets behave as before.
 */
object Tv {
    /** An Android TV (or Google TV) device, used with a remote. */
    fun isTv(c: Context): Boolean =
        c.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            c.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    /** Whether a system screen exists for [intent]: TVs leave out many of the phone's settings pages. */
    fun canOpen(c: Context, intent: Intent): Boolean =
        try { intent.resolveActivity(c.packageManager) != null } catch (_: Exception) { false }

    fun dp(c: Context, v: Float) = (v * c.resources.displayMetrics.density).toInt()

    /** Draws a clearly visible ring around the focused view in every activity, on TVs only. */
    fun register(app: Application) {
        if (!isTv(app)) return
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) { FocusRing.attach(a) }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /**
     * Material's own focus highlight is a faint tint, hard to see from a sofa. This adds a thick
     * ring, drawn in the window's overlay so no layout changes, and follows the focused view as
     * it moves or scrolls.
     */
    private class FocusRing(private val root: View) : ViewTreeObserver.OnPreDrawListener {
        private val ring = GradientDrawable().apply {
            setColor(0)
            cornerRadius = dp(root.context, 12f).toFloat()
        }
        private val pad = dp(root.context, 3f)
        private val rect = Rect()
        private var shown = false

        init {
            val dark = (root.context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES ||
                root.context is AlertActivity
            ring.setStroke(dp(root.context, 3f), root.context.getColor(if (dark) R.color.focus_ring_dark else R.color.focus_ring))
        }

        override fun onPreDraw(): Boolean {
            val f = root.findFocus()
            if (f == null || !f.isShown || f.width == 0 || f === root) {
                if (shown) { root.overlay.remove(ring); shown = false }
                return true
            }
            f.getDrawingRect(rect)
            try {
                (root as? android.view.ViewGroup)?.offsetDescendantRectToMyCoords(f, rect)
            } catch (_: IllegalArgumentException) {
                return true
            }
            rect.inset(-pad, -pad)
            if (!shown) { root.overlay.add(ring); shown = true }
            if (ring.bounds != rect) ring.bounds = Rect(rect)
            return true
        }

        companion object {
            fun attach(a: Activity) {
                val root = a.window?.decorView ?: return
                if (root.getTag(R.id.focus_ring) != null) return
                val r = FocusRing(root)
                root.setTag(R.id.focus_ring, r)
                root.viewTreeObserver.addOnPreDrawListener(r)
            }
        }
    }
}
