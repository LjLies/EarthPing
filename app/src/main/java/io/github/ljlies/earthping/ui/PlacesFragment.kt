package io.github.ljlies.earthping.ui

import android.content.Intent
import android.os.Bundle
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.DragEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.service.ListenerService
import io.github.ljlies.earthping.service.ServiceStatus
import java.util.Locale

/** My location stays first. Only the watched list is reorderable. */
class PlacesFragment : Fragment(R.layout.fragment_places) {
    private lateinit var prefs: Prefs

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        prefs = Prefs(requireContext())
        view.findViewById<View>(R.id.edit_my_location).setOnClickListener {
            startActivity(Intent(requireContext(), LocationActivity::class.java))
        }
        // A floating button, or on a TV one within the page, where the remote gets to it in order
        val tv = Tv.isTv(requireContext())
        val (add, other) = listOf(R.id.add_place, R.id.add_place_inline).let { if (tv) it.reversed() else it }
        view.findViewById<View>(other).visibility = View.GONE
        view.findViewById<View>(add).setOnClickListener {
            startActivity(LocationActivity.watched(requireContext(), null))
        }
    }

    override fun onResume() {
        super.onResume()
        ServiceStatus.addListener(statusChanged)
        val manual = prefs.manualLocation?.takeIf { prefs.manualLocationEnabled }
        val summary = if (manual == null) getString(R.string.location_auto_summary) else {
            val name = prefs.manualLocationName?.takeIf { it.isNotBlank() }
                ?: String.format(Locale.US, "%.4f, %.4f", manual.lat, manual.lon)
            getString(R.string.location_manual_summary, name)
        }
        requireView().findViewById<TextView>(R.id.my_location_summary).text = summary
        render()
    }

    private val statusChanged: () -> Unit = {
        view?.post { if (isResumed && !isHidden && view != null) refreshMonitoring() }
    }

    override fun onPause() {
        ServiceStatus.removeListener(statusChanged)
        super.onPause()
    }

    // Refresh in place so reconnects do not interrupt a drag or TV focus.
    private fun refreshMonitoring() {
        val snapshot = Monitoring(prefs)
        val entries = snapshot.watches.associateBy { it.id }
        val list = requireView().findViewById<LinearLayout>(R.id.watched_list)
        fun bindWave(button: ImageButton, id: String?, name: String, warning: Boolean) {
            button.visibility = View.VISIBLE
            button.setImageResource(if (warning) R.drawable.ic_early_warning else R.drawable.ic_early_warning_off)
            val state = getString(if (warning) R.string.warning_connected else R.string.monitor_no_warning)
            button.contentDescription = "$name · $state · ${getString(R.string.monitoring)}"
            button.setOnClickListener { showMonitoring(requireContext(), prefs, id) }
        }
        bindWave(requireView().findViewById(R.id.personal_wave), null, getString(R.string.my_location),
            snapshot.routes(null).any { it.earlyWarning })
        requireView().findViewById<Button>(R.id.review_sources).apply {
            visibility = if (snapshot.policy.pending.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { startActivity(Intent(requireContext(), SourcesActivity::class.java)) }
        }
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i)
            val entry = entries[row.tag as String] ?: continue
            val routes = snapshot.routes(entry)
            val warning = routes.any { it.earlyWarning }
            bindWave(row.findViewById(R.id.warning_wave), entry.id, entry.place.name, warning)
            val hasFeed = snapshot.policy.activeFeeds.isNotEmpty()
            val note = when {
                routes.none { it.status != R.string.monitor_no_slot } -> R.string.no_place_source
                !hasFeed && entry.radiusKm > 0 -> R.string.centre_only
                routes.any { it.limitedPush } -> R.string.live_rules
                else -> null
            }
            val rules = listOfNotNull(
                if (entry.radiusKm > 0) getString(R.string.watch_km, entry.radiusKm) else null,
                if (hasFeed) entry.rules.minMmi?.let { "MMI " + Geo.roman(it.toDouble()) + "+" } else null,
                if (hasFeed) entry.rules.minMagnitude?.let { "M$it+" } else null,
                note?.let { getString(it) }
            ).joinToString(" · ")
            val state = when {
                warning -> R.string.warning_connected
                routes.any { it.available } -> R.string.source_catalogue
                routes.any { it.status == R.string.state_connecting } -> R.string.state_connecting
                else -> R.string.monitor_no_warning
            }
            row.findViewById<TextView>(R.id.row_detail).text =
                listOf(rules, getString(state)).filter { it.isNotEmpty() }.joinToString("\n")
        }
    }

    // MainActivity hides tabs without pausing them. Feed settings may have changed.
    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isResumed) render()
    }

    private fun render(focusId: String? = null, control: Int = R.id.edit_place) {
        val list = requireView().findViewById<LinearLayout>(R.id.watched_list)
        val tv = Tv.isTv(requireContext())
        // Keep the same view instances so ChangeBounds follows each place across a swap.
        val rows = (0 until list.childCount).map { list.getChildAt(it) }.associateBy { it.tag }
        if (focusId != null) TransitionManager.beginDelayedTransition(list, ChangeBounds().setDuration(280))
        list.removeAllViews()
        val entries = prefs.watchedPlaces
        requireView().findViewById<View>(R.id.drag_hint).visibility =
            if (tv || entries.size < 2) View.GONE else View.VISIBLE
        entries.forEachIndexed { index, entry ->
            val row = rows[entry.id] ?: layoutInflater.inflate(R.layout.row_place, list, false)
            row.tag = entry.id
            list.addView(row)
            val point = entry.place
            row.findViewById<TextView>(R.id.row_title).text = point.name
            val edit = row.findViewById<View>(R.id.edit_place)
            edit.setOnClickListener { startActivity(LocationActivity.watched(requireContext(), entry.id)) }
            // The row stays under the finger where it was touched, instead of jumping to its centre.
            val touch = android.graphics.Point(row.width / 2, row.height / 2)
            val follow = View.OnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    val at = IntArray(2).also(row::getLocationOnScreen)
                    touch.set((e.rawX - at[0]).toInt(), (e.rawY - at[1]).toInt())
                }
                false
            }
            val drag = View.OnLongClickListener {
                val shadow = object : View.DragShadowBuilder(row) {
                    override fun onProvideShadowMetrics(size: android.graphics.Point, at: android.graphics.Point) {
                        size.set(row.width, row.height)
                        at.set(touch.x.coerceIn(0, row.width), touch.y.coerceIn(0, row.height))
                    }
                }
                it.startDragAndDrop(android.content.ClipData.newPlainText("", ""), shadow, entry, 0)
            }
            edit.setOnLongClickListener(if (tv) null else drag)
            edit.setOnTouchListener(if (tv) null else follow)
            row.findViewById<View>(R.id.reorder).apply {
                visibility = if (tv || entries.size < 2) View.GONE else View.VISIBLE
                contentDescription = getString(R.string.reorder_place, point.name)
                setOnLongClickListener(drag)
                setOnTouchListener(follow)
                setOnClickListener { anchor ->
                    val menu = PopupMenu(requireContext(), anchor)
                    fun item(label: Int, to: Int) {
                        if (to in entries.indices) {
                            menu.menu.add(getString(label, point.name)).setOnMenuItemClickListener {
                                move(entry.id, to, R.id.reorder)
                                true
                            }
                        }
                    }
                    item(R.string.move_up, index - 1)
                    item(R.string.move_down, index + 1)
                    menu.show()
                }
            }
            row.findViewById<View>(R.id.remove_place).apply {
                contentDescription = getString(R.string.remove_place) + ", " + point.name
                setOnClickListener {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(getString(R.string.remove_place_question, point.name))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.remove_place) { _, _ ->
                            prefs.watchedPlaces = prefs.watchedPlaces.filterNot { it.id == entry.id }
                            render()
                            ListenerService.refresh(requireContext())
                        }.show()
                }
            }
            row.setOnDragListener { target, event ->
                val source = event.localState as? WatchedPlace ?: return@setOnDragListener false
                when (event.action) {
                    DragEvent.ACTION_DRAG_ENTERED -> target.alpha = 0.6f
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> target.alpha = 1f
                    DragEvent.ACTION_DROP -> {
                        target.alpha = 1f
                        list.post { if (view != null) move(source.id, index, R.id.edit_place) }
                    }
                }
                true
            }
            fun arrow(id: Int, label: Int, destination: Int) {
                row.findViewById<Button>(id).apply {
                    visibility = if (tv) View.VISIBLE else View.GONE
                    isEnabled = destination in entries.indices
                    contentDescription = getString(label, point.name)
                    setOnClickListener { move(entry.id, destination, id) }
                }
            }
            arrow(R.id.move_up, R.string.move_up, index - 1)
            arrow(R.id.move_down, R.string.move_down, index + 1)
            if (entry.id == focusId) {
                val next = row.findViewById<View>(control).takeIf { it.isEnabled } ?: edit
                next.requestFocus()
            }
        }
        refreshMonitoring()
    }

    private fun move(id: String, destination: Int, control: Int) {
        val entries = prefs.watchedPlaces.toMutableList()
        val from = entries.indexOfFirst { it.id == id }
        if (from < 0 || from == destination || destination !in entries.indices) return
        entries.add(destination, entries.removeAt(from))
        prefs.watchedPlaces = entries
        render(id, control)
        ListenerService.refresh(requireContext())
    }
}
