/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonObject
import java.net.URI
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import org.schabi.newpipe.extractor.stream.VideoStream

class XVideosStreamExtractor(service: XVideosService, linkHandler: LinkHandler) :
    StreamExtractor(service, linkHandler) {
    private val watchUrl = XVideosUrls.watchUrl(linkHandler.originalUrl)
    private var page = Document.createShell(watchUrl)
    private var player = emptyMap<String, String>()
    private var schema = JsonObject()
    private var videos = emptyList<VideoStream>()
    private var playbackHeaders = headers(watchUrl)

    override fun onFetchPage(downloader: Downloader) {
        // Signed URLs from an earlier fetch must not survive a failed refresh.
        page = Document.createShell(watchUrl)
        player = emptyMap()
        schema = JsonObject()
        videos = emptyList()
        playbackHeaders = headers(watchUrl)
        val document = XVideosClient(downloader).getPage(watchUrl)
        val returnedId = try {
            XVideosUrls.streamId(document.location())
        } catch (cause: ParsingException) {
            throw ContentNotAvailableException("XVideos redirected away from the requested video", cause)
        }
        if (returnedId != id) throw ContentNotAvailableException("XVideos redirected to a different video")
        document.selectFirst("link[rel=canonical][href]")?.absUrl("href")?.takeIf(String::isNotBlank)?.let {
            if (XVideosUrls.streamId(it) != id) throw ParsingException("XVideos returned metadata for a different video")
        }
        val data = XVideosPlayerData.player(document)
        val structured = XVideosPlayerData.videoSchema(document)
        title(document, data, structured)
        val requestHeaders = headers(XVideosUrls.siteUrl(document.location()))
        val sources = parseVideos(data, structured, requestHeaders)
        if (sources.isEmpty()) throw ContentNotAvailableException("XVideos did not provide a supported public video source")
        page = document
        player = data
        schema = structured
        videos = sources
        playbackHeaders = requestHeaders
    }

    private fun parseVideos(
        data: Map<String, String>,
        structured: JsonObject,
        requestHeaders: Map<String, String>
    ): List<VideoStream> {
        val result = mutableListOf<VideoStream>()
        val seen = mutableSetOf<String>()

        fun add(value: String?, label: String, advertised: DeliveryMethod?) {
            val source = XVideosUrls.mediaUrl(value) ?: return
            // A structured contentUrl occasionally describes the watch page, not a media file.
            try {
                XVideosUrls.streamId(source)
                return
            } catch (_: ParsingException) {
                // A CDN URL is intentionally outside the site's watch-link grammar.
            }
            val path = URI(source).path.orEmpty().lowercase(Locale.ROOT)
            val delivery = when {
                path.endsWith(".m3u8") -> DeliveryMethod.HLS
                path.endsWith(".mpd") -> DeliveryMethod.DASH
                path.endsWith(".mp4") || path.endsWith(".webm") -> DeliveryMethod.PROGRESSIVE_HTTP
                else -> advertised ?: return
            }
            if (!seen.add(source)) return
            val format = if (path.endsWith(".webm")) MediaFormat.WEBM else MediaFormat.MPEG_4
            result += VideoStream.Builder()
                .setId("xvideos-" + label)
                .setContent(source, true)
                .setMediaFormat(format)
                .setDeliveryMethod(delivery)
                .setManifestUrl(if (delivery == DeliveryMethod.PROGRESSIVE_HTTP) null else source)
                .setIsVideoOnly(false)
                // "High" and "Low" do not declare a pixel resolution.
                .setResolution(VideoStream.RESOLUTION_UNKNOWN)
                .setRequestHeaders(requestHeaders)
                .setCacheable(false)
                .build()
        }

        add(data["setVideoUrlLow"], "low", DeliveryMethod.PROGRESSIVE_HTTP)
        add(data["setVideoUrlHigh"], "high", DeliveryMethod.PROGRESSIVE_HTTP)
        add(data["setVideoHLS"], "hls", DeliveryMethod.HLS)
        // Only recognized media extensions make a structured fallback a playable source.
        add(structured.getString("contentUrl"), "structured", null)
        return result
    }

    override fun getName(): String = title(page, player, schema)

    override fun getThumbnailUrl(): String = sequenceOf(
        player["setThumbUrl169"], player["setThumbUrl"], meta(page, "og:image"),
        schema["thumbnailUrl"] as? String, (schema["thumbnailUrl"] as? List<*>)?.firstOrNull() as? String
    ).firstNotNullOfOrNull(XVideosUrls::mediaUrl).orEmpty()

    override fun getDescription(): Description = Description(
        schema.getString("description", "").ifBlank { meta(page, "og:description") }
            .ifBlank { meta(page, "description") },
        Description.PLAIN_TEXT
    )

    override fun getLength(): Long = XVideosPlayerData.seconds(player["setVideoDuration"])
        ?: XVideosPlayerData.seconds(meta(page, "og:duration"))
        ?: XVideosPlayerData.seconds(meta(page, "video:duration"))
        ?: XVideosPlayerData.seconds(schema["duration"])
        ?: XVideosPlayerData.seconds(page.selectFirst(".page-title .duration, .video-title .duration")?.text())
        ?: -1L

    override fun getViewCount(): Long = XVideosPlayerData.count(
        page.selectFirst("#v-views strong.mobile-hide, #v-views strong, #video-views, .video-metadata .views")?.text()
    )

    override fun getLikeCount(): Long = XVideosPlayerData.count(page.selectFirst("span.rating-good-nbr")?.text())
    override fun getDislikeCount(): Long = XVideosPlayerData.count(page.selectFirst("span.rating-bad-nbr")?.text())

    override fun getUploaderName(): String {
        val link = uploaderLink()
        val name = link?.selectFirst(".name")?.text()
            ?: link?.clone()?.apply { select(".user-subscribe, .count, .icon, .icon-f").remove() }?.text()
        return name.orEmpty().ifBlank { player["setUploaderName"].orEmpty() }.ifBlank {
            when (val author = schema["author"]) {
                is JsonObject -> author.getString("name", "")
                is String -> author
                else -> ""
            }
        }
    }

    override fun getUploaderUrl(): String =
        XVideosUrls.channelUrlOrNull(uploaderLink()?.attr("href"), page.baseUri())
            ?: XVideosUrls.channelUrlOrNull((schema["author"] as? JsonObject)?.getString("url"), page.baseUri())
                .orEmpty()

    override fun getUploaderAvatarUrl(): String = uploaderLink()?.selectFirst("img")?.let {
        XVideosUrls.mediaUrl(it.absUrl("data-src").ifBlank { it.absUrl("src") })
    }.orEmpty()

    override fun getTextualUploadDate(): String? = schema.getString("uploadDate")?.takeIf(String::isNotBlank)
    override fun getUploadDate(): DateWrapper? = XVideosPlayerData.date(textualUploadDate)?.let(::DateWrapper)
    // Consume explicit per-video metadata from the already validated response only.
    // No extra request or inferred catalog/search capability is needed.
    override fun getTags(): List<String> {
        val keywords = when (val value = schema["keywords"]) {
            is String -> value.take(32_000).split(',', limit = 201).asSequence().take(200)
            is List<*> -> value.asSequence().take(200).filterIsInstance<String>()
            else -> emptySequence()
        }
        return keywords.map(String::trim)
            .filter { it.isNotBlank() && it.length <= 160 && it.none(Char::isISOControl) }
            .distinct()
            .take(100)
            .toList()
    }

    override fun getAgeLimit(): Int = 18
    override fun getHost(): String = "xvideos.com"
    override fun getStreamType(): StreamType = StreamType.VIDEO_STREAM
    override fun getVideoStreams(): List<VideoStream> = videos
    override fun getVideoOnlyStreams(): List<VideoStream> = emptyList()
    override fun getAudioStreams(): List<AudioStream> = emptyList()
    override fun getHlsUrl(): String = videos.firstOrNull { it.deliveryMethod == DeliveryMethod.HLS }?.content.orEmpty()
    override fun getDashMpdUrl(): String = videos.firstOrNull { it.deliveryMethod == DeliveryMethod.DASH }?.content.orEmpty()
    override fun getManifestRequestHeaders(): Map<String, String> = playbackHeaders
    override fun getSubtitlesDefault(): List<SubtitlesStream> = emptyList()
    override fun getSubtitles(format: MediaFormat): List<SubtitlesStream> = emptyList()
    override fun getRelatedItems(): StreamInfoItemsCollector = XVideosRelatedItems.parse(page, serviceId, id)
    override fun isSupportComments(): Boolean = false
    override fun isSupportRelatedItems(): Boolean = true
    override fun isSupportBulletComments(): Boolean = false

    override fun getTimeStamp(): Long {
        val values = try {
            val uri = URI(originalUrl)
            (XVideosUrls.parameters(uri) + XVideosUrls.parameters(URI("https://example.com/?" + uri.rawFragment.orEmpty())))
                .filter { it.first == "t" || it.first == "start" }.map { it.second }
        } catch (_: Exception) { return 0 }
        return values.singleOrNull()?.toLongOrNull()?.takeIf { it in 0L..(Long.MAX_VALUE / 1000L) } ?: 0L
    }

    private fun uploaderLink(): Element? = page.selectFirst(
        "li.main-uploader a, #video-uploader a, .video-metadata .uploader a, .video-metadata a.profile"
    )

    private fun headers(referer: String): Map<String, String> {
        val uri = URI(referer)
        return mapOf("Referer" to referer, "Origin" to (uri.scheme + "://" + uri.rawAuthority))
    }

    private fun meta(document: Document, key: String): String =
        document.selectFirst("meta[property=\"" + key + "\"], meta[name=\"" + key + "\"]")?.attr("content").orEmpty()

    private fun title(document: Document, data: Map<String, String>, structured: JsonObject): String {
        val heading = document.selectFirst("#title-auto-tr, .page-title, .video-title")?.clone()?.apply {
            select(".duration, .video-hd-mark, .icon-f, .badge").remove()
        }?.text().orEmpty()
        return data["setVideoTitle"].orEmpty()
            .ifBlank { heading }
            .ifBlank { structured.getString("name", "") }
            .ifBlank { meta(document, "og:title") }
            .ifBlank { document.title().replace(Regex("\\s+-\\s+XVIDEOS(?:\\.COM)?\\s*$", RegexOption.IGNORE_CASE), "") }
            .let { Parser.unescapeEntities(it, false).trim() }
            .takeIf(String::isNotBlank) ?: throw ParsingException("XVideos did not provide a video title")
    }
}
