package top.yogiczy.mytv.data.repositories.vod.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 苹果CMS 播放地址 $$$ 线路组隔离与首条直链清洗回归
 *
 * 真机实拍：`https://.../index.m3u8$$$HD中字$https://.../share/...` 前后两段粘连导致无法播放。
 */
class VodPlayUrlCleanerTest {

    @Test
    fun `首条直链按三组分隔符顺序隔离线路组`() {
        assertEquals(
            "https://x/index.m3u8",
            firstPlayUrl("第01集\$https://x/index.m3u8\$\$\$HD中字\$https://x/share/abc"),
        )
        assertEquals(
            "https://x/a.m3u8",
            firstPlayUrl("第01集\$https://x/a.m3u8#第02集\$https://x/b.m3u8\$\$\$第01集\$https://x/c.m3u8"),
        )
        assertEquals("https://x/a.m3u8", firstPlayUrl("https://x/a.m3u8"))
    }

    @Test
    fun `残留美元符号尾巴与集名前缀被清洗`() {
        assertEquals("https://x/a.m3u8", sanitizePlayUrl("https://x/a.m3u8\$"))
        assertEquals("https://x/a.m3u8", sanitizePlayUrl("https://x/a.m3u8\$\$\$HD中字\$https://x/b"))
        assertEquals("https://x/share/a", sanitizePlayUrl("HD中字\$https://x/share/a"))
        assertEquals("https://x/a.m3u8", sanitizePlayUrl("  https://x/a.m3u8#第02集\$https://x/b  "))
    }

    @Test
    fun `非HTTP地址与空串被拒绝`() {
        listOf("", "第01集\$", "ftp://x/a.m3u8", "javascript:alert(1)", "\$\$\$")
            .forEach { raw -> assertEquals("应拒绝：$raw", "", sanitizePlayUrl(raw)) }
        assertTrue(firstPlayUrl("").isEmpty())
    }

    @Test
    fun `分集解析也做防御性清洗`() {
        val lines = parseMacCmsPlayLines(
            playFrom = "HD中字\$\$\$备用",
            playUrl = "第01集\$https://x/a.m3u8#第02集\$https://x/b.m3u8\$\$\$第01集\$https://x/c.m3u8",
        )
        assertEquals(2, lines.size)
        assertEquals("HD中字", lines[0].name)
        assertEquals("https://x/a.m3u8", lines[0].episodes[0].url)
        assertEquals("https://x/b.m3u8", lines[0].episodes[1].url)
        assertEquals("https://x/c.m3u8", lines[1].episodes[0].url)
    }
}
