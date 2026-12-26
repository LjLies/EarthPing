package io.github.ljlies.earthping.feed

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import io.github.ljlies.earthping.BuildConfig
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.alert.AlertCenter
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.provider.EarthFeedProvider
import io.github.ljlies.earthping.provider.ShakePingProvider
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.provider.Transport
import io.github.ljlies.earthping.push.PushSetup
import io.github.ljlies.earthping.service.ServiceStatus
import io.github.ljlies.earthping.ui.AppVisibility

/**
 * One approved earthquake feed, managed by FeedConnections.
 * Passes events to [AlertCenter], which decides what they mean for the user.
 *
 * Without push, the WebSocket stays open all the time. With push (UnifiedPush, set up in
 * [PushSetup]), the server has accepted our registration and will wake the app for the
 * earthquakes that concern it, so the WebSocket is closed when nothing is happening and opened
 * again by a push, by the app coming on screen, or to renew the registration.
 */
class FeedConnection(private val ctx: Context) : FeedClient.Listener {
    private val prefs = Prefs(ctx)
    private val main = Handler(Looper.getMainLooper())
    private var url: String? = null
    @Volatile private var client: FeedClient? = null
    /** When something last happened on the feed (connected, an event passed on), elapsed time. */
    @Volatile private var lastActivity = 0L
    /** The last register message sent, to tell when the filters changed. */
    private var lastRegister: String? = null

    @Volatile var state: String? = null
        private set
    val connecting get() = client?.connecting == true
    private var pushOffered = false
    private var serverIntensityVersion: Int? = null

    @Synchronized
    fun update(newUrl: String) {
        // Another kind of server at the same address: its messages mean something else.
        if (client != null && client?.source != SourcePolicy(prefs).source(newUrl)) {
            stopClient()
            startClient("another source")
        }
        if (url == null) {
            url = newUrl
            startClient("settings")
        } else if (client == null && !pushReady()) {
            startClient("push is off")
        } else {
            onFiltersChanged()
        }
        main.removeCallbacks(idleCheck)
        if (newUrl == SourcePolicy(prefs).pushServer) main.postDelayed(idleCheck, IDLE_CHECK_MS)
    }

    /** Opens the WebSocket if it is asleep. */
    @Synchronized
    fun wake(why: String) {
        lastActivity = SystemClock.elapsedRealtime()
        if (url != null && client == null) startClient(why)
    }

    /** The app came on screen: a WebSocket closed while waiting for a push opens again. */
    @Synchronized
    fun onAppVisible() {
        if (url != null && client == null) startClient("app on screen")
    }

    @Synchronized
    fun onNetworkChanged() { client?.reconnect() }

    /**
     * Called with Google's heartbeat alarms (and the watchdog job), so the feed is pinged at the
     * interval EarthPing has learned for this network, also in Doze. Mobile networks and home
     * routers forget a silent connection after a while without telling either end; a ping that
     * gets no answer shows it, and the client reconnects.
     */
    @Synchronized
    fun heartbeat() {
        val c = client ?: return
        // Keep the processor up until the answer comes, as for Google's heartbeat.
        ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earthping:feed-heartbeat")
            .acquire(HEARTBEAT_ACK_TIMEOUT_MS + 5_000)
        c.heartbeat(HEARTBEAT_ACK_TIMEOUT_MS)
    }

    /** The user's location or watched places changed: tell the server, if push uses them. */
    @Synchronized
    fun onFiltersChanged() {
        val c = client
        if (c != null) sendRegister(c)
        else if (prefs.feedPush && registerMessage() != lastRegister) wake("places changed")
    }

    @Synchronized
    fun stop() {
        main.removeCallbacks(idleCheck)
        stopClient()
        url = null
    }

    @Synchronized
    private fun startClient(why: String) {
        val u = url ?: return
        EventLog.log("Feed: opening ($why)")
        lastActivity = SystemClock.elapsedRealtime()
        pushOffered = false // Wait for this socket’s hello before sending changed filters.
        client = FeedClient(u, this, clock = SystemClock::elapsedRealtime, source = SourcePolicy(prefs).source(u)) { EventLog.log(it) }.also { it.start() }
    }

    @Synchronized
    private fun stopClient() {
        client?.stop()
        client = null
        state = null
    }

    /** The server accepted our push registration for this address, and it hasn't expired. */
    private fun pushReady(): Boolean {
        val u = url ?: return false
        return prefs.hasPushRegistration(u)
    }

    /** Every minute: close an idle WebSocket when push will wake us, and renew a registration that runs out. */
    private val idleCheck: Runnable = object : Runnable {
        override fun run() {
            synchronized(this@FeedConnection) {
                val c = client
                val idleMs = SystemClock.elapsedRealtime() - lastActivity
                val warning = AlertCenter.active?.let { System.currentTimeMillis() - it.receivedAtMs < 10 * 60_000 } == true
                if (c != null && pushReady() && idleMs > IDLE_MS && !AppVisibility.visible && !warning) {
                    EventLog.log("Feed: nothing happening; closing until a push wakes it")
                    stopClient()
                    state = SLEEPING
                    ServiceStatus.changed()
                } else if (c == null && url != null) {
                    when {
                        !pushReady() -> startClient("push registration missing or expired")
                        prefs.pushRegisteredUntil - System.currentTimeMillis() < RENEW_MS -> startClient("renewing the push registration")
                        AppVisibility.visible -> startClient("app on screen")
                    }
                }
                if (url != null) main.postDelayed(this, IDLE_CHECK_MS)
            }
        }
    }

    @Synchronized
    override fun onState(client: FeedClient, connected: Boolean) {
        if (client !== this.client) return
        state = if (connected) client.source.name else null
        ServiceStatus.changed()
        if (connected) lastActivity = SystemClock.elapsedRealtime()
        else pushOffered = false
    }

    @Synchronized
    override fun onMessage(client: FeedClient, message: FeedMessage) {
        if (client !== this.client || client.url !in SourcePolicy(prefs).activeFeeds.values) return
        val pushCapable = client.source.provider?.delivery?.containsKey(Transport.UNIFIED_PUSH) == true
        when (message) {
            is FeedMessage.Hello -> {
                // A server that offers push tells us its key; one that doesn't gets no registration.
                serverIntensityVersion = message.intensityVersion
                pushOffered = pushCapable && "push" in message.features && message.vapid != null
                if (pushOffered) PushSetup.onServerKey(ctx, client.url, message.vapid!!)
                else if (prefs.pushRegisteredServer == client.url) prefs.pushRegisteredUntil = 0
                // Register on every new connection, even if nothing changed: that is how the
                // server knows the phone is connected and stops pushing it revisions.
                lastRegister = null
                if (BuildConfig.DEBUG && "subscribe" in message.features) client.send(FeedRequest.subscribeWithTests())
                sendRegister(client)
            }
            is FeedMessage.Registered -> {
                if (!pushOffered || !prefs.feedPush || lastRegister == null) return
                if (message.error == null) {
                    prefs.pushRegisteredServer = client.url
                    prefs.pushRegisteredUntil = message.expiresMs ?: (System.currentTimeMillis() + 7 * 24 * 3600_000L)
                    EventLog.log("Feed: push registration accepted until ${java.util.Date(prefs.pushRegisteredUntil)}")
                } else {
                    prefs.pushRegisteredUntil = 0
                    EventLog.log("Feed: push registration refused: ${message.error} ${message.reason ?: ""}")
                }
            }
            else -> handle(ctx, message, client.sendsCancel, client.source)
        }
        if (message is FeedMessage.Event) lastActivity = SystemClock.elapsedRealtime()
    }

    /** The register message for the current endpoint and filters, or null when push isn't set up. */
    private fun registerMessage(): String? {
        val policy = SourcePolicy(prefs)
        if (!prefs.feedPush || !pushOffered || policy.pushServer != url) return null
        val endpoint = prefs.pushEndpoint ?: return null
        val p256dh = prefs.pushP256dh ?: return null
        val auth = prefs.pushAuth ?: return null
        val areas = planPush(prefs.effectiveLocation(), prefs.watchedPlaces).areas
        val earthFeed = policy.source(url!!).provider == EarthFeedProvider
        return FeedRequest.register(prefs.pushDevice, endpoint, p256dh, auth, areas,
            prefs.feedWorldMinMag, minConfidence = 1,
            intensity = if (earthFeed) null else ShakePingProvider.PushIntensity(serverIntensityVersion),
            tests = earthFeed && BuildConfig.DEBUG)
    }

    private fun sendRegister(client: FeedClient) {
        val m = registerMessage() ?: return
        if (m == lastRegister && pushReady()) return
        if (client.send(m)) { lastRegister = m; EventLog.log("Feed: push registration sent") }
    }

    /** Push turned off: tell the server to forget this phone. */
    @Synchronized
    fun sendUnregister() {
        client?.send(FeedRequest.unregister(prefs.pushDevice))
        lastRegister = null
    }

    companion object {
        private const val IDLE_CHECK_MS = 60_000L
        /** As for Google's heartbeat: a cellular radio may take seconds to wake. */
        private const val HEARTBEAT_ACK_TIMEOUT_MS = 30_000L
        /** Close the socket after this long without events, when push is ready. */
        private const val IDLE_MS = 3 * 60_000L
        /** Reconnect to renew a push registration this long before it expires. */
        private const val RENEW_MS = 24 * 3600_000L
        const val SLEEPING = "\u0000sleeping"

        @Volatile var instance: FeedConnections? = null
            internal set
        val status get() = instance?.status
        fun statusFor(url: String) = instance?.statusFor(url)
        fun connecting(url: String) = instance?.connecting(url) == true

        /** Shared by the WebSocket and push. Feed event IDs include the source. */
        private val tracker = FeedTracker()

        /** A message that came by push: handled like the WebSocket's, then the WebSocket opens for revisions. */
        fun onPush(ctx: Context, text: String) {
            val prefs = Prefs(ctx)
            if (!prefs.serviceEnabled || !prefs.feedPush) return
            val policy = SourcePolicy(prefs)
            val url = policy.pushServer ?: return
            if (prefs.pushRegisteredServer != url) return
            val source = policy.source(url)
            if (source.provider?.delivery?.containsKey(Transport.UNIFIED_PUSH) != true) return
            val m = FeedParser.parse(text, source)
            EventLog.log("Push from ${source.name}: ${m?.javaClass?.simpleName ?: "not understood"}")
            if (m == null) return
            AlertCenter.init(ctx)
            // A server with push also sends cancel or delete: a remove can be ignored.
            handle(ctx, m, sendsCancel = true, source)
            instance?.wake(url) ?: io.github.ljlies.earthping.service.ListenerService.start(ctx, "push")
        }

        private fun handle(ctx: Context, message: FeedMessage, sendsCancel: Boolean, source: Source) {
            // The phone may be in Doze: hold the processor while the alert is raised.
            val wl = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earthping:feed")
            wl.acquire(30_000)
            try {
                when (message) {
                    is FeedMessage.Event -> when {
                        // ShakePing sends remove just before a cancel that says why: act on the cancel.
                        message.action == "remove" && sendsCancel -> Unit
                        message.action == "remove" ->
                            if (tracker.end(message.alert.id)) AlertCenter.onFeedCancel(message.alert.id, "retracted", null, source)
                        tracker.accept(message.alert) -> AlertCenter.onFeedEvent(message.alert)
                    }
                    is FeedMessage.Cancel -> if (tracker.end(message.id)) {
                        AlertCenter.onFeedCancel(message.id, message.reason, message.into, source)
                    }
                    is FeedMessage.Final -> tracker.end(message.id)
                    else -> Unit
                }
            } catch (e: Exception) {
                EventLog.log("Feed message handling failed: $e")
            } finally {
                if (wl.isHeld) wl.release()
            }
        }
    }
}
