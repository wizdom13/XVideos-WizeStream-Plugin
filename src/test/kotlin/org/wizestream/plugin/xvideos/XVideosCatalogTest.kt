/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonParser
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class XVideosCatalogTest {
    private val search = XVideosUrls.searchUrl("Fixture")

    @Test fun `catalog keeps native identity metadata and linked uploader while removing duplicates ads and outside cards`() {
        val html = "<main id=content><div class=mozaique>${card("abc123")}${card("abc123")}${card("ad123", "thumb-block thumb-ad")}</div></main>" + card("outside")
        val result = XVideosCatalog.parse(Jsoup.parse(html, search), search, 43124)
        assertEquals(1, result.items.size)
        val item = result.items.single()
        assertEquals(43124, item.serviceId)
        assertEquals("Fixture video", item.name)
        assertEquals("https://www.xvideos.com/video.abc123/fixture_slug", item.url)
        assertEquals("https://www.xvideos.com/channels/fixture-creator", item.uploaderUrl)
        assertEquals("Fixture creator", item.uploaderName)
        assertEquals(480L, item.duration)
        assertEquals(1200L, item.viewCount)
        assertEquals("https://cdn.xvideos-cdn.com/fixture.1.jpg", item.thumbnailUrl)
        assertTrue(result.errors.isEmpty())
        assertFalse(result.hasNextPage())
    }

    @Test fun `the content grid takes priority over earlier sidebar and main grids`() {
        val sidebar = "<aside><div class=mozaique>${card("sidebar")}</div></aside>"
        val main = "<main id=main><div class=mozaique>${card("main")}</div></main>"
        val content = listing(card("content"))
        val preferredContent = XVideosCatalog.parse(Jsoup.parse(sidebar + main + content, search), search, 43124)
        assertEquals(listOf("content"), preferredContent.items.map { XVideosUrls.streamId(it.url) })
        val fallbackMain = XVideosCatalog.parse(Jsoup.parse(sidebar + main, search), search, 43124)
        assertEquals(listOf("main"), fallbackMain.items.map { XVideosUrls.streamId(it.url) })
    }

    @Test fun `search pagination preserves query filters and gives valid cards when a bad next link is rejected`() {
        val valid = listing(card("abc123"), "?k=fixture&p=1")
        val first = XVideosCatalog.parse(Jsoup.parse(valid, search), search, 43124)
        assertEquals("https://www.xvideos.com/?k=fixture&p=1", first.nextPage.url)
        assertEquals(listOf("abc123"), first.nextPage.ids)
        val invalid = listing(card("abc123"), "https://example.com/?k=fixture&p=1")
        val result = XVideosCatalog.parse(Jsoup.parse(invalid, search), search, 43124)
        assertEquals(1, result.items.size)
        assertFalse(result.hasNextPage())
        assertTrue(result.errors.single() is ParsingException)
    }

    @Test fun `saved continuations reject changed searches duplicate parameters reversed pages and foreign channels`() {
        for (url in listOf("https://www.xvideos.com/?k=other&p=1", "https://www.xvideos.com/?k=Fixture&p=0",
            "https://www.xvideos.com/?k=Fixture&p=1&p=2", "https://www.xvideos.com/?k=Fixture&p=-1",
            "https://www.xvideos.com/new/1", "https://www.xvideos.com/?k=Fixture&p=1&sort=views",
            "https://www.xvideos.com/?k=Fixture&p=1#part", "https://www.xvideos.com/?k=%&p=1")) {
            assertThrows(url, ParsingException::class.java) { XVideosCatalog.validateContinuation(url, search) }
        }
        assertThrows(ParsingException::class.java) { XVideosCatalog.validateChannelContinuation(
            XVideosUrls.channelVideosUrl("profiles/other", 1), XVideosUrls.channelVideosUrl("profiles/fixture-creator")) }
        assertThrows(ParsingException::class.java) { XVideosCatalog.validateChannelContinuation(
            XVideosUrls.channelVideosUrl("channels/fixture-creator", 1), XVideosUrls.channelVideosUrl("profiles/fixture-creator")) }
    }

    @Test fun `provider host redirects and query capitalization retain the selected page`() {
        val target = "https://fr.xvideos.com/?p=0&k=fixture"
        assertEquals(1, XVideosCatalog.parse(Jsoup.parse(listing(card("abc123")), target), search, 43124).items.size)
        assertThrows(ParsingException::class.java) {
            XVideosCatalog.parse(Jsoup.parse(listing(card("abc123")), XVideosUrls.searchUrl("Fixture", 1)), search, 43124)
        }
    }

    @Test fun `repeated server pages stop instead of emitting the same videos forever`() {
        val next = XVideosUrls.searchUrl("Fixture", 1)
        val result = XVideosCatalog.parse(Jsoup.parse(listing(card("abc123"), "?k=Fixture&p=2"), next), next, 43124, setOf("abc123"))
        assertTrue(result.items.isEmpty())
        assertFalse(result.hasNextPage())
    }

    @Test fun `homepage listing continues at the next path based page`() {
        val url = "https://www.xvideos.com/"
        val result = XVideosCatalog.parse(Jsoup.parse(listing(card("abc123"), "/new/1"), url), url, 43124)
        assertEquals(XVideosUrls.listingUrl(1), result.nextPage.url)
        assertThrows(ParsingException::class.java) { XVideosCatalog.validateContinuation("https://www.xvideos.com/best/1", url) }
    }

    @Test fun `empty recognized listing succeeds but an unrelated page is rejected`() {
        assertTrue(XVideosCatalog.parse(Jsoup.parse("<div class=mozaique></div>", search), search, 43124).items.isEmpty())
        assertThrows(ParsingException::class.java) { XVideosCatalog.parse(Jsoup.parse("<h1>Unexpected page</h1>", search), search, 43124) }
    }

    @Test fun `JSON channel listing exposes public upload links and continues by provider counts`() {
        val url = XVideosUrls.channelVideosUrl("profiles/fixture-creator")
        val result = XVideosCatalog.parseChannel(json(0, 3, video("abc123") + "," + video("def456")), url, 43124, "profiles/fixture-creator")
        assertEquals(2, result.items.size)
        assertEquals("https://www.xvideos.com/video.abc123/fixture_slug", result.items.first().url)
        assertEquals("Fixture & video", result.items.first().name)
        assertEquals(480L, result.items.first().duration)
        assertEquals("https://www.xvideos.com/profiles/fixture-creator", result.items.first().uploaderUrl)
        assertEquals(XVideosUrls.channelVideosUrl("profiles/fixture-creator", 1), result.nextPage.url)
        val second = XVideosCatalog.parseChannel(json(1, 3, video("ghi789")), result.nextPage.url, 43124, "profiles/fixture-creator", result.nextPage.ids.toSet())
        assertEquals(1, second.items.size)
        assertFalse(second.hasNextPage())
    }

    @Test fun `channel JSON detects stale page numbers malformed counters and duplicate-only pages`() {
        val url = XVideosUrls.channelVideosUrl("profiles/fixture-creator", 1)
        assertThrows(ParsingException::class.java) { XVideosCatalog.parseChannel(json(0, 3, video("abc123")), url, 43124, "profiles/fixture-creator") }
        assertThrows(ParsingException::class.java) { XVideosCatalog.parseChannel(JsonParser.`object`().from("""{"videos":[],"nb_per_page":0}"""), url, 43124, "profiles/fixture-creator") }
        val result = XVideosCatalog.parseChannel(json(1, 100, video("abc123") + "," + video("def456")), url, 43124, "profiles/fixture-creator", setOf("abc123", "def456"))
        assertTrue(result.items.isEmpty())
        assertFalse(result.hasNextPage())
    }

    @Test fun `malformed optional channel pagination keeps valid cards and stops continuation`() {
        val url = XVideosUrls.channelVideosUrl("channels/fixture-creator")
        for (metadata in listOf("\"nb_per_page\":0", "\"nb_per_page\":\"unknown\"", "\"nb_per_page\":1001",
            "\"nb_videos\":-1", "\"nb_videos\":1.5", "\"nb_videos\":{}")) {
            val data = JsonParser.`object`().from("""{"current_page":0,$metadata,"videos":[${video("abc123")}]}""")
            val result = XVideosCatalog.parseChannel(data, url, 43124, "channels/fixture-creator")
            assertEquals(metadata, 1, result.items.size)
            assertEquals("abc123", XVideosUrls.streamId(result.items.single().url))
            assertFalse(metadata, result.hasNextPage())
            assertTrue(metadata, result.errors.single() is ParsingException)
        }
        val invalidPage = JsonParser.`object`().from("""{"current_page":"unknown","videos":[${video("abc123")}]}""")
        assertThrows(ParsingException::class.java) { XVideosCatalog.parseChannel(invalidPage, url, 43124, "channels/fixture-creator") }
    }

    private fun listing(cards: String, next: String? = null) = "<div id=content><div class=mozaique>$cards</div></div>" +
        (next?.let { "<div class=pagination><a class=next-page href='$it'>Next</a></div>" } ?: "")
    private fun card(id: String, classes: String = "thumb-block") = """
        <div class='$classes'><div class=thumb><a href='/video.$id/fixture_slug'><img data-src='https://cdn.xvideos-cdn.com/fixture.THUMBNUM.jpg'></a></div>
        <p class=title><a href='/video.$id/fixture_slug' title='Fixture video'>Fixture video</a></p>
        <p class=metadata><span class=duration>8 min</span><span class=bg><a href='/channels/fixture-creator'>Fixture creator</a></span><span class=views>1.2K</span></p></div>
    """.trimIndent()
    private fun video(id: String) = """{"eid":"$id","u":"/prof-video-click/upload/fixture-creator/$id/fixture_slug","tf":"Fixture &amp; video","d":"8 min","il":"https://cdn.xvideos-cdn.com/thumb.jpg","p":"fixture-creator","pn":"Fixture creator","ut":1700000000}"""
    private fun json(page: Int, total: Int, videos: String) = JsonParser.`object`().from("""{"result":true,"current_page":$page,"nb_per_page":2,"nb_videos":$total,"videos":[$videos]}""")
}
