package top.yogiczy.mytv.ui.screens.leanback.main.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 频道最近成功线路记忆测试
 */
class ChannelLineMemoryTest {

    @Test
    fun `记忆后能取回最近成功的线路`() {
        val memory = ChannelLineMemory()

        memory.remember("CCTV-1", "https://a.example.com/1.m3u8")
        memory.remember("CCTV-1", "https://b.example.com/1.m3u8")

        // 同一频道再次记忆时以最新一条为准
        assertEquals("https://b.example.com/1.m3u8", memory.lastGoodUrl("CCTV-1"))
        assertNull(memory.lastGoodUrl("CCTV-2"))
    }

    @Test
    fun `空白频道名与空白地址安全忽略`() {
        val memory = ChannelLineMemory()

        memory.remember("", "https://a.example.com/1.m3u8")
        memory.remember("CCTV-1", "  ")
        memory.remember("   ", "https://a.example.com/1.m3u8")

        assertNull(memory.lastGoodUrl(""))
        assertNull(memory.lastGoodUrl("CCTV-1"))
    }

    @Test
    fun `超出上限时淘汰最早写入的频道`() {
        val memory = ChannelLineMemory(maxEntries = 2)

        memory.remember("A", "https://a.example.com/1.m3u8")
        memory.remember("B", "https://b.example.com/1.m3u8")
        memory.remember("C", "https://c.example.com/1.m3u8")

        assertNull(memory.lastGoodUrl("A"))
        assertEquals("https://b.example.com/1.m3u8", memory.lastGoodUrl("B"))
        assertEquals("https://c.example.com/1.m3u8", memory.lastGoodUrl("C"))
    }

    @Test
    fun `重新记忆会让该频道成为最近一条`() {
        val memory = ChannelLineMemory(maxEntries = 2)

        memory.remember("A", "https://a.example.com/1.m3u8")
        memory.remember("B", "https://b.example.com/1.m3u8")
        // A 重新记忆后成为最新条目，此时再写入 C 应淘汰 B 而不是 A
        memory.remember("A", "https://a2.example.com/1.m3u8")
        memory.remember("C", "https://c.example.com/1.m3u8")

        assertEquals("https://a2.example.com/1.m3u8", memory.lastGoodUrl("A"))
        assertNull(memory.lastGoodUrl("B"))
        assertEquals("https://c.example.com/1.m3u8", memory.lastGoodUrl("C"))
    }

    @Test
    fun `清空后不再返回记忆`() {
        val memory = ChannelLineMemory()
        memory.remember("CCTV-1", "https://a.example.com/1.m3u8")

        memory.clear()

        assertNull(memory.lastGoodUrl("CCTV-1"))
    }
}
