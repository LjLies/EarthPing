package io.github.ljlies.earthping.ui

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.doOnPreDraw
import androidx.core.widget.NestedScrollView

/**
 * Drags [row] up and down within [list]: it follows the finger and the others make room for it.
 * Near the top or bottom of [scroll] the page scrolls along. [drop] gets the new position and
 * reorders the list's views to match.
 */
@SuppressLint("ClickableViewAccessibility") // The rows offer accessibility actions instead
internal class RowDrag(
    private val list: LinearLayout,
    private val row: View,
    private val scroll: NestedScrollView,
    private val drop: (Int) -> Unit,
) {
    private var active = false
    private var fingerY = 0f
    private var startY = 0f
    private var startScroll = 0
    private var from = 0
    private var to = 0

    /** Starts as soon as the handle is touched. */
    val fromHandle = View.OnTouchListener { _, e ->
        fingerY = e.rawY
        if (e.actionMasked == MotionEvent.ACTION_DOWN) start() else follow(e)
        true
    }

    /** Watches the touches of a row, which taps and scrolls as usual until [start] is called. */
    val fromRow = View.OnTouchListener { view, e ->
        fingerY = e.rawY
        val dragging = active
        if (dragging) follow(e)
        if (dragging && !active) view.isPressed = false
        dragging
    }

    fun start() {
        if (active) return
        active = true
        from = list.indexOfChild(row)
        to = from
        startY = fingerY
        startScroll = scroll.scrollY
        row.parent.requestDisallowInterceptTouchEvent(true)
        row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        row.translationZ = 8 * row.resources.displayMetrics.density
        row.alpha = 0.9f
        row.postOnAnimation(edgeScroll)
    }

    private fun follow(e: MotionEvent) {
        if (!active) return // Dropping takes the row out of the list for a moment, which cancels its touch
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> place()
            MotionEvent.ACTION_UP -> end(to)
            MotionEvent.ACTION_CANCEL -> end(from)
        }
    }

    private fun place() {
        val lowest = list.height - row.bottom
        row.translationY = (fingerY - startY + scroll.scrollY - startScroll)
            .coerceIn(-row.top.toFloat(), lowest.toFloat())
        // A row gives way once the leading edge of the dragged one passes its middle
        val top = row.top + row.translationY
        val target = (0 until list.childCount).count { i ->
            val middle = list.getChildAt(i).let { it.top + it.height / 2f }
            if (i < from) middle < top else i > from && middle < top + row.height
        }
        if (target == to) return
        to = target
        val room = (row.height + (row.layoutParams as LinearLayout.LayoutParams).topMargin).toFloat()
        for (i in 0 until list.childCount) if (i != from) list.getChildAt(i).animate().setDuration(180).translationY(when (i) {
            in from + 1..to -> -room
            in to until from -> room
            else -> 0f
        })
        row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private val edgeScroll = object : Runnable {
        override fun run() {
            if (!active) return
            val at = IntArray(2).also(scroll::getLocationOnScreen)[1]
            val density = row.resources.displayMetrics.density
            val edge = 72 * density
            val step = (6 * density).toInt()
            val before = scroll.scrollY
            if (fingerY < at + edge) scroll.scrollBy(0, -step)
            else if (fingerY > at + scroll.height - edge) scroll.scrollBy(0, step)
            if (scroll.scrollY != before) place()
            row.postOnAnimation(this)
        }
    }

    private fun end(target: Int) {
        active = false
        row.parent.requestDisallowInterceptTouchEvent(false)
        val shown = row.top + row.translationY
        for (i in 0 until list.childCount) if (list.getChildAt(i) !== row) list.getChildAt(i).apply {
            animate().cancel()
            if (target != from) translationY = 0f else animate().setDuration(180).translationY(0f)
        }
        if (target != from) drop(target)
        // From under the finger to its new place, once the list has been laid out again
        row.doOnPreDraw {
            it.translationY = shown - it.top
            it.animate().setDuration(180).translationY(0f).translationZ(0f).alpha(1f)
        }
        row.invalidate()
    }
}
