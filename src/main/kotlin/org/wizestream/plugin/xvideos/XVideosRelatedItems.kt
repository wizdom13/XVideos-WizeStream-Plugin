/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType

/** Only recommendations already embedded in this watch page, with no extra request. */
internal object XVideosRelatedItems {
    private const val MAX_ITEMS = 1000

    fun parse(document: Document, serviceId: Int, currentVideoId: String): StreamInfoItemsCollector {
        val collector = RelatedCollector(serviceId)
        val ids = mutableSetOf(currentVideoId)
        fun add(item: StreamInfoItemExtractor) {
            if (item.isAd || collector.items.size >= MAX_ITEMS) return
            val id = try { XVideosUrls.streamId(item.url) } catch (_: ParsingException) { return }
            if (id in ids) return
            val before = collector.items.size
            collector.commit(item)
            if (collector.items.size > before) ids.add(id)
        }

        // The watch page usually renders its recommendations from this inline JSON array.
        for (script in document.select("script")) {
            try {
                val items = XVideosPlayerData.literalArray(script, "video_related") ?: continue
                if (items.size > MAX_ITEMS) throw ParsingException("XVideos related list exceeds the item limit")
                for (value in items) {
                    if (value is JsonObject) add(RelatedItem(value, document.baseUri()))
                }
            } catch (cause: ParsingException) {
                collector.report(cause)
            }
        }

        val sections = document.select(
            "#related-videos, #related-videos-list, #video-related, #related, " +
                ".related-videos, #video-related-content, #video_related_content, #video-suggestions"
        )
        val root = Document.createShell(document.baseUri()).body()
        for (section in sections) {
            if (section.parents().none { it in sections }) root.appendChild(section.clone())
        }
        val cards = root.select(".thumb-block")
        if (cards.size > MAX_ITEMS) collector.report(ParsingException("XVideos related cards exceed the item limit"))
        else cards.forEach { add(XVideosStreamItemExtractor(it)) }
        return collector
    }

    private class RelatedCollector(serviceId: Int) : StreamInfoItemsCollector(serviceId) {
        fun report(cause: ParsingException) = addError(cause)
    }

    /** Related IDs can be internal numbers; only the published watch URL identifies the video. */
    private class RelatedItem(private val data: JsonObject, private val baseUrl: String) : StreamInfoItemExtractor {
        private fun text(key: String): String? = (data[key] as? String)?.trim()?.takeIf(String::isNotEmpty)
        private fun plain(value: String?): String = value?.let { Jsoup.parse(it).text().trim() }.orEmpty()

        override fun getUrl(): String = XVideosUrls.watchUrl(
            text("u") ?: throw ParsingException("XVideos related item has no public video URL"), baseUrl
        )
        override fun getName(): String = sequenceOf(text("tf"), text("t"))
            .map(::plain).firstOrNull(String::isNotEmpty)
            ?: throw ParsingException("XVideos related item has no title")
        override fun getStreamType(): StreamType = StreamType.VIDEO_STREAM
        override fun isAd(): Boolean = listOf("ad", "premium", "is_premium").any {
            val value = data[it]
            value == true || value is Number && value.toDouble() == 1.0 || value == "1" || value == "true"
        }
        override fun getDuration(): Long = XVideosPlayerData.seconds(data["d"]) ?: -1
        override fun getViewCount(): Long = XVideosPlayerData.count(data["n"]?.toString())
        override fun getUploaderName(): String = sequenceOf(text("pn"), text("p"))
            .map(::plain).firstOrNull(String::isNotEmpty).orEmpty()
        override fun getUploaderUrl(): String = XVideosUrls.channelUrlOrNull(text("pu"), baseUrl).orEmpty()
        override fun getThumbnails(): List<Image> = sequenceOf(text("il"), text("i"))
            .map { it?.replace("THUMBNUM", "1") }.mapNotNull(XVideosUrls::mediaUrl)
            .firstOrNull()?.let(::imageList) ?: emptyList()
        override fun getTextualUploadDate(): String? = null
        override fun getUploadDate(): DateWrapper? = null
    }
}
