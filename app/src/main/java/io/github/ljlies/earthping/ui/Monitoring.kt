package io.github.ljlies.earthping.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ljlies.earthping.Place
import io.github.ljlies.earthping.Places
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.WatchedPlace
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedConnection
import io.github.ljlies.earthping.feed.planPush
import io.github.ljlies.earthping.provider.Product
import io.github.ljlies.earthping.provider.Provider
import io.github.ljlies.earthping.provider.Providers
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.provider.Transport
import io.github.ljlies.earthping.service.ServiceStatus

internal data class Route(
    val provider: Provider,
    /** How much of its circle this source checks. Null without a circle: then it is the place itself. */
    val scope: Int?,
    val status: Int,
    val server: String? = null,
    val limitedPush: Boolean = false,
    /** Sends early warnings for this place. The same source may only have reports elsewhere. */
    val warning: Boolean = Product.EARLY_WARNING in provider.products,
) {
    val available = status == R.string.monitor_live || status == R.string.monitor_push
    val earlyWarning = warning && available
}

/** One snapshot for all rows. Planned cells alone do not imply a live connection. */
internal class Monitoring(
    prefs: Prefs,
    private val feedConnecting: (String) -> Boolean = FeedConnection.Companion::connecting,
    private val feedState: (String) -> String? = FeedConnection.Companion::statusFor,
) {
    val watches = prefs.watchedPlaces
    val home = prefs.effectiveLocation()?.let { Place("", it.lat, it.lon) }
    val policy = SourcePolicy(prefs)
    private val enabled = prefs.serviceEnabled
    private val cells = Places.googleCells(home, watches).associateBy { it.token }
    private val connected = ServiceStatus.state == ServiceStatus.State.CONNECTED
    private val topics = ServiceStatus.topics.toSet()
    private val push = policy.pushServer?.takeIf { prefs.feedPush }
    private val incomplete = if (push != null) planPush(home?.latLng, watches).incomplete else emptySet()
    private val registered = push != null && prefs.hasPushRegistration(push)

    fun routes(watch: WatchedPlace?): List<Route> {
        val point = watch?.place ?: home ?: return emptyList()
        val circle = (watch?.radiusKm ?: 0) > 0
        return buildList {
            if (policy.googleEnabled) {
                val provider = Providers.byId.values.single { Transport.MCS in it.delivery }
                val cell = cells[point.token]
                val status = when {
                    !enabled -> R.string.state_disabled
                    cell == null -> R.string.monitor_no_slot
                    connected && cell.topic in topics -> R.string.monitor_live
                    ServiceStatus.state == ServiceStatus.State.CONNECTING -> R.string.state_connecting
                    else -> R.string.feed_not_connected
                }
                add(Route(provider, if (circle) R.string.centre_only else null, status,
                    warning = policy.warns(provider, point.latLng, watch?.radiusKm ?: 0, SourcePolicy.COUNTRY_KM)))
            }
            for ((provider, url) in policy.activeFeeds) {
                if (!policy.covers(provider, point.latLng, watch?.radiusKm ?: 0)) continue
                val state = feedState(url)
                val limited = push == url && watch != null && watch.id in incomplete
                val status = when {
                    !enabled -> R.string.state_disabled
                    state == null && feedConnecting(url) -> R.string.state_connecting
                    state == null -> R.string.feed_not_connected
                    state != FeedConnection.SLEEPING -> R.string.monitor_live
                    url == push && registered && !limited -> R.string.monitor_push
                    limited -> R.string.live_rules
                    else -> R.string.monitor_push_expired
                }
                add(Route(provider, if (circle) R.string.monitor_circle else null,
                    status, FeedAddress.label(url), limited,
                    policy.warns(provider, point.latLng, watch?.radiusKm ?: 0)))
            }
        }
    }
}

/** Explain the saved allocation separately from a temporary connection failure. */
internal fun warningReason(routes: List<Route>, priority: Boolean): Int? = when {
    routes.any { it.earlyWarning } -> null
    routes.isEmpty() || routes.none { it.warning } -> R.string.monitor_enable_source
    routes.any { it.warning && it.status == R.string.monitor_no_slot } ->
        if (priority) R.string.monitor_move_up else R.string.monitor_prioritise
    routes.any { it.warning && it.status == R.string.live_rules } -> R.string.monitor_filter_limit
    else -> R.string.monitor_reconnecting
}

internal fun showMonitoring(context: Context, prefs: Prefs, id: String?) {
    val snapshot = Monitoring(prefs)
    val watch = snapshot.watches.firstOrNull { it.id == id }
    if (id != null && watch == null) return
    val routes = snapshot.routes(watch)
    val inset = (24 * context.resources.displayMetrics.density).toInt()
    val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(inset, 0, inset, inset / 2)
    }
    fun line(value: String, heading: Boolean = false) = TextView(context).apply {
        text = value
        setTextAppearance(if (heading) com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
            else com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        setTextColor(context.getColor(if (heading) R.color.on_surface else R.color.on_surface_soft))
        setPadding(0, if (heading) inset / 2 else inset / 5, 0, 0)
        list.addView(this)
    }
    val warning = routes.any { it.earlyWarning }
    val summary = when {
        !prefs.serviceEnabled -> R.string.state_disabled
        warning -> R.string.warning_connected
        routes.any { it.available } -> R.string.monitor_reports_only
        else -> R.string.monitor_no_warning
    }
    line(context.getString(summary), heading = true).apply {
        val fg = context.getColor(if (warning) R.color.chip_ok_fg else R.color.chip_warn_fg)
        val bg = context.getColor(if (warning) R.color.chip_ok_bg else R.color.chip_warn_bg)
        setBackgroundResource(R.drawable.chip_background)
        backgroundTintList = ColorStateList.valueOf(bg)
        setTextColor(fg)
        setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (warning) R.drawable.ic_early_warning else R.drawable.ic_early_warning_off, 0, 0, 0)
        compoundDrawablesRelative[0]?.mutate()?.setTint(fg)
        compoundDrawablePadding = inset / 2
        gravity = Gravity.CENTER_VERTICAL
        setPadding(inset / 2, inset / 2, inset / 2, inset / 2)
    }
    val reason = when {
        !prefs.serviceEnabled -> R.string.monitor_turn_on
        watch == null && snapshot.home == null -> R.string.no_location_yet
        else -> warningReason(routes, watch?.requireEarlyWarning == true)
    }
    reason?.let { line(context.getString(it)) }
    for (route in routes.sortedWith(compareBy({ !it.earlyWarning }, { !it.available }, { !it.warning }))) {
        list.addView(View(context).apply {
            setBackgroundColor(context.getColor(R.color.on_surface_soft))
            alpha = 0.25f
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { topMargin = inset / 2 })
        line(route.provider.displayName, heading = true).apply {
            val icon = when {
                route.status == R.string.feed_not_connected -> R.drawable.ic_link_off
                !route.warning -> R.drawable.ic_pref_log
                route.earlyWarning -> R.drawable.ic_early_warning
                else -> R.drawable.ic_early_warning_off
            }
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = inset / 3
        }
        val product = when {
            route.warning -> R.string.source_warning
            Product.RAPID_REPORT in route.provider.products -> R.string.source_catalogue
            else -> R.string.monitor_unlisted
        }
        line(context.getString(product) + " · " + context.getString(route.status))
        if (route.available) route.scope?.let { line(context.getString(it)) }
        route.server?.let { line(it).textSize = 12f }
        if (route.limitedPush && route.available) line(context.getString(R.string.live_rules))
    }
    if (routes.isNotEmpty()) line(context.getString(R.string.monitor_note)).apply {
        setPadding(0, inset * 3 / 4, 0, 0)
        textSize = 12f
    }
    MaterialAlertDialogBuilder(context)
        .setTitle(watch?.place?.name ?: context.getString(R.string.my_location))
        .setView(ScrollView(context).apply { addView(list) })
        .setPositiveButton(android.R.string.ok, null)
        .apply {
            if (!warning && snapshot.policy.pending.isNotEmpty())
                setNeutralButton(R.string.review_sources) { _, _ -> context.startActivity(SourcesActivity.guide(context)) }
        }.show()
}
