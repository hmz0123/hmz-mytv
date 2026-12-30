package top.yogiczy.mytv.ui.screens.leanback.main.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvList

/**
 * 频道定位测试
 *
 * 核心约束：后台刷新后线路池变化时，仍能按频道名定位到同一个频道；找不到时明确返回 -1 / null。
 */
class LiveChannelLocatorTest {

    private fun channel(name: String, channelName: String, vararg urls: String) = Iptv(
        name = name,
        channelName = channelName,
        urlList = urls.toList(),
    )

    private val cctv1Old = channel("CCTV-1", "CCTV-1 综合", "https://a.example.com/1.m3u8")
    private val cctv1New = channel("CCTV-1", "CCTV-1 综合", "https://b.example.com/1.m3u8")
    private val hunan = channel("湖南卫视", "湖南卫视", "https://a.example.com/hn.m3u8")

    private val list = IptvGroupList(
        listOf(
            IptvGroup(name = "央视", iptvList = IptvList(listOf(cctv1New))),
            IptvGroup(name = "卫视", iptvList = IptvList(listOf(hunan))),
        )
    )

    @Test
    fun `线路池变化后仍按频道名定位到同一频道`() {
        // 旧实例的 urlList 与新列表不同：全等匹配失效，必须靠频道名兜住
        assertEquals(0, LiveChannelLocator.indexOfChannel(list, cctv1Old))
        assertEquals(0, LiveChannelLocator.groupIndexOfChannel(list, cctv1Old))
        assertEquals(0, LiveChannelLocator.indexInGroup(list[0].iptvList, cctv1Old))
        assertEquals(cctv1New, LiveChannelLocator.findChannel(list, cctv1Old))
    }

    @Test
    fun `原始频道名不同但归一化名相同时也能定位`() {
        val variant = channel("CCTV-1", "CCTV1", "https://c.example.com/1.m3u8")

        assertEquals(0, LiveChannelLocator.indexOfChannel(list, variant))
    }

    @Test
    fun `池子未变时优先命中全等`() {
        assertEquals(1, LiveChannelLocator.indexOfChannel(list, hunan))
        assertEquals(1, LiveChannelLocator.groupIndexOfChannel(list, hunan))
    }

    @Test
    fun `找不到时返回负一与null而不是首尾兜底`() {
        val offline = channel("已下线频道", "已下线频道", "https://x.example.com/1.m3u8")

        assertEquals(-1, LiveChannelLocator.indexOfChannel(list, offline))
        assertEquals(-1, LiveChannelLocator.groupIndexOfChannel(list, offline))
        assertEquals(-1, LiveChannelLocator.indexInGroup(list[0].iptvList, offline))
        assertNull(LiveChannelLocator.findChannel(list, offline))
    }
}
