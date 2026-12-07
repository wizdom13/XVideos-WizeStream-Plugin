/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.localization.ContentCountry

class XVideosKioskFiltersTest {
    @Test
    fun onlyPublishedFirstPageAlternativesAreExposed() {
        val document = Jsoup.parse("""
            <nav>
            <a href="/best/2026-11">Monthly ranking</a>
            <a href="/best/2026-11/0">Duplicate</a>
            <a href="/c/123/fixture">Fixture category</a>
            <a href="/tags/fixture">Fixture tag</a>
            <a href="/best/2026-11/1">Continuation</a>
            <a href="/account">Unrelated</a>
            <a href="https://example.invalid/best">Foreign</a>
            </nav>
        """.trimIndent(), XVideosUrls.listingUrl())
        val choices = XVideosKioskFilters.readChoices(document)
        assertEquals(listOf("Monthly ranking", "Fixture category", "Fixture tag"), choices.map { it.label })
        assertEquals(listOf("Fixture tag"), XVideosKioskFilters.optionPage(choices, "tag", null, "en-US").options.map { it.label })
        val selected = choices.first().url
        val next = selected + "/1"
        assertEquals(next, XVideosFilteredRoute.validateContinuation(next, selected))
        assertThrows(ParsingException::class.java) {
            XVideosFilteredRoute.validateContinuation(choices[1].url + "/1", selected)
        }
        assertThrows(ParsingException::class.java) { XVideosCatalog.validateContinuation(next, XVideosUrls.listingUrl()) }
    }

    @Test
    fun filteredPaginationKeepsItsRouteAndRejectsDefaultOrForeignPages() {
        val start = XVideosUrls.BASE_URL + "/best/2026-11"
        val next = start + "/1"
        val document = Jsoup.parse("""
            <div id="content"><div class="mozaique"></div></div>
            <a rel="next" href="/best/2026-11/1">Next</a>
        """.trimIndent(), start)
        assertEquals(next, XVideosCatalog.parse(document, start, 12345, filtered = true).nextPage.url)
        assertThrows(ParsingException::class.java) {
            XVideosFilteredRoute.validateContinuation(XVideosUrls.listingUrl(1), start)
        }
        assertThrows(ParsingException::class.java) {
            XVideosFilteredRoute.validateContinuation(start + "?p=1&unknown=x", start)
        }
        assertThrows(ParsingException::class.java) {
            XVideosFilteredRoute.validateContinuation("https://example.invalid/best/2026-11/1", start)
        }
    }

    @Test
    fun optionCursorAndDefaultSelectionAreScoped() {
        val choices = (0..40).map { XVideosKioskFilters.Choice(it.toString(), "Option " + it, XVideosUrls.listingUrl()) }
        val first = XVideosKioskFilters.optionPage(choices, "", null, "en-US")
        assertEquals(40, first.options.size)
        val cursor = requireNotNull(first.nextCursor)
        assertEquals(1, XVideosKioskFilters.optionPage(choices, "", cursor, "en-US").options.size)
        assertThrows(ParsingException::class.java) { XVideosKioskFilters.optionPage(choices, "", cursor, "fr-CA") }
        val filters = XVideosKioskFilters()
        val request = KioskBrowseRequest(XVideosService.VIDEOS_KIOSK, Localization.DEFAULT, ContentCountry.DEFAULT, emptyMap())
        assertEquals(XVideosUrls.listingUrl(), filters.selectedUrl(request))
    }
}
