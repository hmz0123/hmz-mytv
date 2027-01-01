package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodAggregatedItem

/**
 * 搜索结果类型分类、数量统计与筛选回退回归
 */
class VodGenreTest {

    private fun card(
        name: String,
        contentType: String = "",
        remarks: String = "",
        year: String = "2024",
    ) = VodAggregatedItem(name = name, year = year, contentType = contentType, remarks = remarks)

    @Test
    fun `类型分类识别电视剧电影动漫综艺与未分类`() {
        assertEquals(VodGenre.MOVIE, VodGenreClassifier.classify(card("流浪地球", contentType = "电影")))
        assertEquals(VodGenre.TV, VodGenreClassifier.classify(card("西游记", contentType = "剧集")))
        assertEquals(VodGenre.ANIME, VodGenreClassifier.classify(card("西游记动画版", contentType = "剧集")))
        assertEquals(VodGenre.ANIME, VodGenreClassifier.classify(card("某日漫", remarks = "更新至12集 番剧")))
        assertEquals(VodGenre.VARIETY, VodGenreClassifier.classify(card("某晚会", contentType = "剧集", remarks = "综艺")))
        assertEquals(VodGenre.OTHER, VodGenreClassifier.classify(card("未知形态影片")))
    }

    @Test
    fun `动漫综艺关键词优先于 contentType`() {
        // contentType=电影 但片名/备注带动画或综艺信号时按关键词归类
        assertEquals(VodGenre.ANIME, VodGenreClassifier.classify(card("剧场版动画合集", contentType = "电影")))
        assertEquals(VodGenre.VARIETY, VodGenreClassifier.classify(card("脱口秀大会", contentType = "电影")))
    }

    @Test
    fun `胶囊数量统计按固定顺序且隐藏零条类型`() {
        val items = listOf(
            card("西游记", contentType = "剧集"),
            card("西游记之大圣归来", contentType = "电影"),
            card("西游记动画", contentType = "剧集"),
            card("西游记动画2", contentType = "剧集"),
            card("西游记动画3", contentType = "剧集"),
        )

        val tabs = VodGenreClassifier.tabs(items)

        // 全部固定首位，其后只出现有结果的类型，顺序 电影→电视剧→动漫→综艺→其他
        assertEquals(
            listOf(
                VodGenre.ALL to 5,
                VodGenre.MOVIE to 1,
                VodGenre.TV to 1,
                VodGenre.ANIME to 3,
            ),
            tabs.map { it.genre to it.count },
        )
        assertFalse(tabs.any { it.genre == VodGenre.VARIETY || it.genre == VodGenre.OTHER })
    }

    @Test
    fun `单一类型时整排胶囊隐藏`() {
        val onlyMovies = listOf(
            card("电影A", contentType = "电影"),
            card("电影B", contentType = "电影"),
        )
        assertFalse(VodGenreClassifier.hasFilterChoices(onlyMovies))
        assertFalse(VodGenreClassifier.hasFilterChoices(emptyList()))

        val mixed = onlyMovies + card("剧集A", contentType = "剧集")
        assertTrue(VodGenreClassifier.hasFilterChoices(mixed))
    }

    @Test
    fun `按类型本地过滤保持原顺序且全部返回原列表`() {
        val items = listOf(
            card("西游记", contentType = "剧集"),
            card("西游记之大圣归来", contentType = "电影"),
            card("西游记动画", contentType = "剧集"),
        )

        val movies = VodGenreClassifier.filter(items, VodGenre.MOVIE)
        assertEquals(listOf("西游记之大圣归来"), movies.map { it.name })

        val anime = VodGenreClassifier.filter(items, VodGenre.ANIME)
        assertEquals(listOf("西游记动画"), anime.map { it.name })

        val all = VodGenreClassifier.filter(items, VodGenre.ALL)
        assertEquals(items, all)
    }

    @Test
    fun `结果变化后选中类型归零自动回退全部`() {
        val mixed = listOf(
            card("西游记", contentType = "剧集"),
            card("西游记动画", contentType = "剧集"),
        )
        // 当前选中动漫且仍有动漫结果时保持选中
        assertEquals(VodGenre.ANIME, VodGenreClassifier.resolveSelection(VodGenre.ANIME, mixed))
        // 流式结果重排后动漫归零：自动回退「全部」，避免展示空列表
        val noAnime = listOf(card("西游记", contentType = "剧集"))
        assertEquals(VodGenre.ALL, VodGenreClassifier.resolveSelection(VodGenre.ANIME, noAnime))
        // 「全部」始终保持不变
        assertEquals(VodGenre.ALL, VodGenreClassifier.resolveSelection(VodGenre.ALL, mixed))
    }

    @Test
    fun `类型胶囊栏一旦出现即锁存显示直至显式复位`() {
        val latch = VodGenreBarLatch()
        val singleType = listOf(card("西游记", contentType = "剧集"))
        val mixed = singleType + listOf(card("西游记之大圣归来", contentType = "电影"))

        // 初始只有单一类型：不显示
        assertFalse(latch.update(singleType))
        assertFalse(latch.isLatched)

        // 流式批次补到多类型：显示并锁定
        assertTrue(latch.update(mixed))
        assertTrue(latch.isLatched)

        // 后续批次又只剩单一类型：仍保持显示，避免胶囊栏与下方网格上下跳动
        assertTrue(latch.update(singleType))
        assertTrue(latch.isLatched)

        // 清空/新搜索/切换匹配模式复位后才允许重新隐藏
        latch.reset()
        assertFalse(latch.isLatched)
        assertFalse(latch.update(singleType))
        assertTrue(latch.update(mixed))
    }
}
