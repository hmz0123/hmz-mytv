package top.yogiczy.mytv.data.repositories.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvList

/**
 * 直播线路协议过滤测试
 *
 * 锁住「解析阶段丢弃家庭宽带播不了的线路」这条回归线：
 * rtp/rtmp/udp 等留在列表里只会让自动切源反复失败、白白扣健康分。
 */
class IptvUrlFilterTest {

    @Test
    fun `家庭宽带不可播放的协议被识别为不可用`() {
        listOf("rtp://", "rtmp://", "udp://", "rtsp://", "p2p://", "igmp://", "mms://")
            .forEach { scheme ->
                assertFalse("应过滤：$scheme", IptvUrlFilter.isPlayable("${scheme}example.com/live"))
            }
    }

    @Test
    fun `http 与 https 地址保留且大小写不敏感`() {
        assertTrue(IptvUrlFilter.isPlayable("http://example.com/a.m3u8"))
        assertTrue(IptvUrlFilter.isPlayable("https://example.com/a.m3u8"))
        assertTrue(IptvUrlFilter.isPlayable("HTTP://example.com/a.m3u8"))
    }

    @Test
    fun `空地址与纯空白地址被识别为不可播放`() {
        assertFalse(IptvUrlFilter.isPlayable(""))
        assertFalse(IptvUrlFilter.isPlayable("   "))
    }

    @Test
    fun `频道内部分线路不可用时只删线路保留频道`() {
        val group = IptvGroup(
            name = "央视",
            iptvList = IptvList(
                listOf(Iptv(name = "CCTV-1", urlList = listOf("http://ok/a.m3u8", "rtp://bad"))),
            ),
        )

        val result = IptvUrlFilter.filter(IptvGroupList(listOf(group)))

        assertEquals(1, result.removedUrlCount)
        assertEquals(0, result.removedChannelCount)
        assertEquals(listOf("http://ok/a.m3u8"), result.groupList.first().iptvList.first().urlList)
    }

    @Test
    fun `频道全部线路不可用时整个频道被丢弃`() {
        val group = IptvGroup(
            name = "央视",
            iptvList = IptvList(
                listOf(Iptv(name = "CCTV-1", urlList = listOf("rtp://a", "udp://b"))),
            ),
        )

        val result = IptvUrlFilter.filter(IptvGroupList(listOf(group)))

        assertEquals(2, result.removedUrlCount)
        assertEquals(1, result.removedChannelCount)
        assertTrue(result.groupList.isEmpty())
    }

    @Test
    fun `整组频道都被剔除时该分组也被移除`() {
        val group = IptvGroup(
            name = "央视",
            iptvList = IptvList(listOf(Iptv(name = "CCTV-1", urlList = listOf("rtp://a")))),
        )

        val result = IptvUrlFilter.filter(IptvGroupList(listOf(group)))

        assertTrue(result.groupList.isEmpty())
        assertEquals(1, result.removedChannelCount)
        assertEquals(1, result.removedUrlCount)
    }
}
