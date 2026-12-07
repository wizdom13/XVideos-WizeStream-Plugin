/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import java.net.URI
import java.util.Locale
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.ChannelTabExtractor
import org.schabi.newpipe.extractor.comments.CommentsExtractor
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.kiosk.KioskList
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterOptionsPage
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor

/** Keep the host-assigned identity so saved videos and channel subscriptions survive updates. */
class XVideosService(id: Int) : StreamingService(
    id,
    "XVideos",
    listOf(ServiceInfo.MediaCapability.VIDEO)
), KioskFilterProvider {
    private val discoveryFilters = XVideosKioskFilters()

    override fun describeKiosk(request: KioskBrowseRequest): List<KioskFilterGroup> = discoveryFilters.groups(request)

    override fun searchKioskOptions(request: KioskBrowseRequest, groupId: String, query: String, cursor: String?): KioskFilterOptionsPage =
        discoveryFilters.options(request, groupId, query, cursor)

    override fun createFilteredKiosk(request: KioskBrowseRequest): KioskExtractor<*> {
        val target = discoveryFilters.selectedUrl(request)
        val handler = ListLinkHandler(target, target, request.kioskId, emptyList(), emptyList())
        return XVideosKioskExtractor(this, handler, request.kioskId,
            KioskRequestLocale.capture(request.localization, request.contentCountry), request.selections.isNotEmpty())
    }

    override fun getBaseUrl(): String = XVideosUrls.BASE_URL

    // Media URLs can expire; do not inherit the host's hour-long information cache.
    override fun getInfoCacheExpirationMillis(): Long = 5 * 60 * 1000L

    override fun getImageRequestHeaders(imageUrl: String): Map<String, String>? {
        val valid = XVideosUrls.mediaUrl(imageUrl) ?: return null
        val host = URI(valid).host.lowercase(Locale.ROOT)
        if (listOf("xvideos.com", "xvideos2.com", "xvideos.es", "xvideos-cdn.com")
                .none { host == it || host.endsWith(".$it") }) return null
        return mapOf("Referer" to "${XVideosUrls.BASE_URL}/", "Origin" to XVideosUrls.BASE_URL)
    }

    override fun getStreamLHFactory(): LinkHandlerFactory = object : LinkHandlerFactory() {
        override fun getId(url: String): String = XVideosUrls.streamId(url)
        override fun getUrl(id: String): String = XVideosUrls.streamUrl(id)
        override fun onAcceptUrl(url: String): Boolean = try {
            getId(url)
            true
        } catch (_: ParsingException) {
            false
        }
    }

    override fun getSearchQHFactory(): SearchQueryHandlerFactory = object : SearchQueryHandlerFactory() {
        override fun getUrl(
            query: String,
            contentFilter: List<FilterItem>?,
            sortFilter: List<FilterItem>?
        ): String = XVideosUrls.searchUrl(query)
    }

    override fun getSearchExtractor(queryHandler: SearchQueryHandler): SearchExtractor =
        XVideosSearchExtractor(this, queryHandler)

    override fun getStreamExtractor(linkHandler: LinkHandler): StreamExtractor =
        XVideosStreamExtractor(this, linkHandler)

    override fun getChannelLHFactory(): ListLinkHandlerFactory = XVideosChannelLinkHandlerFactory()
    override fun getChannelTabLHFactory(): ListLinkHandlerFactory = XVideosChannelLinkHandlerFactory(videosTab = true)

    override fun getChannelExtractor(linkHandler: ListLinkHandler): ChannelExtractor =
        XVideosChannelExtractor(this, linkHandler)

    override fun getChannelTabExtractor(linkHandler: ListLinkHandler): ChannelTabExtractor =
        XVideosChannelTabExtractor(this, linkHandler)

    override fun getKioskList(): KioskList = KioskList(this).apply {
        val handler = VideosLinkHandlerFactory()
        addKioskEntry(
            { _, url, id -> XVideosKioskExtractor(this@XVideosService, handler.fromUrl(url), id) },
            handler,
            VIDEOS_KIOSK
        )
        setDefaultKiosk(VIDEOS_KIOSK)
    }

    override fun getPlaylistLHFactory(): ListLinkHandlerFactory? = null
    override fun getCommentsLHFactory(): ListLinkHandlerFactory? = null
    override fun getSuggestionExtractor(): SuggestionExtractor? = null
    override fun getSubscriptionExtractor(): SubscriptionExtractor? = null

    override fun getPlaylistExtractor(linkHandler: ListLinkHandler): PlaylistExtractor =
        throw ExtractionException("XVideos remote playlists are not supported by this plugin")

    override fun getCommentsExtractor(linkHandler: ListLinkHandler): CommentsExtractor =
        throw ExtractionException("XVideos comments are not supported by this plugin")

    companion object {
        const val VIDEOS_KIOSK = "Videos"
    }
}

private class VideosLinkHandlerFactory : ListLinkHandlerFactory() {
    override fun getId(url: String): String {
        val uri = URI(XVideosUrls.siteUrl(url))
        // Existing saved kiosk URLs used /new/0; fromUrl maps them to the homepage.
        if (uri.rawPath !in setOf("", "/", "/new/0") || !uri.rawQuery.isNullOrEmpty()) {
            throw ParsingException("Not the XVideos discovery listing")
        }
        return XVideosService.VIDEOS_KIOSK
    }

    override fun onAcceptUrl(url: String): Boolean = try {
        getId(url)
        true
    } catch (_: ParsingException) {
        false
    }

    override fun getUrl(
        id: String,
        contentFilter: List<FilterItem>?,
        sortFilter: List<FilterItem>?
    ): String {
        if (id != XVideosService.VIDEOS_KIOSK) throw ParsingException("Unknown XVideos kiosk")
        return XVideosUrls.listingUrl()
    }
}
