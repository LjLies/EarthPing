package io.github.ljlies.earthping.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.alert.AlertHistory
import io.github.ljlies.earthping.service.ListenerService
import io.github.ljlies.earthping.service.ServiceStatus
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.feed.FeedConnection
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** The main pane: connection state, areas listened to, test alert and recent alerts. */
class StatusFragment : Fragment() {
    private lateinit var prefs: Prefs
    private lateinit var root: View
    private val handler = Handler(Looper.getMainLooper())
    private var binding = false
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_status, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        root = view
        prefs = Prefs(requireContext())

        view.findViewById<MaterialSwitch>(R.id.service_switch).setOnCheckedChangeListener { sw, on ->
            if (binding) return@setOnCheckedChangeListener
            if (on) {
                if (Disclaimer.needed(requireActivity())) {
                    binding = true
                    sw.isChecked = false
                    binding = false
                }
                Disclaimer.ensure(requireActivity(), { setAlerts(true) })
            } else {
                // Turning warnings off by accident would be dangerous: ask first.
                binding = true
                sw.isChecked = true
                binding = false
                MaterialAlertDialogBuilder(requireContext())
                    .setIcon(R.drawable.ic_pref_warning)
                    .setTitle(R.string.turn_off_title)
                    .setMessage(R.string.turn_off_message)
                    .setPositiveButton(R.string.turn_off_confirm) { _, _ -> setAlerts(false) }
                    .setNegativeButton(R.string.keep_on, null)
                    .show()
            }
        }
        view.findViewById<View>(R.id.warning_button).setOnClickListener {
            startActivity(Intent(requireContext(), OnboardingActivity::class.java).putExtra(OnboardingActivity.EXTRA_REVIEW, true))
        }
        view.findViewById<View>(R.id.warning_location).setOnClickListener {
            startActivity(Intent(requireContext(), LocationActivity::class.java))
        }
        view.findViewById<View>(R.id.history_map).setOnClickListener {
            startActivity(Intent(requireContext(), HistoryMapActivity::class.java))
        }
        view.findViewById<View>(R.id.clear_history).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.clear_history_title)
                .setMessage(R.string.clear_history_message)
                .setPositiveButton(R.string.clear_history) { _, _ -> AlertHistory.clear(requireContext()); refresh() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        view.findViewById<View>(R.id.edit_places).setOnClickListener { (activity as? MainActivity)?.selectTab(R.id.tab_places) }

    }

    private fun setAlerts(on: Boolean) {
        prefs.serviceEnabled = on
        io.github.ljlies.earthping.EventLog.log("Alerts turned ${if (on) "on" else "off"} by the user")
        if (on) ListenerService.start(requireContext(), "user")
        else requireContext().stopService(Intent(requireContext(), ListenerService::class.java))
        refresh()
    }

    override fun onResume() {
        super.onResume()
        ticker.run()
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) handler.removeCallbacks(ticker) else ticker.run()
    }

    private fun ago(ms: Long): String =
        if (ms <= 0) "—" else DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS).toString()

    private fun chip(view: TextView, text: String, bg: Int, fg: Int) {
        val c = requireContext()
        view.text = text
        view.backgroundTintList = ColorStateList.valueOf(c.getColor(bg))
        view.setTextColor(c.getColor(fg))
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(view, ColorStateList.valueOf(c.getColor(fg)))
    }

    /** One row of a list; [onClick] is left out of equality, [clickKey] stands for it. */
    private data class RowSpec(val icon: Int, val title: String, val detail: String?, val chipText: String?, val clickKey: String?) {
        var onClick: (() -> Unit)? = null
    }

    /** Rows collected during [refresh], shown by [show]. */
    private val pending = HashMap<LinearLayout, MutableList<RowSpec>>()

    private fun row(parent: LinearLayout, icon: Int, title: String, detail: String?, chipText: String? = null,
                    clickKey: String? = null, onClick: (() -> Unit)? = null) {
        pending.getOrPut(parent) { ArrayList() } += RowSpec(icon, title, detail, chipText, clickKey).also { it.onClick = onClick }
    }

    /**
     * Shows the rows collected for [parent], or [emptyText] when there are none. The list is
     * redrawn every second: rebuild it only when something changed, or a row selected with a
     * TV remote would lose the selection each time.
     */
    private fun show(parent: LinearLayout, emptyText: String? = null) {
        val rows = pending.remove(parent).orEmpty()
        val signature = listOf(rows, emptyText)
        if (parent.getTag(R.id.rows_shown) == signature) return
        parent.setTag(R.id.rows_shown, signature)
        // Keep the selection on the same row if the list does change.
        val focused = (0 until parent.childCount).firstOrNull { parent.getChildAt(it).hasFocus() }
        parent.removeAllViews()
        if (rows.isEmpty() && emptyText != null) {
            val ctx = requireContext()
            parent.addView(TextView(ctx).apply {
                text = emptyText
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                setTextColor(ctx.getColor(R.color.on_surface_soft))
                setPadding(0, 12, 0, 4)
            })
        }
        rows.forEach { addRow(parent, it) }
        focused?.let { i -> parent.getChildAt(i.coerceAtMost(parent.childCount - 1))?.takeIf { it.isFocusable }?.requestFocus() }
    }

    private fun addRow(parent: LinearLayout, r: RowSpec) {
        val v = layoutInflater.inflate(R.layout.row_two_line, parent, false)
        v.findViewById<ImageView>(R.id.row_icon).setImageResource(r.icon)
        v.findViewById<TextView>(R.id.row_title).text = r.title
        v.findViewById<TextView>(R.id.row_detail).apply { text = r.detail; visibility = if (r.detail.isNullOrEmpty()) View.GONE else View.VISIBLE }
        if (r.chipText != null) {
            val c = v.findViewById<TextView>(R.id.row_chip)
            c.visibility = View.VISIBLE
            chip(c, r.chipText, R.color.chip_neutral_bg, R.color.chip_neutral_fg)
        }
        val onClick = r.onClick
        if (onClick != null) {
            val ripple = android.util.TypedValue()
            requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            v.setBackgroundResource(ripple.resourceId)
            v.setOnClickListener { onClick() }
        }
        parent.addView(v)
    }

    companion object {
        /** History notes are stored in English; show them in the app's language. */
        fun noteLabel(ctx: Context, note: String) = when (note) {
            "Test" -> ctx.getString(R.string.note_test)
            "Revision" -> ctx.getString(R.string.note_revision)
            "Updated" -> ctx.getString(R.string.note_updated)
            "Google test alert (not shown)" -> ctx.getString(R.string.note_google_test)
            "Withdrawn" -> ctx.getString(R.string.note_withdrawn)
            else -> note
        }

        fun kindLabel(ctx: Context, kind: String) = when (kind) {
            "earthquake" -> ctx.getString(R.string.kind_earthquake)
            "public alert" -> ctx.getString(R.string.kind_public_alert)
            "SOS alert" -> ctx.getString(R.string.kind_sos_alert)
            else -> kind
        }
    }

    fun refresh() {
        if (!isAdded) return
        val ctx = requireContext()
        val s = ServiceStatus
        val enabled = prefs.serviceEnabled
        val policy = SourcePolicy(prefs)
        val google = policy.googleEnabled
        val feed = FeedConnection.status
        val connected = enabled && (if (google) s.state == ServiceStatus.State.CONNECTED else feed != null)

        // Chip and status card
        val chipView = root.findViewById<TextView>(R.id.chip)
        when {
            !enabled -> chip(chipView, getString(R.string.chip_off), R.color.chip_error_bg, R.color.chip_error_fg)
            connected -> chip(chipView, getString(R.string.chip_listening), R.color.chip_ok_bg, R.color.chip_ok_fg)
            !google -> chip(chipView, getString(R.string.chip_offline), R.color.chip_warn_bg, R.color.chip_warn_fg)
            s.state == ServiceStatus.State.CONNECTING || s.state == ServiceStatus.State.STOPPED ->
                chip(chipView, getString(R.string.chip_connecting), R.color.chip_neutral_bg, R.color.chip_neutral_fg)
            else -> chip(chipView, getString(R.string.chip_offline), R.color.chip_warn_bg, R.color.chip_warn_fg)
        }
        root.findViewById<TextView>(R.id.status).text = when {
            !enabled -> getString(R.string.state_disabled)
            !google && policy.activeFeeds.isEmpty() -> getString(R.string.source_no_active)
            !google && feed == null -> getString(R.string.feed_not_connected)
            connected -> getString(R.string.state_connected_title)
            s.state == ServiceStatus.State.NO_NETWORK -> getString(R.string.state_no_network)
            s.state == ServiceStatus.State.WAITING -> getString(R.string.state_waiting_title)
            else -> getString(R.string.state_connecting)
        }
        val details = when {
            !enabled -> getString(R.string.state_disabled_detail)
            !google && feed == FeedConnection.SLEEPING -> getString(R.string.feed_sleeping)
            !google && feed != null -> getString(R.string.feed_connected, feed)
            !google -> getString(R.string.sources)
            connected -> getString(R.string.state_connected_detail, ago(s.connectedSinceMs), ago(s.lastRxMs))
            s.state == ServiceStatus.State.WAITING -> listOfNotNull(
                getString(R.string.state_waiting, ago(s.nextAttemptMs)),
                s.lastError?.let { getString(R.string.last_error, it) }).joinToString("\n")
            else -> s.lastError?.let { getString(R.string.last_error, it) } ?: ""
        }
        root.findViewById<TextView>(R.id.status_details).apply {
            text = details
            visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
        }
        binding = true
        root.findViewById<MaterialSwitch>(R.id.service_switch).isChecked = enabled
        binding = false
        // Off: the card turns bright red so it cannot be missed.
        val off = !enabled
        root.findViewById<MaterialCardView>(R.id.status_card).setCardBackgroundColor(ctx.getColor(if (off) R.color.off_bg else R.color.card))
        val fg = ctx.getColor(if (off) R.color.off_fg else R.color.on_surface)
        val fgSoft = ctx.getColor(if (off) R.color.off_fg else R.color.on_surface_soft)
        root.findViewById<TextView>(R.id.status).apply {
            setTextColor(fg)
            setCompoundDrawablesRelativeWithIntrinsicBounds(if (off) R.drawable.ic_alert_off else 0, 0, 0, 0)
            androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(fg))
        }
        root.findViewById<TextView>(R.id.status_details).setTextColor(fgSoft)
        root.findViewById<TextView>(R.id.switch_label).setTextColor(fg)

        // Warnings
        val missing = Perms.missing(ctx)
        val noLocation = prefs.effectiveLocation() == null
        val warnCard = root.findViewById<MaterialCardView>(R.id.warning_card)
        root.findViewById<View>(R.id.warning_button).visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        root.findViewById<View>(R.id.warning_location).visibility = if (noLocation && Tv.isTv(ctx)) View.VISIBLE else View.GONE
        warnCard.visibility = if (noLocation || missing.isNotEmpty() || !enabled) View.VISIBLE else View.GONE
        val serious = noLocation || missing.any { it.isRequired(ctx) } || !enabled
        warnCard.setCardBackgroundColor(ctx.getColor(if (serious) R.color.chip_error_bg else R.color.chip_warn_bg))
        root.findViewById<TextView>(R.id.warning_text).text = buildList {
            if (!enabled) add("• " + getString(R.string.alerts_off_item))
            if (noLocation) add(getString(R.string.no_location_yet))
            missing.forEach { add("• " + getString(it.title) + if (it.isRequired(ctx)) " " + getString(R.string.required_tag) else "") }
        }.joinToString("\n")

        // Areas
        val areas = root.findViewById<LinearLayout>(R.id.areas)
        val me = prefs.effectiveLocation()
        val loc = prefs.lastLocation()
        if (me != null) {
            val source = if (prefs.manualLocationEnabled) listOfNotNull(prefs.manualLocationName, getString(R.string.manual)).joinToString(", ") else listOfNotNull(loc?.first?.name?.ifEmpty { null }, loc?.second?.let { ago(it) }).joinToString(", ")
            row(areas, R.drawable.ic_pref_location, getString(R.string.my_location),
                String.format(Locale.US, "%.3f, %.3f", me.lat, me.lon) + " · " + source)
        } else {
            row(areas, R.drawable.ic_pref_location, getString(R.string.my_location), getString(R.string.location_unknown))
        }
        // Several saved places can share a single subscription, including the primary cell.
        prefs.userDecoys.forEach {
            row(areas, R.drawable.ic_pref_places, it.name, getString(R.string.watched_detail))
        }
        show(areas)

        // History
        val history = root.findViewById<LinearLayout>(R.id.history)
        val entries = AlertHistory.list()
        root.findViewById<View>(R.id.clear_history).visibility = if (entries.isEmpty()) View.INVISIBLE else View.VISIBLE
        root.findViewById<View>(R.id.history_map).visibility = if (entries.any { it.position != null }) View.VISIBLE else View.GONE
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        entries.take(15).forEach { e ->
            val icon = if (e.kind == "earthquake") R.drawable.ic_pref_quake else R.drawable.ic_pref_storm
            val where = if (e.where == "my location") getString(R.string.my_location) else e.where
            // An earthquake's summary is built here, in the app's language (the stored one is English)
            val quake = listOfNotNull(e.magnitude?.let { String.format(java.util.Locale.getDefault(), "M%.1f", it) },
                e.depthKm?.let { getString(R.string.depth_km, Math.round(it).toString()) }).joinToString(" · ").ifEmpty { e.summary }
            val title = listOf(where, if (e.kind == "earthquake") quake else kindLabel(ctx, e.kind) + ": " + e.summary).joinToString(" · ")
            val detail = buildList {
                add(df.format(Date(e.timeMs)))
                e.distanceKm?.let { add(getString(R.string.km_away, Math.round(it).toString())) }
                e.mmi?.let { add(getString(R.string.est_intensity, io.github.ljlies.earthping.geo.Geo.roman(it))) }
                if (e.revisions > 0) add(resources.getQuantityString(R.plurals.history_revisions, e.revisions, e.revisions))
                e.source?.let { add(it) }
                e.note?.let { add(noteLabel(ctx, it)) }
            }.joinToString(" · ")
            row(history, icon, title, detail, clickKey = e.event.takeIf { e.position != null }, onClick = if (e.position == null) null else ({
                startActivity(Intent(ctx, HistoryMapActivity::class.java).putExtra(HistoryMapActivity.EXTRA_EVENT, e.event))
            }))
        }
        show(history, emptyText = getString(R.string.no_alerts_yet))
    }
}
