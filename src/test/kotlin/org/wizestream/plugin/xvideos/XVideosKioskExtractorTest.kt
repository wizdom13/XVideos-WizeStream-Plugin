/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.kiosk.KioskInfo

class XVideosKioskExtractorTest {
    private val service = XVideosService(43124)
    private lateinit var network: Network

    @Before fun setUp() {
        network = Network()
        network.pages[HOME] = listing(card("abc123"), "/new/1")
        network.pages[NEXT] = listing(card("abc123") + card("def456"))
        NewPipe.init(network)
    }

    @Test fun `default kiosk fetches the homepage and paginates through host aggregation`() {
        val extractor = service.kioskList.defaultKioskExtractor
        assertEquals(HOME, extractor.url)
        extractor.fetchPage()
        val info = KioskInfo.getInfo(extractor)
        assertEquals("Videos", info.id)
        assertEquals("Videos", info.name)
        assertEquals(43124, info.serviceId)
        assertEquals(HOME, info.url)
        assertEquals(listOf("abc123"), info.relatedItems.map { XVideosUrls.streamId(it.url) })
        assertEquals(NEXT, info.nextPage.url)
        assertEquals(listOf("abc123"), info.nextPage.ids)
        assertTrue("Host errors: ${info.errors}", info.errors.isEmpty())

        val second = KioskInfo.getMoreItems(service, info.url, info.nextPage)
        assertEquals(listOf("def456"), second.items.map { XVideosUrls.streamId(it.url) })
        assertFalse(second.hasNextPage())
        assertTrue(second.errors.isEmpty())
        assertEquals(listOf(HOME, NEXT), network.requested)
    }

    @Test fun `saved page zero kiosk links reopen and paginate without requesting the unavailable route`() {
        val handler = service.kioskList.getListLinkHandlerFactoryByType("Videos").fromUrl(LEGACY)
        assertEquals(LEGACY, handler.originalUrl)
        assertEquals(HOME, handler.url)
        val info = KioskInfo.getInfo(service, LEGACY)
        assertEquals(HOME, info.url)
        assertEquals(1, info.relatedItems.size)
        assertTrue(info.errors.isEmpty())

        val second = KioskInfo.getMoreItems(service, LEGACY, info.nextPage)
        assertEquals(listOf("def456"), second.items.map { XVideosUrls.streamId(it.url) })
        assertFalse(second.hasNextPage())
        assertTrue(second.errors.isEmpty())
        assertEquals(listOf(HOME, NEXT), network.requested)
    }

    @Test fun `kiosk entry accepts only homepage and saved page zero aliases`() {
        val factory = service.kioskList.getListLinkHandlerFactoryByType("Videos")
        for (url in listOf(HOME, HOME.removeSuffix("/"), LEGACY, "https://fr.xvideos.com/new/0")) {
            val handler = factory.fromUrl(url)
            assertEquals(url, "Videos", handler.id)
            assertEquals(url, HOME, handler.url)
        }
        for (url in listOf(NEXT, "https://www.xvideos.com/new", "$HOME?k=fixture", "$LEGACY?p=1", "https://example.com/")) {
            assertThrows(url, ParsingException::class.java) { factory.fromUrl(url) }
        }
        assertTrue(network.requested.isEmpty())
    }

    @Test fun `homepage locale redirect preserves page zero and resolves its next link`() {
        val localizedNext = "https://fr.xvideos.com/new/1"
        network.redirects[HOME] = "https://fr.xvideos.com/"
        network.pages[localizedNext] = listing(card("def456"))
        val info = KioskInfo.getInfo(service, HOME)
        assertEquals(HOME, info.url)
        assertEquals(1, info.relatedItems.size)
        assertEquals(localizedNext, info.nextPage.url)
        assertTrue(info.errors.isEmpty())

        val second = KioskInfo.getMoreItems(service, info.url, info.nextPage)
        assertEquals(listOf("def456"), second.items.map { XVideosUrls.streamId(it.url) })
        assertTrue(second.errors.isEmpty())
        assertFalse(second.hasNextPage())
        assertEquals(listOf(HOME, localizedNext), network.requested)
    }

    private fun listing(cards: String, next: String? = null) =
        "<div id=content><div class=mozaique>$cards</div></div>" +
            (next?.let { "<a rel=next href='$it'>Next</a>" } ?: "")

    private fun card(id: String) = """
        <div class=thumb-block><p class=title><a href='/video.$id/fixture_slug'>Fixture video</a></p>
        <p class=metadata><span class=duration>8 min</span><a href='/channels/fixture-creator'>Fixture creator</a></p></div>
    """.trimIndent()

    private class Network : Downloader() {
        val pages = mutableMapOf<String, String>()
        val redirects = mutableMapOf<String, String>()
        val requested = mutableListOf<String>()

        override fun execute(request: Request): Response {
            requested += request.url()
            // The regression must fail if either kiosk entry path still requests /new/0.
            val unavailable = request.url() == LEGACY
            val body = if (unavailable) "<h1>Unavailable fixture route</h1>"
                else pages[request.url()] ?: error("Unexpected fixture request: ${request.url()}")
            return Response(
                if (unavailable) 404 else 200,
                if (unavailable) "Not Found" else "OK",
                emptyMap(), body, body.toByteArray(), redirects[request.url()] ?: request.url()
            )
        }

        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall =
            completedFixtureCall(callback) { execute(request) }
    }

    private companion object {
        const val HOME = "https://www.xvideos.com/"
        const val LEGACY = "https://www.xvideos.com/new/0"
        const val NEXT = "https://www.xvideos.com/new/1"
    }
}
