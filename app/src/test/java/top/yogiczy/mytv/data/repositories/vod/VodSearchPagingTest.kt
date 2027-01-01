package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.repositories.vod.parser.MacCmsVodParser
import top.yogiczy.mytv.data.repositories.vod.parser.MacCmsXmlVodParser

/**
 * 按需智能翻页：pagecount 解析、满页判定、重复页判定与触发阈值回归
 */
class VodSearchPagingTest {

    private fun card(name: String, year: String) = VodAggregatedItem(
        name = name,
        year = year,
        contentType = "",
        mergeKey = "$name|$year",
        lines = emptyList(),
    )

    private fun item(vodId: String, name: String = "狂飙", playUrl: String = "u1") = VodItem(
        name = name,
        vodId = vodId,
        playUrl = playUrl,
    )

    @Test
    fun `JSON 与 XML 响应可解析 pagecount 缺失或非法返回 null`() {
        val jsonParser = MacCmsVodParser()
        assertEquals(3, jsonParser.parseVodPageCount("""{"pagecount":3,"list":[]}"""))
        assertEquals(3, jsonParser.parseVodPageCount("""{"pagecount":"3"}"""))
        assertNull(jsonParser.parseVodPageCount("""{"pagecount":0}"""))
        assertNull(jsonParser.parseVodPageCount("""{"list":[]}"""))
        assertNull(jsonParser.parseVodPageCount("not json"))

        val xmlParser = MacCmsXmlVodParser()
        assertEquals(4, xmlParser.parseVodPageCount("""<?xml version="1.0"?><rss><list page="1" pagecount="4"><video/></list></rss>"""))
        assertEquals(2, xmlParser.parseVodPageCount("""<rss><list page='1' pagecount='2'></list></rss>"""))
        assertNull(xmlParser.parseVodPageCount("""<rss><list page="1"></list></rss>"""))
        assertEquals(5, xmlParser.parseVodPageCount("""{"pagecount":5}"""))
    }

    @Test
    fun `有 pagecount 时按页码判断 无 pagecount 时按满页条目数 10 判断`() {
        assertTrue(canFetchNextSearchPage(currentPage = 1, pageCount = 3, currentRawItemCount = 2))
        assertTrue(canFetchNextSearchPage(currentPage = 2, pageCount = 3, currentRawItemCount = 20))
        assertFalse(canFetchNextSearchPage(currentPage = 3, pageCount = 3, currentRawItemCount = 20))
        assertFalse(canFetchNextSearchPage(currentPage = 1, pageCount = 1, currentRawItemCount = 20))

        assertTrue(canFetchNextSearchPage(currentPage = 1, pageCount = null, currentRawItemCount = 10))
        assertFalse(canFetchNextSearchPage(currentPage = 1, pageCount = null, currentRawItemCount = 9))
    }

    @Test
    fun `翻页结果与上一页条目身份集合相同判为重复页`() {
        val page1 = listOf(item("1"), item("2"), item("3"))
        val page2Same = listOf(item("3"), item("2"), item("1"))
        val page2Diff = listOf(item("4"), item("5"))

        assertTrue(isSameSearchPage(page1, page2Same))
        assertFalse(isSameSearchPage(page1, page2Diff))
        assertFalse(isSameSearchPage(page1, emptyList()))
        assertFalse(isSameSearchPage(emptyList(), page1))

        // vodId 为空时回退 片名|年份|播放地址 身份
        val a = VodItem(name = "狂飙", year = "2023", playUrl = "u1")
        val b = VodItem(name = "狂飙", year = "2023", playUrl = "u1")
        val c = VodItem(name = "狂飙", year = "2023", playUrl = "u2")
        assertTrue(isSameSearchPage(listOf(a), listOf(b)))
        assertFalse(isSameSearchPage(listOf(a), listOf(c)))
    }

    @Test
    fun `严格同名不足 3 张或目标年份未命中时触发补搜 首轮全空不触发`() {
        val paging = VodSearchPaging(strictKeyword = "狂飙", targetYear = "2023")

        // 首轮全空不触发
        assertFalse(needsSupplementalSearch(emptyList(), paging))
        // 没有严格关键词不触发
        assertFalse(needsSupplementalSearch(listOf(card("狂飙", "2026")), VodSearchPaging()))

        // 只有杂片（严格同名 0 张）但首轮非空：触发
        assertTrue(needsSupplementalSearch(listOf(card("狂飙支队", "2024")), paging))

        // 严格同名 2 张（2024/2026）且 2023 未命中：触发
        assertTrue(
            needsSupplementalSearch(
                listOf(card("狂飙", "2024"), card("狂飙", "2026"), card("狂飙支队", "2025")),
                paging,
            )
        )

        // 严格同名 3 张且含 2023：满足阈值不触发
        assertFalse(
            needsSupplementalSearch(
                listOf(card("狂飙", "2023"), card("狂飙", "2024"), card("狂飙", "2026")),
                paging,
            )
        )

        // 严格同名 3 张但都不含目标年份 2023：目标年份命中为 0，仍触发
        assertTrue(
            needsSupplementalSearch(
                listOf(card("狂飙", "2024"), card("狂飙", "2025"), card("狂飙", "2026")),
                paging,
            )
        )

        // 目标年份已命中但仍只有 1 张严格同名卡：按阈值仍触发
        assertTrue(needsSupplementalSearch(listOf(card("狂飙", "2023")), paging))
    }
}
