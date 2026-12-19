package io.github.ljlies.earthping.ui

import android.content.Intent
import android.os.Bundle
import android.view.DragEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedRequest
import io.github.ljlies.earthping.service.ListenerService
import java.util.Locale

/** My location stays first. Only the watched list is reorderable. */
class PlacesFragment : Fragment(R.layout.fragment_places) {
    private lateinit var prefs: Prefs

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        prefs = Prefs(requireContext())
        view.findViewById<Button>(R.id.edit_my_location).setOnClickListener {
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
        requireView().findViewById<Button>(R.id.edit_my_location).apply {
            text = summary
            contentDescription = getString(R.string.my_location) + ", " + summary
        }
        render()
    }

    // MainActivity hides tabs without pausing them. Feed settings may have changed.
    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isResumed) render()
    }

    private fun render(focusId: String? = null, control: Int = R.id.edit_place) {
        val list = requireView().findViewById<LinearLayout>(R.id.watched_list)
        list.removeAllViews()
        val entries = prefs.watchedPlaces
        val me = prefs.effectiveLocation()
        val cells = Places.googleCells(me?.let { Place("", it.lat, it.lon) }, entries.map { it.place })
            .map { it.token }.toSet()
        val hasFeed = FeedAddress.url(prefs.feedServer) != null
        val push = FeedRequest.pushPoints(me, entries.map { it.place.latLng }).toSet()
        entries.forEachIndexed { index, entry ->
            val row = layoutInflater.inflate(R.layout.row_place, list, false)
            list.addView(row)
            val point = entry.place
            row.findViewById<TextView>(R.id.row_title).text = point.name
            val note = when {
                point.token in cells -> null
                !hasFeed -> R.string.no_place_source
                prefs.feedPush && FeedRequest.pushPoint(point.latLng) !in push -> R.string.live_only
                else -> R.string.feed_only
            }
            row.findViewById<TextView>(R.id.row_detail).text = listOfNotNull(
                String.format(Locale.US, "%.3f, %.3f", point.lat, point.lon), note?.let { getString(it) }
            ).joinToString(" · ")
            val edit = row.findViewById<View>(R.id.edit_place)
            edit.setOnClickListener { startActivity(LocationActivity.watched(requireContext(), entry.id)) }
            edit.setOnLongClickListener {
                it.startDragAndDrop(android.content.ClipData.newPlainText("", ""), View.DragShadowBuilder(row), entry, 0)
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
