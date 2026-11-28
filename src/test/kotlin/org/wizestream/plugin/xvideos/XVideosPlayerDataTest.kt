/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class XVideosPlayerDataTest {
    @Test
    fun readsOnlyCompleteLiteralSettersAndDecodesJavascriptStrings() {
        val values = player("""
            var html5player = createPlayer();
            html5player.setVideoTitle('Caf\u00e9 \'quoted\' \u{1f642} \x26 more');
            html5player.setVideoUrlHigh("https:\/\/cdn.example.com\/video.mp4?token=a%2Fb\u0026expires=123");
            html5player.setThumbUrl169('https://cdn.example.com/poster.jpg');
        """)
        assertEquals("Café 'quoted' 🙂 & more", values["setVideoTitle"])
        assertEquals("https://cdn.example.com/video.mp4?token=a%2Fb&expires=123", values["setVideoUrlHigh"])
        assertEquals("https://cdn.example.com/poster.jpg", values["setThumbUrl169"])
    }

    @Test
    fun commentsQuotedTextTemplatesAndRegularExpressionsCannotSupplyMedia() {
        val tick = '\u0060'
        val values = player("""
            // html5player.setVideoUrlHigh('https://cdn.example.com/comment.mp4');
            /* html5player.setVideoUrlLow('https://cdn.example.com/block.mp4'); */
            var quoted = "html5player.setVideoUrlHigh('https://cdn.example.com/string.mp4')";
            var expression = /html5player.setVideoUrlHigh('fake')/;
            if (true) /html5player.setVideoUrlLow('other')/;
        """ + "var template = " + tick + "html5player.setVideoHLS('fake')" + tick + ";" +
            "html5player.setVideoUrlHigh('https://cdn.example.com/real.mp4');")
        assertEquals(mapOf("setVideoUrlHigh" to "https://cdn.example.com/real.mp4"), values)
    }

    @Test
    fun otherPlayersComputedPropertiesAndExpressionsAreNotLiteralMetadata() {
        assertTrue(player("""
            other.html5player.setVideoUrlHigh('https://cdn.example.com/other.mp4');
            nothtml5player.setVideoUrlLow('https://cdn.example.com/other.mp4');
            html5player['setVideoHLS']('https://cdn.example.com/other.m3u8');
            html5player.setVideoUrlHigh('https://cdn.example.com/' + dynamicPath);
            html5player.setVideoUrlLow(resolveSource());
        """).isEmpty())
    }

    @Test
    fun laterUnsupportedSetterDoesNotRetainAnEarlierUrl() {
        assertTrue(player("""
            html5player.setVideoUrlHigh('https://cdn.example.com/old.mp4');
            html5player.setVideoUrlHigh(resolveSource());
        """).isEmpty())
    }

    @Test
    fun malformedEscapesAreRejectedAndSeparateValidSourcesRemainAvailable() {
        val values = player("""
            html5player.setVideoTitle('bad \uZZZZ value');
            html5player.setVideoUrlLow('https://cdn.example.com/low.mp4');
            html5player.setVideoUrlHigh('bad \xGG source');
        """)
        assertEquals(mapOf("setVideoUrlLow" to "https://cdn.example.com/low.mp4"), values)
    }

    @Test
    fun lineContinuationsAndSurrogatePairsFollowJavascriptLiteralSemantics() {
        val values = player(
            "html5player.setVideoTitle('a\\\nb\\uD83D\\uDE42');"
        )
        assertEquals("ab🙂", values["setVideoTitle"])
    }

    @Test
    fun nestedTemplateExpressionsRemainExcluded() {
        val tick = '\u0060'
        val nested = "var text = " + tick + "prefix " + '$' + "{(" + tick +
            "html5player.setVideoUrlHigh('nested')" + tick + ")}" +
            " html5player.setVideoUrlLow('also nested')" + tick + ";"
        assertTrue(player(nested).isEmpty())
    }

    @Test
    fun structuredScriptsAreNotScannedAsJavascript() {
        val doc = Jsoup.parse("""
            <script type="application/ld+json">
              {"description":"html5player.setVideoUrlHigh('not a source')"}
            </script>
            <script type="text/plain">html5player.setVideoHLS('not executable');</script>
        """)
        assertTrue(XVideosPlayerData.player(doc).isEmpty())
    }

    @Test
    fun parsesNumericIsoColonAndChannelTextDurationsWithoutInventingValues() {
        assertEquals(125L, XVideosPlayerData.seconds("125"))
        assertEquals(125L, XVideosPlayerData.seconds("PT2M5S"))
        assertEquals(125L, XVideosPlayerData.seconds("2:05"))
        assertEquals(3725L, XVideosPlayerData.seconds("1:02:05"))
        assertEquals(480L, XVideosPlayerData.seconds("8 min"))
        assertEquals(3720L, XVideosPlayerData.seconds("1 h 2 min"))
        assertEquals(125L, XVideosPlayerData.seconds("2 min 5 sec"))
        assertEquals(0L, XVideosPlayerData.seconds(0))
        for (invalid in listOf("", "-1", "1:90", "NaN", "Infinity", "unknown", "99999999999999999999")) {
            assertNull(invalid, XVideosPlayerData.seconds(invalid))
        }
    }

    @Test
    fun countsAndDatesKeepUnknownValuesUnknown() {
        assertEquals(12345L, XVideosPlayerData.count("12,345 views"))
        assertEquals(1250000L, XVideosPlayerData.count("1.25M"))
        assertEquals(-1L, XVideosPlayerData.count("93%"))
        assertEquals(-1L, XVideosPlayerData.count(null))
        assertEquals("2026-01-02T00:00Z", XVideosPlayerData.date("2026-01-02").toString())
        assertNull(XVideosPlayerData.date("a few minutes ago"))
    }

    @Test
    fun selectsVideoObjectFromStructuredGraphs() {
        val doc = Jsoup.parse("""
            <script type="application/ld+json">
              {"@graph":[{"@type":"WebPage","name":"Other"},{"@type":["Thing","VideoObject"],"name":"Fixture"}]}
            </script>
        """)
        assertEquals("Fixture", XVideosPlayerData.videoSchema(doc).getString("name"))
    }

    private fun player(script: String): Map<String, String> =
        XVideosPlayerData.player(Jsoup.parse("<script>" + script + "</script>", XVideosUrls.BASE_URL))
}
