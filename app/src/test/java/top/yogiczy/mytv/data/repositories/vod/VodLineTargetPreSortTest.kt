package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodItem

/**
 * 详情页拉取分集前的线路预排序回归
 *
 * 背景：同一张聚合卡片的线路按源到达顺序排列，`take(N)` 截断时正片源可能排在第 N 条之后，
 * 详情页就永远拉不到正片（真机《末代皇帝》）。
 */
class VodLineTargetPreSortTest {

    private fun line(
        api: String,
        remarks: String = "",
        year: String = "1987",
    ) = VodItem(
        name = "末代皇帝",
        year = year,
        apiUrl = api,
        apiName = api,
        vodId = api,
        playUrl = "$api/play",
        remarks = remarks,
    )

    @Test
    fun `电影目标下正片与集数不超2的源排前 剧集信号排后`() {
        val series = line("a", "全28集")
        val updating = line("b", "更新至28集")
        val feature = line("c", "正片")
        val oneEpisode = line("d", "全1集")

        val sorted = VodMerger.sortLinesForTarget(
            lines = listOf(series, updating, feature, oneEpisode),
            targetYear = "1987",
            contentType = "电影",
        )

        // 正片/≤2 集在前，剧集信号在后，同级保持到达顺序
        assertEquals(listOf("c", "d", "a", "b"), sorted.map { it.apiUrl })
    }

    @Test
    fun `电影目标下异年线路沉底`() {
        val otherYear = line("a", "正片", year = "2010")
        val targetYear = line("b", "正片", year = "1987")
        val series = line("c", "全28集", year = "1987")

        val sorted = VodMerger.sortLinesForTarget(
            lines = listOf(otherYear, series, targetYear),
            targetYear = "1987",
            contentType = "电影",
        )

        assertEquals(listOf("b", "c", "a"), sorted.map { it.apiUrl })
    }

    @Test
    fun `同级保持源到达顺序`() {
        val first = line("a", "正片")
        val second = line("b", "正片")
        val third = line("c", "HD")

        val sorted = VodMerger.sortLinesForTarget(
            lines = listOf(first, second, third),
            targetYear = "1987",
            contentType = "电影",
        )

        assertEquals(listOf("a", "b", "c"), sorted.map { it.apiUrl })
    }

    @Test
    fun `非电影目标沿用展示档位口径`() {
        val lines = listOf(line("a", "全28集"), line("b", "正片"))

        assertEquals(
            VodMerger.sortLinesForDisplay(lines, "1987"),
            VodMerger.sortLinesForTarget(lines, "1987", "剧集"),
        )
        assertEquals(
            VodMerger.sortLinesForDisplay(lines, "1987"),
            VodMerger.sortLinesForTarget(lines, "1987", null),
        )
    }

    @Test
    fun `空列表与缺省参数不抛异常`() {
        assertEquals(emptyList<VodItem>(), VodMerger.sortLinesForTarget(emptyList(), "1987", "电影"))
        val lines = listOf(line("a", "全28集"))
        assertEquals(lines, VodMerger.sortLinesForTarget(lines))
    }
}
