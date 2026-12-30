package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 观看历史「直达续播」规划测试
 *
 * 覆盖：有有效直链才直达、旧 JSON（无 playUrl）回详情页、
 * 分集与集下标沿用进度（保证「集 key」不变）、候选线路留空（失效即回退详情页）。
 */
class VodHistoryResumePlannerTest {

    private val item = VodPosterItem(name = "星际穿越", year = "2014")

    private fun progress(
        playUrl: String? = "https://cdn.example.com/movie.m3u8",
        lineName: String? = "线路A",
        episodeName: String = "正片",
        episodeIndex: Int? = 0,
        positionMs: Long = 1_800_000L,
    ) = VodPlaybackProgress(
        vodKey = item.uniqueKey,
        episodeKey = "1",
        title = item.name,
        episodeName = episodeName,
        positionMs = positionMs,
        durationMs = 7_200_000L,
        updatedAt = 1L,
        lineName = lineName,
        playUrl = playUrl,
        episodeIndex = episodeIndex,
    )

    @Test
    fun `有有效直链时构造直达续播请求`() {
        val request = VodHistoryResumePlanner.buildRequest(item, progress())

        assertTrue(request != null)
        requireNotNull(request)
        assertEquals(item.uniqueKey, request.vodKey)
        assertEquals("星际穿越", request.title)
        assertEquals("线路A", request.lineName)
        assertEquals("https://cdn.example.com/movie.m3u8", request.playUrl)
        assertEquals(1_800_000L, request.startPositionMs)
        // 历史里只有这一条线路：候选留空，失效即「全部失败」→ 回退详情页
        assertTrue(request.lines.isEmpty())
        assertEquals(1, request.episodes.size)
        assertEquals("正片", request.episodes.first().name)
    }

    @Test
    fun `旧JSON没有playUrl时回详情页`() {
        // 旧版本落库的进度没有 playUrl 字段（默认 null）
        val legacy = VodPlaybackProgress(
            vodKey = item.uniqueKey,
            episodeKey = "1",
            title = item.name,
            episodeName = "正片",
            positionMs = 60_000L,
            updatedAt = 1L,
        )

        assertFalse(VodHistoryResumePlanner.isDirectResumable(legacy))
        assertNull(VodHistoryResumePlanner.buildRequest(item, legacy))
        assertNull(VodHistoryResumePlanner.buildRequest(item, null))
    }

    @Test
    fun `空地址与非http地址不直达`() {
        assertFalse(VodHistoryResumePlanner.isDirectResumable(progress(playUrl = "")))
        assertFalse(VodHistoryResumePlanner.isDirectResumable(progress(playUrl = "   ")))
        assertFalse(VodHistoryResumePlanner.isDirectResumable(progress(playUrl = "ftp://x/y.m3u8")))
        assertFalse(VodHistoryResumePlanner.isDirectResumable(progress(playUrl = "pan.baidu.com/s/abc")))
        assertTrue(VodHistoryResumePlanner.isDirectResumable(progress(playUrl = "http://x/y.m3u8")))
    }

    @Test
    fun `集下标与集名沿用进度保证集key不变`() {
        val request = VodHistoryResumePlanner.buildRequest(
            item,
            progress(episodeName = "第03集", episodeIndex = 2),
        )

        requireNotNull(request)
        assertEquals(2, request.episodeIndex)
        assertEquals("第03集", request.currentEpisode.name)
        assertEquals(
            VodPlaybackProgress.episodeKeyOf("第03集", 2),
            VodPlaybackProgress.episodeKeyOf(request.currentEpisode.name, request.episodeIndex),
        )
    }

    @Test
    fun `缺失线路名与集下标时使用安全默认值`() {
        val request = VodHistoryResumePlanner.buildRequest(
            item,
            progress(lineName = null, episodeIndex = null, episodeName = "", positionMs = -5L),
        )

        requireNotNull(request)
        assertEquals("", request.lineName)
        assertEquals(0, request.episodeIndex)
        assertEquals("正片", request.currentEpisode.name)
        // 负数进度夹为 0
        assertEquals(0L, request.startPositionMs)
    }
}
