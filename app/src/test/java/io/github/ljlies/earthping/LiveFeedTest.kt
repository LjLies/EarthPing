package io.github.ljlies.earthping

import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.feed.FeedClient
import io.github.ljlies.earthping.feed.FeedMessage
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Connects to a real feed: seismicportal.eu, or the server in EARTHPING_FEED (e.g. "ljlbox:38002").
 * Only runs with EARTHPING_LIVE=1. Prints whatever arrives in a minute.
 */
class LiveFeedTest {
    @Test fun connect() {
        assumeTrue(System.getenv("EARTHPING_LIVE") == "1")
        val url = FeedAddress.url(System.getenv("EARTHPING_FEED") ?: "www.seismicportal.eu")!!
        val open = CountDownLatch(1)
        val client = FeedClient(url, object : FeedClient.Listener {
            override fun onMessage(client: FeedClient, message: FeedMessage) = println(message)
            override fun onState(client: FeedClient, connected: Boolean) { if (connected) open.countDown() }
        }) { println(it) }
        client.start()
        assertTrue("no connection to $url", open.await(20, TimeUnit.SECONDS))
        Thread.sleep(60_000)
        client.stop()
    }
}
