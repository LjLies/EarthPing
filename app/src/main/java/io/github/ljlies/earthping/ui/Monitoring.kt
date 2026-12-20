package io.github.ljlies.earthping.ui

import android.content.Context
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
    val scope: Int,
    val status: Int,
    val server: String? = null,
    val limitedPush: Boolean = false,
) {
    val warning = Product.EARLY_WARNING in provider.products
    val available = status == R.string.monitor_live || status == R.string.monitor_push
    val earlyWarning = warning && available
}

/** One snapshot for all rows. Planned cells alone do not imply a live connection. */
internal class Monitoring(
    prefs: Prefs,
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
    private val registered = push != null && prefs.pushRegisteredServer == push &&
        prefs.pushRegisteredUntil > System.currentTimeMillis()

    fun routes(watch: WatchedPlace?): List<Route> {
        val point = watch?.place ?: home ?: return emptyList()
        val circle = (watch?.radiusKm ?: 0) > 0
        return buildList {
            if (policy.googleEnabled) {
                val provider = Providers.byId.values.single { Transport.MCS in it.delivery }
                val cell = cells[point.token]
                val status = when {
                    cell == null -> R.string.monitor_no_slot
                    !enabled -> R.string.state_disabled
                    connected && cell.topic in topics -> R.string.monitor_live
                    else -> R.string.feed_not_connected
                }
                add(Route(provider, if (circle) R.string.centre_only else R.string.monitor_cell, status))
            }
            for ((provider, url) in policy.activeFeeds) {
                val state = feedState(url)
                val limited = push == url && watch != null && watch.id in incomplete
                val status = when {
                    !enabled -> R.string.state_disabled
                    state == null -> R.string.feed_not_connected
                    state != FeedConnection.SLEEPING -> R.string.monitor_live
                    url == push && registered && !limited -> R.string.monitor_push
                    else -> R.string.live_rules
                }
                add(Route(provider, if (circle) R.string.monitor_circle else R.string.monitor_point,
                    status, FeedAddress.label(url), limited))
            }
        }
    }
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
    fun line(value: String, heading: Boolean = false) {
        list.addView(TextView(context).apply {
            text = value
            setTextAppearance(if (heading) com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
                else com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, if (heading) inset * 3 / 4 else inset / 5, 0, 0)
        })
    }
    val summary = when {
        watch == null && snapshot.home == null -> R.string.no_location_yet
        routes.isEmpty() -> R.string.no_place_source
        !prefs.serviceEnabled -> R.string.state_disabled
        routes.any { it.earlyWarning } -> R.string.warning_connected
        routes.any { it.available } -> R.string.monitor_reports_only
        else -> R.string.monitor_unavailable
    }
    line(context.getString(summary))
    for (route in routes) {
        line(route.provider.displayName, heading = true)
        val product = if (route.warning) R.string.monitor_warning else R.string.monitor_reports
        line(context.getString(route.status) + " · " + context.getString(product))
        if (route.status != R.string.monitor_no_slot) line(context.getString(route.scope))
        route.server?.let { line(it) }
        if (route.limitedPush && route.available) line(context.getString(R.string.live_rules))
    }
    if (routes.isNotEmpty()) line(context.getString(R.string.monitor_note))
    MaterialAlertDialogBuilder(context)
        .setTitle(watch?.place?.name ?: context.getString(R.string.my_location))
        .setView(ScrollView(context).apply { addView(list) })
        .setPositiveButton(android.R.string.ok, null).show()
}
