package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 历史直达续播后台回填分集回归：线路匹配、集名对齐、保持当前播放地址不变
 */
class VodHistoryBackfillTest {

    private fun item() = VodPosterItem(name = "西游记", year = "1986", contentType = "剧集")

    private fun historyRequest(
        episodeName: String = "第02集",
        episodeIndex: Int = 1,
        playUrl: String = "https://a/ep2.m3u8",
        lineName: String = "线路A",
    ) = VodHistoryResumePlanner.buildRequest(
        item = item(),
        progress = VodPlaybackProgress(
            vodKey = item().uniqueKey,
            episodeKey = "2",
            title = "西游记",
            episodeName = episodeName,
            positionMs = 120_000L,
            durationMs = 2_400_000L,
            updatedAt = 10L,
            lineName = lineName,
            playUrl = playUrl,
            episodeIndex = episodeIndex,
        ),
    )!!

    @Test
    fun `按线路名匹配并回填分集保持当前播放地址不变`() {
        val current = historyRequest()
        assertNotNull(current)
        assertEquals(1, current.episodes.size)
        assertTrue(!current.hasMultipleEpisode)

        val fetched = listOf(
            VodPlayLine(
                name = "线路A",
                episodes = listOf(
                    VodEpisode("第01集", "https://a/ep1.m3u8"),
                    VodEpisode("第02集", "https://a/ep2.m3u8"),
                    VodEpisode("第03集", "https://a/ep3.m3u8"),
                ),
            ),
            VodPlayLine(
                name = "线路B",
                episodes = listOf(VodEpisode("第1集", "https://b/ep1.m3u8")),
            ),
        )

        val merged = VodHistoryResumePlanner.mergeBackfill(current, fetched)
        assertNotNull(merged)
        assertEquals(3, merged!!.episodes.size)
        assertEquals(true, merged.hasMultipleEpisode)
        assertEquals(1, merged.episodeIndex)
        // 当前正在播放的地址/线路/片名不变，不打断播放
        assertEquals(current.playUrl, merged.playUrl)
        assertEquals(current.lineName, merged.lineName)
        assertEquals(current.title, merged.title)
        assertEquals(current.vodKey, merged.vodKey)
        assertEquals(fetched, merged.lines)
    }

    @Test
    fun `集名写法不同时按集名数字对齐集下标`() {
        val current = historyRequest(
            episodeName = "第2集",
            episodeIndex = 0,
            playUrl = "https://a/2.m3u8",
        )
        val fetched = listOf(
            VodPlayLine(
                name = "线路A",
                episodes = listOf(
                    VodEpisode("第1集", "https://a/1.m3u8"),
                    VodEpisode("第02集", "https://a/2.m3u8"),
                ),
            ),
        )

        val merged = VodHistoryResumePlanner.mergeBackfill(current, fetched)
        assertNotNull(merged)
        assertEquals(1, merged!!.episodeIndex)
        assertEquals("第02集", merged.currentEpisode.name)
    }

    @Test
    fun `线路名对不上时按当前播放地址匹配线路`() {
        val current = historyRequest(lineName = "已改名线路", playUrl = "https://b/ep2.m3u8")
        val fetched = listOf(
            VodPlayLine(
                name = "线路A",
                episodes = listOf(VodEpisode("第1集", "https://a/1.m3u8")),
            ),
            VodPlayLine(
                name = "线路B",
                episodes = listOf(
                    VodEpisode("第1集", "https://b/ep1.m3u8"),
                    VodEpisode("第2集", "https://b/ep2.m3u8"),
                ),
            ),
        )

        val merged = VodHistoryResumePlanner.mergeBackfill(current, fetched)
        assertNotNull(merged)
        assertEquals(2, merged!!.episodes.size)
        assertEquals(1, merged.episodeIndex)
        assertEquals("线路B", merged.lines[1].name)
    }

    @Test
    fun `无可用分集时返回空不回填`() {
        val current = historyRequest()
        assertNull(VodHistoryResumePlanner.mergeBackfill(current, emptyList()))
        assertNull(
            VodHistoryResumePlanner.mergeBackfill(
                current,
                listOf(VodPlayLine(name = "空线路", episodes = emptyList())),
            )
        )
    }
}
