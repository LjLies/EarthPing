package io.github.ljlies.earthping.feed

import android.content.Context
import android.os.PowerManager
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.alert.AlertCenter

/**
 * The earthquake feed set in Settings, kept open by ListenerService next to Google's
 * connection. Passes events to [AlertCenter], which decides what they mean for the user.
 */
class FeedConnection(private val ctx: Context) : FeedClient.Listener {
    private var client: FeedClient? = null

    /** Connects to the server in Settings, or disconnects if there is none; no-op if unchanged. */
    @Synchronized
    fun update() {
        val url = FeedAddress.url(Prefs(ctx).feedServer)
        if (url == client?.url) return
        client?.stop()
        client = null
        status = null
        if (url == null) return
        client = FeedClient(url, this) { EventLog.log(it) }.also { it.start() }
    }

    @Synchronized
    fun onNetworkChanged() { client?.reconnect() }

    @Synchronized
    fun stop() {
        client?.stop()
        client = null
        status = null
    }

    override fun onState(client: FeedClient, connected: Boolean) {
        status = if (connected) client.source.name else null
    }

    override fun onMessage(client: FeedClient, message: FeedMessage) {
        // The phone may be in Doze: hold the processor while the alert is raised.
        val wl = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earthping:feed")
        wl.acquire(30_000)
        try {
            when (message) {
                is FeedMessage.Event -> when {
                    // ShakePing sends remove just before a cancel that says why: act on the cancel.
                    message.action == "remove" && client.sendsCancel -> Unit
                    message.action == "remove" ->
                        if (client.tracker.end(message.alert.id)) AlertCenter.onFeedCancel(message.alert.id, "retracted", null, client.source)
                    client.tracker.accept(message.alert) -> AlertCenter.onFeedEvent(message.alert)
                }
                is FeedMessage.Cancel -> if (client.tracker.end(message.id)) {
                    AlertCenter.onFeedCancel(message.id, message.reason, message.into, client.source)
                }
                is FeedMessage.Final -> client.tracker.end(message.id)
                is FeedMessage.Hello -> Unit
            }
        } catch (e: Exception) {
            EventLog.log("Feed message handling failed: $e")
        } finally {
            if (wl.isHeld) wl.release()
        }
    }

    companion object {
        /** The connected server's name, for the status screen; null while not connected. */
        @Volatile var status: String? = null
            private set
    }
}
