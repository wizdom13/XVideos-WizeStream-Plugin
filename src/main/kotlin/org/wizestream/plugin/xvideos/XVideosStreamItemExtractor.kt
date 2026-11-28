/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonObject
import java.time.Instant
import java.time.ZoneOffset
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamType

internal class XVideosStreamItemExtractor(private val card: Element) : StreamInfoItemExtractor {
    private val link: Element?
        get() = card.selectFirst("p.title a[href], .title a[href], .thumb a[href]")

    override fun getUrl(): String = XVideosUrls.watchUrl(
        link?.absUrl("href")?.takeIf(String::isNotBlank)
            ?: throw ParsingException("XVideos video card is missing its link")
    )

    override fun getName(): String = sequenceOf(
        link?.attr("title"), card.selectFirst(".title")?.clone()?.apply { select(".sprfluous").remove() }?.text(),
        card.selectFirst("img")?.attr("alt")
    ).filterNotNull().map(String::trim).firstOrNull(String::isNotEmpty)
        ?: throw ParsingException("XVideos video card is missing its title")

    override fun getStreamType(): StreamType = StreamType.VIDEO_STREAM
    override fun isAd(): Boolean = card.hasClass("thumb-ad") || card.hasClass("ad") ||
        card.hasClass("sponsored") || card.hasClass("thumb-block-pagin-next") ||
        card.hasClass("thumb-block-premium") || card.attr("data-is-ad") == "1" ||
        card.attr("data-ad") in setOf("true", "1") ||
        card.selectFirst(".ad-label, .sponsored-label, .premium-icon, .premiumIcon") != null

    override fun getDuration(): Long = XVideosPlayerData.seconds(card.selectFirst(".duration")?.text()) ?: -1

    override fun getViewCount(): Long = XVideosPlayerData.count(
        card.selectFirst(".views, .video-views, .metadata span.bg > span > span")?.text()
    )

    private fun uploader(): Element? = card.select(".metadata a[href], span.bg a[href], .uploader a[href], a.uploader[href]")
        .firstOrNull { XVideosUrls.channelUrlOrNull(it.attr("href"), card.baseUri()) != null }

    override fun getUploaderName(): String = uploader()?.text()?.trim().orEmpty()
    override fun getUploaderUrl(): String = uploader()?.let {
        XVideosUrls.channelUrlOrNull(it.attr("href"), card.baseUri())
    }.orEmpty()

    override fun getThumbnails(): List<Image> {
        val image = card.selectFirst(".thumb img, img") ?: return emptyList()
        val url = sequenceOf("data-thumb", "data-src", "data-original", "src")
            .map { image.absUrl(it).replace("THUMBNUM", "1") }
            .mapNotNull(XVideosUrls::mediaUrl).firstOrNull() ?: return emptyList()
        return imageList(url)
    }

    override fun getTextualUploadDate(): String? = card.selectFirst("time[datetime]")?.attr("datetime")
        ?.takeIf(String::isNotBlank)
    override fun getUploadDate(): DateWrapper? = getTextualUploadDate()?.let(XVideosPlayerData::date)?.let(::DateWrapper)
}

/** The public profile endpoint supplies data objects rather than HTML cards. */
internal class XVideosChannelStreamItemExtractor(
    private val item: JsonObject,
    private val channelId: String
) : StreamInfoItemExtractor {
    private fun text(key: String): String? = (item[key] as? String)?.takeIf(String::isNotBlank)

    override fun getUrl(): String {
        val id = text("eid") ?: (item["id"] as? Number)?.let {
            it.toLong().takeIf { value -> value > 0 && it.toDouble() == value.toDouble() }?.toString()
        } ?: text("id") ?: text("u")?.let { XVideosUrls.streamId(XVideosUrls.watchUrl(it)) }
        val validId = id ?: throw ParsingException("XVideos channel item has no video identifier")
        val fallback = XVideosUrls.streamUrl(validId)
        return text("u")?.let { value ->
            try {
                XVideosUrls.watchUrl(value).takeIf { XVideosUrls.streamId(it) == validId }
            } catch (_: ParsingException) { null }
        } ?: fallback
    }

    override fun getName(): String = (text("tf") ?: text("t"))?.let { Jsoup.parse(it).text().trim() }
        ?.takeIf(String::isNotEmpty) ?: throw ParsingException("XVideos channel item has no title")

    override fun getStreamType(): StreamType = StreamType.VIDEO_STREAM
    override fun isAd(): Boolean = item["ad"] == true || item["premium"] == true || item["is_premium"] == true
    override fun getDuration(): Long = XVideosPlayerData.seconds(item["d"]) ?: -1
    override fun getViewCount(): Long = XVideosPlayerData.count(text("views") ?: text("n"))
    override fun getUploaderName(): String = text("pn")?.let { Jsoup.parse(it).text() }.orEmpty()
    override fun getUploaderUrl(): String = text("p")?.let {
        XVideosUrls.channelUrlOrNull("/profiles/$it", XVideosUrls.BASE_URL)
    } ?: XVideosUrls.channelUrl(channelId)
    override fun getThumbnails(): List<Image> = sequenceOf(text("il"), text("i"))
        .mapNotNull(XVideosUrls::mediaUrl).firstOrNull()?.let(::imageList) ?: emptyList()

    override fun getTextualUploadDate(): String? = item["ut"]?.toString()?.takeIf(String::isNotBlank)

    override fun getUploadDate(): DateWrapper? {
        val raw = getTextualUploadDate() ?: return null
        val epoch = raw.toLongOrNull()
        if (epoch != null) return try {
            if (epoch <= 0) null else DateWrapper(
                (if (epoch > 10_000_000_000L) Instant.ofEpochMilli(epoch) else Instant.ofEpochSecond(epoch))
                    .atOffset(ZoneOffset.UTC)
            )
        } catch (_: java.time.DateTimeException) { null }
        return XVideosPlayerData.date(raw)?.let(::DateWrapper)
    }
}

internal fun imageList(url: String): List<Image> = listOf(
    Image(url, Image.HEIGHT_UNKNOWN, Image.WIDTH_UNKNOWN, Image.ResolutionLevel.UNKNOWN)
)
