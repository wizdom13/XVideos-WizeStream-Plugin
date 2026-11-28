/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Shared identities for navigation and validation of provider-controlled URLs. */
internal object XVideosUrls {
    const val BASE_URL = "https://www.xvideos.com"
    private val videoId = Regex("[a-z0-9]{1,64}")
    private val siteHost = Regex("(?:(?:www|m|flashservice|[a-z]{2}(?:-[a-z]{2})?)\\.)?(?:xvideos2?\\.com|xvideos\\.es)")
    private val slug = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,199}")
    private val kinds = setOf("channels", "profiles", "models", "pornstars", "amateur-channels", "model-channels", "pornstar-channels")
    private val reserved = kinds + setOf(
        "new", "best", "verified", "tags", "tag", "c", "lang", "login", "logout", "account", "search",
        "upload", "webmaster", "premium", "legal", "terms", "privacy", "dmca", "contact", "faq", "gay",
        "shemale", "trans", "straight", "amateur", "history", "favorite", "favorites", "quickies", "top",
        "index", "categories", "change-country", "ads", "blog", "stats", "tools", "help", "sitemap",
        "info", "signup", "todays-selection", "best-of", "porn", "hits", "red", "playlists", "live",
        "subscriptions", "notifications", "settings", "api", "static", "js", "css", "img", "rss", "embedframe"
    )

    fun streamId(url: String): String {
        val uri = parse(url)
        requireSite(uri, allowHttp = true)
        val path = uri.rawPath.orEmpty()
        val quickie = Regex("quickies/a/([a-z0-9]{1,64})/?").matchEntire(uri.rawFragment.orEmpty())
        if (quickie != null && channelSlug(path) != null) return quickie.groupValues[1]
        val video = Regex("/video(?:([0-9]{1,64})|\\.([a-z0-9]{1,64}))(?:/[^/]*)?/?").matchEntire(path)
        val id = video?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            ?: Regex("/embedframe/([a-z0-9]{1,64})/?").matchEntire(path)?.groupValues?.get(1)
            ?: Regex("/prof-video-click/(?:upload|favorite)/[^/]+/([a-z0-9]{1,64})(?:/[^/]*)?/?")
                .matchEntire(path)?.groupValues?.get(1)
        return id ?: throw ParsingException("Not a supported XVideos video URL")
    }

    fun streamUrl(id: String): String {
        if (!videoId.matches(id)) throw ParsingException("Invalid XVideos video identifier")
        return "$BASE_URL/video${if (id.all(Char::isDigit)) "" else "."}$id/_"
    }

    /** Keep a published watch slug and query while removing tracking-route indirection. */
    fun watchUrl(value: String, baseUrl: String = BASE_URL): String {
        val uri = parse(baseUrl).resolve(parse(value))
        requireSite(uri, allowHttp = true)
        val id = streamId(uri.toString())
        val path = uri.rawPath.orEmpty()
        val watchPath = when {
            path.startsWith("/video") -> path
            path.startsWith("/prof-video-click/") -> {
                val tail = path.trimEnd('/').substringAfterLast('/').takeUnless { it == id }.orEmpty().ifEmpty { "_" }
                "/video${if (id.all(Char::isDigit)) "" else "."}$id/$tail"
            }
            else -> return streamUrl(id)
        }
        return BASE_URL + watchPath + uri.rawQuery?.let { "?$it" }.orEmpty()
    }

    /** Preserve the published creator section; HTML routes need not be interchangeable. */
    fun channelId(url: String): String {
        val uri = parse(url)
        requireSite(uri, allowHttp = true)
        if (uri.rawFragment.orEmpty().startsWith("quickies")) {
            throw ParsingException("A XVideos quickie is a video, not a channel")
        }
        return channelPath(uri.rawPath.orEmpty())
            ?: throw ParsingException("Not a supported XVideos channel URL")
    }

    fun channelUrl(id: String): String {
        if (channelPath("/$id") != id) {
            throw ParsingException("Invalid XVideos channel identifier")
        }
        return "$BASE_URL/$id"
    }

    fun channelVideosUrl(id: String, page: Int = 0): String {
        require(page in 0..MAX_PAGE) { "Page is outside the supported range" }
        val publishedUrl = channelUrl(id)
        // The provider's JSON listings route on creator slugs, including bare profile links.
        val listingRoot = if ('/' in id) publishedUrl else "$BASE_URL/profiles/$id"
        return "$listingRoot/videos/new/$page"
    }

    fun channelUrlOrNull(value: String?, baseUrl: String): String? {
        if (value.isNullOrBlank()) return null
        return try {
            val reference = parse(value.trim())
            if (reference.rawPath.isNullOrEmpty() && reference.host == null) return null
            channelUrl(channelId(parse(baseUrl).resolve(reference).toString()))
        } catch (_: ParsingException) {
            null
        }
    }

    fun searchUrl(query: String, page: Int = 0): String {
        require(page in 0..MAX_PAGE) { "Page is outside the supported range" }
        return "$BASE_URL/?k=${URLEncoder.encode(query, "UTF-8")}&p=$page"
    }

    fun listingUrl(page: Int = 0): String {
        require(page in 0..MAX_PAGE) { "Page is outside the supported range" }
        return if (page == 0) "$BASE_URL/" else "$BASE_URL/new/$page"
    }

    fun siteUrl(url: String): String {
        requireSite(parse(url), allowHttp = false)
        return url.substringBefore('#')
    }

    /** Preserve signed media query strings, rejecting local addresses and non-HTTPS schemes. */
    fun mediaUrl(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val url = if (value.startsWith("//")) "https:$value" else value
        val uri = try { parse(url) } catch (_: ParsingException) { return null }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443)) return null
        if (!host.contains('.') || host.endsWith('.') || host.contains(':') ||
            !Regex("[a-z0-9.-]+").matches(host) || host.substringAfterLast('.').all(Char::isDigit) ||
            listOf("localhost", "local", "internal", "test", "invalid").any { host == it || host.endsWith(".$it") }
        ) return null
        return url.substringBefore('#')
    }

    fun parameters(uri: URI): List<Pair<String, String>> = try {
        uri.rawQuery.orEmpty().split('&').filter(String::isNotEmpty).map { component ->
            URLDecoder.decode(component.substringBefore('='), "UTF-8") to
                URLDecoder.decode(component.substringAfter('=', ""), "UTF-8")
        }
    } catch (cause: IllegalArgumentException) {
        throw ParsingException("Malformed XVideos query", cause)
    }

    internal fun channelPage(url: String): Int {
        val uri = parse(siteUrl(url))
        if (uri.rawQuery != null || uri.rawFragment != null) throw ParsingException("Unexpected channel query")
        val parts = uri.rawPath.orEmpty().trim('/').split('/')
        if (parts.size != 5 || parts[0] !in kinds || !slug.matches(parts[1]) ||
            parts[2] != "videos" || parts[3] != "new"
        ) throw ParsingException("Not a XVideos public channel listing")
        return pageNumber(parts[4])
    }

    internal fun pageNumber(value: String): Int = value.takeIf { it.matches(Regex("[0-9]+")) }
        ?.toIntOrNull()?.takeIf { it in 0..MAX_PAGE }
        ?: throw ParsingException("Invalid XVideos page number")

    /** Only use for an observed provider response/canonical redirect, never saved page URLs. */
    internal fun sameChannelSlug(firstId: String, secondId: String): Boolean {
        channelUrl(firstId)
        channelUrl(secondId)
        return firstId.substringAfterLast('/') == secondId.substringAfterLast('/')
    }

    private fun channelSlug(path: String): String? = channelPath(path)?.substringAfterLast('/')

    private fun channelPath(path: String): String? {
        val parts = path.trim('/').split('/')
        val name = when {
            parts.size == 1 -> parts[0].takeUnless {
                it.all(Char::isDigit) || it.lowercase(Locale.ROOT) in reserved || it.startsWith("video", ignoreCase = true) ||
                    it.startsWith("porn-in-", ignoreCase = true) || it.endsWith("-index", ignoreCase = true)
            }
            parts.size == 2 && parts[0] in kinds -> parts[1]
            parts.size == 3 && parts[0] in kinds && parts[2] == "videos" -> parts[1]
            parts.size == 5 && parts[0] in kinds && parts[2] == "videos" && parts[3] == "new" -> {
                pageNumber(parts[4])
                parts[1]
            }
            else -> null
        }
        if (name == null || !slug.matches(name) || name == "." || name == "..") return null
        return if (parts.size == 1) name else "${parts[0]}/$name"
    }

    private fun parse(value: String): URI = try {
        if (value.any { it <= ' ' || it == '\u007f' || it == '\\' }) throw IllegalArgumentException("Invalid URL characters")
        URI(value)
    } catch (cause: Exception) {
        throw ParsingException("Malformed URL", cause)
    }

    private fun requireSite(uri: URI, allowHttp: Boolean) {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val portOk = uri.port == -1 || (scheme == "https" && uri.port == 443) ||
            (allowHttp && scheme == "http" && uri.port == 80)
        if ((scheme != "https" && !(allowHttp && scheme == "http")) || !siteHost.matches(host) ||
            uri.userInfo != null || !portOk
        ) throw ParsingException("URL must belong to a supported XVideos host")
    }

    internal const val MAX_PAGE = 100_000
}
