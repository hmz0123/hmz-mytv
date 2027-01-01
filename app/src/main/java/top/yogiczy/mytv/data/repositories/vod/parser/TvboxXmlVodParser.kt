package top.yogiczy.mytv.data.repositories.vod.parser

import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.repositories.vod.VodSiteTips

/**
 * TVBox type=0（XML 接口）站点解析器
 *
 * TVBox 里 type=0 表示「XML 规则站点」：接口是 XML 输出，规则表达式理论上由 csp_Xml 引擎解释。
 * 实测这类站点绝大多数就是苹果CMS 的 XML 输出接口（`.../provide/vod/at/xml`、`/api/xml.php`），
 * 用标准的 `?ac=videolist&wd=` 查询即可拿到 `<rss><list><video>` 片单，因此这里按
 * 「XML 优先、JSON 兜底」解析，能覆盖的站点直接可用。
 *
 * 真正需要 csp_Xml 规则表达式的站点（规则模板并未写在配置里，而是随 spider 包 assets 下发）
 * 本应用无法解析：此时通过 [VodSiteTips] 如实上报「规则不支持」，绝不静默返回空列表。
 */
class TvboxXmlVodParser : VodParser {
    override val sourceType = VodSourceType.TVBOX_XML

    // 苹果CMS XML / JSON 的既有解析逻辑直接复用，避免重复实现
    private val xmlParser = MacCmsXmlVodParser()
    private val jsonParser = MacCmsVodParser()

    /**
     * type=0 站点只能由 TVBox 配置的 sites 展开产生，不参与「按源地址自动识别格式」，
     * 否则任意 XML 地址都会被当成本解析器
     */
    override fun isSupport(url: String, data: String): Boolean = false

    override suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult = VodParseResult(detail = "type=0 XML 站点由 TVBox 配置展开")

    override fun buildListUrl(api: VodApi, keyword: String, page: Int): String =
        xmlParser.buildListUrl(api, keyword, page)

    override fun buildFallbackListUrl(api: VodApi, keyword: String, page: Int): String =
        xmlParser.buildFallbackListUrl(api, keyword, page)

    /**
     * 解析搜索结果
     * 1. 返回 XML：按苹果CMS XML 结构解析；「结构不认识」才提示规则不支持（正常但无结果不算）；
     * 2. 返回 JSON：部分站点会按 UA 或参数降级成 JSON，交给苹果CMS JSON 解析；
     * 3. 返回 HTML/空内容：属于需要 XML 规则引擎的站点，如实上报原因。
     */
    override fun parseVodPageCount(data: String): Int? {
        val trimmed = data.trimStart().removePrefix("\uFEFF").trimStart()
        return if (trimmed.startsWith("{")) {
            jsonParser.parseVodPageCount(data)
        } else {
            xmlParser.parseVodPageCount(data)
        }
    }

    override fun parseVodList(api: VodApi, data: String): List<VodItem> {
        val trimmed = data.trimStart().removePrefix("\uFEFF").trimStart()

        if (trimmed.startsWith("{")) {
            return jsonParser.parseVodList(api, data)
        }

        if (trimmed.startsWith("<")) {
            val itemList = xmlParser.parseXmlVodList(api, data)
            // 苹果CMS 的「无结果」也是合法 XML（recordcount=0），这里只把「结构不认识」当成规则不支持
            if (itemList.isEmpty() && !trimmed.looksLikeMacCmsXml()) {
                VodSiteTips.report(api.name, "XML 结构无法识别，规则不支持（需 csp_Xml 规则引擎）")
            }
            return itemList
        }

        VodSiteTips.report(api.name, "返回内容不是 XML/JSON，规则不支持（需 csp_Xml 规则引擎）")
        return emptyList()
    }

    /** 返回体是否具备苹果CMS XML 的结构特征（rss/list/video 任意一个根节点标识即可） */
    private fun String.looksLikeMacCmsXml(): Boolean =
        contains("<rss", ignoreCase = true) ||
                contains("<list", ignoreCase = true) ||
                contains("<video", ignoreCase = true)
}
