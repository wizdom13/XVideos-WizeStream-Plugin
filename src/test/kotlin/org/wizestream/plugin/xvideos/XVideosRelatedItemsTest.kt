/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType

class XVideosRelatedItemsTest {
    @Test
    fun embeddedRecommendationsUsePublishedUrlsAndKeepAvailableMetadata() {
        val result = parse(script("""
            {"id":123456,"u":"/video.relatedid/published_slug?source=related",
             "t":"Short label","tf":"<b>Caf\u00e9 &amp; fixture</b>",
             "d":"2 min 5 sec","n":"1.25M","i":"//cdn.example.com/thumb.THUMBNUM.jpg",
             "pn":"Fixture &amp; creator","pu":"/channels/fixture-creator"}
        """))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        val item = result.items.single()
        assertEquals(1201, item.serviceId)
        assertEquals(StreamType.VIDEO_STREAM, item.streamType)
        assertEquals("https://www.xvideos.com/video.relatedid/published_slug?source=related", item.url)
        assertEquals("relatedid", XVideosUrls.streamId(item.url))
        assertEquals("Café & fixture", item.name)
        assertEquals(125L, item.duration)
        assertEquals(1250000L, item.viewCount)
        assertEquals("https://cdn.example.com/thumb.1.jpg", item.thumbnailUrl)
        assertEquals("Fixture & creator", item.uploaderName)
        assertEquals("https://www.xvideos.com/channels/fixture-creator", item.uploaderUrl)
        assertNull(item.uploadDate)
    }

    @Test
    fun escapedQuotesAndBracketsInsideJsonStringsDoNotEndTheArray() {
        val result = parse(script("""
            {"u":"\/video.escapedid\/fixture","t":"Fixture \"quoted\" ] ; [ { } \\ end","n":42},
            {"u":"/video.nextid/_","t":"Next fixture"}
        """))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals(listOf("escapedid", "nextid"), ids(result))
        assertEquals("Fixture \"quoted\" ] ; [ { } \\ end", result.items.first().name)
        assertEquals(42L, result.items.first().viewCount)
    }

    @Test
    fun optionalFieldsStayUnknownAndUploaderUrlsAreNeverGuessed() {
        val result = parse(script("""
            {"u":"/video.firstid/_","tf":" ","t":"First fixture","p":"Display name"},
            {"u":"/video.secondid/_","t":"Second fixture","pn":"Other creator",
             "pu":"https://www.xvideos.com.example.com/profiles/other","i":"data:image/png;base64,AAAA",
             "d":"unknown","n":"93%"},
            {"u":"/video.thirdid/_","t":"Third fixture","il":"https://cdn.example.com/large.jpg"}
        """))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals(listOf("Display name", "Other creator", ""), result.items.map { it.uploaderName })
        assertTrue(result.items.all { it.uploaderUrl.isEmpty() && it.duration == -1L && it.viewCount == -1L })
        assertEquals("First fixture", result.items.first().name)
        assertTrue(result.items.take(2).all { it.thumbnailUrl.isNullOrEmpty() })
        assertEquals("https://cdn.example.com/large.jpg", result.items.last().thumbnailUrl)
    }

    @Test
    fun currentVideoDuplicatesAdsAndInvalidLinksAreExcludedAcrossJsonAndScopedCards() {
        val json = script("""
            {"u":"/video.currentid/alias","t":"Current fixture"},
            {"u":"/video.relatedid/first","t":"Related fixture"},
            {"u":"https://fr.xvideos.com/video.relatedid/alias","t":"Duplicate fixture"},
            {"u":"/video.adid/_","t":"Advertisement","ad":1},
            {"u":"/video.premiumid/_","t":"Premium fixture","premium":true},
            {"u":"/video.otherpremium/_","t":"Premium fixture","is_premium":"1"},
            {"u":"https://example.com/video.wronghost/_","t":"Foreign fixture"},
            {"u":"javascript:alert(1)","t":"Invalid fixture"},
            {"id":12345,"t":"No published URL"},null,42
        """)
        val html = card("outsideid") + "<div id=video_related_content>" +
            card("currentid") + card("relatedid") + "<div class=related-videos>" +
            card("htmlid") + "</div></div>"
        val result = parse(json + html)
        assertEquals(listOf("relatedid", "htmlid"), ids(result))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
    }

    @Test
    fun anInvalidItemDoesNotDiscardItsValidNeighborsOrPreventHtmlFallback() {
        val result = parse(script("""
            {"u":"/video.beforeid/_","t":"Before fixture"},
            {"u":"/video.missingtitle/_"},
            {"u":"/video.afterid/_","t":"After fixture"}
        """) + "<div id=video-suggestions>" + card("missingtitle") + "</div>")
        assertEquals(listOf("beforeid", "afterid", "missingtitle"), ids(result))
        assertEquals(1, result.errors.size)
    }

    @Test
    fun commentsQuotedTextTemplatesRegexesAndOtherNamesCannotSupplyRecommendations() {
        val tick = '\u0060'
        val code = """
            // var video_related=[{"u":"/video.commentid/_","t":"Comment"}];
            /* var video_related=[{"u":"/video.blockid/_","t":"Comment"}]; */
            var quoted = 'var video_related=[{"u":"/video.quotedid/_","t":"Quoted"}];';
            var expression = /var video_related=[{fake}];/;
            if (true) /var video_related=[{other}];/;
            var not_video_related=[{"u":"/video.otherid/_","t":"Other"}];
            other.video_related=[{"u":"/video.propertyid/_","t":"Other property"}];
        """ + "var template = $tick var video_related=[{fake}]; $tick;"
        val result = parse("<script>" + code + "</script>" + script(item("realid")))
        assertEquals(listOf("realid"), ids(result))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
    }

    @Test
    fun onlyInlineJavascriptDeclarationsAreRead() {
        val result = parse(
            "<script type='application/ld+json'>var video_related=[${item("jsonid")}];</script>" +
                "<script type='text/plain'>var video_related=[${item("textid")}];</script>" +
                "<script src='https://example.com/script.js'>var video_related=[${item("externalid")}];</script>" +
                "<script type='application/javascript'>let video_related = [${item("letid")}];</script>" +
                "<script type='module'>const video_related = [${item("constid")}]</script>"
        )
        assertEquals(listOf("letid", "constid"), ids(result))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
    }

    @Test
    fun malformedOrDynamicArraysReportAnOptionalErrorAndRetainScopedHtml() {
        val expressions = listOf(
            "[{bad}]", "[{\"u\":\"/video.badid/_\",\"t\":\"Unclosed\"}",
            "[${item("dynamicid")}].concat(extra)", "loadRelated()", "JSON.parse('[]')", "'[]'"
        )
        for (expression in expressions) {
            val result = parse("<script>var video_related=$expression;</script>" +
                "<div id=related-videos>" + card("fallbackid") + "</div>")
            assertEquals(expression, listOf("fallbackid"), ids(result))
            assertEquals(expression, 1, result.errors.size)
        }
    }

    @Test
    fun absentAndExplicitlyEmptyRecommendationsAreValidEmptyResults() {
        for (html in listOf("<h1>Watch page</h1>", script(""), "<script>var unrelated=[];</script>")) {
            val result = parse(html)
            assertTrue(result.items.isEmpty())
            assertTrue(result.errors.isEmpty())
        }
    }

    @Test
    fun sizeNestingAndItemLimitsPreserveOtherValidRecommendations() {
        val oversized = "[{\"u\":\"/video.largeid/_\",\"t\":\"" + "a".repeat(1024 * 1024) + "\"}]"
        val nested = "[".repeat(33) + "0" + "]".repeat(33)
        val many = "[" + (1..1001).joinToString(",") { item("id$it") } + "]"
        for (array in listOf(oversized, nested, many)) {
            val result = parse("<script>var video_related=$array;</script>" + script(item("validid")))
            assertEquals(listOf("validid"), ids(result))
            assertEquals(1, result.errors.size)
        }
    }

    private fun item(id: String): String = """{"u":"/video.$id/_","t":"Fixture $id"}"""
    private fun script(items: String): String = "<script>var video_related=[$items];window.wpn_categories=[];</script>"
    private fun card(id: String): String = "<div class=thumb-block><p class=title><a href='/video.$id/_'>Fixture $id</a></p></div>"
    private fun parse(html: String): StreamInfoItemsCollector = XVideosRelatedItems.parse(
        Jsoup.parse(html, "https://www.xvideos.com/video.currentid/_"), 1201, "currentid"
    )
    private fun ids(result: StreamInfoItemsCollector): List<String> = result.items.map { XVideosUrls.streamId(it.url) }
}
