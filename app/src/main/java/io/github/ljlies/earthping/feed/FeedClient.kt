package io.github.ljlies.earthping.feed

import io.github.ljlies.earthping.LogPrivacy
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
 * Keeps a connection open to one earthquake feed (a WebSocket, or an event stream for an https
 * address) and hands its parsed messages to [listener]. Reconnects by itself with a growing delay.
 *
 * Keepalive: like Google's connection (ConnectionController), the phone sends its own pings
 * from exact alarms, which also fire in Doze, at the interval EarthPing has learned for the
 * current network, and calls the connection dead when no answer comes ([heartbeat]). A timer
 * inside the client would not do: its clock stops while the phone sleeps. Where there are no
 * alarms (a desktop), [selfPingMs] makes the client ping on its own. An event stream cannot be
 * pinged: it is dead when nothing has come for [EventStream.SILENCE_MS].
 *
 * Plain JVM code (Java-WebSocket, MIT); Android's side is in FeedConnection. [clock] must keep
 * running while the device sleeps (SystemClock.elapsedRealtime on Android).
 */
class FeedClient(
    val url: String,
    private val listener: Listener,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val selfPingMs: Long? = null,
    val source: Source = FeedAddress.source(url),
    private val log: (String) -> Unit,
) {
    interface Listener {
        fun onMessage(client: FeedClient, message: FeedMessage)
        fun onState(client: FeedClient, connected: Boolean) {}
    }

    /** The server said hello and lists "eew": it sends cancel and final, so remove can be ignored. */
    @Volatile var sendsCancel = false
        private set
    @Volatile var connected = false
        private set
    /** When anything last came from the server (a message, a ping, a pong), by [clock]. */
    @Volatile var lastRx = 0L
        private set

    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "feed").apply { isDaemon = true } }
    @Volatile private var link: Link? = null
    private var retry: ScheduledFuture<*>? = null
    private var selfPing: ScheduledFuture<*>? = null
    @Volatile private var failures = 0
    @Volatile private var stopped = false

    fun start() = timer.execute { connect() }

    /** Trying for the first time, or again after a network change. False once an attempt has failed. */
    val connecting get() = !stopped && !connected && failures == 0

    /** Sends a message to the server; false if not connected (it is not queued). */
    fun send(text: String): Boolean {
        val s = link ?: return false
        if (!connected) return false
        return try { s.send(text); true } catch (e: Exception) { false }
    }

    /**
     * Pings the server and checks after [ackTimeoutMs] that something came back. A dead
     * connection (a network that silently dropped it) is replaced. [done] gets whether it was alive.
     */
    fun heartbeat(ackTimeoutMs: Long, done: (Boolean) -> Unit = {}) = timer.execute {
        val s = link
        if (s == null || !connected) { done(false); return@execute }
        val sentAt = clock()
        try { s.ping() } catch (e: Exception) { lost(s, "ping failed: ${e.message}"); done(false); return@execute }
        timer.schedule({
            if (s !== link) return@schedule
            val alive = if (s.canPing) lastRx >= sentAt else clock() - lastRx < EventStream.SILENCE_MS
            if (!alive) {
                log(if (s.canPing) "Feed: no answer to a ping within ${ackTimeoutMs / 1000} s: connection is dead"
                    else "Feed: nothing received for ${EventStream.SILENCE_MS / 1000} s: connection is dead")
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
        link?.let { try { it.close() } catch (_: Exception) {} }
        link = null
        connected = false
        failures = 0
        listener.onState(this, false)
        connect()
    }

    fun stop() {
        stopped = true
        timer.execute {
            retry?.cancel(false)
            selfPing?.cancel(false)
            link?.let { try { it.close() } catch (_: Exception) {} }
            link = null
            connected = false
            timer.shutdown()
        }
    }

    /** The connection of the moment: a WebSocket, or an event stream (which cannot be pinged). */
    private abstract inner class Link(val canPing: Boolean) {
        abstract fun open()
        abstract fun close()
        open fun send(text: String) { throw UnsupportedOperationException() }
        open fun ping() {}

        fun opened() = timer.execute {
            if (this !== link) return@execute
            failures = 0
            connected = true
            lastRx = clock()
            log("Feed: connected to ${source.name}")
            listener.onState(this@FeedClient, true)
            selfPingMs?.let { ms -> selfPing = timer.scheduleWithFixedDelay({ heartbeat(30_000) }, ms, ms, TimeUnit.MILLISECONDS) }
        }

        fun active() { if (this === link) lastRx = clock() }

        fun received(text: String) {
            if (this !== link) return
            lastRx = clock()
            val m = FeedParser.parse(text, source) ?: return
            if (m is FeedMessage.Hello) {
                sendsCancel = "eew" in m.features
                log("Feed: ${m.server} ${m.version ?: ""} (${m.features.joinToString()})")
            }
            listener.onMessage(this@FeedClient, m)
        }
    }

    private inner class EventLink : Link(canPing = false) {
        private val stream = EventStream(url, ::opened, ::active, ::received) { lost(this, it) }
        override fun open() = stream.open()
        override fun close() = stream.close()
    }

    private inner class SocketLink : Link(canPing = true) {
        private val socket = object : WebSocketClient(URI(url), Draft_6455(), null, 15_000) {
            override fun onOpen(handshake: ServerHandshake) = opened()
            override fun onMessage(message: String) = received(message)

            // The server's pings and the answers to ours prove the connection is alive.
            override fun onWebsocketPing(conn: WebSocket, f: Framedata) {
                active()
                super.onWebsocketPing(conn, f) // answers with a pong
            }

            override fun onWebsocketPong(conn: WebSocket, f: Framedata) = active()

            override fun onClose(code: Int, reason: String?, remote: Boolean) =
                lost(this@SocketLink, if (remote) "closed by the server ($code ${reason.orEmpty()})" else "closed ($code ${reason.orEmpty()})")

            override fun onError(ex: Exception) {
                log("Feed: ${ex.javaClass.simpleName}: ${ex.message}")
            }
        }.apply {
            // No keepalive timer inside the library: see the class comment.
            connectionLostTimeout = 0
        }

        override fun open() = socket.connect()
        override fun close() = socket.close()
        override fun send(text: String) = socket.send(text)
        override fun ping() = socket.sendPing()
    }

    private fun connect() {
        if (stopped || link != null) return
        log("Feed: connecting to ${LogPrivacy.withoutSecrets(url)}")
        link = (if (url.startsWith("http", true)) EventLink() else SocketLink()).also { it.open() }
    }

    private fun lost(s: Link, why: String) {
        // After stop() the socket's own close still calls back here, once the timer has shut
        // down: there is nothing left to do, and timer.execute would throw.
        if (stopped) return
        timer.execute { lostOnTimer(s, why) }
    }

    private fun lostOnTimer(s: Link, why: String) {
        if (s !== link || stopped) return
        link = null
        selfPing?.cancel(false)
        val wasConnected = connected
        connected = false
        failures++
        // The first failure too: until then the screens say that it is connecting
        if (wasConnected || failures == 1) listener.onState(this, false)
        // 5 s, 10 s, 20 s… up to 5 minutes
        val delayS = (5L shl (failures - 1).coerceAtMost(6)).coerceAtMost(300)
        log("Feed: $why; retrying in $delayS s")
        retry = timer.schedule({ connect() }, delayS, TimeUnit.SECONDS)
    }
}
