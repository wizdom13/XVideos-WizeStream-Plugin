/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

class XVideosClientTest {
    private val watch = XVideosUrls.streamUrl("fixture123")
    private val channel = XVideosUrls.channelVideosUrl("profiles/fixture-creator")

    @Test fun `explicit kiosk language preference does not add credentials`() {
        val network = Network { request -> response(request.url(), "<h1>Fixture</h1>") }
        XVideosClient(network).getPage(watch, "fr-CA,fr;q=0.8")
        val request = network.requests.single()
        assertEquals(listOf("fr-CA,fr;q=0.8"), request.headers()["Accept-Language"])
        assertFalse(request.headers().keys.any { it.equals("Cookie", true) || it.equals("Authorization", true) })
    }

    @Test fun `HTML and JSON requests use host networking without credentials`() {
        val network = Network { request -> response(request.url(), if (request.url() == channel) "{\"result\":true,\"videos\":[]}" else "<h1>Fixture</h1>") }
        val client = XVideosClient(network)
        client.getPage(watch)
        assertTrue(client.getChannelPage(channel).getArray("videos").isEmpty())
        assertEquals(listOf(watch, channel), network.requests.map { it.url() })
        assertEquals(listOf("XMLHttpRequest"), network.requests.last().headers()["X-Requested-With"])
        network.requests.forEach {
            assertEquals("GET", it.httpMethod())
            assertFalse(it.headers().keys.any { key -> key.equals("Cookie", true) || key.equals("Authorization", true) })
            assertEquals(listOf(XVideosUrls.BASE_URL), it.headers()["Origin"])
            assertNull(it.dataToSend())
        }
    }

    @Test fun `foreign URLs unsupported metadata routes and malformed saved pages never reach networking`() {
        val network = Network { error("Invalid request escaped validation") }
        val client = XVideosClient(network)
        for (url in listOf("https://example.com/", "http://www.xvideos.com/", "https://www.xvideos.com.example.com/")) {
            assertThrows(ParsingException::class.java) { client.getPage(url) }
        }
        for (url in listOf(watch, "https://www.xvideos.com/api/videos", "$channel?other=1", "https://www.xvideos.com/profiles/fixture-creator/videos/new/-1")) {
            assertThrows(ParsingException::class.java) { client.getChannelPage(url) }
        }
        assertTrue(network.requests.isEmpty())
    }

    @Test fun `HTTP failures retain categories and are not retried`() {
        val cases = listOf(401 to PrivateContentException::class.java, 403 to ContentNotAvailableException::class.java,
            404 to ContentNotAvailableException::class.java, 429 to ContentNotAvailableException::class.java,
            451 to GeographicRestrictionException::class.java, 503 to IOException::class.java)
        for ((status, expected) in cases) {
            val network = Network { response(it.url(), "<h1>Unavailable</h1>", status) }
            assertThrows(expected) { XVideosClient(network).getPage(watch) }
            assertEquals(1, network.requests.size)
        }
    }

    @Test fun `visible access restrictions are errors without manufacturing consent`() {
        val cases = listOf("<div id=age-verification>Verify age</div>" to AgeRestrictedContentException::class.java,
            "<h1>Not available in your country</h1>" to GeographicRestrictionException::class.java,
            "<div id=challenge-form>Verification</div>" to ReCaptchaException::class.java,
            "<h1>This video is private</h1>" to PrivateContentException::class.java,
            "<h1 class=inlineError>Deleted fixture</h1>" to ContentNotAvailableException::class.java)
        for ((html, expected) in cases) {
            val network = Network { response(it.url(), html) }
            assertThrows(expected) { XVideosClient(network).getPage(watch) }
            assertEquals(1, network.requests.size)
        }
    }

    @Test fun `hidden dialogs and ordinary captcha widgets do not hide a public listing`() {
        val html = "<div class=mozaique><p>Fixture title</p></div><div class=g-recaptcha></div>" +
            "<div id=age-verification style='display: none'>Verify</div>"
        val network = Network { response(it.url(), html) }
        assertNotNull(XVideosClient(network).getPage(watch).selectFirst(".mozaique"))
    }

    @Test fun `redirected JSON cannot change the channel or requested page`() {
        for (target in listOf("https://example.com/data", XVideosUrls.channelVideosUrl("profiles/other"), XVideosUrls.channelVideosUrl("profiles/fixture-creator", 1))) {
            val network = Network { response(target, "{\"videos\":[]}") }
            assertThrows(ParsingException::class.java) { XVideosClient(network).getChannelPage(channel) }
            assertEquals(1, network.requests.size)
        }
    }

    @Test fun `an observed JSON response redirect can retain the creator and requested page`() {
        val redirected = XVideosUrls.channelVideosUrl("channels/fixture-creator")
        val network = Network { response(redirected, "{\"videos\":[]}") }
        assertTrue(XVideosClient(network).getChannelPage(channel).getArray("videos").isEmpty())
        assertEquals(listOf(channel), network.requests.map { it.url() })
    }

    @Test fun `JSON listing rejects a failed result malformed JSON and oversized input`() {
        assertThrows(ContentNotAvailableException::class.java) {
            XVideosClient(Network { response(it.url(), "{\"result\":false}") }).getChannelPage(channel)
        }
        for (data in listOf("[]", "null", "{", " ".repeat(8 * 1024 * 1024 + 1))) {
            assertThrows(ParsingException::class.java) { XVideosClient(Network { response(it.url(), data) }).getChannelPage(channel) }
        }
    }

    private fun response(url: String, body: String, status: Int = 200): Response =
        Response(status, "Fixture", emptyMap(), body, body.toByteArray(), url)

    private class Network(private val responder: (Request) -> Response) : Downloader() {
        val requests = mutableListOf<Request>()
        override fun execute(request: Request): Response { requests += request; return responder(request) }
        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall =
            completedFixtureCall(callback) { execute(request) }
    }
}
