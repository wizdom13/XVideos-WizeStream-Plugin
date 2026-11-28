/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class XVideosUrlsTest {
    @Test fun `modern numeric embed and published profile click links share video identities`() {
        assertEquals("abc123", XVideosUrls.streamId("https://www.xvideos.com/video.abc123/fixture"))
        assertEquals("12345", XVideosUrls.streamId("http://fr.xvideos.com/video12345/fixture"))
        assertEquals("abc123", XVideosUrls.streamId("https://flashservice.xvideos.com/embedframe/abc123"))
        assertEquals("abc123", XVideosUrls.streamId("https://www.xvideos.es/prof-video-click/upload/creator/abc123/fixture"))
        assertEquals("abc123", XVideosUrls.streamId("https://www.xvideos.com/profiles/creator#quickies/a/abc123"))
        assertEquals("https://www.xvideos.com/video.abc123/_", XVideosUrls.streamUrl("abc123"))
        assertEquals("https://www.xvideos.com/video12345/_", XVideosUrls.streamUrl("12345"))
    }

    @Test fun `watch URLs retain observed slugs and signed query encoding`() {
        assertEquals("https://www.xvideos.com/video.abc123/fixture_slug?x=a%2Fb%2Bc", XVideosUrls.watchUrl(
            "https://fr.xvideos.com/video.abc123/fixture_slug?x=a%2Fb%2Bc#t=12"))
        assertEquals("https://www.xvideos.com/video.abc123/fixture_slug", XVideosUrls.watchUrl(
            "/prof-video-click/upload/creator/abc123/fixture_slug"))
    }

    @Test fun `navigation does not accept lookalike hosts local schemes or site sections as videos`() {
        for (url in listOf("https://xvideos.com.example.com/video.abc123/fixture", "https://fixture@www.xvideos.com/video.abc123/fixture",
            "https://www.xvideos.com:444/video.abc123/fixture", "file:///video.abc123/fixture", "https://www.xvideos.com/videos",
            "https://www.xvideos.com/videodata", "https://www.xvideos.com/video../fixture")) {
            assertThrows(url, ParsingException::class.java) { XVideosUrls.streamId(url) }
        }
    }

    @Test fun `public creator links preserve their published section and use its video listing`() {
        for (prefix in listOf("profiles/", "channels/", "models/", "pornstars/", "amateur-channels/", "model-channels/", "pornstar-channels/", "")) {
            val id = "${prefix}fixture-creator"
            assertEquals(id, XVideosUrls.channelId("https://www.xvideos.com/$id"))
            assertEquals("https://www.xvideos.com/$id", XVideosUrls.channelUrl(id))
            val listingId = id.takeIf { prefix.isNotEmpty() } ?: "profiles/fixture-creator"
            assertEquals("https://www.xvideos.com/$listingId/videos/new/0", XVideosUrls.channelVideosUrl(id))
        }
        assertEquals("https://www.xvideos.com/channels/fixture-creator", XVideosUrls.channelUrlOrNull("/channels/fixture-creator", XVideosUrls.BASE_URL))
        assertEquals("profiles/fixture-creator", XVideosUrls.channelId("https://www.xvideos.com/profiles/fixture-creator/videos/new/1"))
        assertEquals("pornstars/fixture-creator", XVideosUrls.channelId("https://www.xvideos.com/pornstars/fixture-creator/videos/new/1"))
    }

    @Test fun `channels never claim reserved sections or quickie links`() {
        for (path in listOf("/", "/new", "/best", "/tags", "/video.abc123/fixture", "/profiles", "/profiles/../", "/42", "/login", "/profiles/creator#quickies/a/abc123")) {
            assertThrows(path, ParsingException::class.java) { XVideosUrls.channelId(XVideosUrls.BASE_URL + path) }
        }
        assertNull(XVideosUrls.channelUrlOrNull("#_tabVideos", XVideosUrls.BASE_URL))
        assertNull(XVideosUrls.channelUrlOrNull("https://example.com/creator", XVideosUrls.BASE_URL))
    }

    @Test fun `search uses encoded keywords and zero based page numbers`() {
        assertEquals("https://www.xvideos.com/?k=neutral+%26+fixture&p=0", XVideosUrls.searchUrl("neutral & fixture"))
        assertThrows(IllegalArgumentException::class.java) { XVideosUrls.searchUrl("fixture", -1) }
    }

    @Test fun `discovery starts at the homepage and keeps positive page paths`() {
        assertEquals("https://www.xvideos.com/", XVideosUrls.listingUrl())
        assertEquals("https://www.xvideos.com/", XVideosUrls.listingUrl(0))
        assertEquals("https://www.xvideos.com/new/1", XVideosUrls.listingUrl(1))
        assertEquals("https://www.xvideos.com/new/100000", XVideosUrls.listingUrl(100000))
        assertThrows(IllegalArgumentException::class.java) { XVideosUrls.listingUrl(-1) }
        assertThrows(IllegalArgumentException::class.java) { XVideosUrls.listingUrl(100001) }
    }

    @Test fun `network boundaries allow only HTTPS provider requests and safe media addresses`() {
        assertThrows(ParsingException::class.java) { XVideosUrls.siteUrl("http://www.xvideos.com/") }
        assertThrows(ParsingException::class.java) { XVideosUrls.siteUrl("https://example.com/") }
        assertEquals("https://cdn.xvideos-cdn.com/fixture.mp4?a=%2B%2F", XVideosUrls.mediaUrl("//cdn.xvideos-cdn.com/fixture.mp4?a=%2B%2F#x"))
        for (url in listOf("http://cdn.xvideos-cdn.com/a", "file:///a", "https://127.0.0.1/a", "https://[::1]/a", "https://localhost/a", "https://fixture.internal/a")) {
            assertNull(url, XVideosUrls.mediaUrl(url))
        }
    }
}
