package io.github.ljlies.earthping.push

import io.github.ljlies.earthping.EventLog
import io.github.ljlies.earthping.Prefs
import io.github.ljlies.earthping.feed.FeedConnection
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * Receives what the UnifiedPush distributor delivers. The distributor raises EarthPing to the
 * foreground for a few seconds for each message, enough to start the alarm.
 */
class PushReceiver : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet
        Prefs(this).apply {
            pushEndpoint = endpoint.url
            pushP256dh = keys?.pubKey
            pushAuth = keys?.auth
            pushRegisteredUntil = 0 // the server must hear about the new endpoint
        }
        EventLog.log("Push: new endpoint at ${android.net.Uri.parse(endpoint.url).host}${if (keys == null) " (no keys!)" else ""}")
        FeedConnection.instance?.onFiltersChanged()
    }

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) {
            EventLog.log("Push: a message that could not be decrypted, ignored")
            return
        }
        FeedConnection.onPush(this, String(message.content, Charsets.UTF_8))
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        EventLog.log("Push: registration failed ($reason)")
        PushSetup.forget(this)
    }

    override fun onUnregistered(instance: String) {
        EventLog.log("Push: unregistered by the distributor")
        PushSetup.forget(this)
    }
}
