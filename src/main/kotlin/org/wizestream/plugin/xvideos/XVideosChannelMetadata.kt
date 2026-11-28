/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.exceptions.ParsingException

internal data class XVideosChannelMetadata(
    val channelId: String,
    val name: String,
    val description: String,
    val avatars: List<Image>,
    val banners: List<Image>,
    val subscribers: Long
) {
    companion object {
        fun parse(document: Document, channelId: String): XVideosChannelMetadata {
            var resolvedId = XVideosUrls.channelId(document.location())
            if (!XVideosUrls.sameChannelSlug(resolvedId, channelId)) {
                throw ParsingException("XVideos redirected to a different channel")
            }
            document.selectFirst("link[rel=canonical][href]")?.absUrl("href")?.takeIf(String::isNotBlank)?.let {
                val canonicalId = XVideosUrls.channelId(it)
                if (!XVideosUrls.sameChannelSlug(canonicalId, channelId)) {
                    throw ParsingException("XVideos returned metadata for a different channel")
                }
                resolvedId = canonicalId
            }
            val heading = document.selectFirst("h1.profile-name, #profile-name, .profile-name, .page-title.channel")
                ?: document.selectFirst("h2 strong.text-danger") ?: document.selectFirst("h2 strong")
            val name = heading?.text()?.trim()?.takeIf(String::isNotEmpty) ?: sequenceOf(
                document.selectFirst("meta[property=og:title]")?.attr("content"), document.title()
            ).filterNotNull().map { it.replace(Regex("\\s+-\\s+XVIDEOS(?:\\.COM)?\\s*$", RegexOption.IGNORE_CASE), "").trim() }
                .firstOrNull(String::isNotEmpty) ?: throw ParsingException("XVideos channel has no name")
            if (document.selectFirst(".profile-pic, #profile-tabs, .profile-name, .page-title.channel, #profile") == null &&
                heading == null && document.selectFirst("meta[property=og:title]") == null
            ) throw ParsingException("XVideos returned an unrecognized channel page")
            fun image(selector: String): List<Image> = document.select(selector).asSequence().flatMap {
                sequenceOf(it.absUrl("data-src"), it.absUrl("src"))
            }.filterNot { it.contains("profile_default") }.mapNotNull(XVideosUrls::mediaUrl)
                .firstOrNull()?.let(::imageList) ?: emptyList()
            val description = document.selectFirst(".profile-description, #profile-description, .profile-about, .profile-info .description")?.text()
                ?: document.selectFirst("meta[property=og:description], meta[name=description]")?.attr("content").orEmpty()
            val subscribers = (document.selectFirst("#pinfo-subscribers span")
                ?: document.selectFirst(".user-subscribe .count")
                ?: document.selectFirst(".subscriber-count, .profile-subscribers .count, [data-subscribers]"))?.let {
                XVideosPlayerData.count(it.attr("data-subscribers").ifBlank { it.text() })
            } ?: -1
            return XVideosChannelMetadata(resolvedId, name, description,
                image(".profile-pic img, #profile-pic img, img.profile-pic"),
                image(".profile-cover img, #profile-cover img, .profile-banner img, #profile-banner img"), subscribers)
        }
    }
}
