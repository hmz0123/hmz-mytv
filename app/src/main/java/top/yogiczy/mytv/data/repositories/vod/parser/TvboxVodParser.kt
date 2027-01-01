package top.yogiczy.mytv.data.repositories.vod.parser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.repositories.vod.VodPanDetector
import top.yogiczy.mytv.data.repositories.vod.VodPanPolicy
import top.yogiczy.mytv.ui.utils.SP

/**
 * TVBox 单仓 JSON 配置解析器
 * 一个配置内的 sites 数组可包含多个点播站点接口，全部拆分为独立接口供聚合搜索使用
 */
class TvboxVodParser : VodParser {
    override val sourceType = VodSourceType.TVBOX

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    // 站点接口均为苹果CMS 兼容的 JSON 接口，条目解析直接复用
    private val macCmsVodParser = MacCmsVodParser()

    override fun isSupport(url: String, data: String): Boolean {
        val trimmed = data.trimStart()
        return trimmed.startsWith("{") && trimmed.contains("\"sites\"")
    }

    override suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult {
        val root = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull()
            ?: return VodParseResult(detail = "配置内容不是合法 JSON")
        val sites = root["sites"] as? JsonArray
            ?: return VodParseResult(detail = "配置内没有 sites 站点列表")

        // 配置顶层的 spider 字段给出第三方包地址（jar/dex），type=3 站点依赖它
        val spiderJar = resolveSpiderJar(root, sourceUrl)
        // 网盘站点是否参与搜索：默认不参与，避免占掉有限的搜索名额（可在设置中开启）
        val includePanSites = SP.vodPanSearchEnable
        val sitesResult = parseTvboxSites(sourceUrl, sites, spiderJar, includePanSites)

        // 说明文案分两种：
        // 1. 有可用接口：只报「已识别 N 个可用接口」，被跳过的站点类型作为中性次要说明；
        // 2. 一个可用接口都没有：才说明「未识别到可用接口」并按类型列出被跳过的站点，便于用户判断原因。
        val panTip = VodPanPolicy.panSearchTip(sitesResult.panSiteCount, includePanSites)
        val detail = if (sitesResult.apiList.isEmpty()) {
            buildString {
                append("单仓配置：共 ${sitesResult.total} 个站点，未识别到可用接口")
                if (sitesResult.skippedByType.isNotEmpty()) {
                    append("（暂不支持的站点类型：${sitesResult.skippedByType.skipTypeBreakdown()}）")
                }
                append(panTip)
            }
        } else {
            buildString {
                append("单仓配置：已识别 ${sitesResult.apiList.size} 个可用接口")
                if (sitesResult.spiderCount > 0) {
                    append("，其中 ${sitesResult.spiderCount} 个为实验性 spider 站点")
                }
                if (sitesResult.jsCount > 0) {
                    append("，${sitesResult.jsCount} 个 js 站点（quickjs）")
                }
                if (sitesResult.xmlCount > 0) {
                    append("，${sitesResult.xmlCount} 个 XML 接口站点")
                }
                append(panTip)
                if (sitesResult.filteredCount > 0) {
                    append("，已过滤 ${sitesResult.filteredCount} 个隐藏/不参与搜索的站点")
                }
                if (sitesResult.skippedByType.isNotEmpty()) {
                    append("，另有 ${sitesResult.skippedByType.skipTotal()} 个站点类型暂不支持")
                    append("（${sitesResult.skippedByType.skipTypeBreakdown()}）")
                }
            }
        }

        return VodParseResult(
            apiList = sitesResult.apiList,
            detail = detail,
            excludedPanApiList = sitesResult.excludedPanApiList,
            // 配置自带的 lives（直播源声明）：只做提取，不影响上面 sites 的解析结果
            liveUrlList = parseTvboxLives(root, sourceUrl),
        )
    }

    override fun buildListUrl(api: VodApi, keyword: String, page: Int): String =
        macCmsVodParser.buildListUrl(api, keyword, page)

    override fun buildFallbackListUrl(api: VodApi, keyword: String, page: Int): String =
        macCmsVodParser.buildFallbackListUrl(api, keyword, page)

    override fun parseVodList(api: VodApi, data: String): List<VodItem> =
        macCmsVodParser.parseVodList(api, data)

    override fun parseVodPageCount(data: String): Int? = macCmsVodParser.parseVodPageCount(data)
}

/**
 * TVBox 站点解析结果
 * @param apiList 可直接参与聚合搜索的接口（网盘站点按开关过滤后）
 * @param excludedPanApiList 因「网盘站点默认不参与搜索」被剔除的网盘站点（仍用于显示网盘数量与网盘名）
 * @param total 配置内站点总数
 * @param skippedByType 被跳过的站点数，按站点类型归类（如 type=4 ×5、type=3(无jar) ×2）
 *        与 TVBox 自身行为一致：这些站点属于「本应用暂不支持的站点类型」，属于正常跳过，不算导入失败
 * @param spiderCount 已纳入的实验性 spider 站点数（jar 类型）
 * @param jsCount 已纳入的 js 站点数（drpy2 等，由 quickjs 执行）
 * @param xmlCount 已纳入的 type=0 XML 接口站点数
 * @param filteredCount 因 searchable=0 / hide!=0 被过滤掉的站点数（不进入搜索接口表）
 */
internal data class TvboxSitesResult(
    val apiList: List<VodApi> = emptyList(),
    val excludedPanApiList: List<VodApi> = emptyList(),
    val total: Int = 0,
    val skippedByType: Map<String, Int> = emptyMap(),
    val spiderCount: Int = 0,
    val jsCount: Int = 0,
    val xmlCount: Int = 0,
    val filteredCount: Int = 0,
) {
    /** 网盘站点总数（含默认不参与搜索的） */
    val panSiteCount: Int
        get() = apiList.count { it.pan.isPanSite } + excludedPanApiList.count { it.pan.isPanSite }
}

/**
 * 被跳过站点的类型归类说明：按数量降序拼成「type=0 ×5、type=3 ×2」
 * 类型超过 5 种时只列前 5 种，避免说明文字过长挤占界面
 */
internal fun Map<String, Int>.skipTypeBreakdown(): String =
    entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(5)
        .joinToString("、") { "${it.key} ×${it.value}" }

/** 被跳过站点的总数 */
internal fun Map<String, Int>.skipTotal(): Int = values.sum()

/** 合并另一份「按站点类型归类」的跳过统计（多仓各子仓汇总时使用） */
internal fun MutableMap<String, Int>.addAll(other: Map<String, Int>) {
    other.forEach { (typeKey, count) -> this[typeKey] = (this[typeKey] ?: 0) + count }
}

/**
 * 解析 TVBox 配置里的 sites 数组（单仓与多仓展开后共用）
 *
 * 支持的站点类型：
 * - type=1 或缺省：苹果CMS JSON 接口；
 * - type=0：XML 接口站点（多数即苹果CMS XML，见 [TvboxXmlVodParser]）；
 * - type=3 且 api 以 csp_ 开头：第三方 jar/dex spider（catvod 内核），实验性开关开启时才纳入；
 * - type=3 且 api 以 .js 结尾：drpy2 等 js 站点，由内核的 quickjs 执行；
 * - .py 站点与其它声明：明确记为「不支持」，在导入说明里分类展示，而不是静默丢弃。
 *
 * 站点级 jar：TVBox 允许站点用 `jar` 字段声明自己的 spider 包（如 `./jars/xxxx.jar;md5;...`），
 * 未声明时才回落到配置顶层的 spider/jar。多个站点共用同一个 jar 时解析结果完全一致
 * （同一字符串），因此下载与类加载器缓存天然命中同一条目，不会重复下载。
 *
 * 站点过滤：`searchable=0`（不参与搜索）与 `hide!=0`（隐藏）的站点不进入接口表，
 * 避免它们占掉有限的搜索名额。
 *
 * 网盘站点过滤：判定为网盘站的接口默认也不进接口表（分享链接在本应用里必然播不了），
 * 但会单独返回（[TvboxSitesResult.excludedPanApiList]）并计数，用于「N 个网盘站点默认不参与搜索」的说明；
 * 开关打开（[includePanSites]）时网盘站点照常进入接口表。
 */
internal fun parseTvboxSites(
    sourceUrl: String,
    sites: JsonArray,
    spiderJar: String = "",
    includePanSites: Boolean = false,
): TvboxSitesResult {
    val spiderEnable = SP.vodSpiderExperimentalEnable
    val apiList = mutableListOf<VodApi>()

    // 被跳过站点按类型归类计数：type=4 / 无效条目 / 缺少 jar 的 spider…
    val skippedByType = mutableMapOf<String, Int>()
    var spiderCount = 0
    var jsCount = 0
    var xmlCount = 0
    var filteredCount = 0

    // 站点 jar 的相对路径解析结果缓存：同一份配置里大量站点共用同一 jar，避免重复做 URI 解析
    val siteJarCache = mutableMapOf<String, String>()

    fun skip(typeKey: String) {
        skippedByType[typeKey] = (skippedByType[typeKey] ?: 0) + 1
    }

    sites.forEach { element ->
        val obj = element as? JsonObject
        if (obj == null) {
            skip("无效条目")
            return@forEach
        }

        // 站点开关：searchable=0 不参与搜索，hide!=0 不展示，两者都不该占用搜索名额
        if (obj.intOrNull("searchable") == 0 || (obj.intOrNull("hide") ?: 0) != 0) {
            filteredCount++
            return@forEach
        }

        val rawApi = obj.textOrEmpty("api")
        val type = obj.textOrEmpty("type")
        val name = obj.textOrEmpty("name").ifBlank { rawApi }
        val ext = obj.textOrEmpty("ext")

        // js 站点（drpy2 等）：api 是脚本地址，交给内核的 quickjs 执行
        val scriptUrl = resolveSiteScriptUrl(rawApi, sourceUrl)
        if (scriptUrl != null) {
            if (!spiderEnable) {
                skip("type=3(js)")
                return@forEach
            }
            if (scriptUrl.isBlank()) {
                skip("js地址无效")
                return@forEach
            }

            apiList.add(
                VodApi(
                    sourceUrl = sourceUrl,
                    name = name,
                    url = "",
                    type = VodSourceType.TVBOX_SPIDER,
                    spiderClass = scriptUrl,
                    ext = ext,
                    // 网盘站识别：js 脚本名常直接体现网盘类型（如 pan.js），与站点名一起作为线索
                    pan = VodPanDetector.detect(
                        siteName = name,
                        spiderClass = scriptUrl,
                        ext = ext,
                    ),
                )
            )
            jsCount++
            return@forEach
        }

        // python 站点：本应用未内置 Python 运行时，明确归类而不是当作「无结果」
        if (rawApi.substringBefore('?').lowercase().endsWith(".py")) {
            skip("py站点")
            return@forEach
        }

        // TVBox 第三方 spider：api 是 csp_ 开头的类名，而不是 http 接口
        if (rawApi.startsWith("csp_", ignoreCase = true)) {
            // 开关关闭时只计数，不做任何加载尝试
            if (!spiderEnable) {
                skip("type=3")
                return@forEach
            }

            // 站点自带 jar 优先，缺失时回落到配置顶层包
            val jar = resolveSiteJar(obj, sourceUrl, spiderJar, siteJarCache)
            if (jar.isBlank()) {
                skip("type=3(无jar)")
                return@forEach
            }

            apiList.add(
                VodApi(
                    sourceUrl = sourceUrl,
                    name = name,
                    url = jar,
                    type = VodSourceType.TVBOX_SPIDER,
                    spiderClass = rawApi,
                    ext = ext,
                    // 网盘站识别：csp_Bdys / csp_PanSearch 这类类名是最强线索
                    pan = VodPanDetector.detect(siteName = name, spiderClass = rawApi, ext = ext),
                )
            )
            spiderCount++
            return@forEach
        }

        // type=0：XML 接口站点
        if (type == "0") {
            val apiBase = normalizeVodApiUrl(rawApi)
            if (!apiBase.isHttpUrl()) {
                skip("type=0(地址无效)")
                return@forEach
            }

            apiList.add(
                VodApi(
                    sourceUrl = sourceUrl,
                    name = name,
                    url = apiBase,
                    type = VodSourceType.TVBOX_XML,
                    ext = ext,
                    pan = VodPanDetector.detect(
                        siteName = name,
                        ext = ext,
                        apiUrl = apiBase,
                    ),
                )
            )
            xmlCount++
            return@forEach
        }

        // type 缺省按 JSON 接口处理，与 TVBox 自身行为保持一致
        if (type.isNotBlank() && type != "1") {
            skip("type=$type")
            return@forEach
        }

        val apiBase = normalizeVodApiUrl(rawApi)
        if (!apiBase.isHttpUrl()) {
            skip("无效条目")
            return@forEach
        }

        // 生产端 mytv.json 富数据：实测延迟/健康分/连续不可用天数，用于聚合搜索的初始排序
        val latencyMs = obj.intOrNull("latency") ?: 0
        val healthScore = obj.textOrEmpty("health_score").toDoubleOrNull()?.toFloat() ?: 0f
        val unavailableDays = obj.intOrNull("unavailable_days") ?: 0

        apiList.add(
            VodApi(
                sourceUrl = sourceUrl,
                name = name,
                url = apiBase,
                type = VodSourceType.MACCMS,
                latencyMs = latencyMs,
                healthScore = healthScore,
                unavailableDays = unavailableDays,
                // 少数网盘站直接以 JSON 接口 + 网盘名义出现（如站点名带「网盘/玩偶」），一并识别
                pan = VodPanDetector.detect(siteName = name, ext = ext, apiUrl = apiBase),
            )
        )
    }

    // 去重键：spider 站点带类名（同包多站点），其余按归一化地址（同址的 type=0/1 视为同一站点）
    val dedupedApiList = apiList.distinctBy { it.dedupKey() }

    // 网盘站点默认不参与搜索：去重之后再拆分，保证「去重口径」与既有实现一致
    val split = VodPanPolicy.splitForSearch(dedupedApiList, includePanSites)

    return TvboxSitesResult(
        apiList = split.searchable,
        excludedPanApiList = split.excludedPan,
        total = sites.size,
        skippedByType = skippedByType,
        spiderCount = spiderCount,
        jsCount = jsCount,
        xmlCount = xmlCount,
        filteredCount = filteredCount,
    )
}
