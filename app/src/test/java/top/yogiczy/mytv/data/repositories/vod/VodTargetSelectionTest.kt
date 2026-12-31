package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem

/**
 * 目标卡片选择与搜索结果目标排序回归（真机《末代皇帝》：1987 电影被同名 28 集剧集抢占）
 */
class VodTargetSelectionTest {

    private fun card(
        name: String,
        year: String,
        contentType: String,
        lines: Int = 1,
    ) = VodAggregatedItem(
        name = name,
        year = year,
        contentType = contentType,
        mergeKey = "$name|$year",
        lines = List(lines) { index ->
            VodItem(
                name = name,
                year = year,
                apiUrl = "api$index",
                apiName = "api$index",
                vodId = "id$index",
                playUrl = "api$index/play",
            )
        },
    )

    @Test
    fun `1987 剧集卡先到 1987 电影卡后到时 电影目标必须选中电影卡`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 6)
        val movie = card("末代皇帝", "1987", "电影")

        // 顺序即到达顺序：剧集卡在前，不能因为年份相同就被选中
        val target = VodMerger.selectTargetCard(
            candidates = listOf(series, movie),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
        )
        assertSame(movie, target)
    }

    @Test
    fun `电影卡年份为空时 电影目标仍优先选中电影卡`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 6)
        val movie = card("末代皇帝", "", "电影")

        val target = VodMerger.selectTargetCard(
            candidates = listOf(series, movie),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
        )
        assertSame(movie, target)
    }

    @Test
    fun `没有任何形态兼容卡片时 回退到年份匹配卡`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 6)
        val other = card("末代皇帝", "2010", "剧集", lines = 3)

        val target = VodMerger.selectTargetCard(
            candidates = listOf(other, series),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
        )
        assertSame(series, target)
    }

    @Test
    fun `候选卡列表不再剔除形态降权卡 电影卡居前剧集卡沉底保留`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 6)
        val movie = card("末代皇帝", "1987", "电影")
        val other = card("末代皇帝", "2010", "电影")

        val candidates = VodMerger.selectTargetCandidates(
            candidates = listOf(series, movie, other),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
            limit = 3,
        )
        // 首个仍是年份+形态双重匹配的电影卡；剧集卡只降权沉底，不再整卡剔除
        assertSame(movie, candidates[0])
        assertSame(other, candidates[1])
        assertSame(series, candidates[2])
        assertEquals(3, candidates.size)
    }

    @Test
    fun `精确名剧集卡与带后缀正片卡并存时全部保留且正片卡排第一`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 3)
        val suffixedMovie = card("末代皇帝 电影版", "", "电影", lines = 7)

        val candidates = VodMerger.selectTargetCandidates(
            candidates = listOf(series, suffixedMovie),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
            limit = 6,
        )
        // 搜索页能展示的带后缀正片卡必须进候选池，且显式电影卡即使空年份也排在剧集卡之前
        assertEquals(2, candidates.size)
        assertSame(suffixedMovie, candidates[0])
        assertSame(series, candidates[1])
    }

    @Test
    fun `空年份电影卡排在同年未知与剧集卡之前`() {
        val unknown = card("末代皇帝", "1987", "")
        val series = card("末代皇帝", "1987", "剧集", lines = 28)
        val emptyYearMovie = card("末代皇帝", "", "电影", lines = 7)

        val candidates = VodMerger.selectTargetCandidates(
            candidates = listOf(series, unknown, emptyYearMovie),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
            limit = 6,
        )
        assertEquals(3, candidates.size)
        assertSame(emptyYearMovie, candidates[0])
        assertSame(unknown, candidates[1])
        assertSame(series, candidates[2])
    }

    @Test
    fun `无目标年份与形态时优先清洗片名完全一致的卡片`() {
        val fuzzy = card("末代皇帝 电视剧版", "", "")
        val exact = card("末代皇帝", "", "")

        // 没有目标提示时不做年份/形态偏好，但清洗片名完全一致的卡片优先（与改动前一致）
        val target = VodMerger.selectTargetCard(
            candidates = listOf(fuzzy, exact),
            keyword = "末代皇帝",
        )
        assertSame(exact, target)
    }

    @Test
    fun `候选为空或与关键词无关时返回 null`() {
        assertNull(VodMerger.selectTargetCard(emptyList(), "末代皇帝", "1987", "电影"))
        assertNull(
            VodMerger.selectTargetCard(listOf(card("霸王别姬", "1993", "电影")), "末代皇帝", "1987", "电影")
        )
    }

    @Test
    fun `搜索结果按年份与形态双重匹配置顶且不删卡片`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 6)
        val movie = card("末代皇帝", "1987", "电影")
        val other = card("末代皇帝", "2010", "剧集", lines = 2)

        val sorted = VodMerger.sortByTargetMatch(
            itemList = listOf(series, other, movie),
            targetYear = "1987",
            contentType = "电影",
        )
        assertEquals(3, sorted.size)
        assertSame(movie, sorted[0])
        // 形态不兼容的剧集卡沉底，但仍保留
        assertTrue(sorted.indexOf(series) > 0)
        assertTrue(sorted.containsAll(listOf(series, movie, other)))
    }

    @Test
    fun `无目标提示时排序保持原相关度次序`() {
        val list = listOf(card("末代皇帝", "1987", "剧集"), card("末代皇帝", "1987", "电影"))
        assertEquals(list, VodMerger.sortByTargetMatch(list))
    }

    @Test
    fun `remarks 出现已完结判为剧集 正片仍为电影`() {
        val finished = VodItem(name = "末代皇帝", remarks = "已完结")
        val plainFinished = VodItem(name = "末代皇帝", remarks = "完结")
        val feature = VodItem(name = "末代皇帝", remarks = "正片")

        assertEquals(VodMerger.VodForm.SERIES, VodMerger.formOf(finished))
        assertEquals(VodMerger.VodForm.SERIES, VodMerger.formOf(plainFinished))
        assertEquals(VodMerger.VodForm.MOVIE, VodMerger.formOf(feature))
    }

    @Test
    fun `归并后完结剧集条目不会被标成电影形态`() {
        val merged = VodMerger.merge(
            listOf(
                VodItem(name = "末代皇帝", year = "1987", remarks = "已完结", apiUrl = "a", apiName = "a", vodId = "1"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("剧集", merged[0].contentType)
    }

    @Test
    fun `没有任何形态兼容卡时顺延名单回退全部同名卡`() {
        val series = card("末代皇帝", "1987", "剧集", lines = 6)
        val other = card("末代皇帝", "2010", "剧集", lines = 3)

        val candidates = VodMerger.selectTargetCandidates(
            candidates = listOf(other, series),
            keyword = "末代皇帝",
            targetYear = "1987",
            contentType = "电影",
            limit = 2,
        )
        assertSame(series, candidates.first())
        assertEquals(2, candidates.size)
    }

    @Test
    fun `候选卡数量受limit限制`() {
        val cards = listOf(
            card("末代皇帝", "1987", "电影"),
            card("末代皇帝", "1986", "电影"),
            card("末代皇帝", "1985", "电影"),
        )
        assertEquals(1, VodMerger.selectTargetCandidates(cards, "末代皇帝", "1987", "电影", limit = 1).size)
        assertEquals(2, VodMerger.selectTargetCandidates(cards, "末代皇帝", "1987", "电影", limit = 2).size)
        assertTrue(VodMerger.selectTargetCandidates(cards, "末代皇帝", "1987", "电影", limit = 0).isEmpty())
    }

    @Test
    fun `只有明确电影或单集可走直链秒开 剧集与未知形态必须解析分集`() {
        assertTrue(VodMerger.isExplicitMovieOrSingle(VodItem(name = "末代皇帝", remarks = "正片")))
        assertTrue(VodMerger.isExplicitMovieOrSingle(VodItem(name = "末代皇帝", remarks = "全1集")))
        assertFalse(VodMerger.isExplicitMovieOrSingle(VodItem(name = "末代皇帝", remarks = "全16集")))
        assertFalse(VodMerger.isExplicitMovieOrSingle(VodItem(name = "末代皇帝", remarks = "更新至16集")))
        assertFalse(VodMerger.isExplicitMovieOrSingle(VodItem(name = "末代皇帝", remarks = "HD")))
    }
}
