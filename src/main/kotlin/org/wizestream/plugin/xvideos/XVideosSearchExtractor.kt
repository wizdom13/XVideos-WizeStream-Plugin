/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchExtractor

class XVideosSearchExtractor(service: XVideosService, queryHandler: SearchQueryHandler) : SearchExtractor(service, queryHandler) {
    private lateinit var document: Document

    override fun onFetchPage(downloader: Downloader) {
        document = XVideosClient(downloader).getPage(url)
    }

    override fun getInitialPageInternal(): InfoItemsPage<InfoItem> {
        assertPageFetched()
        return collect(document, url)
    }

    override fun getPageInternal(page: Page): InfoItemsPage<InfoItem> {
        val nextUrl = XVideosCatalog.validateContinuation(page.url, url)
        return collect(XVideosClient(NewPipe.getDownloader()).getPage(nextUrl), nextUrl, page.ids.orEmpty().toSet())
    }

    private fun collect(document: Document, pageUrl: String, seen: Set<String> = emptySet()): InfoItemsPage<InfoItem> {
        val result = XVideosCatalog.parse(document, pageUrl, serviceId, seen)
        return InfoItemsPage(result.items.map { it as InfoItem }, result.nextPage, result.errors)
    }
}
