package io.github.ljlies.earthping

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Private data in the log lines the app writes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogPrivacyTest {
    private val privacy = LogPrivacy(listOf("Rome", "Casa di Anna"), listOf("wss://quakes.example.org/ws"))
    private val at = "2026-12-26 13:16:15.933  "

    private fun places(expected: String, line: String) = assertEquals(at + expected, privacy.withoutPlaces(at + line))
    private fun ids(expected: String, line: String) = assertEquals(at + expected, privacy.withoutIds(at + line))

    @Test fun places() {
        places("Subscriptions changed: ea.…, ea.…", "Subscriptions changed: ea.132f61, ea.6018f")
        places("Push message from /topics/ea.… (x, pid=1): 1 alert(s)", "Push message from /topics/ea.132f61 (x, pid=1): 1 alert(s)")
        places("Alert abc [EEW/REAL] M5.1 at 41.2,12.3 -> (place)", "Alert abc [EEW/REAL] M5.1 at 41.2,12.3 -> A place since deleted")
        places("Alert abc [EEW/REAL] M5.1 at 41.2,12.3 -> my location", "Alert abc [EEW/REAL] M5.1 at 41.2,12.3 -> my location")
        places("Feed: us1 M5.1 Central Italy -> (place)", "Feed: us1 M5.1 Central Italy -> Rome")
        places("Feed: us1 M5.1 Central Italy, confidence 2 -> (place)", "Feed: us1 M5.1 Central Italy, confidence 2 -> Rome")
        places("Feed: us1 M5.1 Central Italy, confidence 1, held -> (place)", "Feed: us1 M5.1 Central Italy, confidence 1, held -> Rome")
        places("Feed: us1 M7.1 Chile -> anywhere", "Feed: us1 M7.1 Chile -> anywhere")
        places("Speaking (en-GB, 1.00×, latency ~300 ms): (text left out)", "Speaking (en-GB, 1.00×, latency ~300 ms): Earthquake! 115 kilometers away.")
        places("Speaking: (text left out)", "Speaking: Now expecting light shaking.")
        places("Revision 2 of abc: M5.1 → M5.4, distance changed", "Revision 2 of abc: M5.1 → M5.4, 115 → 98 km")
        places("Controller error: (place)?", "Controller error: Casa di Anna?")
        places("Romeo", "Romeo")
    }

    @Test fun ids() {
        ids("Registered identity …", "Registered identity 3f2a99bc01")
        ids("Push message from x (y, pid=…): 1 alert(s)", "Push message from x (y, pid=0:123%abc): 1 alert(s)")
        ids("Feed: connecting to wss://(server)", "Feed: connecting to wss://quakes.example.org/ws")
        ids("Feed: UnknownHostException: Unable to resolve host \"(server)\"", "Feed: UnknownHostException: Unable to resolve host \"quakes.example.org\"")
        // A server used before, known only from the log
        ids("Feed: connected to (server):8080\n${at}Feed: x: (server)", "Feed: connected to home.lan:8080\n${at}Feed: x: home.lan")
        ids("failed to connect to /(address) (port 80) from /(address) (port 4)", "failed to connect to /192.168.1.5 (port 80) from /fe80::1a2b:3c (port 4)")
        ids("App 0.7.0-beta3, 13:16:15", "App 0.7.0-beta3, 13:16:15")
        val fixed = "Feed: connecting to wss://www.seismicportal.eu/standing_order/websocket"
        ids(fixed, fixed)
    }

    @Test fun secretsNeverStay() = assertEquals("Feed: connecting to wss://host/ws",
        LogPrivacy.withoutSecrets("Feed: connecting to wss://me:pass@host/ws?token=abc"))
}
