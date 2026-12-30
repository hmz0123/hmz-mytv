package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPanInfo
import top.yogiczy.mytv.data.entities.VodPanProvider
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackRequest

/**
 * 点播换线路规划测试
 *
 * 覆盖两条核心约束：
 * 1. 换源必须继承播放进度（不再从头播）；
 * 2. 跨站集序/集名写法不一致时按「集名数字」对齐同一集，对不上才回落原下标。
 */
class VodLineSwitchPlannerTest {

    private fun episode(name: String, url: String) = VodEpisode(name = name, url = url)

    private val lineA = VodPlayLine(
        name = "线路A",
        episodes = listOf(
            episode("第01集", "https://a.example.com/1.m3u8"),
            episode("第02集", "https://a.example.com/2.m3u8"),
            episode("第03集", "https://a.example.com/3.m3u8"),
        ),
    )

    /** 目标线路集名写法不同（第1集）且集序被前置了一集特别篇 */
    private val lineB = VodPlayLine(
        name = "线路B",
        episodes = listOf(
            episode("特别篇", "https://b.example.com/sp.m3u8"),
            episode("第1集", "https://b.example.com/1.m3u8"),
            episode("第2集", "https://b.example.com/2.m3u8"),
            episode("第3集", "https://b.example.com/3.m3u8"),
        ),
    )

    /** ==================== 集对齐 ==================== */

    @Test
    fun `按集名数字对齐同一集而不是沿用原下标`() {
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/3.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 2,
        )

        val switched = VodLineSwitchPlanner.switchToLine(request, lineB, startPositionMs = 0L)

        // 当前是第03集（下标 2），线路B 的第3集在下标 3：必须按集名对齐到下标 3
        assertEquals(3, switched.episodeIndex)
        assertEquals("https://b.example.com/3.m3u8", switched.playUrl)
    }

    @Test
    fun `集名对不上时回落原下标并夹到合法范围`() {
        val episodes = listOf(
            episode("正片", "https://b.example.com/movie.m3u8"),
        )

        // 电影单集：集名里没有数字，集 key 自然退化为下标
        assertEquals(0, VodLineSwitchPlanner.resolveEpisodeIndex("正片", 0, episodes))
        // 原下标越界时夹到最后一集
        assertEquals(0, VodLineSwitchPlanner.resolveEpisodeIndex("第05集", 4, episodes))
        // 目标线路没有分集时返回 0，绝不抛异常
        assertEquals(0, VodLineSwitchPlanner.resolveEpisodeIndex("第01集", 0, emptyList()))
    }

    @Test
    fun `整条线路都不可播时保持原下标交由网盘面板拦截`() {
        val panLine = VodPlayLine(
            name = "网盘线路",
            pan = VodPanInfo(provider = VodPanProvider.BAIDU),
            episodes = listOf(
                episode("第01集", "https://pan.baidu.com/s/abcdef"),
                episode("第02集", "https://pan.baidu.com/s/ghijkl"),
            ),
        )
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/1.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 0,
        )

        val switched = VodLineSwitchPlanner.switchToLine(request, panLine, startPositionMs = 0L)

        // 两条都是网盘分享链接（不可播）：保持原下标，交由上层网盘说明面板拦截
        assertEquals("https://pan.baidu.com/s/abcdef", switched.playUrl)
        assertEquals(panLine.pan, switched.pan)
    }

    @Test
    fun `同名集是网盘分享链接时改用第一条可播直链`() {
        val panLine = VodPlayLine(
            name = "网盘线路",
            pan = VodPanInfo(provider = VodPanProvider.QUARK),
            episodes = listOf(
                episode("第01集", "https://pan.quark.cn/s/abcdef"),
                episode("第02集", "https://cdn.example.com/2.m3u8"),
            ),
        )
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/1.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 0,
        )

        val switched = VodLineSwitchPlanner.switchToLine(request, panLine, startPositionMs = 0L)

        // 第01集是分享链接（不可播）：改用该线路第一条可直接播放的直链
        assertEquals("https://cdn.example.com/2.m3u8", switched.playUrl)
        assertEquals(1, switched.episodeIndex)
    }

    /** ==================== 进度继承与候选线路 ==================== */

    @Test
    fun `换线继承传入的播放进度`() {
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/2.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 1,
        )

        val switched = VodLineSwitchPlanner.switchToLine(request, lineB, startPositionMs = 754_000L)

        assertEquals(754_000L, switched.startPositionMs)
        assertEquals("https://b.example.com/2.m3u8", switched.playUrl)
    }

    @Test
    fun `负数进度夹为0`() {
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/1.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 0,
        )

        val switched = VodLineSwitchPlanner.switchToLine(request, lineB, startPositionMs = -5000L)

        assertEquals(0L, switched.startPositionMs)
    }

    @Test
    fun `当前线路与目标线路都移出候选`() {
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/1.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 0,
            lines = listOf(lineA, lineB, lineA.copy(name = "线路C")),
        )

        val switched = VodLineSwitchPlanner.switchToLine(request, lineB, startPositionMs = 0L)

        assertEquals(listOf("线路C"), switched.lines.map { it.name })
    }

    @Test
    fun `手动换源时保留原线路作为候选`() {
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/1.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 0,
            lines = listOf(lineA, lineB, lineA.copy(name = "线路C")),
        )

        val switched = VodLineSwitchPlanner.switchToLine(
            request,
            lineB,
            startPositionMs = 0L,
            retainCurrentLine = true,
        )

        // 只移出目标线路：原线路仍然可切回
        assertEquals(listOf("线路A", "线路C"), switched.lines.map { it.name })
    }

    @Test
    fun `目标线路没有分集时返回空地址且不抛异常`() {
        val request = VodPlaybackRequest(
            lineName = "线路A",
            playUrl = "https://a.example.com/1.m3u8",
            episodes = lineA.episodes,
            episodeIndex = 0,
            lines = listOf(lineA),
        )

        val switched = VodLineSwitchPlanner.switchToLine(
            request,
            VodPlayLine(name = "空线路", episodes = emptyList()),
            startPositionMs = 1000L,
        )

        assertTrue(switched.playUrl.isBlank())
        assertEquals(0, switched.episodeIndex)
        assertEquals("空线路", switched.lineName)
    }
}
