package top.yogiczy.mytv.data.repositories.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.utils.Constants

/**
 * 遥控器一键拉黑劣质线路的「频道名 + URL」精准维度测试
 *
 * 重点：串台线路本身可能属于其它频道，只能在当前归一化频道名下跳过并沉底，
 * 同一个 URL 在别的频道必须照常可用，不能全局封杀。
 */
class LiveChannelUrlBlacklistTest {
    private var now = 1_000_000L
    private val blacklist = LiveChannelUrlBlacklist(ttlMs = Constants.LIVE_URL_INVALID_TTL_MS) { now }
    private val url = "https://a.example.com/live.m3u8"

    @Test
    fun `归一化频道名后命中同一频道的各种别名`() {
        blacklist.mark("CCTV-1 综合", url)

        assertTrue(blacklist.isBlacklisted("CCTV-1 综合", url))
        assertTrue(blacklist.isBlacklisted("CCTV1", url))
        assertTrue(blacklist.isBlacklisted("CCTV-1 高清", url))
    }

    @Test
    fun `仅当前频道名下沉底 不全局封杀该 URL`() {
        blacklist.mark("CCTV-1 综合", url)

        assertFalse(blacklist.isBlacklisted("CCTV4", url))
        assertFalse(blacklist.isBlacklisted("CCTV4 美洲", url))
        assertFalse(blacklist.isBlacklisted("东方卫视4K", url))
        assertFalse(blacklist.isBlacklisted("", url))
    }

    @Test
    fun `同频道其它线路不受影响`() {
        blacklist.mark("CCTV1", url)

        assertFalse(blacklist.isBlacklisted("CCTV1", "https://b.example.com/live.m3u8"))
    }

    @Test
    fun `24 小时到期后自动恢复`() {
        blacklist.mark("CCTV1", url)
        assertTrue(blacklist.isBlacklisted("CCTV1", url))

        now += Constants.LIVE_URL_INVALID_TTL_MS
        assertFalse(blacklist.isBlacklisted("CCTV1", url))
    }

    @Test
    fun `序列化与恢复保持频道维度`() {
        blacklist.mark("CCTV-1 综合", url)
        blacklist.mark("CCTV4", "https://b.example.com/live.m3u8")
        val text = blacklist.serialize()

        val restored = LiveChannelUrlBlacklist(ttlMs = Constants.LIVE_URL_INVALID_TTL_MS) { now }
        restored.restore(text)

        assertTrue(restored.isBlacklisted("CCTV1", url))
        assertFalse(restored.isBlacklisted("CCTV4", url))
        assertTrue(restored.isBlacklisted("CCTV4", "https://b.example.com/live.m3u8"))
    }

    @Test
    fun `脏数据与过期条目被安全跳过`() {
        val restored = LiveChannelUrlBlacklist(ttlMs = 1000L) { now }
        restored.restore(
            buildString {
                appendLine("CCTV1\t$url\t${now + 500}")
                appendLine("脏数据行")
                appendLine("CCTV1\thttps://b.example.com/1.m3u8\t不是数字")
                appendLine("CCTV4\t$url\t${now - 1}")
            }
        )

        assertTrue(restored.isBlacklisted("CCTV1", url))
        assertFalse(restored.isBlacklisted("CCTV4", url))
        assertFalse(restored.isBlacklisted("CCTV1", "https://b.example.com/1.m3u8"))
    }

    @Test
    fun `订阅源更新后清理已不在源里的地址`() {
        blacklist.mark("CCTV1", url)
        blacklist.mark("CCTV4", "https://b.example.com/live.m3u8")

        val pruned = blacklist.pruneUrls(setOf("https://b.example.com/live.m3u8"))

        assertEquals(1, pruned)
        assertFalse(blacklist.isBlacklisted("CCTV1", url))
        assertTrue(blacklist.isBlacklisted("CCTV4", "https://b.example.com/live.m3u8"))
    }

    @Test
    fun `空白频道名或地址安全忽略`() {
        blacklist.mark("", url)
        blacklist.mark("   ", url)
        blacklist.mark("CCTV1", "")

        assertFalse(blacklist.isBlacklisted("CCTV1", url))
    }
}
