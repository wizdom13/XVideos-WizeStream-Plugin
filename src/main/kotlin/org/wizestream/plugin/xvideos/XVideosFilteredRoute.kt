/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import java.net.URI
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** A filtered continuation can advance only within the same observed public listing identity. */
internal object XVideosFilteredRoute {
    private val month = Regex("[0-9]{4}-(?:0[1-9]|1[0-2])")
    private val slug = Regex("[\\p{L}\\p{N}_-]{1,96}")
    private val numeric = Regex("[0-9]{1,10}")

    data class Scope(val identity: String, val page: Int)

    fun parse(url: String): Scope {
        val valid = XVideosUrls.siteUrl(url)
        if (URI(url).rawFragment != null) throw ParsingException("Discovery route has a fragment")
        val uri = URI(valid)
        val parts = uri.path.orEmpty().trim('/').split('/')
        if (parts.any { it.isBlank() }) throw ParsingException("Unknown discovery route")
        val baseCount = when (parts.first()) {
            "best" -> if (parts.getOrNull(1)?.matches(month) == true) 2 else 1
            "c" -> if (parts.size >= 3 && parts[1].matches(numeric) && parts[2].matches(slug)) 3 else 0
            "tag", "tags" -> if (parts.size >= 2 && parts[1].matches(slug)) 2 else 0
            else -> 0
        }
        if (baseCount == 0 || parts.size !in baseCount..baseCount + 1 ||
            parts.take(baseCount).any { it == "." || it == ".." }) throw ParsingException("Unknown discovery route")
        val query = XVideosUrls.parameters(uri)
        if (query.size > 1 || query.any { it.first != "p" } || query.isNotEmpty() && parts.size > baseCount) {
            throw ParsingException("Unexpected discovery query")
        }
        val page = when {
            parts.size > baseCount -> XVideosUrls.pageNumber(parts.last())
            query.isNotEmpty() -> XVideosUrls.pageNumber(query.single().second)
            else -> 0
        }
        return Scope("/" + parts.take(baseCount).joinToString("/"), page)
    }

    fun pageNumber(url: String): Int = parse(url).page

    fun validateContinuation(candidate: String?, initialUrl: String, minimumPage: Int = 1): String {
        if (candidate.isNullOrBlank()) throw ParsingException("Discovery continuation is missing")
        val next = parse(candidate)
        if (next.identity != parse(initialUrl).identity || next.page < minimumPage) {
            throw ParsingException("Discovery continuation changed its selection or page")
        }
        return XVideosUrls.siteUrl(candidate)
    }
}
