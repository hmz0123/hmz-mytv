package top.yogiczy.mytv.data.repositories.vod.spider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.repositories.vod.VodSiteIssue
import top.yogiczy.mytv.data.repositories.vod.classifyVodSiteIssue
import top.yogiczy.mytv.data.repositories.vod.parser.firstPlayUrl
import top.yogiczy.mytv.data.repositories.vod.parser.sanitizePlayUrl
import top.yogiczy.mytv.data.repositories.vod.parser.stripHtml
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.ConcurrentHashMap

/** spider 首页分类 */
data class VodSpiderCategory(
    val id: String = "",
    val name: String = "",
)

/** spider 首页内容（homeContent） */
data class VodSpiderHome(
    val categoryList: List<VodSpiderCategory> = emptyList(),
    val itemList: List<VodItem> = emptyList(),
)

/** spider 分集（flag 为线路标识，playerContent 需要） */
data class VodSpiderEpisode(
    val flag: String = "",
    val name: String = "",
    val url: String = "",
)

/** spider 详情（detailContent） */
data class VodSpiderDetail(
    val item: VodItem = VodItem(),
    val episodes: List<VodSpiderEpisode> = emptyList(),
)

/**
 * TVBox spider（type=3）点播仓库（实验性）
 *
 * 负责把 spider 的 JSON 返回值转换成现有 VodItem 数据结构，并在每次调用外围做隔离：
 * 加载失败、类缺失、方法签名不匹配、运行抛异常（含 Error）都只会标记该站点不可用，
 * 返回空结果，绝不向上抛异常拖垮点播源列表或聚合搜索。
 *
 * 开关：SP.vodSpiderExperimentalEnable，默认关闭；关闭时本类所有入口直接返回空。
 */
object SpiderVodRepository {
    private val log = Logger.create("SpiderVodRepository")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** 站点实例缓存：同一进程内复用，避免每次搜索重复 init */
    private val siteCache = ConcurrentHashMap<String, SpiderRuntime>()
    private val siteMutex = Mutex()

    /** 不可用站点提示：站点名 → 原因，由界面在搜索结束后取走展示 */
    private val unavailableMap = ConcurrentHashMap<String, String>()

    /**
     * 取走并清空「不可用站点」提示明细（带原因分类），供详情页按原因统计展示
     */
    internal fun consumeUnavailableIssues(): List<VodSiteIssue> {
        if (unavailableMap.isEmpty()) return emptyList()

        val issues = unavailableMap.map { (name, reason) ->
            VodSiteIssue(
                siteName = name,
                category = classifyVodSiteIssue(reason),
                reason = reason,
            )
        }
        unavailableMap.clear()
        return issues
    }

    /**
     * 取走并清空「不可用站点」提示，供界面展示
     */
    fun consumeUnavailableTip(): String? {
        val issues = consumeUnavailableIssues()
        if (issues.isEmpty()) return null

        val names = issues.take(2).joinToString("；") { "${it.siteName}（${it.reason}）" }
        return "Spider 站点不可用 ${issues.size} 个：$names" + if (issues.size > 2) "…" else ""
    }

    /**
     * 聚合搜索用入口：searchContent → VodItem 列表
     * 单个站点失败时返回空列表，不影响其它点播源
     */
    suspend fun search(
        api: VodApi,
        keyword: String,
        page: Int = 1,
        quick: Boolean = true,
    ): List<VodItem> =
        withContext(Dispatchers.Default) {
            if (!SP.vodSpiderExperimentalEnable) return@withContext emptyList()

            val runtime = obtainRuntime(api) ?: return@withContext emptyList()
            val raw = runSpider(api, "searchContent") {
                runtime.searchContent(keyword, quick = quick, page = page)
            } ?: return@withContext emptyList()

            val itemList = parseVodList(raw, api, runtime.siteName).toMutableList()

            // 多数 spider 的搜索接口不带播放直链，这里按预算补全前几条的详情首集地址，
            // 让现有线路列表能展示与测速；超出预算的条目保持空地址，不影响搜索结果展示
            withTimeoutOrNull(Constants.VOD_SPIDER_SEARCH_BUDGET) {
                fillFirstPlayUrl(api, runtime, itemList)
            }

            itemList
        }

    /**
     * 详情：detailContent → VodSpiderDetail（含各线路分集），失败返回 null
     */
    suspend fun detail(api: VodApi, vodId: String): VodSpiderDetail? =
        withContext(Dispatchers.Default) {
            if (!SP.vodSpiderExperimentalEnable) return@withContext null

            val runtime = obtainRuntime(api) ?: return@withContext null
            val raw = runSpider(api, "detailContent") { runtime.detailContent(vodId) }
                ?: return@withContext null

            parseVodDetail(raw, api, runtime.siteName)
        }

    /**
     * 播放解析：playerContent → 最终播放地址
     * parse=1 表示需要内置播放解析器（本应用未内置），如实返回原因
     */
    suspend fun playerUrl(api: VodApi, flag: String, episodeUrl: String): String? =
        withContext(Dispatchers.Default) {
            if (!SP.vodSpiderExperimentalEnable) return@withContext null

            val runtime = obtainRuntime(api) ?: return@withContext null
            val raw = runSpider(api, "playerContent") { runtime.playerContent(flag, episodeUrl) }
                ?: return@withContext null

            val root = parseRoot(raw) ?: return@withContext null
            val needParse = root.text("parse") == "1"
            val url = root.text("url").ifBlank { root.text("playUrl") }

            if (url.isBlank()) {
                reportUnavailable(api.name, if (needParse) "需要内置播放解析器，暂不支持" else "未解析出播放地址")
                null
            } else {
                url
            }
        }

    /**
     * 首页内容：homeContent → 分类 + 条目（供后续首页接入口使用）
     */
    suspend fun home(api: VodApi): VodSpiderHome? = withContext(Dispatchers.Default) {
        if (!SP.vodSpiderExperimentalEnable) return@withContext null

        val runtime = obtainRuntime(api) ?: return@withContext null
        val raw = runSpider(api, "homeContent") { runtime.homeContent(filter = true) }
            ?: return@withContext null
        val root = parseRoot(raw) ?: return@withContext null

        val categoryList = (root["class"] as? JsonArray)?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            VodSpiderCategory(
                id = obj.text("type_id"),
                name = obj.text("type_name"),
            ).takeIf { it.id.isNotBlank() && it.name.isNotBlank() }
        }.orEmpty()

        VodSpiderHome(
            categoryList = categoryList,
            itemList = parseVodList(raw, api, runtime.siteName),
        )
    }

    /**
     * 分类内容：categoryContent → VodItem 列表
     */
    suspend fun category(api: VodApi, typeId: String, page: Int = 1): List<VodItem> =
        withContext(Dispatchers.Default) {
            if (!SP.vodSpiderExperimentalEnable) return@withContext emptyList()

            val runtime = obtainRuntime(api) ?: return@withContext emptyList()
            val raw = runSpider(api, "categoryContent") {
                runtime.categoryContent(typeId, page, filter = false)
            } ?: return@withContext emptyList()

            parseVodList(raw, api, runtime.siteName)
        }

    /**
     * 取站点实例（成功结果按 包地址+类名+ext 缓存）
     * 类加载放在互斥锁内，第三方 init（可能访问网络）放在锁外并带超时，
     * 避免一个站点的 init 卡住其它 spider 站点；失败不缓存实例，下次搜索仍可重试
     */
    private suspend fun obtainRuntime(api: VodApi): SpiderRuntime? {
        val cacheKey = "${api.url}|${api.spiderClass}|${api.ext}"
        siteCache[cacheKey]?.let { return it }

        val runtime = siteMutex.withLock {
            siteCache[cacheKey] ?: try {
                SpiderJarLoader.createRuntime(
                    context = AppGlobal.appContext,
                    jarUrl = api.url,
                    siteName = api.name.ifBlank { api.spiderClass },
                    siteClass = api.spiderClass,
                )
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Throwable) {
                reportUnavailable(api.name, ex.spiderBrief())
                log.e("Spider 站点加载失败：${api.name}", ex)
                null
            }
        } ?: return null

        return try {
            runtime.init(AppGlobal.appContext, api.ext)
            // 站点可各自挂载不同的 jar，站点数量可能上百，缓存过多实例会长期占内存：
            // 超出上限整体清空（实例可重建，jar 文件与类加载器另有缓存，不会重复下载），
            // 清空前先释放实例，避免 js 站点的 QuickJS 上下文长期驻留
            if (siteCache.size >= Constants.VOD_SPIDER_SITE_CACHE_MAX) {
                siteCache.values.forEach { it.destroy() }
                siteCache.clear()
            }
            siteCache[cacheKey] = runtime
            runtime
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Throwable) {
            reportUnavailable(api.name, ex.spiderBrief())
            log.e("Spider 站点初始化失败：${api.name}", ex)
            null
        }
    }

    /**
     * 调用外围统一兜底：任何 Throwable 都转成「站点不可用」提示，返回 null
     */
    private suspend fun <T> runSpider(api: VodApi, action: String, block: suspend () -> T): T? {
        return try {
            block()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Throwable) {
            reportUnavailable(api.name, ex.spiderBrief())
            log.e("Spider 站点 $action 失败：${api.name}", ex)
            null
        }
    }

    private fun reportUnavailable(siteName: String, reason: String) {
        unavailableMap[siteName.ifBlank { "未命名 spider 站点" }] = reason.take(80)
    }

    /**
     * 按预算补全搜索结果的首集直链：条数、单次超时与总预算均受常量限制
     */
    private suspend fun fillFirstPlayUrl(
        api: VodApi,
        runtime: SpiderRuntime,
        itemList: MutableList<VodItem>,
    ) {
        val deadline = System.currentTimeMillis() + Constants.VOD_SPIDER_DETAIL_BUDGET
        var resolvedCount = 0

        itemList.forEachIndexed { index, item ->
            if (resolvedCount >= Constants.VOD_SPIDER_DETAIL_MAX_ITEMS) return
            if (item.playUrl.isNotBlank() || item.vodId.isBlank()) return@forEachIndexed
            if (System.currentTimeMillis() >= deadline) return

            val detail = runSpider(api, "detailContent") { runtime.detailContent(item.vodId) }
                ?: return@forEachIndexed
            val detailItem = parseVodDetail(detail, api, runtime.siteName)?.item
                ?: return@forEachIndexed

            itemList[index] = item.copy(
                playUrl = detailItem.playUrl,
                year = item.year.ifBlank { detailItem.year },
                poster = item.poster.ifBlank { detailItem.poster },
                remarks = item.remarks.ifBlank { detailItem.remarks },
                description = item.description.ifBlank { detailItem.description },
            )
            resolvedCount++
        }
    }

    /**
     * 解析 spider 返回的 list 结构，字段缺失/类型异常时逐条跳过
     */
    private fun parseVodList(raw: String, api: VodApi, apiName: String): List<VodItem> {
        val root = parseRoot(raw) ?: return emptyList()
        val list = root["list"] as? JsonArray ?: return emptyList()

        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.text("vod_name")
            if (name.isBlank()) return@mapNotNull null

            VodItem(
                name = name,
                year = obj.text("vod_year"),
                poster = obj.text("vod_pic"),
                remarks = obj.text("vod_remarks"),
                description = obj.text("vod_blurb")
                    .ifBlank { obj.text("vod_content") }
                    .stripHtml(),
                apiUrl = api.url,
                apiName = apiName,
                vodId = obj.text("vod_id"),
                playUrl = firstPlayUrl(obj.text("vod_play_url")),
                sourceType = api.type,
                spiderClass = api.spiderClass,
                ext = api.ext,
                // 网盘站：解析阶段已判定，随条目/线路一路带到播放请求，供起播前拦截
                pan = api.pan,
            )
        }
    }

    /**
     * 解析详情：vod_play_from / vod_play_url 以 $$$ 分组线路、以 # 分隔分集
     */
    private fun parseVodDetail(raw: String, api: VodApi, apiName: String): VodSpiderDetail? {
        val root = parseRoot(raw) ?: return null
        val obj = (root["list"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null

        val playFromList = obj.text("vod_play_from").split("\$\$\$")
        val playUrlGroups = obj.text("vod_play_url").split("\$\$\$")

        val episodeList = mutableListOf<VodSpiderEpisode>()
        playUrlGroups.forEachIndexed { groupIndex, group ->
            val flag = playFromList.getOrNull(groupIndex)?.ifBlank { "line${groupIndex + 1}" }
                ?: "line${groupIndex + 1}"

            group.split("#").forEach { entry ->
                val url = sanitizePlayUrl(entry)
                if (url.isBlank()) return@forEach
                episodeList.add(
                    VodSpiderEpisode(
                        flag = flag,
                        name = entry.substringBefore("\$").ifBlank { "正片" },
                        url = url,
                    )
                )
            }
        }

        val item = VodItem(
            name = obj.text("vod_name"),
            year = obj.text("vod_year"),
            poster = obj.text("vod_pic"),
            remarks = obj.text("vod_remarks"),
            description = obj.text("vod_blurb")
                .ifBlank { obj.text("vod_content") }
                .stripHtml(),
            apiUrl = api.url,
            apiName = apiName,
            vodId = obj.text("vod_id"),
            playUrl = episodeList.firstOrNull()?.url.orEmpty(),
            sourceType = api.type,
            spiderClass = api.spiderClass,
            ext = api.ext,
            // 网盘站：解析阶段已判定，随条目/线路一路带到播放请求，供起播前拦截
            pan = api.pan,
        )

        return VodSpiderDetail(item = item, episodes = episodeList)
    }

    private fun parseRoot(raw: String): JsonObject? = runCatching {
        json.parseToJsonElement(raw.trim()) as? JsonObject
    }.getOrNull()

    /** 安全读取 JSON 字段文本：缺失、null 或非基本类型返回空串 */
    private fun JsonObject.text(key: String): String = when (val element = this[key]) {
        null, is JsonNull -> ""
        is JsonPrimitive -> element.content.trim()
        else -> ""
    }
}
