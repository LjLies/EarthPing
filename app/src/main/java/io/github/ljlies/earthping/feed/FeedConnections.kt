package io.github.ljlies.earthping.feed

import android.content.Context
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.service.ServiceStatus

/** Keep an independent session per approved endpoint. Publish immutable snapshots
 * so callbacks from a socket never have to take the service's update lock. */
class FeedConnections(private val ctx: Context) {
    private val prefs = Prefs(ctx)
    @Volatile private var sessions = emptyMap<String, FeedConnection>()

    @Synchronized
    fun update() {
        val wanted = SourcePolicy(prefs).activeFeeds.values.toSet()
        val previous = sessions
        sessions = wanted.associateWith { previous[it] ?: FeedConnection(ctx) }
        FeedConnection.instance = this
        previous.filterKeys { it !in wanted }.values.forEach { it.stop() }
        sessions.forEach { (url, session) -> session.update(url) }
        if (previous.keys != wanted) ServiceStatus.changed()
    }

    @Synchronized
    fun stop() {
        if (FeedConnection.instance === this) FeedConnection.instance = null
        val previous = sessions
        sessions = emptyMap()
        previous.values.forEach { it.stop() }
    }

    fun heartbeat() = sessions.values.forEach { it.heartbeat() }
    fun onNetworkChanged() = sessions.values.forEach { it.onNetworkChanged() }
    fun onAppVisible() = sessions.values.forEach { it.onAppVisible() }
    fun wake(url: String) = sessions[url]?.wake("push")
    private fun pushSession() = SourcePolicy(prefs).pushServer?.let { sessions[it] }
    fun onFiltersChanged() = pushSession()?.onFiltersChanged()
    fun sendUnregister(url: String) = sessions[url]?.sendUnregister()
    fun statusFor(url: String) = sessions[url]?.state
    /** Also just after a source is enabled, before the service has opened its connection. */
    fun connecting(url: String) = sessions[url]?.connecting ?: true

    val status: String? get() {
        val states = sessions.values.mapNotNull { it.state }
        return states.filterNot { it == FeedConnection.SLEEPING }.joinToString(", ").ifEmpty { states.firstOrNull() }
    }
}
