package top.yogiczy.mytv.data.repositories.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 直播线路「地址失效」名单测试
 */
class LiveUrlInvalidListTest {

    private var now = 1_000_000L
    private val list = LiveUrlInvalidList(ttlMs = 24 * 60 * 60 * 1000L) { now }

    @Test
    fun `标记后进入失效期且到期自动恢复`() {
        list.markInvalid("https://a.example.com/1.m3u8")

        assertTrue(list.isInvalid("https://a.example.com/1.m3u8"))
        assertFalse(list.isInvalid("https://b.example.com/1.m3u8"))

        now += 24 * 60 * 60 * 1000L
        assertFalse(list.isInvalid("https://a.example.com/1.m3u8"))
    }

    @Test
    fun `源更新后解除已不在源里的地址`() {
        list.markInvalid("https://old.example.com/1.m3u8")
        list.markInvalid("https://keep.example.com/1.m3u8")

        val pruned = list.prune(setOf("https://keep.example.com/1.m3u8"))

        assertEquals(1, pruned)
        assertFalse(list.isInvalid("https://old.example.com/1.m3u8"))
        assertTrue(list.isInvalid("https://keep.example.com/1.m3u8"))
    }

    @Test
    fun `序列化与恢复保持失效状态`() {
        list.markInvalid("https://a.example.com/1.m3u8")
        val text = list.serialize()

        val restored = LiveUrlInvalidList(ttlMs = 24 * 60 * 60 * 1000L) { now }
        restored.restore(text)

        assertTrue(restored.isInvalid("https://a.example.com/1.m3u8"))
    }

    @Test
    fun `脏数据与已过期条目被安全跳过`() {
        val restored = LiveUrlInvalidList(ttlMs = 1000L) { now }
        restored.restore(
            buildString {
                appendLine("https://a.example.com/1.m3u8\t${now + 5000}")
                appendLine("脏数据行")
                appendLine("https://b.example.com/1.m3u8\t不是数字")
                appendLine("https://c.example.com/1.m3u8\t${now - 1}")
            }
        )

        assertTrue(restored.isInvalid("https://a.example.com/1.m3u8"))
        assertFalse(restored.isInvalid("https://b.example.com/1.m3u8"))
        assertFalse(restored.isInvalid("https://c.example.com/1.m3u8"))
    }

    @Test
    fun `空白地址安全忽略`() {
        list.markInvalid("")
        list.markInvalid("   ")

        assertFalse(list.isInvalid(""))
    }
}
