package top.yogiczy.mytv.data.repositories.iptv

import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvList

/**
 * 直播线路协议过滤
 *
 * 家庭宽带（没有运营商 IPTV 专网）无法播放组播/推流类地址：rtp://、udp:// 走组播，
 * rtmp:// 是旧式推流协议，留在列表里只会让播放器反复失败、白白扣掉健康分。
 * 直播源里这类线路往往占一两成，解析阶段直接丢弃，频道与分组本身不受影响。
 */
object IptvUrlFilter {

    /** 家庭宽带不可用的协议前缀（按小写比较） */
    private val UNPLAYABLE_SCHEMES = listOf(
        "rtp://", "rtmp://", "udp://", "rtsp://", "p2p://", "igmp://", "mms://",
    )

    /**
     * 该线路地址是否值得保留
     * 空地址与不可用协议（rtp/rtmp/udp…）返回 false，http/https 等保留
     */
    fun isPlayable(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false

        val lower = trimmed.lowercase()
        return UNPLAYABLE_SCHEMES.none { lower.startsWith(it) }
    }

    /**
     * 过滤分组列表里的不可播放线路
     * - 频道内还剩可用线路：只删不可用的那几条，频道保留；
     * - 频道所有线路都不可用：整个频道丢弃（留着也播不了，反而干扰自动切源）。
     *
     * @return 过滤后的分组列表与被剔除的线路/频道条数
     */
    fun filter(groupList: IptvGroupList): FilteredResult {
        var removedUrlCount = 0
        var removedChannelCount = 0

        val groups = groupList.mapNotNull { group ->
            val playableIptvList = group.iptvList.mapNotNull { iptv ->
                val playableUrls = iptv.urlList.filter { isPlayable(it) }
                removedUrlCount += iptv.urlList.size - playableUrls.size

                if (playableUrls.isEmpty() && iptv.urlList.isNotEmpty()) {
                    removedChannelCount++
                    null
                } else {
                    iptv.copy(urlList = playableUrls)
                }
            }

            if (playableIptvList.isEmpty()) null
            else IptvGroup(name = group.name, iptvList = IptvList(playableIptvList))
        }

        return FilteredResult(
            groupList = IptvGroupList(groups),
            removedUrlCount = removedUrlCount,
            removedChannelCount = removedChannelCount,
        )
    }

    /** 过滤结果（附带被剔除的条数，用于日志与「源说明」展示） */
    data class FilteredResult(
        val groupList: IptvGroupList,
        /** 被丢弃的线路条数（rtp/rtmp/udp 等） */
        val removedUrlCount: Int,
        /** 因线路全部不可用而被丢弃的频道数 */
        val removedChannelCount: Int,
    )
}
