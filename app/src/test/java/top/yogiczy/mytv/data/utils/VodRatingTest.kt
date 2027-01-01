package top.yogiczy.mytv.data.utils

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.repositories.douban.DoubanChartCategory
import top.yogiczy.mytv.data.repositories.douban.parseDoubanChartList
import top.yogiczy.mytv.data.repositories.vod.parser.MacCmsVodParser

/**
 * 评分归一化与来源解析回归：豆瓣 rating.value 过滤 null/0，苹果CMS 分数优先级与格式
 */
class VodRatingTest {

    @Test
    fun `评分归一化过滤无效占位并保留一位小数`() {
        // null / 空串 / 0 分占位 / 越界 / 非数字一律视为无评分
        listOf(null, "", "  ", "0", "0.0", "-1", "10.5", "abc", "NaN").forEach { raw ->
            assertEquals("raw=$raw", "", VodRating.normalize(raw))
        }
        assertEquals("9.4", VodRating.normalize("9.4"))
        assertEquals("9.0", VodRating.normalize("9"))
        assertEquals("7.0", VodRating.normalize("7.00"))
        assertEquals("10.0", VodRating.normalize("10"))
        assertEquals("9.5", VodRating.normalize("9.46"))
    }

    @Test
    fun `苹果CMS 评分优先豆瓣分无效时回退站点分`() {
        assertEquals("9.2", VodRating.fromMacCms("9.2", "7.0"))
        assertEquals("7.8", VodRating.fromMacCms("", "7.8"))
        assertEquals("7.8", VodRating.fromMacCms("0.0", "7.8"))
        assertEquals("7.8", VodRating.fromMacCms("0", "7.8"))
        assertEquals("", VodRating.fromMacCms("0", "0.0"))
        assertEquals("", VodRating.fromMacCms(null, null))
    }

    @Test
    fun `豆瓣榜单解析过滤 null 与 0 分并格式化有效评分`() {
        val text = """
            {
              "subject_collection_items": [
                {"title": "肖申克的救赎", "year": "1994", "rating": {"value": 9.7, "count": 3000000}},
                {"title": "未上映片", "year": "2026", "rating": null},
                {"title": "暂无评分剧", "year": "2026", "rating": {"value": 0, "count": 0}},
                {"title": "无评分字段片", "year": "2020"},
                {"title": "整数分片", "year": "2021", "rating": {"value": 8}}
              ]
            }
        """.trimIndent()

        val items = parseDoubanChartList(text, DoubanChartCategory.MOVIE_TOP250)

        assertEquals(5, items.size)
        assertEquals("9.7", items[0].rating)
        assertEquals("", items[1].rating)
        assertEquals("", items[2].rating)
        assertEquals("", items[3].rating)
        assertEquals("8.0", items[4].rating)
        // 新增展示字段不参与 uniqueKey，判重口径保持不变
        assertEquals("肖申克的救赎|1994", items[0].uniqueKey)
    }

    @Test
    fun `苹果CMS JSON 解析写入评分字段`() {
        val data = """
            {
              "list": [
                {"vod_id": 1, "vod_name": "狂飙", "vod_year": "2023", "vod_douban_score": "8.5", "vod_score": "6.0"},
                {"vod_id": 2, "vod_name": "无豆瓣分片", "vod_year": "2024", "vod_douban_score": "0.0", "vod_score": "7.2"},
                {"vod_id": 3, "vod_name": "全无评分片", "vod_year": "2024", "vod_douban_score": "0", "vod_score": "0.0"}
              ]
            }
        """.trimIndent()
        val api = VodApi(name = "测试源", url = "https://example.com/api.php/provide/vod/")

        val items = MacCmsVodParser().parseVodList(api, data)

        assertEquals(3, items.size)
        assertEquals("8.5", items[0].rating)
        assertEquals("7.2", items[1].rating)
        assertEquals("", items[2].rating)
    }

    @Test
    fun `老版本收藏历史 JSON 缺少 rating 字段仍可正常反序列化`() {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val oldText = """[{"name":"狂飙","year":"2023","poster":"https://img/p.jpg","description":"简介"}]"""

        val decoded = json.decodeFromString<List<VodPosterItem>>(oldText)

        assertEquals(1, decoded.size)
        assertEquals("狂飙", decoded[0].name)
        assertEquals("", decoded[0].rating)

        // 新数据带 rating 落盘后再读回保持一致
        val encoded = json.encodeToString(listOf(decoded[0].copy(rating = "8.5")))
        assertTrue(encoded.contains("\"rating\":\"8.5\""))
        assertEquals("8.5", json.decodeFromString<List<VodPosterItem>>(encoded)[0].rating)
    }
}
