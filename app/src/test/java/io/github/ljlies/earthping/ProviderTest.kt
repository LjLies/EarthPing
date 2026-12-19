package io.github.ljlies.earthping

import io.github.ljlies.earthping.alert.Alert
import io.github.ljlies.earthping.alert.Source
import io.github.ljlies.earthping.feed.FeedAddress
import io.github.ljlies.earthping.provider.*
import org.junit.Assert.*
import org.junit.Test

class ProviderTest {
    @Test fun registryAndDelivery() {
        assertSame(GoogleProvider, Providers.byId["google"])
        assertSame(ShakePingProvider, Providers.byId["shakeping"])
        assertSame(SeismicPortalProvider, Providers.byId["seismicportal"])
        assertEquals(SubscriptionShape.Areas(AreaGeometry.Point,
            setOf(SubscriptionShape.Filter.PROVIDER_DEFINED), 4, usesDecoys = true),
            Source.GOOGLE.provider!!.delivery[Transport.MCS])
        assertEquals(SubscriptionShape.Areas(AreaGeometry.Circle(decimals = 1, paddingKm = 10.0),
            setOf(SubscriptionShape.Filter.SHAKING_MMI, SubscriptionShape.Filter.EPICENTRE_MAGNITUDE), 20),
            ShakePingProvider.delivery[Transport.UNIFIED_PUSH])
        assertSame(SubscriptionShape.WholeStream, ShakePingProvider.delivery[Transport.WEBSOCKET])
        assertFalse(SeismicPortalProvider.delivery.containsKey(Transport.UNIFIED_PUSH))
        assertFalse(Product.EARLY_WARNING in SeismicPortalProvider.products)
    }

    @Test fun legacyEndpointsKeepTheirNames() {
        fun source(input: String) = FeedAddress.source(FeedAddress.url(input)!!)
        val portal = source("seismicportal.eu")
        assertSame(SeismicPortalProvider, portal.provider)
        assertEquals("www.seismicportal.eu", portal.name)
        assertEquals(portal, source(FeedAddress.SEISMICPORTAL))
        assertSame(ShakePingProvider, source("wss://other.example/standing_order/websocket").provider)
        val local = source("ljlbox:38002")
        assertEquals("ljlbox:38002", local.name)
        assertSame(ShakePingProvider, local.provider)
        assertNotEquals(local, source("other:38002"))
    }

    @Test fun relayCanCreditMultipleSourcesPerMessage() {
        val relay = object : Provider by ShakePingProvider {
            override fun credits(alert: Alert) = listOf(Credit(alert.id), Credit("Relay"))
        }
        val a = Alert(Source.feed("relay.example", relay), "first", Alert.Kind.EARTHQUAKE, quake = null)
        assertEquals(listOf(Credit("first"), Credit("Relay")), a.credits)
        assertEquals(Credit("second"), a.copy(id = "second").credits.first())
        assertTrue(a.copy(source = Source.TEST).credits.isEmpty())
    }
}
