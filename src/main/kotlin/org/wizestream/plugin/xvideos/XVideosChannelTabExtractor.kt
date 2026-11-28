/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelTabExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class XVideosChannelTabExtractor(service: XVideosService, handler: ListLinkHandler) : ChannelTabExtractor(service, handler) {
    private val channelId = handler.id
    private val listingUrl = XVideosUrls.channelVideosUrl(channelId)
    private lateinit var data: JsonObject

    init {
        if (handler.contentFilters.size != 1 || handler.contentFilters.single().name != ChannelTabs.VIDEOS || !handler.sortFilter.isNullOrEmpty()) {
            throw ParsingException("XVideos only provides the public Videos channel tab")
        }
    }

    override fun onFetchPage(downloader: Downloader) { data = XVideosClient(downloader).getChannelPage(listingUrl) }

    override fun getInitialPage(): InfoItemsPage<InfoItem> {
        assertPageFetched()
        return convert(XVideosCatalog.parseChannel(data, listingUrl, serviceId, channelId))
    }

    override fun getPage(page: Page): InfoItemsPage<InfoItem> {
        val nextUrl = XVideosCatalog.validateChannelContinuation(page.url, listingUrl)
        return convert(XVideosCatalog.parseChannel(XVideosClient(NewPipe.getDownloader()).getChannelPage(nextUrl), nextUrl,
            serviceId, channelId, page.ids.orEmpty().toSet()))
    }

    private fun convert(page: InfoItemsPage<StreamInfoItem>): InfoItemsPage<InfoItem> =
        InfoItemsPage(page.items.map { it as InfoItem }, page.nextPage, page.errors)
}
