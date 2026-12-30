package top.yogiczy.mytv.data.repositories.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 直播线路「刚失败」冷却表测试
 *
 * 核心约束：冷却期内该线路不参与自动选源（手动切线路不受限），冷却到期后自动恢复。
 */
class LiveFailureCooldownTest {

    private var now = 1_000_000L
    private val cooldown = LiveFailureCooldown(cooldownMs = 10 * 60 * 1000L) { now }

    @Test
    fun `标记失败后进入冷却期`() {
        cooldown.markFailed("https://a.example.com/live.m3u8")

        assertTrue(cooldown.isCoolingDown("https://a.example.com/live.m3u8"))
        // 其它线路不受影响
        assertFalse(cooldown.isCoolingDown("https://b.example.com/live.m3u8"))
    }

    @Test
    fun `冷却到期后自动恢复`() {
        cooldown.markFailed("https://a.example.com/live.m3u8")

        now += 10 * 60 * 1000L - 1
        assertTrue(cooldown.isCoolingDown("https://a.example.com/live.m3u8"))

        now += 1
        assertFalse(cooldown.isCoolingDown("https://a.example.com/live.m3u8"))
    }

    @Test
    fun `播放成功后解除冷却`() {
        cooldown.markFailed("https://a.example.com/live.m3u8")
        cooldown.clear("https://a.example.com/live.m3u8")

        assertFalse(cooldown.isCoolingDown("https://a.example.com/live.m3u8"))
    }

    @Test
    fun `空白地址安全忽略`() {
        cooldown.markFailed("")
        cooldown.markFailed("   ")

        assertFalse(cooldown.isCoolingDown(""))
        assertEquals(0, cooldown.coolingDownCount(listOf("", "  ")))
    }

    @Test
    fun `统计列表中仍在冷却的线路数量`() {
        val urlList = listOf(
            "https://a.example.com/live.m3u8",
            "https://b.example.com/live.m3u8",
            "https://c.example.com/live.m3u8",
        )
        cooldown.markFailed(urlList[0])
        cooldown.markFailed(urlList[2])

        assertEquals(2, cooldown.coolingDownCount(urlList))

        // 其中一条冷却到期后计数随之减少
        now += 10 * 60 * 1000L
        assertEquals(0, cooldown.coolingDownCount(urlList))
    }
}
