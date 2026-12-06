/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.io.IOException
import java.net.URI
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** Public extraction uses only the host downloader, without executing scripts or adding cookies. */
internal class XVideosClient(downloader: Downloader, timeoutMillis: Long = XVideosRequests.DEFAULT_TIMEOUT_MILLIS) {
    private val requests = XVideosRequests(downloader, timeoutMillis)

    fun getPage(url: String, languagePreference: String = "en-US,en;q=0.8"): Document {
        val requestUrl = XVideosUrls.siteUrl(url)
        val response = requests.get(requestUrl, headers() + mapOf("Accept-Language" to listOf(languagePreference)))
        val body = boundedBody(response)
        val finalUrl = XVideosUrls.siteUrl(response.latestUrl().ifBlank { requestUrl })
        val document = Jsoup.parse(body, finalUrl)
        checkAvailability(document)
        checkStatus(response)
        return document
    }

    fun getChannelPage(url: String): JsonObject {
        val requestUrl = XVideosUrls.siteUrl(url)
        XVideosUrls.channelPage(requestUrl)
        val response = requests.get(requestUrl, headers(XVideosUrls.channelUrl(XVideosUrls.channelId(url))) + mapOf(
            "Accept" to listOf("application/json, text/plain, */*"),
            "X-Requested-With" to listOf("XMLHttpRequest")
        ))
        val body = boundedBody(response)
        val finalUrl = response.latestUrl().ifBlank { requestUrl }
        XVideosUrls.siteUrl(finalUrl)
        if (body.trimStart().startsWith('<')) checkAvailability(Jsoup.parse(body, finalUrl))
        checkStatus(response)
        if (URI(finalUrl).rawFragment != null ||
            !XVideosUrls.sameChannelSlug(XVideosUrls.channelId(finalUrl), XVideosUrls.channelId(requestUrl)) ||
            XVideosUrls.channelPage(finalUrl) != XVideosUrls.channelPage(requestUrl)
        ) {
            throw ParsingException("XVideos redirected the requested channel listing page")
        }
        val data = try { JsonParser.`object`().from(body) } catch (cause: Exception) {
            throw ParsingException("XVideos returned invalid channel metadata", cause)
        }
        if (data["result"] == false) throw ContentNotAvailableException("This XVideos channel is unavailable")
        return data
    }

    private fun headers(referer: String = XVideosUrls.BASE_URL + "/"): Map<String, List<String>> = mapOf(
        "Referer" to listOf(referer),
        "Origin" to listOf(XVideosUrls.BASE_URL),
        "Accept-Language" to listOf("en-US,en;q=0.8")
    )

    private fun boundedBody(response: Response): String = response.responseBody().also {
        if (it.length > 8 * 1024 * 1024) throw ParsingException("XVideos response exceeds the parser limit")
    }

    private fun checkStatus(response: Response) {
        when (response.responseCode()) {
            in 200..299 -> Unit
            401 -> throw PrivateContentException("XVideos requires authentication")
            403 -> throw ContentNotAvailableException("XVideos denied this request; website verification may be required")
            404, 410 -> throw ContentNotAvailableException("This XVideos resource is unavailable")
            451 -> throw GeographicRestrictionException("XVideos is unavailable in this region")
            429 -> throw ContentNotAvailableException("XVideos rate limit reached; try again later")
            else -> throw IOException("XVideos returned HTTP " + response.responseCode())
        }
    }

    private fun checkAvailability(document: Document) {
        fun hidden(element: Element): Boolean = element.hasAttr("hidden") || element.hasClass("hidden") ||
            Regex("(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)\\s*(?:!important)?\\s*(?:;|$)",
                RegexOption.IGNORE_CASE).containsMatchIn(element.attr("style"))
        val visible = document.clone()
        visible.allElements.filter(::hidden).forEach(Element::remove)
        val path = URI(document.location()).path.lowercase(Locale.ROOT)
        val text = visible.body().text().lowercase(Locale.ROOT)
        val hasContent = visible.selectFirst(".mozaique, .profile-pic, #profile-tabs") != null ||
            document.select("script").any { it.data().contains("html5player.setVideo") }
        if (visible.selectFirst("#challenge-form, #cf-challenge-running, .cf-error-details") != null ||
            (!hasContent && (visible.selectFirst(".g-recaptcha") != null || document.title().contains("just a moment", true)))
        ) throw ReCaptchaException("XVideos requires website verification", document.location())
        if (visible.selectFirst(".geo-blocked, #geo-blocked") != null ||
            (!hasContent && (text.contains("not available in your country") || text.contains("not available in your region")))
        ) throw GeographicRestrictionException("This XVideos resource is unavailable in your region")
        if (path.contains("age-verification") || path.contains("age_verification") ||
            visible.selectFirst("#age-verification, #ageVerification, form[action*=age-verification]") != null ||
            (!hasContent && (text.contains("age verification required") || text.contains("verify your age")))
        ) throw AgeRestrictedContentException("XVideos requires age verification on its website")
        if (path.startsWith("/account/signin") || path == "/login" ||
            (!hasContent && (text.contains("this video is private") || text.contains("login to watch")))
        ) throw PrivateContentException("This XVideos resource requires login or is private")
        if (visible.selectFirst("h1.inlineError, .video-deleted, #video-unavailable") != null) {
            throw ContentNotAvailableException("This XVideos resource has been removed or is unavailable")
        }
    }
}
