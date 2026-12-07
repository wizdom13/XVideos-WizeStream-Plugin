/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.net.URI
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector

internal object XVideosCatalog {
    fun parse(document: Document, pageUrl: String, serviceId: Int, seen: Set<String> = emptySet(), filtered: Boolean = false): InfoItemsPage<StreamInfoItem> {
        val target = document.location().ifBlank { pageUrl }
        val finalUrl = if (filtered) XVideosFilteredRoute.validateContinuation(target, pageUrl, 0) else validateContinuation(target, pageUrl, 0)
        val pageNumber: (String) -> Int = if (filtered) XVideosFilteredRoute::pageNumber else ::listingPage
        if (pageNumber(finalUrl) != pageNumber(pageUrl)) throw ParsingException("XVideos redirected the requested listing page")
        val root = document.selectFirst("#content .mozaique")
            ?: document.selectFirst("#main .mozaique")
            ?: document.selectFirst(".mozaique")
            ?: return if (document.selectFirst(".no-results, .noResults, #no-results") != null) InfoItemsPage.emptyPage()
            else throw ParsingException("XVideos returned an unrecognized video listing")
        val collector = parseCards(root, serviceId, seen)
        if (collector.items.isEmpty() && seen.isNotEmpty() && root.select(".thumb-block").isNotEmpty()) {
            return InfoItemsPage(collector.items, null, collector.errors)
        }
        val next = try { nextPage(document, finalUrl, filtered) } catch (error: ParsingException) {
            if (collector.items.isEmpty()) throw error
            return InfoItemsPage(collector.items, null, collector.errors + error)
        }
        return InfoItemsPage(collector, next?.let { continuation(it.url, seen, collector) })
    }

    /** Reused by the watch page, with an explicit related-items container and exclusions. */
    fun parseCards(root: Element, serviceId: Int, excludeIds: Set<String> = emptySet()): StreamInfoItemsCollector {
        val collector = StreamInfoItemsCollector(serviceId)
        val ids = excludeIds.toMutableSet()
        val cards = root.select(".thumb-block")
        if (cards.size > 1000) throw ParsingException("XVideos listing exceeds the item limit")
        for (card in cards) {
            val item = XVideosStreamItemExtractor(card)
            if (item.isAd()) continue
            val id = try { XVideosUrls.streamId(item.getUrl()) } catch (_: ParsingException) { continue }
            if (id in ids) continue
            val previous = collector.items.size
            collector.commit(item)
            if (collector.items.size > previous) ids.add(id)
        }
        if (collector.items.isEmpty() && collector.errors.isNotEmpty()) {
            throw ParsingException("XVideos video cards could not be parsed", collector.errors.first())
        }
        return collector
    }

    fun parseChannel(data: JsonObject, pageUrl: String, serviceId: Int, channelId: String, seen: Set<String> = emptySet()): InfoItemsPage<StreamInfoItem> {
        val page = XVideosUrls.channelPage(pageUrl)
        if (XVideosUrls.channelId(pageUrl) != XVideosUrls.channelId(XVideosUrls.channelVideosUrl(channelId, page))) {
            throw ParsingException("XVideos channel listing changed its identity")
        }
        number(data, "current_page")?.let { if (it != page.toLong()) throw ParsingException("XVideos returned a different channel page") }
        val raw = data["videos"] as? JsonArray ?: throw ParsingException("XVideos did not provide a public video list")
        if (raw.size > 1000) throw ParsingException("XVideos channel listing exceeds the item limit")
        val collector = StreamInfoItemsCollector(serviceId)
        val ids = seen.toMutableSet()
        for (value in raw) {
            val objectValue = value as? JsonObject ?: continue
            val item = XVideosChannelStreamItemExtractor(objectValue, channelId)
            if (item.isAd()) continue
            val id = try { XVideosUrls.streamId(item.getUrl()) } catch (_: ParsingException) { continue }
            if (id in ids) continue
            val previous = collector.items.size
            collector.commit(item)
            if (collector.items.size > previous) ids.add(id)
        }
        if (collector.items.isEmpty() && collector.errors.isNotEmpty()) {
            throw ParsingException("XVideos channel items could not be parsed", collector.errors.first())
        }
        val more = try {
            val perPage = number(data, "nb_per_page")?.also {
                if (it !in 1..1000) throw ParsingException("Invalid XVideos channel page size")
            } ?: 36L
            val total = number(data, "nb_videos")
            collector.items.isNotEmpty() && raw.size >= perPage && page < XVideosUrls.MAX_PAGE &&
                (total == null || (page + 1L) * perPage < total)
        } catch (error: ParsingException) {
            if (collector.items.isEmpty()) throw error
            return InfoItemsPage(collector.items, null, collector.errors + error)
        }
        val next = if (more) continuation(XVideosUrls.channelVideosUrl(channelId, page + 1), seen, collector) else null
        return InfoItemsPage(collector, next)
    }

    fun validateContinuation(candidate: String?, initialUrl: String, minimumPage: Int = 1): String {
        if (candidate.isNullOrBlank()) throw ParsingException("XVideos page is missing a URL")
        val valid = XVideosUrls.siteUrl(candidate)
        if (URI(candidate).rawFragment != null) throw ParsingException("XVideos pagination contains a fragment")
        val next = URI(valid)
        val initial = URI(XVideosUrls.siteUrl(initialUrl))
        val nextParams = parameters(next)
        val initialParams = parameters(initial)
        val nextSearch = nextParams.containsKey("k")
        val initialSearch = initialParams.containsKey("k")
        if (nextSearch != initialSearch || (nextSearch && (next.path !in setOf("", "/") || initial.path !in setOf("", "/"))) ||
            (!nextSearch && (listingKind(next) != "new" || listingKind(initial) != "new"))
        ) throw ParsingException("XVideos pagination changed the listing path")
        fun identity(params: Map<String, String>): Map<String, String> = params.filterKeys { it != "p" }.mapValues { (key, value) ->
            if (key == "k") value.lowercase(Locale.ROOT) else value
        }
        if (identity(nextParams) != identity(initialParams)) throw ParsingException("XVideos pagination changed the selected search or filters")
        if (listingPage(valid) < minimumPage) throw ParsingException("XVideos pagination did not advance")
        return valid
    }

    fun validateChannelContinuation(candidate: String?, initialUrl: String, minimumPage: Int = 1): String {
        if (candidate.isNullOrBlank()) throw ParsingException("XVideos page is missing a URL")
        val valid = XVideosUrls.siteUrl(candidate)
        if (URI(candidate).rawFragment != null) throw ParsingException("XVideos pagination contains a fragment")
        val page = XVideosUrls.channelPage(valid)
        XVideosUrls.channelPage(initialUrl)
        if (XVideosUrls.channelId(valid) != XVideosUrls.channelId(initialUrl)) {
            throw ParsingException("XVideos pagination changed the selected channel")
        }
        if (page < minimumPage) throw ParsingException("XVideos channel pagination did not advance")
        return valid
    }

    private fun continuation(url: String, seen: Set<String>, collector: StreamInfoItemsCollector): Page =
        Page(url, null, (seen + collector.items.map { XVideosUrls.streamId(it.url) }).toList().takeLast(2048), null, null)

    private fun nextPage(document: Document, currentUrl: String, filtered: Boolean): Page? {
        val links = document.select("a[rel=next][href], link[rel=next][href], .pagination a.next[href], .pagination .next a[href], a.next-page[href]")
        val marker = links.firstOrNull() ?: document.select(".pagination a[href]").firstOrNull {
            it.text().trim().lowercase(Locale.ROOT) in setOf("next", "next page", ">", ">>", "›", "»")
        } ?: return null
        if (marker.hasClass("disabled") || marker.attr("aria-disabled") == "true" ||
            marker.parents().any { it.hasClass("disabled") || it.attr("aria-disabled") == "true" }
        ) return null
        val href = marker.attr("href").trim()
        if (href.isEmpty()) return null
        val resolved = try {
            if (href.startsWith('?')) currentUrl.substringBefore('?').substringBefore('#') + href
            else URI(currentUrl).resolve(href).toString()
        } catch (cause: IllegalArgumentException) { throw ParsingException("Invalid XVideos pagination URL", cause) }
        val currentPage = if (filtered) XVideosFilteredRoute.pageNumber(currentUrl) else listingPage(currentUrl)
        if (currentPage == XVideosUrls.MAX_PAGE) return null
        return Page(if (filtered) XVideosFilteredRoute.validateContinuation(resolved, currentUrl, currentPage + 1)
            else validateContinuation(resolved, currentUrl, currentPage + 1))
    }

    private fun listingKind(uri: URI): String = if (uri.path in setOf("", "/", "/new", "/new/")) "new"
        else Regex("/new/[0-9]+/?").matchEntire(uri.path.orEmpty())?.let { "new" }.orEmpty()

    private fun listingPage(url: String): Int {
        val uri = URI(url)
        val params = parameters(uri)
        if (params.containsKey("k")) return XVideosUrls.pageNumber(params["p"] ?: "0")
        if (params.containsKey("p")) throw ParsingException("Unexpected XVideos listing page parameter")
        return if (uri.path in setOf("", "/", "/new", "/new/")) 0 else XVideosUrls.pageNumber(uri.path.trim('/').substringAfterLast('/'))
    }

    private fun parameters(uri: URI): Map<String, String> {
        val pairs = XVideosUrls.parameters(uri)
        if (pairs.map { it.first }.distinct().size != pairs.size) throw ParsingException("Ambiguous XVideos pagination query")
        return pairs.toMap()
    }

    private fun number(data: JsonObject, key: String): Long? {
        if (!data.has(key) || data[key] == null) return null
        val value = data[key]
        val number = when (value) {
            is Number -> value.toLong().takeIf { it.toDouble() == value.toDouble() }
            is String -> value.takeIf { it.matches(Regex("[0-9]+")) }?.toLongOrNull()
            else -> null
        }
        return number?.takeIf { it >= 0 } ?: throw ParsingException("Invalid XVideos $key metadata")
    }
}
