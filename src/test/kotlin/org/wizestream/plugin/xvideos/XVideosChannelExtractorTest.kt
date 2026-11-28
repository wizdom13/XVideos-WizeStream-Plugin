/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs

class XVideosChannelExtractorTest {
    private val service = XVideosService(43124)
    private val id = "channels/fixture-creator"
    private val profile = XVideosUrls.channelUrl(id)
    private val videos = XVideosUrls.channelVideosUrl(id)
    private lateinit var network: Network

    @Before fun setUp() { network = Network(); NewPipe.init(network) }

    @Test fun `linked uploader opens its channel and public Videos tab through host aggregation`() {
        network.pages[profile] = profileHtml()
        network.pages[videos] = listing(0, "abc123")
        network.pages[XVideosUrls.channelVideosUrl(id, 1)] = listing(1, "def456")

        val info = ChannelInfo.getInfo(service, "https://www.xvideos.com/channels/fixture-creator")
        assertEquals(id, info.id)
        assertEquals(profile, info.url)
        assertEquals(43124, info.serviceId)
        assertEquals("Fixture creator", info.name)
        assertEquals("Neutral fixture description.", info.description)
        assertEquals("https://cdn.xvideos-cdn.com/fixture-avatar.jpg", info.avatarUrl)
        assertEquals(-1L, info.subscriberCount)
        assertTrue("Host errors: ${info.errors}", info.errors.isEmpty())
        val tab = info.tabs.single()
        assertEquals(videos, tab.url)
        assertEquals(ChannelTabs.VIDEOS, tab.contentFilters.single().name)
        val first = ChannelTabInfo.getInfo(service, tab)
        assertEquals(listOf("Fixture video"), first.relatedItems.map { it.name })
        assertEquals(listOf(profile, videos), network.requested)
        val second = ChannelTabInfo.getMoreItems(service, tab, first.nextPage)
        assertEquals(1, second.items.size)
        assertFalse(second.hasNextPage())
        assertEquals(listOf(profile, videos, XVideosUrls.channelVideosUrl(id, 1)), network.requested)
    }

    @Test fun `empty valid channel is usable and retains a Videos tab`() {
        network.pages[profile] = "<h1 class=profile-name>Fixture creator</h1>"
        network.pages[videos] = """{"result":true,"current_page":0,"nb_per_page":36,"nb_videos":0,"videos":[]}"""
        val info = ChannelInfo.getInfo(service, profile)
        assertTrue(info.avatars.isEmpty())
        assertEquals("", info.description)
        val list = ChannelTabInfo.getInfo(service, info.tabs.single())
        assertTrue(list.relatedItems.isEmpty())
        assertFalse(list.hasNextPage())
        assertTrue(list.errors.isEmpty())
    }

    @Test fun `a foreign channel continuation is rejected before another network request`() {
        val handler = service.getChannelTabExtractorFromId(id, ChannelTabs.VIDEOS).linkHandler
        assertThrows(ParsingException::class.java) {
            ChannelTabInfo.getMoreItems(service, handler, Page(XVideosUrls.channelVideosUrl("profiles/other", 1)))
        }
        assertTrue(network.requested.isEmpty())
    }

    @Test fun `canonical metadata cannot substitute a different creator`() {
        network.pages[profile] = profileHtml().replace("href='$profile'", "href='https://www.xvideos.com/profiles/other'")
        assertThrows(ParsingException::class.java) { ChannelInfo.getInfo(service, profile) }
        assertEquals(listOf(profile), network.requested)
    }

    @Test fun `an observed same creator canonical route updates channel and tab navigation`() {
        val canonical = XVideosUrls.channelUrl("profiles/fixture-creator")
        network.pages[profile] = profileHtml().replace("href='$profile'", "href='$canonical'")
        val info = ChannelInfo.getInfo(service, profile)
        assertEquals("profiles/fixture-creator", info.id)
        assertEquals(canonical, info.url)
        assertEquals("$canonical/videos/new/0", info.tabs.single().url)
        assertEquals(listOf(profile), network.requested)
    }

    @Test fun `an observed same creator HTTP redirect establishes its resolved route`() {
        val resolved = XVideosUrls.channelUrl("pornstars/fixture-creator")
        network.pages[profile] = "<h2><strong class=text-danger>Fixture - Studio</strong></h2>"
        network.redirects[profile] = resolved
        val info = ChannelInfo.getInfo(service, profile)
        assertEquals("pornstars/fixture-creator", info.id)
        assertEquals(resolved, info.url)
        assertEquals("$resolved/videos/new/0", info.tabs.single().url)
        assertEquals(listOf(profile), network.requested)
    }

    @Test fun `visible profile headings preserve names with dashes and actual subscriber selectors`() {
        for ((heading, subscribers) in listOf(
            "<h2><strong class=text-danger>Fixture - Studio</strong></h2>" to "<div id=pinfo-subscribers><span>1.2K</span></div>",
            "<h2><strong>Fixture - Studio</strong></h2>" to "<div class=user-subscribe><span class=count>1.2K</span></div>",
            "<h1 class=profile-name>Fixture - Studio</h1>" to "<span data-subscribers=1200></span>"
        )) {
            network.pages[profile] = heading + subscribers
            val info = ChannelInfo.getInfo(service, profile)
            assertEquals("Fixture - Studio", info.name)
            assertEquals(1200L, info.subscriberCount)
        }
        network.pages[profile] = "<meta property=og:title content='Fixture - Studio - XVIDEOS.COM'>"
        assertEquals("Fixture - Studio", ChannelInfo.getInfo(service, profile).name)
    }

    @Test fun `bare creator HTML links are retained and use the documented profile JSON listing`() {
        val bare = XVideosUrls.BASE_URL + "/fixture-creator"
        network.pages[bare] = "<h1 class=profile-name>Fixture creator</h1>"
        val listingUrl = XVideosUrls.channelVideosUrl("profiles/fixture-creator")
        network.pages[listingUrl] = listing(0, "abc123")
        val info = ChannelInfo.getInfo(service, bare)
        assertEquals("fixture-creator", info.id)
        assertEquals(bare, info.url)
        assertEquals(listingUrl, info.tabs.single().url)
        assertEquals(1, ChannelTabInfo.getInfo(service, info.tabs.single()).relatedItems.size)
        assertEquals(listOf(bare, listingUrl), network.requested)
    }

    private fun profileHtml() = """
        <head><link rel=canonical href='$profile'><title>Fixture creator - XVIDEOS</title></head>
        <div id=profile-tabs><h1 class=profile-name>Fixture creator</h1><div class=profile-pic><img src='https://cdn.xvideos-cdn.com/fixture-avatar.jpg'></div>
        <p class=profile-description>Neutral fixture description.</p></div>
    """.trimIndent()
    private fun listing(page: Int, videoId: String) = """{"result":true,"current_page":$page,"nb_videos":2,"nb_per_page":1,"videos":[{"eid":"$videoId","u":"/prof-video-click/upload/fixture-creator/$videoId/fixture_slug","tf":"Fixture video","d":"8 min","p":"fixture-creator","pn":"Fixture creator"}]}"""

    private class Network : Downloader() {
        val pages = mutableMapOf<String, String>()
        val redirects = mutableMapOf<String, String>()
        val requested = mutableListOf<String>()
        override fun execute(request: Request): Response {
            requested += request.url()
            val body = pages[request.url()] ?: error("Unexpected fixture request")
            return Response(200, "OK", emptyMap(), body, body.toByteArray(), redirects[request.url()] ?: request.url())
        }
        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall =
            completedFixtureCall(callback) { execute(request) }
    }
}
