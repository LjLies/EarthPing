package io.github.ljlies.earthping.ui

import android.content.Intent
import android.os.Bundle
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.DragEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.feed.planPush
import io.github.ljlies.earthping.geo.Geo
import io.github.ljlies.earthping.service.ListenerService
import java.util.Locale

/** My location stays first. Only the watched list is reorderable. */
class PlacesFragment : Fragment(R.layout.fragment_places) {
    private lateinit var prefs: Prefs

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        prefs = Prefs(requireContext())
        view.findViewById<View>(R.id.edit_my_location).setOnClickListener {
            startActivity(Intent(requireContext(), LocationActivity::class.java))
        }
        view.findViewById<Button>(R.id.add_place).setOnClickListener {
            startActivity(LocationActivity.watched(requireContext(), null))
        }
    }

    override fun onResume() {
        super.onResume()
        val manual = prefs.manualLocation?.takeIf { prefs.manualLocationEnabled }
        val summary = if (manual == null) getString(R.string.location_auto_summary) else {
            val name = prefs.manualLocationName?.takeIf { it.isNotBlank() }
                ?: String.format(Locale.US, "%.4f, %.4f", manual.lat, manual.lon)
            getString(R.string.location_manual_summary, name)
        }
        requireView().findViewById<TextView>(R.id.my_location_summary).text = summary
        render()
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
        val me = prefs.effectiveLocation()
        val policy = SourcePolicy(prefs)
        val cells = if (policy.googleEnabled) Places.googleCells(me?.let { Place("", it.lat, it.lon) }, entries)
            .map { it.token }.toSet() else emptySet()
        requireView().findViewById<Button>(R.id.review_sources).apply {
            visibility = if (policy.pending.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { startActivity(Intent(requireContext(), SourcesActivity::class.java)) }
        }
        val hasFeed = policy.activeFeeds.isNotEmpty()
        val push = planPush(me, entries)
        entries.forEachIndexed { index, entry ->
            val row = rows[entry.id] ?: layoutInflater.inflate(R.layout.row_place, list, false)
            row.tag = entry.id
            list.addView(row)
            val point = entry.place
            row.findViewById<TextView>(R.id.row_title).text = point.name
            val note = when {
                !hasFeed && point.token !in cells -> R.string.no_place_source
                !hasFeed && entry.radiusKm > 0 -> R.string.centre_only
                hasFeed && prefs.feedPush && entry.id in push.incomplete -> R.string.live_rules
                point.token !in cells -> R.string.feed_only
                else -> null
            }
            row.findViewById<TextView>(R.id.row_detail).text = listOfNotNull(
                String.format(Locale.US, "%.3f, %.3f", point.lat, point.lon),
                if (entry.radiusKm > 0) getString(R.string.watch_km, entry.radiusKm) else null,
                if (hasFeed) entry.rules.minMmi?.let { "MMI " + Geo.roman(it.toDouble()) + "+" } else null,
                if (hasFeed) entry.rules.minMagnitude?.let { "M$it+" } else null,
                note?.let { getString(it) }
            ).joinToString(" · ")
            val edit = row.findViewById<View>(R.id.edit_place)
            edit.setOnClickListener { startActivity(LocationActivity.watched(requireContext(), entry.id)) }
            val drag = View.OnLongClickListener {
                it.startDragAndDrop(android.content.ClipData.newPlainText("", ""), View.DragShadowBuilder(row), entry, 0)
            }
            edit.setOnLongClickListener(if (tv) null else drag)
            row.findViewById<View>(R.id.reorder).apply {
                visibility = if (tv || entries.size < 2) View.GONE else View.VISIBLE
                contentDescription = getString(R.string.reorder_place, point.name)
                setOnLongClickListener(drag)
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
                        .setTitle(point.name)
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
