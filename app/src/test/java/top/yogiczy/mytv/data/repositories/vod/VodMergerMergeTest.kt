package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem

/**
 * 两阶段归并回归：空年份流式回填、年份/形态冲突隔离、展示字段优选与线路优排
 */
class VodMergerMergeTest {

    private fun item(
        name: String,
        year: String = "",
        api: String = "api",
        poster: String = "",
        remarks: String = "",
        description: String = "",
    ) = VodItem(name = name, year = year, apiUrl = api, apiName = api, poster = poster,
        remarks = remarks, description = description, vodId = api, playUrl = "$api/play")

    @Test
    fun `空年份先到 明确年份后到时原地回填且稳定 key 不变`() {
        val first = VodMerger.merge(listOf(item("三体", api = "a"), item("三体", api = "b")))
        assertEquals(1, first.size)
        assertEquals("三体|", first[0].stableKey)
        assertEquals("", first[0].year)

        // 流式累积列表：新到的明确年份条目触发重算，卡片不能被重建
        val second = VodMerger.merge(
            listOf(item("三体", api = "a"), item("三体", api = "b"), item("三体", "2023", api = "c"))
        )
        assertEquals(1, second.size)
        assertEquals("三体|", second[0].stableKey)
        assertEquals("2023", second[0].year)
        assertEquals(3, second[0].lineCount)
    }

    @Test
    fun `明确年份先到时空年份条目回填进同一组`() {
        val merged = VodMerger.merge(
            listOf(item("三体", "2023", api = "a"), item("三体", api = "b"))
        )
        assertEquals(1, merged.size)
        assertEquals("三体|2023", merged[0].stableKey)
        assertEquals(2, merged[0].lineCount)
    }

    @Test
    fun `年份不同禁止合并`() {
        val merged = VodMerger.merge(
            listOf(item("同名", "2016", api = "a"), item("同名", "2024", api = "b"))
        )
        assertEquals(2, merged.size)
        assertEquals(setOf("2016", "2024"), merged.map { it.year }.toSet())
    }

    @Test
    fun `空年份先到后出现两个不同年份时仍隔离年份`() {
        val merged = VodMerger.merge(
            listOf(
                item("同名", api = "a"),
                item("同名", "2024", api = "b"),
                item("同名", "2016", api = "c"),
            )
        )
        assertEquals(2, merged.size)
        assertEquals("同名|", merged[0].stableKey)
        assertEquals("2024", merged[0].year)
        assertEquals("2016", merged[1].year)
    }

    @Test
    fun `电影与多集剧形态冲突禁止合并`() {
        val merged = VodMerger.merge(
            listOf(
                item("同名", "2024", api = "a", remarks = "正片"),
                item("同名", "2024", api = "b", remarks = "更新至12集"),
            )
        )
        assertEquals(2, merged.size)
        assertTrue(merged.all { it.lineCount == 1 })
    }

    @Test
    fun `季数身份不同不会被空年份回填合并`() {
        val merged = VodMerger.merge(
            listOf(item("庆余年", api = "a"), item("庆余年 第二季", "2024", api = "b"))
        )
        assertEquals(2, merged.size)
        assertEquals("", merged[0].year)
        assertEquals("2024", merged[1].year)
    }

    @Test
    fun `展示字段整体取自质量分最高的主条目`() {
        val merged = VodMerger.merge(
            listOf(
                item("三体", api = "a", poster = "https://p/thumb_100x150.jpg", description = "短"),
                item("三体", "2023", api = "b", poster = "https://p/hd.jpg",
                    description = "很长很长的简介内容用于验证主条目优选", remarks = "全30集"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("2023", merged[0].year)
        assertEquals("https://p/hd.jpg", merged[0].poster)
        assertEquals("很长很长的简介内容用于验证主条目优选", merged[0].description)
        assertEquals("全30集", merged[0].remarks)
        assertEquals(2, merged[0].lineCount)
    }

    @Test
    fun `同匹配度下线路多的排在前面`() {
        val few = VodAggregatedItem(name = "三体", lines = listOf(item("三体", api = "a")))
        val many = VodAggregatedItem(name = "三体第二季", lines = listOf(
            item("三体第二季", api = "b"), item("三体第二季", api = "c"),
        ))
        // 匹配度优先级仍高于线路数：完全同名（rank 0）排在「三体第二季」（rank 1）之前
        val sorted = VodMerger.sortByRelevance(listOf(many, few), "三体")
        assertEquals(1, sorted[0].lineCount)
        assertEquals("三体", sorted[0].name)

        val sameRank = VodMerger.sortByRelevance(
            listOf(VodAggregatedItem(name = "测试", lines = listOf(item("测试", api = "a"))),
                VodAggregatedItem(name = "测试", lines = listOf(item("测试", api = "b"), item("测试", api = "c")))),
            "测试",
        )
        assertEquals(2, sameRank[0].lineCount)
    }
}
