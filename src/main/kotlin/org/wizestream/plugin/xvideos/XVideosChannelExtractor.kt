/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler

class XVideosChannelExtractor(private val pluginService: XVideosService, handler: ListLinkHandler) : ChannelExtractor(pluginService, handler) {
    private val channelId = handler.id
    private lateinit var profile: XVideosChannelMetadata

    override fun onFetchPage(downloader: Downloader) {
        profile = XVideosChannelMetadata.parse(XVideosClient(downloader).getPage(XVideosUrls.channelUrl(channelId)), channelId)
    }

    override fun getId(): String = if (::profile.isInitialized) profile.channelId else channelId
    override fun getUrl(): String = XVideosUrls.channelUrl(id)
    override fun getName(): String = profile.name
    override fun getDescription(): String = profile.description
    override fun getAvatars(): List<Image> = profile.avatars
    override fun getBanners(): List<Image> = profile.banners
    override fun getSubscriberCount(): Long = profile.subscribers
    override fun getTabs(): List<ListLinkHandler> = listOf(requireNotNull(pluginService.channelTabLHFactory).fromId(id))
}
