/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector

/** Only recommendations already embedded in this watch page, with no extra request. */
internal object XVideosRelatedItems {
    fun parse(document: Document, serviceId: Int, currentVideoId: String): StreamInfoItemsCollector {
        val sections = document.select(
            "#related-videos, #related-videos-list, #video-related, #related, " +
                ".related-videos, #video-related-content"
        )
        val root = Document.createShell(document.baseUri()).body()
        for (section in sections) {
            if (section.parents().none { it in sections }) root.appendChild(section.clone())
        }
        return XVideosCatalog.parseCards(root, serviceId, setOf(currentVideoId))
    }
}
