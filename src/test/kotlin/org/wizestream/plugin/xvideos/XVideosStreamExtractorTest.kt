/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import java.io.IOException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

class XVideosStreamExtractorTest {
    private lateinit var network: FixtureDownloader
    private lateinit var service: XVideosService

    @Before
    fun setUp() {
        network = FixtureDownloader()
        NewPipe.init(network)
        service = XVideosService(1201)
    }

    @Test
    fun hostAggregationRetainsIdentityUploaderAndMediaWithoutExtractionErrors() {
        val info = StreamInfo.getInfo(service, WATCH)
        assertTrue("Host errors: " + info.errors, info.errors.isEmpty())
        assertEquals(1201, info.serviceId)
        assertEquals("fixtureid", info.id)
        assertEquals(WATCH, info.url)
        assertEquals("Neutral fixture café", info.name)
        assertEquals("Fixture creator", info.uploaderName)
        assertEquals(XVideosUrls.BASE_URL + "/profiles/fixture-creator", info.uploaderUrl)
        assertTrue(service.channelLHFactory.acceptUrl(info.uploaderUrl))
        assertEquals(125L, info.duration)
        assertEquals(12345L, info.viewCount)
        assertEquals(18, info.ageLimit)
        assertEquals(StreamType.VIDEO_STREAM, info.streamType)
        assertEquals(3, info.videoStreams.size)
        assertEquals(listOf(WATCH), network.requests.map { it.url() })
    }

    @Test
    fun explicitVideoKeywordsAreExposedWithoutAdditionalRequests() {
        network.schema = """{"@type":"VideoObject","keywords":[" Nature ","Music","Nature",null,42,"","bad\nlabel"]}"""
        val info = StreamInfo.getInfo(service, WATCH)
        assertEquals(listOf("Nature", "Music"), info.tags)
        assertEquals(18, info.ageLimit)
        assertEquals(listOf(WATCH), network.requests.map { it.url() })
    }

    @Test
    fun keywordStringsAndArraysAreBoundedAndOptional() {
        network.schema = """{"@type":"VideoObject","keywords":"Science, Nature,Science, "}"""
        assertEquals(listOf("Science", "Nature"), extract().tags)
        network.schema = """{"@type":"VideoObject","keywords":${(0 until 150).joinToString(",", "[", "]") { "\"topic-$it\"" }}}"""
        assertEquals((0 until 100).map { "topic-$it" }, extract().tags)
        network.schema = """{"@type":"VideoObject"}"""
        assertTrue(extract().tags.isEmpty())
    }

    @Test
    fun mp4DownloadsAndAdaptivePlaybackKeepSignedUrlsAndRequestHeaders() {
        val extractor = extract()
        val files = extractor.videoStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        assertEquals(listOf(LOW, HIGH), files.map { it.content })
        assertEquals(HLS, extractor.hlsUrl)
        assertEquals("", extractor.dashMpdUrl)
        for (stream in extractor.videoStreams) {
            assertTrue(stream.isUrl)
            assertEquals(MediaFormat.MPEG_4, stream.format)
            assertEquals(false, stream.cacheable)
            assertFalse(stream.isVideoOnly())
            assertEquals(VideoStream.RESOLUTION_UNKNOWN, stream.getResolution())
            assertEquals(WATCH, stream.requestHeaders!!["Referer"])
            assertEquals(XVideosUrls.BASE_URL, stream.requestHeaders!!["Origin"])
            assertEquals(
                if (stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP) null else stream.content,
                stream.manifestUrl
            )
        }
        assertEquals(extractor.videoStreams.first().requestHeaders, extractor.manifestRequestHeaders)
        assertEquals(listOf(WATCH), network.requests.map { it.url() })
    }

    @Test
    fun hlsOnlyContentRemainsAHlsManifestAndDoesNotInventAMp4File() {
        network.script = "html5player.setVideoHLS('" + HLS + "');"
        val streams = extract().videoStreams
        assertEquals(1, streams.size)
        assertEquals(DeliveryMethod.HLS, streams.single().deliveryMethod)
        assertEquals(HLS, streams.single().content)
    }

    @Test
    fun recognizedExtensionsOverrideConflictingSetterKindsAndDuplicatesAreRemoved() {
        network.script = """
            html5player.setVideoUrlLow('https://cdn.example.com/master.m3u8?token=a%2Fb');
            html5player.setVideoUrlHigh('https://cdn.example.com/master.m3u8?token=a%2Fb');
            html5player.setVideoHLS('https://cdn.example.com/high.MP4?token=a%2Fb&name=other.m3u8');
        """
        val streams = extract().videoStreams
        assertEquals(2, streams.size)
        assertEquals(DeliveryMethod.HLS, streams[0].deliveryMethod)
        assertEquals(DeliveryMethod.PROGRESSIVE_HTTP, streams[1].deliveryMethod)
        assertEquals(null, streams[1].manifestUrl)
    }

    @Test
    fun advertisedExtensionlessSourcesRemainSupported() {
        network.script = """
            html5player.setVideoUrlHigh('https://cdn.example.com/media?token=one');
            html5player.setVideoHLS('https://cdn.example.com/playlist?token=two');
        """
        assertEquals(listOf(DeliveryMethod.PROGRESSIVE_HTTP, DeliveryMethod.HLS),
            extract().videoStreams.map { it.deliveryMethod })
    }

    @Test
    fun structuredContentUrlIsAcceptedOnlyWhenItIdentifiesARealMediaType() {
        network.script = ""
        network.schema = """{"@type":"VideoObject","name":"Fixture","contentUrl":"https://cdn.example.com/file.mp4?token=a%2Fb"}"""
        assertEquals(DeliveryMethod.PROGRESSIVE_HTTP, extract().videoStreams.single().deliveryMethod)
        network.schema = """{"@type":"VideoObject","name":"Fixture","contentUrl":"https://www.xvideos.com/video.fixtureid/_"}"""
        assertThrows(ContentNotAvailableException::class.java) { extract() }
        network.schema = """{"@type":"VideoObject","name":"Fixture","contentUrl":"https://cdn.example.com/unknown"}"""
        assertThrows(ContentNotAvailableException::class.java) { extract() }
    }

    @Test
    fun unsafeUnsupportedOrNonLiteralSourcesFailWithoutMakingAdditionalRequests() {
        for (url in listOf(
            "http://cdn.example.com/video.mp4", "file:///sdcard/video.mp4",
            "https://localhost/video.mp4", "https://user@cdn.example.com/video.mp4",
            "https://127.0.0.1/video.mp4", "javascript:alert(1)"
        )) {
            network.script = "html5player.setVideoUrlHigh('" + url + "');"
            assertThrows(url, ContentNotAvailableException::class.java) { extract() }
        }
        network.script = "html5player.setVideoUrlHigh(resolveSource());"
        assertThrows(ContentNotAvailableException::class.java) { extract() }
        assertTrue(network.requests.all { it.url() == WATCH })
    }

    @Test
    fun uploaderNamesExcludeSubscriptionCountsAndNamesNeverBecomeInventedLinks() {
        assertEquals("Fixture creator", extract().uploaderName)
        network.uploader = ""
        network.script += "html5player.setUploaderName('Name without a published link');"
        val extractor = extract()
        assertEquals("Name without a published link", extractor.uploaderName)
        assertEquals("", extractor.uploaderUrl)
        network.extra = """<aside><a href="/profiles/unrelated" class="profile">Unrelated uploader</a></aside>"""
        assertEquals("", extract().uploaderUrl)
    }

    @Test
    fun structuredAuthorLinksUseTheSameSupportedChannelNavigation() {
        network.uploader = ""
        network.schema = """{"@type":"VideoObject","author":{"name":"Fixture studio","url":"/channels/fixture-studio"}}"""
        val extractor = extract()
        assertEquals("Fixture studio", extractor.uploaderName)
        assertEquals(XVideosUrls.BASE_URL + "/channels/fixture-studio", extractor.uploaderUrl)
        network.schema = """{"@type":"VideoObject","author":{"name":"Fixture studio","url":"https://www.xvideos.com.example.com/profiles/fixture"}}"""
        assertEquals("", extract().uploaderUrl)
    }

    @Test
    fun metadataDatesAndCapabilityFlagsAreAccurate() {
        val extractor = extract()
        assertEquals("https://cdn.example.com/poster-169.jpg", extractor.thumbnailUrl)
        assertEquals("Synthetic fixture description", extractor.description.content)
        assertEquals("2026-01-02T03:04:05Z", extractor.uploadDate!!.offsetDateTime().toString())
        assertEquals(90L, extractor.likeCount)
        assertEquals(2L, extractor.dislikeCount)
        assertFalse(extractor.isSupportComments)
        assertFalse(extractor.isSupportBulletComments)
        assertTrue(extractor.isSupportRelatedItems)
        assertTrue(extractor.audioStreams.isEmpty())
        assertTrue(extractor.videoOnlyStreams.isEmpty())
        assertTrue(extractor.subtitlesDefault.isEmpty())
    }

    @Test
    fun missingOptionalMetadataStaysUnknownAndDurationCanUseStructuredData() {
        network.script = "html5player.setVideoUrlHigh('" + HIGH + "');"
        network.duration = ""
        network.schema = """{"@type":"VideoObject","duration":"PT2M5S","uploadDate":"2026-01-02"}"""
        network.stats = ""
        assertEquals(125L, extract().length)
        assertEquals("2026-01-02T00:00Z", extract().uploadDate!!.offsetDateTime().toString())
        network.schema = """{"@type":"VideoObject"}"""
        val extractor = extract()
        assertEquals(-1L, extractor.length)
        assertEquals(-1L, extractor.viewCount)
        assertEquals(-1L, extractor.likeCount)
        assertEquals("", extractor.thumbnailUrl)
        assertNull(extractor.uploadDate)
    }

    @Test
    fun redirectsAndCanonicalLinksCannotSwitchVideoIdentity() {
        network.latestUrl = XVideosUrls.streamUrl("otherid")
        assertThrows(ContentNotAvailableException::class.java) { extract() }
        network.latestUrl = WATCH
        network.canonical = XVideosUrls.streamUrl("otherid")
        assertThrows(ParsingException::class.java) { extract() }
    }

    @Test
    fun aPublishedSlugIsPreservedAndFinalRedirectUrlSuppliesTheMediaReferer() {
        val original = XVideosUrls.BASE_URL + "/video.fixtureid/published_slug?source=fixture"
        val final = XVideosUrls.BASE_URL + "/video.fixtureid/current_slug"
        network.expectedRequest = original
        network.latestUrl = final
        network.canonical = final
        val extractor = extract(original)
        assertEquals(listOf(original), network.requests.map { it.url() })
        assertEquals(final, extractor.videoStreams.first().requestHeaders!!["Referer"])
    }

    @Test
    fun failedRefreshClearsPreviousSignedPlaybackState() {
        val extractor = extract()
        assertFalse(extractor.videoStreams.isEmpty())
        network.status = 404
        assertThrows(ContentNotAvailableException::class.java) { extractor.onFetchPage(network) }
        assertTrue(extractor.videoStreams.isEmpty())
        assertEquals("", extractor.hlsUrl)
        assertEquals("", extractor.uploaderUrl)
    }

    @Test
    fun relatedItemsAreScopedDeduplicatedAndKeepTheNativeServiceIdentity() {
        network.extra = """
            <aside class="mozaique"><div class="thumb-block"><p class="title">
              <a href="/video.outsideid/_">Outside recommendations</a></p></div></aside>
            <div id="related-videos"><div class="mozaique">
              <div class="thumb-block"><p class="title"><a href="/video.fixtureid/_">Current video</a></p></div>
              <div class="thumb-block"><p class="title"><a href="/video.relatedid/_">Related fixture</a></p><span class="duration">2 min</span></div>
              <div class="thumb-block"><p class="title"><a href="/video.relatedid/_">Duplicate fixture</a></p></div>
            </div></div>
        """
        val info = StreamInfo.getInfo(service, WATCH)
        assertTrue("Host errors: " + info.errors, info.errors.isEmpty())
        assertEquals(1, info.relatedItems.size)
        assertEquals(1201, info.relatedItems.single().serviceId)
        assertEquals("Related fixture", info.relatedItems.single().name)
        assertEquals(XVideosUrls.streamUrl("relatedid"), info.relatedItems.single().url)
        assertEquals(listOf(WATCH), network.requests.map { it.url() })
    }

    @Test
    fun scriptOnlyRelatedItemsReachTheHostWithoutAnotherRequest() {
        network.script += """
            var video_related=[
              {"id":987654,"u":"/video.relatedid/published_slug","tf":"Related &amp; fixture","d":"2 min","n":"1.2k"},
              {"u":"/video.fixtureid/_","t":"Current fixture"},
              {"u":"/video.relatedid/duplicate_slug","t":"Duplicate fixture"}
            ];window.wpn_categories=[];
        """
        val info = StreamInfo.getInfo(service, WATCH)
        assertTrue("Host errors: " + info.errors, info.errors.isEmpty())
        val related = info.relatedItems.single()
        assertEquals(1201, related.serviceId)
        assertEquals("Related & fixture", related.name)
        assertEquals(XVideosUrls.BASE_URL + "/video.relatedid/published_slug", related.url)
        assertTrue(service.streamLHFactory.acceptUrl(related.url))
        assertEquals("relatedid", service.streamLHFactory.getId(related.url))
        assertFalse(info.videoStreams.isEmpty())
        assertEquals(listOf(WATCH), network.requests.map { it.url() })
    }

    @Test
    fun malformedOptionalRecommendationsDoNotPreventPlayback() {
        network.extra = "<script>var video_related=[{bad}];</script>"
        val info = StreamInfo.getInfo(service, WATCH)
        assertFalse(info.videoStreams.isEmpty())
        assertTrue(info.relatedItems.isEmpty())
        assertTrue(info.errors.any { it is ParsingException })
        assertEquals(listOf(WATCH), network.requests.map { it.url() })
    }

    @Test
    fun timestampsAreBoundedAndAmbiguousValuesAreIgnored() {
        fun timestamp(suffix: String): Long = service.getStreamExtractor(WATCH + suffix).timeStamp
        assertEquals(62L, timestamp("?t=62"))
        assertEquals(9L, timestamp("#t=9"))
        for (suffix in listOf("?t=-1", "?t=9999999999999999999", "?t=1&start=2", "?t=bad")) {
            assertEquals(0L, timestamp(suffix))
        }
    }

    private fun extract(url: String = WATCH): XVideosStreamExtractor =
        (service.getStreamExtractor(url) as XVideosStreamExtractor).apply { fetchPage() }

    private class FixtureDownloader : Downloader() {
        val requests = mutableListOf<Request>()
        var expectedRequest = WATCH
        var latestUrl = WATCH
        var canonical = WATCH
        var status = 200
        var duration = "125"
        var extra = ""
        var uploader = """<ul><li class="main-uploader"><a href="/profiles/fixture-creator">
            <span class="name"><span class="icon"></span>Fixture creator</span>
            <span class="user-subscribe"><span class="count">197k</span></span>
            </a></li></ul>"""
        var stats = """<span id="v-views"><strong class="mobile-hide">12,345</strong></span>
            <span class="rating-good-nbr">90</span><span class="rating-bad-nbr">2</span>"""
        var schema = """{"@type":"VideoObject","description":"Synthetic fixture description","uploadDate":"2026-01-02T03:04:05Z"}"""
        var script = """
            html5player.setVideoTitle('Neutral fixture café');
            html5player.setThumbUrl('https://cdn.example.com/poster.jpg');
            html5player.setThumbUrl169('https://cdn.example.com/poster-169.jpg');
        """ + "html5player.setVideoUrlLow('" + LOW + "');" +
            "html5player.setVideoUrlHigh('" + HIGH + "');" +
            "html5player.setVideoHLS('" + HLS + "');"

        override fun execute(request: Request): Response {
            requests += request
            if (request.url() != expectedRequest) throw IOException("Unexpected synthetic request: " + request.url())
            val body = "<html><head><title>Fixture document - XVIDEOS.COM</title>" +
                "<link rel='canonical' href='" + canonical + "'><meta property='og:duration' content='" + duration + "'>" +
                "<script type='application/ld+json'>" + schema + "</script></head><body>" +
                uploader + stats + extra + "<script>" + script + "</script></body></html>"
            return Response(status, "fixture", emptyMap(), body, body.toByteArray(), latestUrl)
        }

        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall =
            completedFixtureCall(callback) { execute(request) }
    }

    companion object {
        private const val WATCH = "https://www.xvideos.com/video.fixtureid/_"
        private const val LOW = "https://cdn.example.com/low.mp4?token=a%2Fb%2Bc&expires=123"
        private const val HIGH = "https://cdn.example.com/high.mp4?token=d%2Fe%2Bf&expires=123"
        private const val HLS = "https://cdn.example.com/master.m3u8?token=g%2Fh%2Bi&expires=123"
    }
}
