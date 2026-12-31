package io.github.ljlies.earthping.push

import android.app.Activity
import android.content.Context
import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.R
import io.github.ljlies.earthping.provider.SourcePolicy
import io.github.ljlies.earthping.feed.FeedConnection
import org.unifiedpush.android.connector.UnifiedPush

/**
 * UnifiedPush: an app of the user's choice (the "distributor": ntfy, a microG or Firefox based
 * one, Conversations…) keeps one connection for every app that uses it, and wakes EarthPing
 * when the earthquake server has something for it.
 *
 * How it goes:
 * 1. The user turns push on; EarthPing asks the distributor for an address (the "endpoint").
 *    The UnifiedPush library makes a key pair on the phone for it; the private key never leaves
 *    the phone, so only EarthPing can read what is pushed.
 * 2. The server's hello brings its VAPID key, which some push servers want at this step.
 * 3. EarthPing sends the endpoint, the public key and its filters (location, watched places,
 *    worldwide magnitude) to the server over the WebSocket ([FeedConnection]).
 * 4. The server pushes the first message of each matching earthquake; [PushReceiver] hands it
 *    to the same code as the WebSocket, which then reopens for the revisions.
 */
object PushSetup {
    /** Turned on in Settings: find a distributor (asking the user if there are several), then register. */
    fun enable(activity: Activity, done: (Boolean) -> Unit) {
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { ok ->
            if (ok) { register(activity); done(true); return@tryUseCurrentOrDefaultDistributor }
            val distributors = UnifiedPush.getDistributors(activity)
            when (distributors.size) {
                0 -> {
                    android.widget.Toast.makeText(activity, R.string.feed_push_no_distributor, android.widget.Toast.LENGTH_LONG).show()
                    done(false)
                }
                1 -> { UnifiedPush.saveDistributor(activity, distributors[0]); register(activity); done(true) }
                else -> {
                    val labels = distributors.map { pkg -> label(activity, pkg) }.toTypedArray()
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.feed_push_choose)
                        .setItems(labels) { _, i -> UnifiedPush.saveDistributor(activity, distributors[i]); register(activity); done(true) }
                        .setOnCancelListener { done(false) }
                        .show()
                }
            }
        }
    }

    /** Whether the user has an app that can deliver pushes. */
    fun available(ctx: Context) = UnifiedPush.getDistributors(ctx).isNotEmpty()

    /** [server] is the one to tell, even if it has just been replaced by another in Sources. */
    fun disable(ctx: Context, server: String? = SourcePolicy(Prefs(ctx)).pushServer) {
        server?.let { FeedConnection.instance?.sendUnregister(it) }
        try { UnifiedPush.unregister(ctx) } catch (e: Exception) { EventLog.log("UnifiedPush unregister failed: $e") }
        forget(ctx)
        EventLog.log("Push turned off")
    }

    /** The endpoint is no longer valid (unregistered, or registration failed). */
    fun forget(ctx: Context) {
        Prefs(ctx).apply {
            pushEndpoint = null; pushP256dh = null; pushAuth = null
            pushRegisteredUntil = 0
        }
    }

    /** The server's hello named its VAPID key: (re)register when it is new. */
    fun onServerKey(ctx: Context, server: String, vapid: String) {
        val prefs = Prefs(ctx)
        if (SourcePolicy(prefs).pushServer != server) return
        // The socket may already be open when the user first approves push.
        // Remember the public key locally, but do not register without consent.
        if (prefs.feedVapid == "$server $vapid" && prefs.pushEndpoint != null) return
        if (prefs.feedVapid != "$server $vapid") forget(ctx)
        prefs.feedVapid = "$server $vapid"
        if (prefs.feedPush) register(ctx)
    }

    /** Asks the distributor for an endpoint, once the server's VAPID key is known. */
    fun register(ctx: Context) {
        val prefs = Prefs(ctx)
        val server = SourcePolicy(prefs).pushServer ?: return
        val vapid = prefs.feedVapid?.takeIf { it.startsWith("$server ") }?.substringAfter(' ') ?: run {
            EventLog.log("Push: waiting for the server's key before registering")
            return
        }
        try {
            UnifiedPush.register(ctx, messageForDistributor = "EarthPing", vapid = vapid)
            EventLog.log("Push: asked ${UnifiedPush.getSavedDistributor(ctx) ?: "?"} for an endpoint")
        } catch (e: Exception) {
            EventLog.log("Push registration failed: $e")
        }
    }

    private fun label(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }
}
