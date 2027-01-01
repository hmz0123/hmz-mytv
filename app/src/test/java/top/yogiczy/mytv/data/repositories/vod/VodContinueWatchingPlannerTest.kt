package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 首页「继续观看」关联规则回归：进度关联、无进度过滤、updatedAt 倒序与上限 8 条
 */
class VodContinueWatchingPlannerTest {

    private fun item(name: String, year: String = "2024") =
        VodPosterItem(name = name, year = year)

    private fun progress(
        vodKey: String,
        updatedAt: Long,
        positionMs: Long = 60_000L,
        durationMs: Long = 600_000L,
        episodeName: String = "第1集",
        episodeIndex: Int? = 0,
    ) = VodPlaybackProgress(
        vodKey = vodKey,
        episodeName = episodeName,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAt = updatedAt,
        episodeIndex = episodeIndex,
    )

    @Test
    fun `历史按 uniqueKey 关联最近进度并按 updatedAt 倒序`() {
        val history = listOf(item("西游记"), item("狂飙"), item("流浪地球"))
        val progressList = listOf(
            progress(VodPosterItem(name = "西游记", year = "2024").uniqueKey, updatedAt = 100L),
            progress(VodPosterItem(name = "狂飙", year = "2024").uniqueKey, updatedAt = 300L),
            progress(VodPosterItem(name = "流浪地球", year = "2024").uniqueKey, updatedAt = 200L),
        )

        val result = VodContinueWatchingPlanner.build(history, progressList)

        assertEquals(listOf("狂飙", "流浪地球", "西游记"), result.map { it.item.name })
    }

    @Test
    fun `过滤无播放进度与零进度条目`() {
        val history = listOf(item("西游记"), item("狂飙"), item("流浪地球"))
        val progressList = listOf(
            progress(VodPosterItem(name = "西游记", year = "2024").uniqueKey, updatedAt = 100L),
            // positionMs=0 视为未真正播放，不应进入继续观看
            progress(
                VodPosterItem(name = "狂飙", year = "2024").uniqueKey,
                updatedAt = 300L,
                positionMs = 0L,
            ),
            // 流浪地球 只有历史没有进度，应被过滤
        )

        val result = VodContinueWatchingPlanner.build(history, progressList)

        assertEquals(listOf("西游记"), result.map { it.item.name })
    }

    @Test
    fun `同片多集进度只取最新一条且最多保留八条`() {
        val history = (1..10).map { index -> item("剧集$index") }
        val progressList = buildList {
            history.forEach { movie ->
                val key = movie.uniqueKey
                add(progress(key, updatedAt = (movie.name.removePrefix("剧集").toLongOrNull() ?: 0L) * 10L))
            }
            // 同一影片再追加更早/更晚的另一集进度：只认 updatedAt 最大的一条
            val firstKey = history.first().uniqueKey
            add(progress(firstKey, updatedAt = 5L, episodeName = "第5集", episodeIndex = 4))
            add(progress(firstKey, updatedAt = 999L, episodeName = "第9集", episodeIndex = 8))
        }

        val result = VodContinueWatchingPlanner.build(history, progressList)

        assertEquals(8, result.size)
        // 剧集1 的最新进度被更新到 999，应排在首位，且 episodeName 取第9集
        assertEquals("剧集1", result.first().item.name)
        assertEquals("第9集", result.first().progress.episodeName)
        // 按 updatedAt 倒序截断：最早的两部（剧集2、剧集3）被截掉
        assertTrue(result.none { it.item.name == "剧集2" || it.item.name == "剧集3" })
    }

    @Test
    fun `进度角标文案区分分集与单集百分比`() {
        assertEquals(
            "看到 第12集",
            VodContinueWatchingPlanner.progressLabel(
                progress("k", updatedAt = 1L, episodeName = "第12集", episodeIndex = 11)
            ),
        )
        // 集名为「正片」且下标为 0：按单集显示已看百分比
        assertEquals(
            "已看 35%",
            VodContinueWatchingPlanner.progressLabel(
                progress(
                    "k", updatedAt = 1L, episodeName = "正片",
                    episodeIndex = 0, positionMs = 350_000L, durationMs = 1_000_000L,
                )
            ),
        )
        // 无时长信息时回退通用文案
        assertEquals(
            "继续观看",
            VodContinueWatchingPlanner.progressLabel(
                progress(
                    "k", updatedAt = 1L, episodeName = "正片",
                    episodeIndex = 0, positionMs = 1000L, durationMs = 0L,
                )
            ),
        )
    }
}
