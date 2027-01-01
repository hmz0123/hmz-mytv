package top.yogiczy.mytv.data.repositories.vod.parser

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.utils.VodRating
import java.io.StringReader
import java.net.URLEncoder

/**
 * 苹果CMS（maccms v10）XML 接口解析器
 * 典型地址：https://host/api.php/provide/vod/at/xml/ 或 .../provide/vod/
 * 返回结构：<rss><list><video><name/>…<dl><dd>集数$地址#…</dd></dl></video></list></rss>
 */
class MacCmsXmlVodParser : VodParser {
    override val sourceType = VodSourceType.MACCMS_XML

    override fun isSupport(url: String, data: String): Boolean {
        val trimmed = data.trimStart().removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("<?xml", ignoreCase = true)) return true
        return rssTagRegex.containsMatchIn(trimmed)
    }

    override suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult {
        val apiUrl = sourceUrl.macCmsBaseUrl()
        if (apiUrl.isBlank()) return VodParseResult(detail = "点播源地址为空")

        return VodParseResult(
            apiList = listOf(
                VodApi(
                    sourceUrl = sourceUrl,
                    name = sourceUrl.hostNameOrSelf(),
                    url = apiUrl,
                    type = VodSourceType.MACCMS_XML,
                )
            ),
            detail = "整站 XML 接口（ac=videolist）",
        )
    }

    override fun buildListUrl(api: VodApi, keyword: String, page: Int): String {
        val base = api.url.macCmsBaseUrl()
        val encodedKeyword = URLEncoder.encode(keyword, "UTF-8")
        return "$base?ac=videolist&wd=$encodedKeyword&pg=$page"
    }

    override fun buildFallbackListUrl(api: VodApi, keyword: String, page: Int): String {
        val base = api.url.macCmsBaseUrl()
        val encodedKeyword = URLEncoder.encode(keyword, "UTF-8")
        return "$base?ac=detail&wd=$encodedKeyword&pg=$page"
    }

    /** XML `<list page="1" pagecount="3">` 里的总页数属性 */
    private val listPageCountRegex =
        Regex("<list\\b[^>]*\\bpagecount\\s*=\\s*[\"'](\\d+)[\"']", RegexOption.IGNORE_CASE)

    /**
     * 解析 XML 响应 `<list pagecount="...">` 的总页数（纯正则，不依赖 Android XmlPullParser，便于单测）
     * 服务端降级成 JSON 时委托 MacCMS JSON 解析器；缺失/非法/<=0 返回 null
     */
    override fun parseVodPageCount(data: String): Int? {
        if (data.trimStart().startsWith("{")) return MacCmsVodParser().parseVodPageCount(data)
        return listPageCountRegex.find(data)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    override fun parseVodList(api: VodApi, data: String): List<VodItem> {
        // 服务端有可能把 XML 接口降级成 JSON 输出，按实际内容分流，避免整源搜索全空
        if (data.trimStart().startsWith("{")) {
            return MacCmsVodParser().parseVodList(api, data)
        }
        return parseXmlVodList(api, data)
    }

    /**
     * 解析苹果CMS XML 片单
     * 用系统自带的 XmlPullParser 流式解析，视频数量很多时也不会一次性构造整棵 DOM；
     * 单个 video 节点异常只跳过该条，不影响整体结果
     */
    fun parseXmlVodList(api: VodApi, data: String): List<VodItem> = runCatching {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(data))

        val itemList = mutableListOf<VodItem>()
        // 当前正在解析的 video 节点字段表，遇到 <video> 开始、</video> 结束
        var fields: MutableMap<String, String>? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name?.lowercase().orEmpty()
                if (tag == "video") {
                    fields = mutableMapOf()
                } else {
                    val current = fields
                    if (current != null && tag in fieldTags) {
                        // nextText 会把 CDATA 与纯文本统一取出；解析失败按空串处理
                        val text = runCatching { parser.nextText() }.getOrDefault("").trim()
                        // dd 可能包含多条线路（# 分隔），只保留第一条
                        if (tag != "dd" || !current.containsKey("dd")) current[tag] = text
                    }
                }
            } else if (event == XmlPullParser.END_TAG && parser.name.equals("video", true)) {
                val current = fields
                fields = null
                val name = current?.get("name").orEmpty()
                if (current != null && name.isNotBlank()) {
                    itemList.add(
                        VodItem(
                            name = name,
                            year = current["year"].orEmpty(),
                            poster = current["pic"].orEmpty(),
                            remarks = current["note"].orEmpty(),
                            description = current["des"].orEmpty().stripHtml(),
                            // 评分辅助字段：XML 节点名与 JSON 字段一致（去掉 vod_ 前缀）
                            rating = VodRating.fromMacCms(
                                doubanScore = current["douban_score"],
                                score = current["score"],
                            ),
                            apiUrl = api.url,
                            apiName = api.name,
                            vodId = current["id"].orEmpty(),
                            playUrl = playUrlRegex.find(current["dd"].orEmpty())?.value.orEmpty(),
                            // 详情/分集解析需要知道线路的接口格式
                            sourceType = api.type,
                            spiderClass = api.spiderClass,
                            ext = api.ext,
                            // 网盘标记随条目下传：详情页/搜索页据此在起播前拦截
                            pan = api.pan,
                        )
                    )
                }
            }
            event = parser.next()
        }

        itemList
    }.getOrDefault(emptyList())

    /** 需要读取文本的 video 子节点 */
    private val fieldTags = setOf("id", "name", "year", "pic", "note", "des", "dd", "score", "douban_score")

    /**
     * 解析 XML 详情为「线路 + 分集」
     * 结构：<video><dl><dd flag="线路名">第01集$地址#第02集$地址</dd></dl></video>
     * 每个 dd 是一条线路，flag 缺失时按顺序命名；解析异常整体返回空列表，由上层兜底
     */
    fun parseXmlVodDetail(data: String): List<VodPlayLine> = runCatching {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(data))

        val fromList = mutableListOf<String>()
        val urlList = mutableListOf<String>()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("dd", true)) {
                // flag 属性即线路标识，播放地址在节点文本里（nextText 会自动跳到结束标签之后）
                val flag = runCatching {
                    parser.getAttributeValue(null, "flag")
                        ?: parser.getAttributeValue(null, "from")
                }.getOrNull().orEmpty()
                val text = runCatching { parser.nextText() }.getOrDefault("").trim()

                if (text.isNotBlank()) {
                    fromList.add(flag)
                    urlList.add(text)
                }
            }
            event = parser.next()
        }

        parseMacCmsPlayLines(
            playFrom = fromList.joinToString("\$\$\$"),
            playUrl = urlList.joinToString("\$\$\$"),
        )
    }.getOrDefault(emptyList())

    /** 播放地址串「集数$地址#集数$地址…」中的第一条直链 */
    private val playUrlRegex = Regex("https?://[^#\\s]+")

    /** 根节点为 <rss …> 的 XML 片单 */
    private val rssTagRegex = Regex("^<rss[\\s>]", RegexOption.IGNORE_CASE)
}
