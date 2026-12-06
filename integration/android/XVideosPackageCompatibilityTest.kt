/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.plugin

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.DexClassLoader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.download.DownloadSourcePolicy
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider
import org.schabi.newpipe.extractor.plugin.PluginContext
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginLoader
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginPackage
import org.schabi.newpipe.extractor.plugin.PluginPreferences
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginContext
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/**
 * CI copies this test into an isolated, pinned, minified WizeStream host. The plugin's
 * production classes come only from the verified .ppp DEX, never the host/test sources.
 * Every extractor request uses synthetic local fixtures; media URLs are never fetched.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 24)
class XVideosPackageCompatibilityTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val assets get() = instrumentation.context.assets
    private lateinit var previousDownloader: Downloader
    private lateinit var directory: File
    private lateinit var service: StreamingService
    private lateinit var manifest: PluginManifest
    private lateinit var loader: DexClassLoader
    private lateinit var iconBytes: ByteArray
    private val offline = OfflineDownloader()
    private val preferences = TestPreferences()
    private var initialized = false
    private var registered = false

    @Before
    fun loadVerifiedNativePackage() {
        previousDownloader = NewPipe.getDownloader()
        initialized = true
        assertNull(ServiceList.getById(SERVICE_ID))
        val index = assets.open("xvideos-package/index.json").bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse("https://example.invalid/xvideos-ci/index.json", index).plugins.single()
        assertEquals("org.wizestream.plugin.xvideos", entry.pluginId)
        assertTrue(entry.isNsfw)
        val packageName = URI(entry.packageUrl).path.substringAfterLast('/')
        val bytes = assets.open("xvideos-package/$packageName").use { it.readBytes() }
        directory = File(context.codeCacheDir, "xvideos-ci-${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(directory, "xvideos.ppp")
        FileOutputStream(file).use { output ->
            assertTrue(file.setReadOnly())
            output.write(bytes)
        }
        PluginPackage.verify(file, entry.sha256, entry.signature, entry.publicKey)
        manifest = PluginPackage.readManifest(file)
        iconBytes = requireNotNull(PluginPackage.readIcon(file, manifest))
        assertTrue(PluginPackage.hasDex(file))
        loader = DexClassLoader(file.absolutePath, directory.absolutePath, null, PluginLoader::class.java.classLoader)
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val nativeContext = object : WizeStreamPluginContext {
            override fun getPluginId(): String = manifest.pluginId
            override fun getPreferences(): PluginPreferences = preferences

            @Suppress("DEPRECATION")
            override fun getHostVersionCode(): Int = info.versionCode

            override fun getHostVersionName(): String = info.versionName.orEmpty()
            override fun getProfileId(): String = "5e652744-273b-4781-b0f8-38a7e76010cd"
        }
        service = PluginLoader.createService(loader, manifest, SERVICE_ID, nativeContext)
        ServiceList.register(service)
        registered = true
        NewPipe.init(offline, NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry())
    }

    @After
    fun restoreHost() {
        if (!initialized) return
        if (registered) ServiceList.unregister(SERVICE_ID)
        NewPipe.init(previousDownloader, NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry())
        if (::directory.isInitialized) directory.deleteRecursively()
    }

    @Test
    fun nativeApiAndServiceIconLoadFromTheSignedDexPackage() {
        assertEquals("wizestream", manifest.host)
        assertEquals("2.0", manifest.apiVersion)
        assertEquals(1063000, manifest.minHostVersionCode)
        assertEquals(listOf("kiosk-filters"), manifest.requiredCapabilities)
        assertTrue(service is KioskFilterProvider)
        assertEquals(24, manifest.minAndroidSdk)
        assertEquals("icon.png", manifest.icon)
        assertEquals(SERVICE_ID, service.serviceId)
        assertEquals("XVideos", service.serviceInfo.name)
        assertEquals(BASE_URL, service.baseUrl)
        assertTrue(service.javaClass.classLoader is DexClassLoader)
        assertTrue(service.streamLHFactory.acceptUrl("$BASE_URL/embedframe/fixtureid"))
        assertFalse(service.streamLHFactory.acceptUrl("https://www.xvideos.com.example.org/video.fixtureid/_"))
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(iconBytes, 0, iconBytes.size))
        try {
            assertTrue(bitmap.width in 1..512 && bitmap.height in 1..512)
        } finally {
            bitmap.recycle()
        }
        val legacyContext = object : PluginContext {
            override fun getPluginId(): String = manifest.pluginId
            override fun getPreferences(): PluginPreferences = preferences
        }
        assertThrows(PluginException::class.java) {
            PluginLoader.createService(loader, manifest, SERVICE_ID, legacyContext)
        }
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun searchAndPlaybackExposeDownloadableStreamsAndUploaderNavigation() {
        val query = service.searchQHFactory.fromQuery("fixture video", emptyList(), emptyList())
        val search = SearchInfo.getInfo(service, query)
        assertTrue(search.errors.toString(), search.errors.isEmpty())
        val item = search.relatedItems.single() as StreamInfoItem
        assertEquals("Fixture public video", item.name)
        assertEquals(SERVICE_ID, item.serviceId)
        assertEquals("fixtureid", service.streamLHFactory.getId(item.url))
        assertEquals(CHANNEL_URL, item.uploaderUrl)

        val video = StreamInfo.getInfo(service, item.url)
        assertTrue(video.errors.toString(), video.errors.isEmpty())
        assertEquals("Fixture public video", video.name)
        assertEquals(SERVICE_ID, video.serviceId)
        assertEquals("Fixture creator", video.uploaderName)
        assertEquals(CHANNEL_URL, video.uploaderUrl)
        assertTrue(service.channelLHFactory.acceptUrl(video.uploaderUrl))
        assertEquals(87L, video.duration)
        assertEquals(18, video.ageLimit)
        assertEquals(StreamType.VIDEO_STREAM, video.streamType)
        assertTrue(
            video.videoStreams.any {
                it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                    it.format == MediaFormat.MPEG_4 && it.content == MP4_URL
            }
        )
        assertTrue(video.videoStreams.any { it.deliveryMethod == DeliveryMethod.HLS && it.content == HLS_URL })
        assertTrue(DownloadSourcePolicy.hasDownload(video))
        assertTrue(DownloadSourcePolicy.hlsVideoFallback(video).isEmpty())
        for (stream in video.videoStreams) {
            assertEquals(WATCH_URL, stream.requestHeaders?.get("Referer"))
            assertEquals(BASE_URL, stream.requestHeaders?.get("Origin"))
            assertEquals(false, stream.cacheable)
        }
        assertTrue(offline.asyncRequests >= 2)
        assertTrue(offline.calls.all { it.isFinished })
    }

    @Test
    fun embeddedRelatedVideosKeepTheirPublicIdentityAndMetadataWithoutExtraRequests() {
        val video = StreamInfo.getInfo(service, WATCH_URL)
        assertTrue(video.errors.toString(), video.errors.isEmpty())
        val related = video.relatedItems.map { it as StreamInfoItem }
        // The fixture contains this video and two aliases of the first recommendation.
        // Public watch URLs, rather than the different internal numeric IDs, define identity.
        assertEquals(
            listOf("relatedfixture", "secondrelated", "anonymousrelated"),
            related.map { service.streamLHFactory.getId(it.url) }
        )
        assertTrue(related.all { it.serviceId == SERVICE_ID && it.streamType == StreamType.VIDEO_STREAM })

        val first = related[0]
        assertEquals("$BASE_URL/video.relatedfixture/fixture_related_video", first.url)
        assertEquals("Fixture related & video", first.name)
        assertEquals(120L, first.duration)
        assertEquals(1_200_000L, first.viewCount)
        assertEquals("https://cdn1-pic.xvideos-cdn.com/related-1.jpg", first.thumbnailUrl)
        assertEquals("Fixture related creator", first.uploaderName)
        assertEquals("$BASE_URL/profiles/related-creator", first.uploaderUrl)
        assertTrue(service.channelLHFactory.acceptUrl(first.uploaderUrl))

        val second = related[1]
        assertEquals("$BASE_URL/video.secondrelated/fixture_second_video", second.url)
        assertEquals("Fixture second & recommendation", second.name)
        assertEquals(65L, second.duration)
        assertEquals(2_500L, second.viewCount)
        assertEquals("https://cdn1-pic.xvideos-cdn.com/second-1.jpg", second.thumbnailUrl)
        assertEquals("Fixture fallback creator", second.uploaderName)
        assertEquals("", second.uploaderUrl)

        val withoutUploader = related[2]
        assertEquals("$BASE_URL/video.anonymousrelated/fixture_anonymous_video", withoutUploader.url)
        assertEquals("Fixture recommendation without a creator", withoutUploader.name)
        assertEquals("", withoutUploader.uploaderName)
        assertEquals("", withoutUploader.uploaderUrl)
        assertEquals(listOf(WATCH_URL), offline.requests)
        assertEquals(1, offline.asyncRequests)
        assertTrue(offline.calls.single().isFinished)
    }

    @Test
    fun hlsOnlyVideoRemainsAvailableToTheHostDownloadAction() {
        offline.hlsOnly = true
        val video = StreamInfo.getInfo(service, WATCH_URL)
        assertTrue(video.errors.toString(), video.errors.isEmpty())
        assertFalse(
            (video.videoStreams + video.videoOnlyStreams).any {
                it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
            }
        )
        assertTrue(DownloadSourcePolicy.hasDownload(video))
        val fallback = DownloadSourcePolicy.hlsVideoFallback(video)
        assertEquals(listOf(HLS_URL), fallback.map { it.content })
        assertEquals(WATCH_URL, fallback.single().requestHeaders?.get("Referer"))
        assertEquals(BASE_URL, fallback.single().requestHeaders?.get("Origin"))
    }

    @Test
    fun channelVideosPaginateAndTheDefaultKioskUsesHostCollectors() {
        val channel = ChannelInfo.getInfo(service, CHANNEL_URL)
        assertTrue(channel.errors.toString(), channel.errors.isEmpty())
        assertEquals(SERVICE_ID, channel.serviceId)
        assertEquals("Fixture creator", channel.name)
        assertEquals(CHANNEL_URL, channel.url)
        val tab = channel.tabs.single { it.contentFilters.single().name == ChannelTabs.VIDEOS }
        val first = ChannelTabInfo.getInfo(service, tab)
        assertTrue(first.errors.toString(), first.errors.isEmpty())
        val firstItem = first.relatedItems.single() as StreamInfoItem
        assertEquals("Fixture public video", firstItem.name)
        assertEquals(SERVICE_ID, firstItem.serviceId)
        assertEquals(CHANNEL_URL, firstItem.uploaderUrl)
        assertNotNull(first.nextPage)
        val second = ChannelTabInfo.getMoreItems(service, tab, requireNotNull(first.nextPage))
        assertTrue(second.errors.toString(), second.errors.isEmpty())
        assertEquals("Fixture second video", second.items.single().name)
        assertEquals(SERVICE_ID, second.items.single().serviceId)
        assertEquals("fixtureid2", service.streamLHFactory.getId(second.items.single().url))
        assertNull(second.nextPage)
        assertTrue(offline.requests.contains("$CHANNEL_URL/videos/new/0"))
        assertTrue(offline.requests.contains("$CHANNEL_URL/videos/new/1"))

        val kiosk = requireNotNull(service.kioskList.defaultKioskExtractor)
        kiosk.fetchPage()
        val discovery = KioskInfo.getInfo(kiosk)
        assertTrue(discovery.errors.toString(), discovery.errors.isEmpty())
        assertEquals("Fixture public video", discovery.relatedItems.single().name)
        assertEquals(SERVICE_ID, discovery.relatedItems.single().serviceId)
        assertEquals("$BASE_URL/", discovery.url)
        assertEquals("$BASE_URL/new/1", requireNotNull(discovery.nextPage).url)
        val more = KioskInfo.getMoreItems(service, discovery.url, requireNotNull(discovery.nextPage))
        assertTrue(more.errors.toString(), more.errors.isEmpty())
        assertEquals("Fixture second video", more.items.single().name)
        assertEquals(SERVICE_ID, more.items.single().serviceId)
        assertNull(more.nextPage)

        val restored = KioskInfo.getInfo(service, "$BASE_URL/new/0")
        assertTrue(restored.errors.toString(), restored.errors.isEmpty())
        assertEquals("$BASE_URL/", restored.url)
        assertEquals("Fixture public video", restored.relatedItems.single().name)
        assertTrue(offline.requests.contains("$BASE_URL/"))
        assertTrue(offline.requests.contains("$BASE_URL/new/1"))
        assertFalse(offline.requests.contains("$BASE_URL/new/0"))
    }

    @Test
    fun signedNativePackageExposesScopedFilterMetadataAndContinuation() {
        offline.filteredNavigation = true
        val provider = service as KioskFilterProvider
        val empty = KioskBrowseRequest(
            "Videos",
            NewPipe.getPreferredLocalization(),
            NewPipe.getPreferredContentCountry(),
            emptyMap()
        )
        val group = provider.describeKiosk(empty).single()
        val choice = group.options.single()
        assertEquals("Fixture ranking", choice.label)
        val request = KioskBrowseRequest(
            empty.kioskId,
            empty.localization,
            empty.contentCountry,
            mapOf(group.id to listOf(choice.id))
        )
        val extractor = provider.createFilteredKiosk(request)
        assertEquals("Videos", extractor.id)
        assertEquals(SERVICE_ID, extractor.serviceId)
        extractor.fetchPage()
        val initial = extractor.initialPage
        assertEquals("Fixture public video", initial.items.single().name)
        val next = requireNotNull(initial.nextPage)
        assertEquals(BASE_URL + "/best/2026-11/1", next.url)
        val more = provider.createFilteredKiosk(request).getPage(next)
        assertEquals("Fixture second video", more.items.single().name)
    }

    @Test
    fun asynchronousTransportFailureReachesThePluginCallbackInTheMinifiedHost() {
        offline.nextFailure = IOException("Fixture transport failure")
        val failure = assertThrows(IOException::class.java) {
            service.getStreamExtractor(WATCH_URL).fetchPage()
        }
        assertEquals("Fixture transport failure", failure.message)
        assertEquals(1, offline.asyncRequests)
        assertTrue(offline.calls.single().isFinished)
    }

    private inner class OfflineDownloader : Downloader() {
        val requests = mutableListOf<String>()
        val calls = mutableListOf<CancellableCall>()
        var asyncRequests = 0
        var nextFailure: IOException? = null
        var hlsOnly = false
        var filteredNavigation = false

        override fun execute(request: Request): Response {
            requests += request.url()
            nextFailure?.let { failure ->
                nextFailure = null
                throw failure
            }
            val uri = URI(request.url())
            assertEquals("GET", request.httpMethod())
            assertEquals("www.xvideos.com", uri.host)
            assertEquals(listOf(BASE_URL), request.headers()["Origin"])
            val fixture = when (uri.path) {
                "/" -> {
                    if (!uri.rawQuery.isNullOrEmpty()) {
                        val query = uri.rawQuery.split('&').associate {
                            URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                                URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                        }
                        assertEquals(mapOf("k" to "fixture video", "p" to "0"), query)
                    }
                    "listing.html"
                }

                "/new/0" -> return Response(404, "Not Found", emptyMap(), "", byteArrayOf(), request.url())

                "/new/1", "/best/2026-11/1" -> "kiosk-page-1.html"
                "/best/2026-11" -> "listing.html"

                "/video.fixtureid/_" -> "watch.html"

                "/profiles/fixture-creator" -> "profile.html"

                "/profiles/fixture-creator/videos/new/0" -> "channel-page-0.json"

                "/profiles/fixture-creator/videos/new/1" -> "channel-page-1.json"

                else -> throw AssertionError("Unexpected extractor request in offline DEX test: ${request.url()}")
            }
            val original = assets.open("xvideos-fixtures/$fixture").bufferedReader().use { it.readText() }
            val body = when {
                hlsOnly && fixture == "watch.html" -> original.lineSequence().filterNot {
                    it.contains("html5player.setVideoUrlLow(") || it.contains("html5player.setVideoUrlHigh(")
                }.joinToString("\n")

                uri.path == "/" && uri.rawQuery.isNullOrEmpty() -> {
                    val navigation = if (filteredNavigation) "<nav><a href=\"/best/2026-11\">Fixture ranking</a></nav>" else ""
                    original.replace("</body>", navigation + "<nav class=\"pagination\"><a rel=\"next\" href=\"/new/1\">Next</a></nav></body>")
                }

                uri.path == "/best/2026-11" ->
                    original.replace("</body>", "<nav class=\"pagination\"><a rel=\"next\" href=\"/best/2026-11/1\">Next</a></nav></body>")

                else -> original
            }
            return Response(200, "OK", emptyMap(), body, body.toByteArray(Charsets.UTF_8), request.url())
        }

        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
            // Complete locally without constructing a network transport. An unexpected
            // cancellation fails the test rather than touching a real request.
            val call = object : CancellableCall(null) {
                override fun cancel() = throw AssertionError("A completed fixture request was cancelled")
                override fun isCancelled(): Boolean = false
            }
            calls += call
            asyncRequests++
            try {
                callback.onSuccess(execute(request))
            } catch (error: Exception) {
                callback.onError(error)
            } finally {
                call.setFinished()
            }
            return call
        }
    }

    private class TestPreferences : PluginPreferences {
        private val strings = mutableMapOf<String, String>()
        private val booleans = mutableMapOf<String, Boolean>()
        override fun getString(key: String): String? = strings[key]
        override fun getBoolean(key: String): Boolean = booleans[key] ?: false
        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }

        override fun putBoolean(key: String, value: Boolean) {
            booleans[key] = value
        }

        override fun addChangeListener(listener: PluginPreferences.ChangeListener) = Unit
    }

    companion object {
        private const val SERVICE_ID = 1_500_000_004
        private const val BASE_URL = "https://www.xvideos.com"
        private const val WATCH_URL = "$BASE_URL/video.fixtureid/_"
        private const val CHANNEL_URL = "$BASE_URL/profiles/fixture-creator"
        private const val MP4_URL = "https://cdn1.xvideos-cdn.com/fixture-high.mp4?token=abc%2Bdef&expires=9999999999"
        private const val HLS_URL = "https://cdn1.xvideos-cdn.com/fixture-master.m3u8?token=abc%2Bdef&expires=9999999999"
    }
}
