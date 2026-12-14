package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Source
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Keeps a WebSocket open to one earthquake feed (ShakePing or seismicportal.eu) and hands its
 * messages, parsed and de-duplicated, to [listener]. Reconnects by itself with a growing delay.
 *
 * Plain JVM code (OkHttp works on desktops too). Android's side (when to start and stop, network
 * changes) is in FeedConnection.
 */
class FeedClient(
    val url: String,
    private val listener: Listener,
    private val log: (String) -> Unit,
) {
    interface Listener {
        fun onMessage(client: FeedClient, message: FeedMessage)
        fun onState(client: FeedClient, connected: Boolean) {}
    }

    val source = Source(Source.Type.FEED, FeedAddress.label(url))

    /** The server said hello and lists "eew": it sends cancel and final, so remove can be ignored. */
    @Volatile var sendsCancel = false
        private set
    @Volatile var connected = false
        private set

    private val http = OkHttpClient.Builder()
        // ShakePing pings every 25 s; our own pings find a dead connection (a changed network,
        // a router that forgot it) when the server's stop arriving.
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "feed").apply { isDaemon = true } }
    private var socket: WebSocket? = null
    private var retry: ScheduledFuture<*>? = null
    private var failures = 0
    @Volatile private var stopped = false

    fun start() = timer.execute { connect() }

    /** Sends a message to the server; false if not connected (it is not queued). */
    fun send(text: String): Boolean = socket?.takeIf { connected }?.send(text) ?: false

    /** Drops the connection and opens a new one now (the network changed). */
    fun reconnect() = timer.execute {
        if (stopped) return@execute
        retry?.cancel(false)
        socket?.cancel()
        socket = null
        failures = 0
        connect()
    }

    fun stop() {
        stopped = true
        timer.execute {
            retry?.cancel(false)
            socket?.close(1000, null)
            socket = null
            timer.shutdown()
            http.dispatcher.executorService.shutdown()
        }
    }

    private fun connect() {
        if (stopped || socket != null) return
        log("Feed: connecting to $url")
        socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = timer.execute {
                if (webSocket !== socket) return@execute
                failures = 0
                connected = true
                log("Feed: connected to ${source.name}")
                listener.onState(this@FeedClient, true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== socket) return
                val m = FeedParser.parse(text, source) ?: return
                if (m is FeedMessage.Hello) {
                    sendsCancel = "eew" in m.features
                    log("Feed: ${m.server} ${m.version ?: ""} (${m.features.joinToString()})")
                }
                listener.onMessage(this@FeedClient, m)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                lost(webSocket, "closed by the server ($code $reason)")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                lost(webSocket, "${t.javaClass.simpleName}: ${t.message}${response?.let { " (HTTP ${it.code})" } ?: ""}")
        })
    }

    private fun lost(webSocket: WebSocket, why: String) = timer.execute {
        if (webSocket !== socket || stopped) return@execute
        socket = null
        val wasConnected = connected
        connected = false
        if (wasConnected) listener.onState(this, false)
        failures++
        // 5 s, 10 s, 20 s… up to 5 minutes
        val delayS = (5L shl (failures - 1).coerceAtMost(6)).coerceAtMost(300)
        log("Feed: $why; retrying in $delayS s")
        retry = timer.schedule({ connect() }, delayS, TimeUnit.SECONDS)
    }
}
