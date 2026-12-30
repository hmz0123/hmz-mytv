package top.yogiczy.mytv.ui.screens.leanback.main.components

import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList

/**
 * 频道定位（纯函数，可单测）
 *
 * 背景：列表里的频道定位原先用 data class 全等匹配（含 `urlList`）。
 * 后台刷新订阅源后，同一频道的线路池会变，全等匹配立刻失效（返回 -1），
 * 导致上下键换台跳到首尾、频道列表高亮错位、`SP.iptvLastIptvIdx` 被写成 -1。
 *
 * 匹配优先级（从严到宽）：
 * 1. 全等：池子没变时零风险；
 * 2. 原始频道名（`channelName`，节目单用的名字）；
 * 3. 归一化频道名（`name`，解析层已归一化，能跨「CCTV-1 综合 / CCTV1」这类变体）。
 *
 * 找不到统一返回 -1 / null，由调用方决定「不乱跳」而不是静默取首尾。
 */
internal object LiveChannelLocator {

    /** 候选频道是否与目标频道是同一个频道 */
    private fun matches(candidate: Iptv, target: Iptv): Boolean = when {
        candidate == target -> true
        target.channelName.isNotBlank() && candidate.channelName == target.channelName -> true
        else -> candidate.name == target.name
    }

    /** 在整个分组列表里定位频道下标；找不到返回 -1 */
    fun indexOfChannel(list: IptvGroupList, target: Iptv): Int =
        list.iptvList.indexOfFirst { matches(it, target) }

    /** 定位频道所属分组下标；找不到返回 -1 */
    fun groupIndexOfChannel(list: IptvGroupList, target: Iptv): Int =
        list.indexOfFirst { group -> group.iptvList.any { matches(it, target) } }

    /** 在某个分组内定位频道下标；找不到返回 -1 */
    fun indexInGroup(channels: List<Iptv>, target: Iptv): Int =
        channels.indexOfFirst { matches(it, target) }

    /** 取列表里对应的频道对象；找不到返回 null */
    fun findChannel(list: IptvGroupList, target: Iptv): Iptv? =
        list.iptvList.firstOrNull { matches(it, target) }
}
