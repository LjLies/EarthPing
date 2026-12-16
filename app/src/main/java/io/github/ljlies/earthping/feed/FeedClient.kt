package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.alert.Source
import org.java_websocket.WebSocket
import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.framing.Framedata
import org.java_websocket.handshake.ServerHandshake
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Keeps a WebSocket open to one earthquake feed (ShakePing or seismicportal.eu) and hands its
 * parsed messages to [listener]. Reconnects by itself with a growing delay.
 *
 * Keepalive: like Google's connection (ConnectionController), the phone sends its own pings
 * from exact alarms, which also fire in Doze, at the interval EarthPing has learned for the
 * current network, and calls the connection dead when no answer comes ([heartbeat]). A timer
 * inside the client would not do: its clock stops while the phone sleeps. Where there are no
 * alarms (a desktop), [selfPingMs] makes the client ping on its own.
 *
 * Plain JVM code (Java-WebSocket, MIT); Android's side is in FeedConnection. [clock] must keep
 * running while the device sleeps (SystemClock.elapsedRealtime on Android).
 */
class FeedClient(
    val url: String,
    private val listener: Listener,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val selfPingMs: Long? = null,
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
    /** When anything last came from the server (a message, a ping, a pong), by [clock]. */
    @Volatile var lastRx = 0L
        private set

    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "feed").apply { isDaemon = true } }
    private var ws: WebSocketClient? = null
    private var retry: ScheduledFuture<*>? = null
    private var selfPing: ScheduledFuture<*>? = null
    private var failures = 0
    @Volatile private var stopped = false

    fun start() = timer.execute { connect() }

    /** Sends a message to the server; false if not connected (it is not queued). */
    fun send(text: String): Boolean {
        val s = ws ?: return false
        if (!connected) return false
        return try { s.send(text); true } catch (e: Exception) { false }
    }

    /**
     * Pings the server and checks after [ackTimeoutMs] that something came back. A dead
     * connection (a network that silently dropped it) is replaced. [done] gets whether it was alive.
     */
    fun heartbeat(ackTimeoutMs: Long, done: (Boolean) -> Unit = {}) = timer.execute {
        val s = ws
        if (s == null || !connected) { done(false); return@execute }
        val sentAt = clock()
        try { s.sendPing() } catch (e: Exception) { lost(s, "ping failed: ${e.message}"); done(false); return@execute }
        timer.schedule({
            if (s !== ws) return@schedule
            val alive = lastRx >= sentAt
            if (!alive) {
                log("Feed: no answer to a ping within ${ackTimeoutMs / 1000} s: connection is dead")
                try { s.close() } catch (_: Exception) {}
                lost(s, "dead connection")
            }
            done(alive)
        }, ackTimeoutMs, TimeUnit.MILLISECONDS)
    }

    /** Drops the connection and opens a new one now (the network changed). */
    fun reconnect() = timer.execute {
        if (stopped) return@execute
        retry?.cancel(false)
        selfPing?.cancel(false)
        ws?.let { try { it.close() } catch (_: Exception) {} }
        ws = null
        if (connected) { connected = false; listener.onState(this, false) }
        failures = 0
        connect()
    }

    fun stop() {
        stopped = true
        timer.execute {
            retry?.cancel(false)
            selfPing?.cancel(false)
            ws?.let { try { it.close(1000) } catch (_: Exception) {} }
            ws = null
            connected = false
            timer.shutdown()
        }
    }

    private fun connect() {
        if (stopped || ws != null) return
        log("Feed: connecting to $url")
        val s = object : WebSocketClient(URI(url), Draft_6455(), null, 15_000) {
            override fun onOpen(handshake: ServerHandshake) = timer.execute {
                if (this !== this@FeedClient.ws) return@execute
                failures = 0
                connected = true
                lastRx = clock()
                log("Feed: connected to ${source.name}")
                listener.onState(this@FeedClient, true)
                selfPingMs?.let { ms -> selfPing = timer.scheduleWithFixedDelay({ heartbeat(30_000) }, ms, ms, TimeUnit.MILLISECONDS) }
            }

            override fun onMessage(message: String) {
                if (this !== this@FeedClient.ws) return
                lastRx = clock()
                val m = FeedParser.parse(message, source) ?: return
                if (m is FeedMessage.Hello) {
                    sendsCancel = "eew" in m.features
                    log("Feed: ${m.server} ${m.version ?: ""} (${m.features.joinToString()})")
                }
                listener.onMessage(this@FeedClient, m)
            }

            // The server's pings and the answers to ours prove the connection is alive.
            override fun onWebsocketPing(conn: WebSocket, f: Framedata) {
                lastRx = clock()
                super.onWebsocketPing(conn, f) // answers with a pong
            }

            override fun onWebsocketPong(conn: WebSocket, f: Framedata) {
                lastRx = clock()
            }

            override fun onClose(code: Int, reason: String?, remote: Boolean) =
                lost(this, if (remote) "closed by the server ($code ${reason.orEmpty()})" else "closed ($code ${reason.orEmpty()})")

            override fun onError(ex: Exception) {
                log("Feed: ${ex.javaClass.simpleName}: ${ex.message}")
            }
        }
        // No keepalive timer inside the library: see the class comment.
        s.connectionLostTimeout = 0
        ws = s
        s.connect()
    }

    private fun lost(s: WebSocketClient, why: String) {
        // After stop() the socket's own close still calls back here, once the timer has shut
        // down: there is nothing left to do, and timer.execute would throw.
        if (stopped) return
        timer.execute { lostOnTimer(s, why) }
    }

    private fun lostOnTimer(s: WebSocketClient, why: String) {
        if (s !== ws || stopped) return
        ws = null
        selfPing?.cancel(false)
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
