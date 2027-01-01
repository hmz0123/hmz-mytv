package top.yogiczy.mytv.data.repositories.vod.parser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.utils.VodRating
import java.net.URLEncoder

/**
 * 苹果CMS（maccms v10）JSON 接口解析器
 * 典型地址：https://host/api.php/provide/vod/
 * 支持 ac=videolist 与 ac=detail 两种查询参数，二者返回的 list 结构一致
 */
class MacCmsVodParser : VodParser {
    override val sourceType = VodSourceType.MACCMS

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override fun isSupport(url: String, data: String): Boolean {
        val trimmed = data.trimStart()

        // 返回体是 JSON：以字段特征或地址特征判断为苹果CMS 接口
        if (trimmed.startsWith("{")) {
            return trimmed.contains("\"vod_id\"") ||
                    trimmed.contains("\"vod_play_url\"") ||
                    url.isMacCmsLike()
        }

        // 返回体不是 JSON（部分站点不带参数时返回 HTML/空内容）：
        // 地址带苹果CMS特征时仍按苹果CMS处理，搜索阶段再按实际返回内容自动分流 JSON/XML 解析
        return url.isMacCmsLike()
    }

    override suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult {
        // 苹果CMS 一个地址就是一个接口，去重后直接作为唯一接口
        val apiUrl = sourceUrl.macCmsBaseUrl()
        if (apiUrl.isBlank()) return VodParseResult(detail = "点播源地址为空")

        return VodParseResult(
            apiList = listOf(
                VodApi(
                    sourceUrl = sourceUrl,
                    name = sourceUrl.hostNameOrSelf(),
                    url = apiUrl,
                    type = VodSourceType.MACCMS,
                )
            ),
            detail = "整站 JSON 接口（ac=videolist）",
        )
    }

    override fun buildListUrl(api: VodApi, keyword: String, page: Int): String {
        val base = api.url.macCmsBaseUrl()
        val encodedKeyword = URLEncoder.encode(keyword, "UTF-8")
        // ac=videolist 拉取片单/搜索结果，wd 为关键词，pg 为页码
        return "$base?ac=videolist&wd=$encodedKeyword&pg=$page"
    }

    override fun buildFallbackListUrl(api: VodApi, keyword: String, page: Int): String {
        val base = api.url.macCmsBaseUrl()
        val encodedKeyword = URLEncoder.encode(keyword, "UTF-8")
        // 少数站点只实现 ac=detail，作为无结果时的兜底查询
        return "$base?ac=detail&wd=$encodedKeyword&pg=$page"
    }

    /**
     * 构建详情请求地址（分集列表用）
     * 优先按片单 id 精确查询；id 缺失时退回按片名查询，保证搜索结果的线路都能点开
     */
    fun buildDetailUrl(api: VodApi, vodId: String, keyword: String): String {
        val base = api.url.macCmsBaseUrl()
        return if (vodId.isNotBlank()) {
            "$base?ac=detail&ids=${URLEncoder.encode(vodId, "UTF-8")}"
        } else {
            "$base?ac=detail&wd=${URLEncoder.encode(keyword, "UTF-8")}"
        }
    }

    /**
     * 解析详情返回体为「线路 + 分集」
     * 服务端可能把 JSON 接口降级成 XML，这里按实际内容分流，避免整源没有分集
     */
    fun parseVodDetail(data: String): List<VodPlayLine> {
        if (data.trimStart().startsWith("<")) {
            return MacCmsXmlVodParser().parseXmlVodDetail(data)
        }

        val root = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val obj = (root["list"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return emptyList()

        return parseMacCmsPlayLines(
            playFrom = obj.textOrEmpty("vod_play_from"),
            playUrl = obj.textOrEmpty("vod_play_url"),
        )
    }

    /**
     * 解析苹果CMS JSON 响应顶层的 pagecount（总页数）
     * 缺失、非数字或 <=0 时返回 null，交给调用方按「满页条目数」兜底判断
     */
    override fun parseVodPageCount(data: String): Int? {
        if (!data.trimStart().startsWith("{")) return null
        val root = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return null
        return root.intOrNull("pagecount")?.takeIf { it > 0 }
    }

    override fun parseVodList(api: VodApi, data: String): List<VodItem> {
        // 同一接口可能被服务端切换成 XML 输出，按实际内容分流，避免整源搜索全是空结果
        if (data.trimStart().startsWith("<")) {
            return MacCmsXmlVodParser().parseXmlVodList(api, data)
        }

        val root = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val list = root["list"] as? JsonArray ?: return emptyList()

        // 单个条目格式异常时静默跳过，不影响整体结果
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.textOrEmpty("vod_name")
            if (name.isBlank()) return@mapNotNull null

            VodItem(
                name = name,
                year = obj.textOrEmpty("vod_year"),
                poster = obj.textOrEmpty("vod_pic"),
                remarks = obj.textOrEmpty("vod_remarks"),
                description = obj.textOrEmpty("vod_blurb")
                    .ifBlank { obj.textOrEmpty("vod_content") }
                    .stripHtml(),
                // 评分辅助字段：优先 vod_douban_score，无效时回退 vod_score（过滤 0 / 0.0 等占位）
                rating = VodRating.fromMacCms(
                    doubanScore = obj.textOrEmpty("vod_douban_score"),
                    score = obj.textOrEmpty("vod_score"),
                ),
                apiUrl = api.url,
                apiName = api.name,
                vodId = obj.textOrEmpty("vod_id"),
                // 搜索接口会带回播放地址串，取第一条直链供线路测速使用（先按 $$$ 隔离线路组）
                playUrl = firstPlayUrl(obj.textOrEmpty("vod_play_url")),
                // 详情/分集解析需要知道线路的接口格式
                sourceType = api.type,
                spiderClass = api.spiderClass,
                ext = api.ext,
                // 网盘标记随条目下传：详情页/搜索页据此在起播前拦截
                pan = api.pan,
            )
        }
    }

    /** 地址是否带有苹果CMS 接口特征 */
    private fun String.isMacCmsLike(): Boolean =
        contains("provide/vod", ignoreCase = true) ||
                contains("ac=videolist", ignoreCase = true) ||
                contains("ac=detail", ignoreCase = true)
}
