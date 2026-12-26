package top.yogiczy.mytv.data.repositories.vod.parser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TVBox 配置 lives（直播源声明）提取测试
 *
 * 目标：一份点播配置顺带把直播源配好时，能把 lives 里的地址正确提取出来，
 * 且不影响 sites 的既有解析（提取只读 lives 字段，不做任何站点处理）。
 */
class TvboxLivesParseTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun rootOf(text: String): JsonObject =
        json.parseToJsonElement(text) as JsonObject

    @Test
    fun `单个字符串写法`() {
        val root = rootOf("""{"lives":"http://a.example.com/live/iptv.m3u"}""")

        assertEquals(
            listOf("http://a.example.com/live/iptv.m3u"),
            parseTvboxLives(root, "http://a.example.com/tvbox.json"),
        )
    }

    @Test
    fun `字符串数组写法并按出现顺序去重且剥掉md5后缀`() {
        val root = rootOf(
            """
            {
              "lives": [
                "http://a.example.com/live/iptv.m3u;md5;0123456789abcdef",
                "https://b.example.com/live/tv.txt",
                "http://a.example.com/live/iptv.m3u",
                "  "
              ]
            }
            """.trimIndent()
        )

        // ;md5; 后缀剥掉后与第三条重复，只保留第一次出现；空串直接丢弃
        assertEquals(
            listOf(
                "http://a.example.com/live/iptv.m3u",
                "https://b.example.com/live/tv.txt",
            ),
            parseTvboxLives(root, "http://a.example.com/tvbox.json"),
        )
    }

    @Test
    fun `对象数组写法兼容url与api字段`() {
        val root = rootOf(
            """
            {
              "lives": [
                {"name": "直播1", "url": "http://a.example.com/live/one.m3u"},
                {"name": "直播2", "api": "https://b.example.com/live/two.txt"},
                {"name": "无地址"}
              ]
            }
            """.trimIndent()
        )

        assertEquals(
            listOf(
                "http://a.example.com/live/one.m3u",
                "https://b.example.com/live/two.txt",
            ),
            parseTvboxLives(root, "http://a.example.com/tvbox.json"),
        )
    }

    @Test
    fun `相对路径按配置文件地址补全`() {
        val root = rootOf(
            """
            {
              "lives": [
                "./live/iptv.m3u",
                "../common/tv.txt",
                "/root/live.m3u"
              ]
            }
            """.trimIndent()
        )

        assertEquals(
            listOf(
                "http://a.example.com/config/live/iptv.m3u",
                "http://a.example.com/common/tv.txt",
                "http://a.example.com/root/live.m3u",
            ),
            parseTvboxLives(root, "http://a.example.com/config/tvbox.json"),
        )
    }

    @Test
    fun `没有lives字段时返回空列表`() {
        val root = rootOf("""{"sites":[{"name":"站点","api":"http://a.example.com/api.php/provide/vod/"}]}""")

        assertTrue(parseTvboxLives(root, "http://a.example.com/tvbox.json").isEmpty())
    }

    @Test
    fun `lives字段类型异常时不抛异常且返回空列表`() {
        // 数字、布尔、普通对象、null 都不是合法的 lives 形态
        listOf(
            """{"lives": 123}""",
            """{"lives": true}""",
            """{"lives": {"url": "http://a.example.com/live.m3u"}}""",
            """{"lives": null}""",
            // 数组里混入非法元素时只丢弃非法项，不影响合法项
            """{"lives": [123, null, {}, {"name": "无地址"}, "ftp://a.example.com/live.m3u"]}""",
        ).forEach { text ->
            assertTrue("应返回空列表：$text", parseTvboxLives(rootOf(text), "http://a.example.com/tvbox.json").isEmpty())
        }

        assertEquals(
            listOf("http://a.example.com/live.m3u"),
            parseTvboxLives(
                rootOf("""{"lives": [123, null, "http://a.example.com/live.m3u"]}"""),
                "http://a.example.com/tvbox.json",
            ),
        )
    }
}
