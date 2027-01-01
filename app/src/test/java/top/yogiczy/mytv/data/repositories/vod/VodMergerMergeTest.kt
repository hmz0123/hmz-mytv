package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `年份不同禁止合并且两张卡各自保留有效线路`() {
        val merged = VodMerger.merge(
            listOf(item("同名", "2016", api = "a"), item("同名", "2024", api = "b"))
        )
        assertEquals(2, merged.size)
        assertEquals(setOf("2016", "2024"), merged.map { it.year }.toSet())
        assertTrue(merged.all { it.lineCount == 1 })
        assertEquals("2024", merged[0].year)
        assertEquals("2016", merged[1].year)
    }

    @Test
    fun `先到2025后到2023流式累积两张卡同时保留且线路完整`() {
        val accumulated = mutableListOf<VodItem>()
        val first = listOf(item("狂飙", "2025", api = "a", remarks = "更新至30集"))
        assertEquals(listOf("a"), VodMerger.acceptedSubLines(accumulated, first).map { it.apiUrl })
        accumulated.addAll(first)

        val incoming = listOf(item("狂飙", "2023", api = "b", remarks = "全39集"))
        // 先到的锚点年份是 2025，后到的 2023 条目必须被采纳而不是整批丢弃
        assertEquals(listOf("b"), VodMerger.acceptedSubLines(accumulated, incoming).map { it.apiUrl })
        accumulated.addAll(incoming)

        val merged = VodMerger.merge(accumulated, "狂飙")
        assertEquals(2, merged.size)
        assertEquals(listOf("2025", "2023"), merged.map { it.year })
        assertEquals(setOf("狂飙|2025", "狂飙|2023"), merged.map { it.stableKey }.toSet())
        assertTrue(merged.all { it.lineCount == 1 })
        assertEquals("更新至30集", merged[0].episodeHint)
        assertEquals("全39集", merged[1].episodeHint)
    }

    @Test
    fun `同片名异年卡片按年份线路数与剧集完整性稳定排序`() {
        val updating = VodAggregatedItem(
            name = "狂飙", year = "2023", mergeKey = "狂飙|2023|updating",
            lines = listOf(item("狂飙", "2023", api = "u1"), item("狂飙", "2023", api = "u2")),
            contentType = "剧集", maxEpisodeCount = 30, episodeHint = "更新至30集",
        )
        val complete = VodAggregatedItem(
            name = "狂飙", year = "2023", mergeKey = "狂飙|2023|complete",
            lines = listOf(item("狂飙", "2023", api = "c1"), item("狂飙", "2023", api = "c2")),
            contentType = "剧集", maxEpisodeCount = 39, episodeHint = "全39集",
        )
        val movie = VodAggregatedItem(
            name = "狂飙", year = "2023", mergeKey = "狂飙|2023|movie",
            lines = listOf(item("狂飙", "2023", api = "m1"), item("狂飙", "2023", api = "m2")),
            contentType = "电影", episodeHint = "正片",
        )
        val unknown = VodAggregatedItem(
            name = "狂飙", year = "2023", mergeKey = "狂飙|2023|unknown",
            lines = listOf(item("狂飙", "2023", api = "x1"), item("狂飙", "2023", api = "x2")),
        )
        val newer = VodAggregatedItem(
            name = "狂飙", year = "2025", mergeKey = "狂飙|2025",
            lines = listOf(item("狂飙", "2025", api = "n1")),
            contentType = "剧集", maxEpisodeCount = 30, episodeHint = "更新至30集",
        )
        val noYear = VodAggregatedItem(
            name = "狂飙", year = "", mergeKey = "狂飙||pending",
            lines = listOf(item("狂飙", api = "y1"), item("狂飙", api = "y2")),
            contentType = "剧集", maxEpisodeCount = 39, episodeHint = "全39集",
        )

        val sorted = VodMerger.sortByRelevance(
            listOf(updating, complete, movie, unknown, newer, noYear), "狂飙"
        )
        // 年份新→旧优先（新年份即使线路更少也靠前），空年份置后；
        // 同年同线路数时按完整性：全集 > 更新中 > 正片/电影 > 未知。
        assertEquals(listOf(newer, complete, updating, movie, unknown, noYear), sorted)
    }

    @Test
    fun `空年份先到后出现两个不同年份时年份与空年份条目三方隔离`() {
        val merged = VodMerger.merge(
            listOf(
                item("同名", api = "a"),
                item("同名", "2024", api = "b"),
                item("同名", "2016", api = "c"),
            )
        )
        // 同身份存在两个明确年份组时，空年份条目不能猜着回填，独立成卡
        assertEquals(3, merged.size)
        assertEquals(setOf("", "2024", "2016"), merged.map { it.year }.toSet())
        assertEquals(1, merged.count { it.stableKey == "同名||pending" })
        assertEquals(listOf("2024", "2016", ""), merged.map { it.year })
        assertTrue(merged.all { it.lineCount == 1 })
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
    fun `形态一致时空年份仍回填唯一明确年份组且稳定 key 不变`() {
        val merged = VodMerger.merge(
            listOf(
                item("美丽人生", api = "a"),
                item("美丽人生", "1997", api = "b", remarks = "正片"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("美丽人生|", merged[0].stableKey)
        assertEquals("1997", merged[0].year)
        assertEquals(2, merged[0].lineCount)
        assertEquals("电影", merged[0].contentType)
    }

    @Test
    fun `空年份带多集信号与电影组互斥`() {
        val merged = VodMerger.merge(
            listOf(
                item("美丽人生", "1997", api = "a", remarks = "正片"),
                item("美丽人生", api = "b", remarks = "更新至50集"),
            )
        )
        assertEquals(2, merged.size)
        assertEquals("电影", merged[0].contentType)
        assertEquals("剧集", merged[1].contentType)
        assertEquals("", merged[1].year)
    }

    @Test
    fun `空年份带电影信号与剧集组互斥`() {
        val merged = VodMerger.merge(
            listOf(
                item("美丽人生", "2010", api = "a", remarks = "全50集"),
                item("美丽人生", api = "b", remarks = "正片"),
            )
        )
        assertEquals(2, merged.size)
        assertEquals("剧集", merged[0].contentType)
        assertEquals("电影", merged[1].contentType)
    }

    @Test
    fun `锚点年份一致的条目优先作主条目`() {
        val merged = VodMerger.merge(
            listOf(
                item("美丽人生", "1997", api = "a"),
                item("美丽人生", api = "b", poster = "https://p/hd.jpg",
                    description = "很长很长的简介内容用于抢占主条目", remarks = "正片"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("1997", merged[0].year)
        // 展示字段整体取自同一个主条目：不能被空年份条目的高清海报抢走
        assertEquals("", merged[0].poster)
    }

    @Test
    fun `内容类型与集数提示外显并可用于形态筛选`() {
        val merged = VodMerger.merge(
            listOf(item("美丽人生", "2010", api = "a", remarks = "全50集"))
        )
        assertEquals("剧集", merged[0].contentType)
        assertEquals(50, merged[0].maxEpisodeCount)
        assertEquals("全50集", merged[0].episodeHint)
        assertTrue(VodMerger.isFormCompatible(merged[0], "剧集"))
        assertFalse(VodMerger.isFormCompatible(merged[0], "电影"))
    }

    @Test
    fun `线路按目标年份正片未知多集剧四档稳定排序且异年沉底`() {
        val lines = listOf(
            item("美丽人生", api = "s", remarks = "全50集"),      // 多集剧
            item("美丽人生", api = "u"),                        // 未知形态
            item("美丽人生", api = "m", remarks = "正片"),       // 单集正片
            item("美丽人生", "1997", api = "a", remarks = "正片"), // 目标年份匹配
            item("美丽人生", "2016", api = "b"),                 // 异年沉底
        )
        assertEquals(
            listOf("a", "m", "u", "s", "b"),
            VodMerger.sortLinesForDisplay(lines, "1997").map { it.apiUrl },
        )
        // 无目标年份时仍按形态档：正片 → 未知 → 多集剧（稳定）
        assertEquals(
            listOf("m", "a", "u", "b", "s"),
            VodMerger.sortLinesForDisplay(lines, null).map { it.apiUrl },
        )
    }

    @Test
    fun `子线路三道复核拦截异年 多集剧与预告解说干扰`() {
        val movie = VodMerger.VodForm.MOVIE
        val series = VodMerger.VodForm.SERIES
        assertTrue(
            VodMerger.isCompatibleSubLine(
                item("美丽人生", "1997", api = "a", remarks = "正片"), "美丽人生", "1997", movie,
            )
        )
        // 合法空年份条目保留
        assertTrue(
            VodMerger.isCompatibleSubLine(
                item("美丽人生", api = "b"), "美丽人生", "1997", movie,
            )
        )
        // 异年、多集剧、预告/解说、身份词差异
        assertFalse(
            VodMerger.isCompatibleSubLine(
                item("美丽人生", "2010", api = "c"), "美丽人生", "1997", movie,
            )
        )
        assertFalse(
            VodMerger.isCompatibleSubLine(
                item("美丽人生", api = "d", remarks = "全50集"), "美丽人生", "1997", movie,
            )
        )
        assertFalse(
            VodMerger.isCompatibleSubLine(
                item("美丽人生预告片", api = "e"), "美丽人生", "1997", movie,
            )
        )
        assertFalse(
            VodMerger.isCompatibleSubLine(
                item("美丽人生(电影解说)", api = "f"), "美丽人生(电影解说)", "1997", movie,
            )
        )
        assertFalse(
            VodMerger.isCompatibleSubLine(
                item("美丽人生 番外篇", api = "g"), "美丽人生", "1997", movie,
            )
        )
        // 剧集组丢弃明确电影介质单集线路，保留多集剧线路
        assertFalse(
            VodMerger.isCompatibleSubLine(
                item("美丽人生", "2010", api = "h", remarks = "正片"), "美丽人生", "2010", series,
            )
        )
        assertTrue(
            VodMerger.isCompatibleSubLine(
                item("美丽人生", "2010", api = "i", remarks = "全50集"), "美丽人生", "2010", series,
            )
        )
    }

    @Test
    fun `入列前二次拦截只放行有效子线路`() {
        val accumulated = listOf(item("美丽人生", "1997", api = "a", remarks = "正片"))
        val incoming = listOf(
            item("美丽人生", "1997", api = "b"),
            item("美丽人生(电影解说)", api = "c"),
        )
        assertEquals(
            listOf("b"),
            VodMerger.acceptedSubLines(accumulated, incoming).map { it.apiUrl },
        )
        // 归并结果里也不会出现解说干扰线路
        val merged = VodMerger.merge(accumulated + incoming)
        assertTrue(merged.flatMap { it.lines }.none { it.apiUrl == "c" })
        assertEquals(2, merged.first { it.year == "1997" }.lineCount)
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
