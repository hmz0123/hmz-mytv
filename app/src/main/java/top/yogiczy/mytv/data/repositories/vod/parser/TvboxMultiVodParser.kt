package top.yogiczy.mytv.data.repositories.vod.parser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.repositories.vod.VodPanPolicy
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP

/**
 * TVBox 多仓配置解析器
 * 多仓配置返回的是「仓库列表」，形如 {"urls":[{"name":"仓库1","url":"http://.../a.json"}]}，
 * 每个仓库地址又是一份单仓配置（含 sites），因此需要递归拉取并展开成可直接搜索的接口列表。
 */
class TvboxMultiVodParser : VodParser {
    override val sourceType = VodSourceType.TVBOX_MULTI

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    // 展开出来的 JSON 接口同样是苹果CMS 兼容接口，条目解析直接复用
    private val macCmsVodParser = MacCmsVodParser()

    /** 待展开的仓节点：data 非空表示文本已就绪（主仓），否则按 url 拉取 */
    private data class RepoNode(val url: String, val data: String?, val depth: Int)

    override fun isSupport(url: String, data: String): Boolean = runCatching {
        val root = json.parseToJsonElement(data.trimStart()) as? JsonObject
        val urls = root?.get("urls") as? JsonArray
        urls?.any { repoUrl(it) != null } == true
    }.getOrDefault(false)

    /**
     * 核心算法（多仓递归展开）：
     * 1. 以主仓为第 0 层做 BFS 逐层展开，避免深递归与无界拉取；
     * 2. 深度上限 VOD_TVBOX_REPO_MAX_DEPTH、请求上限 VOD_TVBOX_REPO_MAX_CONFIG、
     *    接口上限 VOD_TVBOX_MAX_API，任一上限命中即停止继续展开；
     * 3. 每个配置内：有 sites 就收集 JSON 接口，有 urls 就把下一层仓地址入队；
     * 4. 单个子仓超时/格式错误只跳过该仓，不影响其它仓的结果；计数更新放在并发之外串行执行。
     */
    override suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult {
        val apiMap = LinkedHashMap<String, VodApi>()
        // 默认不参与搜索的网盘站点：单独收敛，仅用于说明里的数量与网盘名
        val excludedPanApiMap = LinkedHashMap<String, VodApi>()
        val visited = mutableSetOf(sourceUrl.trim())

        // 网盘站点是否参与搜索：默认不参与（设置里可开启），多仓展开与单仓保持同一口径
        val includePanSites = SP.vodPanSearchEnable

        var expandedConfigCount = 0
        // 各子仓配置里声明的直播源（lives）：按出现顺序去重后一起带出
        val liveUrlSet = LinkedHashSet<String>()
        // 被跳过站点按类型归类计数（type=4 / 无效条目…），仅作为成功结果的次要说明
        val skippedByType = mutableMapOf<String, Int>()
        var spiderSiteCount = 0
        var jsSiteCount = 0
        var xmlSiteCount = 0
        var filteredSiteCount = 0
        var failedConfigCount = 0
        var remainingConfig = Constants.VOD_TVBOX_REPO_MAX_CONFIG
        var truncated = false

        var level: List<RepoNode> = listOf(RepoNode(sourceUrl.trim(), data, 0))

        while (level.isNotEmpty() && remainingConfig > 0 && apiMap.size < Constants.VOD_TVBOX_MAX_API) {
            val currentLevel = if (level.size > remainingConfig) {
                truncated = true
                level.take(remainingConfig)
            } else {
                level
            }
            remainingConfig -= currentLevel.size

            // 同层并发拉取；真实并发数由全局 Semaphore(6) 限制，单仓超时直接跳过
            val parsedList = coroutineScope {
                currentLevel.map { node ->
                    async {
                        val nodeData = node.data ?: runCatching {
                            withTimeoutOrNull(Constants.VOD_SOURCE_LOAD_TIMEOUT) { fetcher(node.url) }
                        }.getOrElse { ex ->
                            // 协程被取消时原样抛出，其余异常按「该仓拉取失败」处理
                            if (ex is CancellationException) throw ex
                            null
                        }
                        val root = nodeData?.let {
                            runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull()
                        }
                        node to root
                    }
                }.awaitAll()
            }

            val nextLevel = mutableListOf<RepoNode>()
            parsedList.forEach { (node, root) ->
                if (root == null) {
                    failedConfigCount++
                    return@forEach
                }
                expandedConfigCount++

                // 子仓可能各自声明 lives（直播源）：相对路径按该子仓自己的地址补全
                liveUrlSet.addAll(parseTvboxLives(root, node.url))

                (root["sites"] as? JsonArray)?.let { sites ->
                    // 每个仓配置可能带自己的 spider 包，按仓分别读取；站点仍可声明自己的 jar
                    val sitesResult = parseTvboxSites(
                        sourceUrl = node.url,
                        sites = sites,
                        spiderJar = resolveSpiderJar(root, node.url),
                        includePanSites = includePanSites,
                    )
                    skippedByType.addAll(sitesResult.skippedByType)
                    spiderSiteCount += sitesResult.spiderCount
                    jsSiteCount += sitesResult.jsCount
                    xmlSiteCount += sitesResult.xmlCount
                    filteredSiteCount += sitesResult.filteredCount
                    sitesResult.apiList.forEach { api ->
                        // 去重键：spider 站点带类名，其余按归一化地址
                        val apiKey = api.dedupKey()
                        if (apiMap.size < Constants.VOD_TVBOX_MAX_API && !apiMap.containsKey(apiKey)) {
                            apiMap[apiKey] = api
                        }
                    }
                    // 被剔除的网盘站点同样按去重键收敛，避免多个仓库重复声明时把数量算重
                    sitesResult.excludedPanApiList.forEach { api ->
                        excludedPanApiMap.getOrPut(api.dedupKey()) { api }
                    }
                }

                if (node.depth >= Constants.VOD_TVBOX_REPO_MAX_DEPTH) {
                    // 已达深度上限，不再展开下一层仓库
                    if (root["urls"] is JsonArray) truncated = true
                    return@forEach
                }

                (root["urls"] as? JsonArray)?.forEach urlLoop@{ element ->
                    val url = repoUrl(element) ?: return@urlLoop
                    if (visited.add(url)) nextLevel.add(RepoNode(url, null, node.depth + 1))
                }
            }

            level = nextLevel
        }

        if (level.isNotEmpty()) truncated = true

        // 网盘站点总数按「去重后的接口集合」统计，避免多个仓库重复声明同一站点时算重
        val panSiteCount = apiMap.values.count { it.pan.isPanSite } + excludedPanApiMap.size

        // 说明文案与单仓保持一致：有可用接口时，被跳过的站点类型只作为中和的次要说明
        val limitTip = if (truncated) "（已达展开上限）" else ""
        val skippedTip = if (skippedByType.isNotEmpty()) {
            "，另有 ${skippedByType.skipTotal()} 个站点类型暂不支持（${skippedByType.skipTypeBreakdown()}）"
        } else {
            ""
        }
        val spiderTip = if (spiderSiteCount > 0) "，其中 $spiderSiteCount 个为实验性 spider 站点" else ""
        val jsTip = if (jsSiteCount > 0) "，$jsSiteCount 个 js 站点（quickjs）" else ""
        val xmlTip = if (xmlSiteCount > 0) "，$xmlSiteCount 个 XML 接口站点" else ""
        // 网盘站点默认不参与搜索：说明里点明数量与开关位置，让「接口数比站点数少」有解释
        val panTip = VodPanPolicy.panSearchTip(panSiteCount, includePanSites)
        val filteredTip = if (filteredSiteCount > 0) "，已过滤 $filteredSiteCount 个隐藏/不参与搜索的站点" else ""
        val failedTip = if (failedConfigCount > 0) {
            "，$failedConfigCount 个仓库拉取失败已跳过"
        } else {
            ""
        }

        val detail = if (apiMap.isEmpty()) {
            buildString {
                append("多仓配置：展开 $expandedConfigCount 个仓库配置$limitTip，未识别到可用接口")
                if (skippedByType.isNotEmpty()) {
                    append("（暂不支持的站点类型：${skippedByType.skipTypeBreakdown()}）")
                }
                append(panTip)
                append(failedTip)
            }
        } else {
            "多仓配置：展开 $expandedConfigCount 个仓库配置$limitTip，已识别 ${apiMap.size} 个可用接口" +
                    "$spiderTip$jsTip$xmlTip$panTip$filteredTip$skippedTip$failedTip"
        }

        return VodParseResult(
            apiList = apiMap.values.toList(),
            detail = detail,
            excludedPanApiList = excludedPanApiMap.values.toList(),
            // 多仓汇总出的直播源声明：只做提取，不影响上面 sites 的解析结果
            liveUrlList = liveUrlSet.toList(),
        )
    }

    override fun buildListUrl(api: VodApi, keyword: String, page: Int): String =
        macCmsVodParser.buildListUrl(api, keyword, page)

    override fun buildFallbackListUrl(api: VodApi, keyword: String, page: Int): String =
        macCmsVodParser.buildFallbackListUrl(api, keyword, page)

    override fun parseVodList(api: VodApi, data: String): List<VodItem> =
        macCmsVodParser.parseVodList(api, data)

    override fun parseVodPageCount(data: String): Int? = macCmsVodParser.parseVodPageCount(data)

    /**
     * 从仓条目取出子配置地址
     * 兼容两种常见写法：字符串数组 ["http://..."]，对象数组 [{"name":"仓库1","url":"http://..."}]
     */
    private fun repoUrl(element: JsonElement): String? {
        val raw = when (element) {
            is JsonPrimitive -> element.content
            is JsonObject -> element.textOrEmpty("url")
                .ifBlank { element.textOrEmpty("api") }
                .ifBlank { element.textOrEmpty("link") }
            else -> ""
        }
        return raw.trim().takeIf { it.isHttpUrl() }
    }
}
