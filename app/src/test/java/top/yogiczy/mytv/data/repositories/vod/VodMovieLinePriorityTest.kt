package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPlayLine

/**
 * 电影优先线路排序测试
 *
 * 覆盖：电影目标下「集数 ≤2 的正片线路」排前、同名电视剧降权但不删除；
 * 剧集/未知目标不重排（保持先到先播的到达顺序）。
 */
class VodMovieLinePriorityTest {

    private fun line(name: String, episodeCount: Int, year: String = "") = VodPlayLine(
        name = name,
        episodes = (1..episodeCount).map { VodEpisode(name = "第${it}集", url = "https://x/$name/$it.m3u8") },
        year = year,
    )

    @Test
    fun `电影目标下正片线路排前且同名电视剧不删除`() {
        val lines = listOf(
            line("电视剧A", 40),
            line("正片B", 1),
            line("电视剧C", 24),
            line("正片D", 2),
        )

        val sorted = VodMovieLinePriority.sort(lines, "电影")

        // 正片线路（≤2 集）整体提前，电视剧降权但仍然保留
        assertEquals(listOf("正片B", "正片D", "电视剧A", "电视剧C"), sorted.map { it.name })
        assertEquals(4, sorted.size)
    }

    @Test
    fun `目标年份明确匹配优先于空年与异年`() {
        val lines = listOf(
            line("异年剧", 40, "2010"),
            line("空年正片", 1),
            line("目标年剧", 30, "1997"),
            line("目标年正片", 1, "1997"),
        )
        val sorted = VodMovieLinePriority.sort(lines, "电影", "1997")
        // 先按年份权重（1997 > 空年 > 2010），同级再按电影正片优先
        assertEquals(listOf("目标年正片", "目标年剧", "空年正片", "异年剧"), sorted.map { it.name })
    }

    @Test
    fun `目标年份脏格式归一后仍生效`() {
        val lines = listOf(line("2010剧", 50, "2010"), line("1997正片", 1, "1997"))
        assertEquals(
            listOf("1997正片", "2010剧"),
            VodMovieLinePriority.sort(lines, "电影", "1997-01-01").map { it.name },
        )
    }

    @Test
    fun `剧集目标带年份时按年份权重但不按集数重排`() {
        val lines = listOf(line("2010剧A", 40, "2010"), line("1997剧B", 2, "1997"))
        assertEquals(
            listOf("1997剧B", "2010剧A"),
            VodMovieLinePriority.sort(lines, "剧集", "1997").map { it.name },
        )
        // 没有目标年份时保持原样
        assertEquals(lines, VodMovieLinePriority.sort(lines, "剧集"))
    }

    @Test
    fun `组内保持原有到达顺序`() {
        val lines = listOf(line("正片1", 1), line("正片2", 1), line("剧集1", 30))

        val sorted = VodMovieLinePriority.sort(lines, "电影")

        assertEquals(listOf("正片1", "正片2", "剧集1"), sorted.map { it.name })
    }

    @Test
    fun `剧集与未知目标不重排`() {
        val lines = listOf(line("电视剧A", 40), line("正片B", 1))

        assertEquals(lines, VodMovieLinePriority.sort(lines, "剧集"))
        assertEquals(lines, VodMovieLinePriority.sort(lines, null))
        assertEquals(lines, VodMovieLinePriority.sort(lines, "  "))
    }

    @Test
    fun `只有电影视为电影目标`() {
        assertTrue(VodMovieLinePriority.isMovieTarget("电影"))
        assertTrue(VodMovieLinePriority.isMovieTarget(" 电影 "))
        assertFalse(VodMovieLinePriority.isMovieTarget("剧集"))
        assertFalse(VodMovieLinePriority.isMovieTarget(null))
    }

    @Test
    fun `空线路列表不抛异常`() {
        assertTrue(VodMovieLinePriority.sort(emptyList(), "电影").isEmpty())
    }

    @Test
    fun `电影目标全为剧集线路判为无效命中`() {
        val lines = listOf(line("电视剧A", 28), line("电视剧B", 40))
        assertFalse(VodMovieLinePriority.isEffectiveHit(lines, "电影"))
        // 空结果同样不算命中
        assertFalse(VodMovieLinePriority.isEffectiveHit(emptyList(), "电影"))
    }

    @Test
    fun `电影目标含一条正片线路即判为有效命中`() {
        val lines = listOf(line("电视剧A", 28), line("正片B", 1))
        assertTrue(VodMovieLinePriority.isEffectiveHit(lines, "电影"))
        // 2 集仍在正片上限内
        assertTrue(VodMovieLinePriority.isEffectiveHit(listOf(line("正片D", 2)), "电影"))
        // 3 集已超出正片上限
        assertFalse(VodMovieLinePriority.isEffectiveHit(listOf(line("剧集E", 3)), "电影"))
    }

    @Test
    fun `剧集与未知目标非空即视为有效命中`() {
        val lines = listOf(line("正片B", 1))
        assertTrue(VodMovieLinePriority.isEffectiveHit(lines, "剧集"))
        assertTrue(VodMovieLinePriority.isEffectiveHit(lines, null))
        assertFalse(VodMovieLinePriority.isEffectiveHit(emptyList(), null))
    }
}

/**
 * 宽屏优选策略测试
 *
 * 覆盖：4:3 判定阈值、m3u8 主列表 RESOLUTION 解析、分辨率内存缓存。
 */
class VodWidescreenPolicyTest {

    @Test
    fun `宽高比不超过1_5判为4比3老画幅`() {
        assertTrue(VodWidescreenPolicy.isNarrow(1440, 1080)) // 4:3
        assertTrue(VodWidescreenPolicy.isNarrow(640, 480))
        assertTrue(VodWidescreenPolicy.isNarrow(1500, 1000)) // 正好 1.5
        assertFalse(VodWidescreenPolicy.isNarrow(1920, 1080)) // 16:9
        assertFalse(VodWidescreenPolicy.isNarrow(2560, 1080)) // 2.35:1
        // 宽高未知不参与判定
        assertFalse(VodWidescreenPolicy.isNarrow(0, 0))
        assertFalse(VodWidescreenPolicy.isNarrow(1920, 0))
    }

    @Test
    fun `宽屏判定与窄屏互斥`() {
        assertTrue(VodWidescreenPolicy.isWide(1920, 1080))
        assertFalse(VodWidescreenPolicy.isWide(1440, 1080))
        assertFalse(VodWidescreenPolicy.isWide(0, 0))
    }

    @Test
    fun `解析主列表RESOLUTION`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=1920x1080
            1080p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=400000,RESOLUTION=1440x1080
            43.m3u8
        """.trimIndent()

        assertEquals(1920 to 1080, VodWidescreenPolicy.parseM3u8Resolution(master))
    }

    @Test
    fun `媒体列表没有RESOLUTION时返回null`() {
        val media = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10,
            seg-1.ts
        """.trimIndent()

        assertNull(VodWidescreenPolicy.parseM3u8Resolution(media))
        assertNull(VodWidescreenPolicy.parseM3u8Resolution(""))
        assertNull(VodWidescreenPolicy.parseM3u8Resolution("RESOLUTION=0x0"))
    }

    @Test
    fun `分辨率内存缓存记录与读取`() {
        VodLineResolutionMemory.clear()
        val url = "https://example.com/a.m3u8"

        assertNull(VodLineResolutionMemory.labelOf(url))
        assertFalse(VodLineResolutionMemory.isNarrowKnown(url))

        VodLineResolutionMemory.remember(url, 1920, 1080)
        assertEquals("1920x1080", VodLineResolutionMemory.labelOf(url))
        assertFalse(VodLineResolutionMemory.isNarrowKnown(url))

        val narrowUrl = "https://example.com/b.m3u8"
        VodLineResolutionMemory.remember(narrowUrl, 1440, 1080)
        assertTrue(VodLineResolutionMemory.isNarrowKnown(narrowUrl))

        // 无效宽高不写入
        VodLineResolutionMemory.remember("https://example.com/c.m3u8", 0, 0)
        assertNull(VodLineResolutionMemory.labelOf("https://example.com/c.m3u8"))
        // 空地址不写入
        VodLineResolutionMemory.remember("", 1920, 1080)
        assertNull(VodLineResolutionMemory.labelOf(""))

        VodLineResolutionMemory.clear()
    }
}

/**
 * 分辨率角标归一测试
 */
class VodResolutionBadgeTest {

    @Test
    fun `按视频高度归一为四档`() {
        assertEquals("4K", VodResolutionBadge.of(2160))
        assertEquals("4K", VodResolutionBadge.of(4320))
        assertEquals("2K", VodResolutionBadge.of(1440))
        assertEquals("2K", VodResolutionBadge.of(1600))
        assertEquals("1080P", VodResolutionBadge.of(1080))
        assertEquals("1080P", VodResolutionBadge.of(1200))
        assertEquals("720P", VodResolutionBadge.of(720))
        assertEquals("720P", VodResolutionBadge.of(800))
    }

    @Test
    fun `高度未知或过低不显示角标`() {
        assertNull(VodResolutionBadge.of(0))
        assertNull(VodResolutionBadge.of(-1))
        assertNull(VodResolutionBadge.of(576))
    }
}
