/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class XVideosKioskExtractor(service: XVideosService, handler: ListLinkHandler, kioskId: String) :
    KioskExtractor<StreamInfoItem>(service, handler, kioskId) {
    private lateinit var document: Document
    private val requestLocale by lazy { KioskRequestLocale.capture(NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry()) }

    override fun getName(): String = XVideosService.VIDEOS_KIOSK
    override fun onFetchPage(downloader: Downloader) { document = XVideosClient(downloader).getPage(url, requestLocale.acceptLanguage) }

    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> {
        assertPageFetched()
        return requestLocale.bind(XVideosCatalog.parse(document, url, serviceId))
    }

    override fun getPage(page: Page): InfoItemsPage<StreamInfoItem> {
        requestLocale.requireMatching(page)
        val nextUrl = XVideosCatalog.validateContinuation(page.url, url)
        return requestLocale.bind(XVideosCatalog.parse(XVideosClient(NewPipe.getDownloader()).getPage(nextUrl, requestLocale.acceptLanguage), nextUrl, serviceId, page.ids.orEmpty().toSet()))
    }
}
