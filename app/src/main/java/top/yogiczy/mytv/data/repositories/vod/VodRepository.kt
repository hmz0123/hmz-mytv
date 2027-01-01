package top.yogiczy.mytv.data.repositories.vod

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodDetail
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodSource
import top.yogiczy.mytv.data.entities.VodSourceLoadResult
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.repositories.FileCacheRepository
import top.yogiczy.mytv.data.repositories.vod.parser.MacCmsVodParser
import top.yogiczy.mytv.data.repositories.vod.parser.sanitizePlayUrl
import top.yogiczy.mytv.data.repositories.vod.parser.VodParser
import top.yogiczy.mytv.data.repositories.vod.parser.dedupKey
import top.yogiczy.mytv.data.repositories.vod.spider.SpiderVodRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.data.utils.VodTitleYearNormalizer
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.TimeUnit

/**
 * 点播聚合搜索按需智能翻页策略（默认关闭：paging = null 时保持原单页行为）
 *
 * @param strictKeyword 严格同名匹配关键词，非空才启用补搜
 * @param targetYear 详情页目标年份，非空时目标年份匹配卡为 0 即触发补搜
 * @param maxPage 最大页码（首轮 pg=1 之后最多补拉 pg=2..maxPage）
 */
data class VodSearchPaging(
    val strictKeyword: String? = null,
    val targetYear: String? = null,
    val maxPage: Int = Constants.VOD_SEARCH_PAGING_MAX_PAGE,
)

/** 单个搜索接口一页的解析结果：条目 + 总页数 + 本页原始响应条目数 */
internal data class VodSearchApiPage(
    val items: List<VodItem>,
    val pageCount: Int?,
    val rawItemCount: Int,
)

/**
 * 是否需要触发按需补搜（纯函数，可单测）
 *
 * - first round 全空不触发（大概率关键词本身无命中，翻页也捞不到）；
 * - 详情页带了 targetYear：目标年份匹配卡为 0 或严格同名卡不足阈值都触发；
 * - 搜索页无 targetYear：严格同名卡数量低于 [Constants.VOD_SEARCH_STRICT_MIN_CARDS] 触发。
 */
internal fun needsSupplementalSearch(
    aggregated: List<VodAggregatedItem>,
    paging: VodSearchPaging,
): Boolean {
    val strictKeyword = paging.strictKeyword?.trim().orEmpty()
    if (strictKeyword.isBlank()) return false
    if (aggregated.isEmpty()) return false

    val strictCards = aggregated.filter { VodMerger.isStrictTitleMatch(it.name, strictKeyword) }
    val targetYear = VodMerger.cleanYear(paging.targetYear.orEmpty())
    if (targetYear.isNotEmpty() && strictCards.none { VodMerger.cleanYear(it.year) == targetYear }) {
        return true
    }
    return strictCards.size < Constants.VOD_SEARCH_STRICT_MIN_CARDS
}

/**
 * 是否有下一页可翻（纯函数，可单测）
 * 有 pagecount 时按 page < pageCount 判断；无 pagecount 时本页原始条目数 >= 满页阈值（10）才继续
 */
internal fun canFetchNextSearchPage(currentPage: Int, pageCount: Int?, currentRawItemCount: Int): Boolean =
    if (pageCount != null) currentPage < pageCount
    else currentRawItemCount >= Constants.VOD_SEARCH_FULL_PAGE_MIN_ITEMS

/**
 * 判断翻页结果是否与上一页完全重复（纯函数，可单测）
 * 按条目身份集合比较：优先 vodId，缺失时回退 片名|年份|播放地址；空页不算重复（由调用方按空页终止）
 */
internal fun isSameSearchPage(previous: List<VodItem>, next: List<VodItem>): Boolean {
    if (previous.isEmpty() || next.isEmpty()) return false
    fun identity(item: VodItem): String = if (item.vodId.isNotBlank()) {
        "id:${item.vodId}"
    } else {
        "${item.name}|${item.year}|${item.playUrl}"
    }
    return previous.map(::identity).toSet() == next.map(::identity).toSet()
}

/**
 * 点播源获取
 * 复用全局网络闸门（最多 6 路并发）与本地文件缓存，解析全部在 Default 线程执行
 */
class VodRepository {
    private val log = Logger.create(javaClass.simpleName)

    private companion object {
        /** 分集缓存最多保留的影片数量 */
        const val VOD_PLAY_LINE_CACHE_SIZE = 30

        /**
         * 分集缓存有效期（毫秒）
         * 采集站的线路（尤其 m3u8 直链）往往几小时就失效，缓存过久会在「隔几天再点同一部」时
         * 返回已死的线路，触发全线路失败后一遍遍换线；30 分钟折中，既避免短时间重复搜索，又不至于长期返回过期线路
         */
        const val VOD_PLAY_LINE_CACHE_TTL_MS = 30 * 60 * 1000L

        /**
         * 首张目标卡降级（电影目标下全为剧集线路）时，最多顺延再试几张候选卡。
         * 取 5 → 候选池上限 6 张，覆盖多源拆分出的同名卡片（正片/剧集/空年份各成一卡）；
         * 共用总预算 [Constants.VOD_DETAIL_TOTAL_BUDGET]，不无限等待，正常路径不受影响。
         */
        const val FALLBACK_CARD_LIMIT = 5

        /**
         * 同卡顺延补拉的每批并发条数：首轮未命中正片时，按每批 2 条小并发补拉剩余线路，
         * 既缩短串行等待，又受全局网络闸门约束不致压垮弱网
         */
        const val SAME_CARD_EXTEND_BATCH_SIZE = 2

        /** 分集缓存条目：结果 + 写入时间戳 + 目标卡简介（供详情页兜底），用于过期判定 */
        private data class PlayLineCacheEntry(
            val lines: List<VodPlayLine>,
            val timestamp: Long,
            val description: String = "",
        )

        /**
         * 分集结果进程内缓存（所有仓库实例共享）
         * 同一部影片重复打开详情页时不再重复搜索与拉取详情；容量超限整体清空，避免长期占内存
         */
        val playLineCache =
            java.util.concurrent.ConcurrentHashMap<String, PlayLineCacheEntry>()
    }

    /**
     * 点播源请求客户端：显式设置连接/读取/整体超时，
     * 避免电视端弱网时单次请求长时间挂起
     */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * spider 站点的隔离执行作用域
     *
     * 第三方 spider 内部是纯阻塞调用，不响应协程取消（见 SpiderRuntime.call 的说明），
     * 若直接在聚合搜索的协程里调用，一个卡住的站点会把整条搜索流程（含后续 JSON 接口）一起拖住。
     * 放到独立作用域里执行、宿主只等自己的预算，影响就被关在这一个站点的超时内。
     */
    private val spiderSearchScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    /**
     * 每个点播源使用独立缓存文件，避免多个源互相覆盖
     */
    private class VodCache(fileName: String) : FileCacheRepository(fileName) {
        suspend fun load(cacheTime: Long, fetchOp: suspend () -> String): String =
            getOrRefresh(cacheTime, fetchOp)
    }

    private fun String.cacheFileName() = "vod_${hashCode()}.txt"

    /**
     * 获取点播源配置文本（优先使用未过期的本地缓存）
     */
    private suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        log.d("获取远程点播源: $url")

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", SP.videoPlayerUserAgent)
            .build()

        try {
            // 走全局网络闸门（最多 6 路并发），防止并发请求过多导致低内存设备 OOM
            AppGlobal.networkSemaphore.withPermit {
                with(client.newCall(request).execute()) {
                    if (!isSuccessful) throw Exception("获取远程点播源失败: $code")

                    body!!.string()
                }
            }
        } catch (ex: Exception) {
            log.e("获取远程点播源失败", ex)
            throw Exception("获取远程点播源失败，请检查网络连接", ex)
        }
    }

    /**
     * 加载点播源：拉取配置 → 识别格式 → 解析接口列表
     * 任何异常都以 Exception 抛出，由调用方兜底提示，绝不导致闪退
     *
     * @param offerLiveHint 解析成功后是否排队「配置内含直播源」确认提示。
     *        只有设置页的「添加/加载点播源」需要询问；聚合搜索批量加载接口列表时传 false，
     *        避免用户只是想搜片就被弹窗打断。
     */
    suspend fun getVodSource(
        source: VodSource,
        cacheTime: Long = Constants.VOD_SOURCE_CACHE_TIME,
        offerLiveHint: Boolean = true,
    ): VodSourceLoadResult = withContext(Dispatchers.Default) {
        val url = source.url.trim()
        if (url.isBlank()) throw Exception("点播源地址为空")

        try {
            val sourceData = loadSourceText(url, cacheTime)

            // 按返回内容自动识别格式，识别不出时给出明确的支持范围
            val parser = VodParser.instances.firstOrNull {
                runCatching { it.isSupport(url, sourceData) }.getOrDefault(false)
            } ?: throw Exception(
                "不支持的点播源格式，支持：苹果CMS JSON/XML 接口、TVBox 单仓/多仓配置" +
                        "（含 type=0 XML 站点与实验性 spider）、m3u/m3u8 列表"
            )

            // 多仓展开需要继续拉取子配置，统一走带缓存 + 并发闸门的 fetcher
            val fetcher: suspend (String) -> String = { childUrl ->
                loadSourceText(childUrl, cacheTime)
            }
            val parseResult = parser.parseApiList(url, sourceData, fetcher)
            if (parseResult.apiList.isEmpty()) {
                throw Exception(parseResult.detail.ifBlank { "未解析到可用点播接口" })
            }

            log.i("解析点播源完成：${parser.sourceType.title}，${parseResult.detail}")

            // 配置自带 lives（直播源）：回写到该点播源上，并在需要时排队一次确认提示。
            // 这里只做提示入队，真正的「加入直播源历史 + 切换」由用户在弹窗里确认后执行
            if (offerLiveHint && parseResult.liveUrlList.isNotEmpty()) {
                runCatching { VodLiveSourceLinker.onVodSourceLoaded(url, parseResult.liveUrlList) }
                    .onFailure { log.e("直播源提示入队失败", it) }
            }

            VodSourceLoadResult(
                type = parser.sourceType,
                apiList = parseResult.apiList,
                detail = parseResult.detail,
                // 默认不参与搜索的网盘站点单独带出：设置页要据此显示「N 个网盘站点默认不参与搜索」
                excludedPanApiList = parseResult.excludedPanApiList,
                // 配置内声明的直播源地址：设置页据此提示「是否添加为当前直播源」
                liveUrlList = parseResult.liveUrlList,
            )
        } catch (ex: Exception) {
            log.e("加载点播源失败", ex)
            throw Exception(ex.message ?: "加载点播源失败，请检查地址与网络", ex)
        }
    }

    /**
     * 加载源配置文本（优先未过期的本地缓存）
     * 多仓内的子仓配置同样按 url 独立缓存，避免每次搜索都重新拉取全部仓库
     */
    private suspend fun loadSourceText(url: String, cacheTime: Long): String =
        VodCache(url.cacheFileName()).load(cacheTime) { fetch(url) }

    /**
     * 解析后归一化片名末尾粘连年份：仅生成规范化副本，不改动界面展示逻辑
     * 「美丽人生1997」→ 片名「美丽人生」+ 年份「1997」，让归并、详情页年份匹配与线路年份优排全链路生效
     */
    private fun normalizeTitleYear(itemList: List<VodItem>): List<VodItem> = itemList.map { item ->
        val (name, year) = VodTitleYearNormalizer.splitTitleYear(item.name, item.year)
        if (name == item.name && year == item.year) item else item.copy(name = name, year = year)
    }

    /**
     * 点播搜索（供后续聚合搜索复用）
     * 单个接口失败时静默返回空列表，不影响其他源
     */
    suspend fun searchVodList(
        api: VodApi,
        keyword: String,
        page: Int = 1,
        spiderQuick: Boolean = true,
    ): List<VodItem> = searchVodApiPage(api, keyword, page, spiderQuick = spiderQuick).items

    /**
     * 拉取单个接口某一页的搜索结果并附带分页元数据
     * 原始响应条目数与 pagecount 用于按需智能翻页判定；任何异常静默返回空页，绝不向上抛
     */
    private suspend fun searchVodApiPage(
        api: VodApi,
        keyword: String,
        page: Int,
        forceDetailQuery: Boolean = false,
        spiderQuick: Boolean = true,
    ): VodSearchApiPage = withContext(Dispatchers.Default) {
        try {
            // TVBox type=3 第三方 spider（实验性）：不请求 HTTP 接口，走反射桥接层，
            // 该层已做全链路兜底，失败只会返回空列表并标记站点不可用
            if (api.type == VodSourceType.TVBOX_SPIDER) {
                val items = normalizeTitleYear(SpiderVodRepository.search(api, keyword, page, quick = spiderQuick))
                return@withContext VodSearchApiPage(items, pageCount = null, rawItemCount = items.size)
            }

            val parser = VodParser.instances.firstOrNull { it.sourceType == api.type }
                ?: throw Exception("不支持的点播格式")

            val sourceData = fetch(parser.buildListUrl(api, keyword, page))
            var itemList = parser.parseVodList(api, sourceData)
            var rawItemCount = itemList.size
            var pageCount = parser.parseVodPageCount(sourceData)

            // 部分苹果CMS站点的 ac=videolist 搜不到内容或不带播放地址，回退 ac=detail 再试一次；
            // 兜底请求失败时保留主请求的结果，不影响本次搜索
            var fallbackUsed = false
            if (itemList.isEmpty() || itemList.all { it.playUrl.isBlank() }) {
                parser.buildFallbackListUrl(api, keyword, page)?.let { fallbackUrl ->
                    fallbackUsed = true
                    val fallbackData = runCatching { fetch(fallbackUrl) }.getOrNull()
                    if (fallbackData != null) {
                        val fallbackItems = runCatching { parser.parseVodList(api, fallbackData) }.getOrNull()
                        if (fallbackItems != null && fallbackItems.isNotEmpty()) {
                            itemList = fallbackItems
                            rawItemCount = fallbackItems.size
                            pageCount = parser.parseVodPageCount(fallbackData) ?: pageCount
                        }
                    }
                }
            }

            // 补搜阶段对主力站点追加一次 ac=detail：部分老站 videolist 只返回新片，
            // detail 搜索才能捞到更早年份；两边结果按线路 key 去重合并，共享本次预算
            if (forceDetailQuery && !fallbackUsed) {
                parser.buildFallbackListUrl(api, keyword, page)?.let { detailUrl ->
                    val detailData = runCatching { fetch(detailUrl) }.getOrNull()
                    if (detailData != null) {
                        val detailItems = runCatching { parser.parseVodList(api, detailData) }.getOrNull()
                        if (detailItems != null && detailItems.isNotEmpty()) {
                            itemList = (itemList + detailItems).distinctBy { VodMerger.lineKeyOf(it) }
                            rawItemCount = maxOf(rawItemCount, detailItems.size)
                            pageCount = parser.parseVodPageCount(detailData) ?: pageCount
                        }
                    }
                }
            }

            // m3u 类源没有服务端搜索接口，按片名在本地过滤（也不参与服务端翻页）
            val filtered = if (api.type == VodSourceType.M3U) {
                itemList.filter { it.name.contains(keyword, ignoreCase = true) }
            } else {
                itemList
            }
            VodSearchApiPage(normalizeTitleYear(filtered), pageCount, rawItemCount)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            log.e("点播搜索失败: ${api.url}", ex)
            VodSearchApiPage(emptyList(), pageCount = null, rawItemCount = 0)
        }
    }

    /**
     * spider 站点搜索（隔离执行）
     *
     * 把第三方 spider 的阻塞调用放到 [spiderSearchScope] 里跑，宿主只等 [budgetMs]：
     * 超时后立即返回空结果，卡住的站点最多浪费它自己的预算，不会拖住后续 JSON 接口；
     * 超时时尽力取消，若第三方代码不响应取消则由它自己（OkHttp callTimeout）结束。
     */
    private suspend fun searchSpiderIsolated(
        api: VodApi,
        keyword: String,
        page: Int,
        budgetMs: Long,
        spiderQuick: Boolean = true,
    ): List<VodItem> {
        if (budgetMs <= 0) return emptyList()

        val deferred = spiderSearchScope.async { searchVodList(api, keyword, page, spiderQuick) }
        return try {
            val result = withTimeoutOrNull(budgetMs) { deferred.await() }
            if (result == null) deferred.cancel()
            result.orEmpty()
        } catch (ex: CancellationException) {
            deferred.cancel()
            throw ex
        }
    }

    /**
     * 清除指定点播源的本地缓存
     */
    fun clearCache(source: VodSource) {
        try {
            VodCache(source.url.cacheFileName()).clearCache()
        } catch (ex: Exception) {
            log.e("清除点播源缓存失败", ex)
        }
    }

    /**
     * 取走「站点不可用」提示（spider 加载失败、XML 规则站点不支持等）
     * 这些失败只记录在提示里，由界面在搜索结束后展示，不影响其它点播源
     */
    fun consumeUnavailableTip(): String? = listOfNotNull(
        SpiderVodRepository.consumeUnavailableTip(),
        VodSiteTips.consume(),
    ).joinToString("；").ifBlank { null }

    /**
     * 取走「站点不可用」汇总（按原因分类 + 明细）
     *
     * 详情页用它把「线路为什么变少」如实告诉用户：结果区只显示一行统计，
     * 明细交给「信息键」查看，既不多占屏幕也不打断遥控器焦点链。
     */
    internal fun consumeUnavailableSummary(): VodSiteUnavailableSummary? {
        val issues = SpiderVodRepository.consumeUnavailableIssues() + VodSiteTips.consumeIssues()
        return VodSiteUnavailableSummary(issues).takeIf { it.total > 0 }
    }

    /**
     * 拉取全部点播源的接口列表（命中本地缓存时不产生网络请求）
     * 单个源加载失败/超时静默跳过，不影响其它源
     */
    private suspend fun loadSearchApiList(): List<VodApi> = coroutineScope {
        VodSourceRepository.getSourceList().map { source ->
            async {
                runCatching {
                    withTimeoutOrNull(Constants.VOD_SOURCE_LOAD_TIMEOUT) {
                        // 聚合搜索只是取接口列表，不打扰用户：不带出「内含直播源」提示
                        getVodSource(source, offerLiveHint = false)
                    }
                }.getOrNull()?.apiList.orEmpty()
            }
        }.awaitAll().flatten().distinctBy {
            // 去重键：spider 站点按「包地址+类名」，其余按归一化接口地址
            it.dedupKey()
        }.let { apiList ->
            // 聚合搜索入口再做一次兜底过滤：解析层已按开关剔除网盘站点，
            // 这里覆盖「历史缓存里仍带网盘接口」等情况，保证开关变化后新状态立即生效
            val split = VodPanPolicy.splitForSearch(apiList, SP.vodPanSearchEnable)
            if (split.excludedPan.isNotEmpty()) {
                log.i("网盘站点默认不参与搜索，已剔除 ${split.excludedPan.size} 个接口")
            }
            split.searchable
        }
    }

    /**
     * 聚合搜索（流式，边搜边出）
     *
     * 分阶段：
     * 1. 取接口列表（命中缓存时无网络请求），按「当前选中源 → 历史命中率/最近命中」排序后分配名额：
     *    HTTP 接口（苹果CMS JSON/XML、m3u）优先占满名额，spider 站点只保留
     *    [Constants.VOD_SEARCH_SPIDER_MAX_API] 个尾巴名额（详见 [VodSearchApiRanking.selectForSearch]）；
     * 2. HTTP 车道：固定 [Constants.VOD_SEARCH_CONCURRENCY]（6 个，与全局闸门 Semaphore(6) 对齐）个 worker
     *    从同一个队列流式领取接口，谁先结束谁先领下一个；单接口预算 [Constants.VOD_SEARCH_TIMEOUT]（3 秒），
     *    慢接口只占用自己那一个 worker，不会拖住同批其它接口（详见 [runVodSearchPool]）；
     * 3. 任一接口返回就把条目并入累积列表并立刻发一次归并快照（同一部影片按片名+年份合并线路），
     *    调用方无需等全部接口完成即可渲染、操作；
     * 4. 总耗时上限 [Constants.VOD_SEARCH_TOTAL_TIMEOUT]（15 秒），到点停止发起新接口，已到的结果照常展示；
     * 5. spider 车道排在 HTTP 接口之后，只用剩余预算，且串行 + 独立作用域执行：
     *    第三方 spider 内部是不响应协程取消的阻塞调用，放在独立作用域里等超时，
     *    卡住的站点不会拖住整条搜索流程；
     * 6. 本次命中情况写回 SP，供下次搜索排序（写失败不影响结果）。
     *
     * 单个接口失败/超时/解析异常都被静默跳过，绝不抛出异常导致闪退。
     */
    fun searchVodListAggregatedFlow(
        keyword: String,
        page: Int = 1,
        paging: VodSearchPaging? = null,
        onSupplementalSearchState: ((Boolean) -> Unit)? = null,
    ): Flow<List<VodAggregatedItem>> = channelFlow {
        // 接口列表读取、SP/JSON 解析与命中统计全部切到 IO，调用方可安全在 Main 协程 collect
        withContext(Dispatchers.IO) {
        val searchKeyword = keyword.trim()
        if (searchKeyword.isBlank()) {
            send(emptyList())
            return@withContext
        }

        // 1. 接口列表 + 优先级排序 + 名额分配
        val apiList = runCatching { loadSearchApiList() }.getOrElse { emptyList() }
        if (apiList.isEmpty()) {
            log.w("聚合搜索跳过：没有可用的点播接口")
            send(emptyList())
            return@withContext
        }
        val sortedApiList = VodSearchApiRanking.sortByPriority(apiList, SP.vodSourceUrl)
        val explorationKeys = VodSearchApiRanking.explorationCandidateKeys(sortedApiList, SP.vodSourceUrl)
        val orderedApiList = VodSearchApiRanking.selectForSearch(
            sortedApiList = sortedApiList,
            maxApi = Constants.VOD_SEARCH_MAX_API,
            spiderMaxApi = Constants.VOD_SEARCH_SPIDER_MAX_API,
            exploreSlots = Constants.VOD_SEARCH_EXPLORE_SLOTS,
            isExploration = { api -> VodSearchApiRanking.keyOf(api) in explorationKeys },
        )
        val selectedApiKeys = orderedApiList.map { VodSearchApiRanking.keyOf(it) }.toSet()
        // 被首轮名额截断的 HTTP JSON/XML 站点：严格命中不足时进入尾部覆盖波
        val tailHttpApiList = sortedApiList.filter { api ->
            api.type != VodSourceType.TVBOX_SPIDER &&
                    api.type != VodSourceType.M3U &&
                    VodSearchApiRanking.keyOf(api) !in selectedApiKeys
        }
        val exploreSelectedCount = orderedApiList.count { api ->
            api.type != VodSourceType.TVBOX_SPIDER &&
                    VodSearchApiRanking.keyOf(api) in explorationKeys
        }
        log.i(
            "聚合搜索诊断：总接口 ${sortedApiList.size}，首轮入选 ${orderedApiList.size}（探索位 $exploreSelectedCount），" +
                    "尾部待覆盖 ${tailHttpApiList.size}"
        )
        val httpApiList = orderedApiList.filter { it.type != VodSourceType.TVBOX_SPIDER }
        val spiderApiList = orderedApiList.filter { it.type == VodSourceType.TVBOX_SPIDER }

        // 2~4. 并发搜索 + 增量归并 + 总耗时上限
        val mergedItemList = mutableListOf<VodItem>()
        val mergeMutex = Mutex()
        val hitMap = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        // 每个接口最近一页的元数据（条目/总页数/原始条目数）：按需补搜判定满页与重复页短路用
        val lastPageByApi = java.util.concurrent.ConcurrentHashMap<String, VodSearchApiPage>()
        val stoppedSupplementApis =
            java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

        // 剩余预算的判定基准：总耗时上限从开始搜索时算起
        val deadline = System.currentTimeMillis() + Constants.VOD_SEARCH_TOTAL_TIMEOUT

        /**
         * 拉取单个接口某一页（失败/超时按空页处理；上层取消原样抛出）
         */
        suspend fun fetchPage(
            api: VodApi,
            pageNum: Int,
            budgetMs: Long,
            forceDetailQuery: Boolean = false,
            spiderQuick: Boolean = true,
        ): VodSearchApiPage {
            return try {
                if (api.type == VodSourceType.TVBOX_SPIDER) {
                    // spider 走隔离作用域：第三方阻塞调用不响应取消，只等预算，不拖住整条搜索
                    val items = searchSpiderIsolated(api, searchKeyword, pageNum, budgetMs, spiderQuick)
                    VodSearchApiPage(items, pageCount = null, rawItemCount = items.size)
                } else {
                    withTimeoutOrNull(budgetMs) {
                        searchVodApiPage(
                            api = api,
                            keyword = searchKeyword,
                            page = pageNum,
                            forceDetailQuery = forceDetailQuery,
                            spiderQuick = spiderQuick,
                        )
                    } ?: VodSearchApiPage(emptyList(), pageCount = null, rawItemCount = 0)
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                log.e("聚合搜索单接口失败: ${api.url}", ex)
                VodSearchApiPage(emptyList(), pageCount = null, rawItemCount = 0)
            }
        }

        /**
         * 搜索单个接口某一页并把结果并入累积列表
         * 补搜页（isFirstRound=false）返回空页或与上一页完全重复时，标记该站终止翻页并跳过本次合并
         */
        suspend fun searchOne(
            api: VodApi,
            budgetMs: Long,
            pageNum: Int,
            isFirstRound: Boolean,
            forceDetailQuery: Boolean = false,
            spiderQuick: Boolean = true,
        ) {
            val key = VodSearchApiRanking.keyOf(api)
            val pageData = fetchPage(api, pageNum, budgetMs, forceDetailQuery, spiderQuick)
            if (!isFirstRound) {
                val previous = lastPageByApi[key]
                if (pageData.items.isEmpty() ||
                    (previous != null && isSameSearchPage(previous.items, pageData.items))
                ) {
                    stoppedSupplementApis.add(key)
                    return
                }
            }
            lastPageByApi[key] = pageData

            // 严格同名免死金牌 + 单站内部优先：严格条目先过滤、先归并、先发流；
            // 启发式过滤（解说/预告/花絮）对严格条目豁免，年份/形态安全闸门仍由 merge 严格校验
            val strictKeyword = paging?.strictKeyword?.trim()?.takeIf { it.isNotEmpty() }
            val prioritized = VodMerger.prioritizeStrictItems(pageData.items, strictKeyword)
            val strictItems = if (strictKeyword == null) {
                emptyList()
            } else {
                prioritized.filter { VodMerger.isStrictTitleMatch(it.name, strictKeyword) }
            }
            val restItems = if (strictKeyword == null) {
                prioritized
            } else {
                prioritized.filterNot { VodMerger.isStrictTitleMatch(it.name, strictKeyword) }
            }
            val batches = listOf(strictItems, restItems).filter { it.isNotEmpty() }
            if (batches.isEmpty()) return

            // 归并与发送都在锁内完成，保证快照顺序与累积列表一致
            mergeMutex.withLock {
                var anyAccepted = false
                batches.forEach { batch ->
                    // 关键词不含解说意图时剔除解说/速看；严格同名条目豁免该启发式过滤
                    val filteredList = if (VodMerger.hasExplanationIntent(searchKeyword)) {
                        batch
                    } else {
                        batch.filterNot { item ->
                            VodMerger.shouldApplyHeuristicFilters(item.name, strictKeyword) &&
                                    VodMerger.isExplanationEntry(item.name)
                        }
                    }
                    if (filteredList.isEmpty()) return@forEach

                    // 双重拦截之二：入列前逐条复核标题/年份/形态，脏线路不进累积列表、
                    // 不污染命中统计与拼音词库回流
                    val acceptedList = VodMerger.acceptedSubLines(
                        accumulated = mergedItemList,
                        incoming = filteredList,
                        strictKeyword = strictKeyword,
                    )
                    if (acceptedList.isEmpty()) return@forEach
                    anyAccepted = true
                    hitMap[key] = true
                    mergedItemList.addAll(acceptedList)
                    send(VodMerger.merge(mergedItemList, strictKeyword))
                }
                if (!anyAccepted && isFirstRound) hitMap[key] = false
            }
        }

        runCatching {
            withTimeoutOrNull(Constants.VOD_SEARCH_TOTAL_TIMEOUT) {
                // HTTP 车道：流式 worker 池，慢接口/超时接口只占用自己那一个 worker
                runVodSearchPool(
                    apiList = httpApiList,
                    concurrency = Constants.VOD_SEARCH_CONCURRENCY,
                    deadline = deadline,
                    searchOne = { api, budgetMs -> searchOne(api, budgetMs, page, isFirstRound = true) },
                )

                // spider 车道：只吃 HTTP 车道用剩的预算，逐个串行执行
                for (api in spiderApiList) {
                    val remain = deadline - System.currentTimeMillis()
                    if (remain <= 0) break
                    searchOne(api, minOf(Constants.VOD_SEARCH_TIMEOUT, remain), page, isFirstRound = true)
                }
            }
        }.onFailure { ex ->
            if (ex is CancellationException) throw ex
            log.e("聚合搜索失败", ex)
        }

        // 4.5 按需补搜：仅严格同名/目标年份命中不足时触发，独立预算，不拖慢日常搜索
        val strictKeyword = paging?.strictKeyword?.trim()?.takeIf { it.isNotEmpty() }
        if (paging != null &&
            strictKeyword != null &&
            page < paging.maxPage &&
            needsSupplementalSearch(VodMerger.merge(mergedItemList, strictKeyword), paging)
        ) {
            fun strictCardCount(): Int = VodMerger.merge(mergedItemList, strictKeyword)
                .count { VodMerger.isStrictTitleMatch(it.name, strictKeyword) }

            // 主力满页站点补搜时追加 ac=detail；尾部波只对有富数据的高分/低延迟站追加
            fun isDetailSupplementCandidate(api: VodApi): Boolean =
                api.healthScore >= 80f || api.latencyMs in 1..3000

            val eligibleApis = orderedApiList
                .filter { api ->
                    api.type != VodSourceType.TVBOX_SPIDER && api.type != VodSourceType.M3U
                }
                .filter { api ->
                    val key = VodSearchApiRanking.keyOf(api)
                    val meta = lastPageByApi[key] ?: return@filter false
                    canFetchNextSearchPage(page, meta.pageCount, meta.rawItemCount)
                }
                .take(Constants.VOD_SEARCH_PAGING_MAX_SOURCES)
            val tailApis = tailHttpApiList.take(Constants.VOD_SEARCH_TAIL_MAX_SOURCES)
            val hasSpiderSupplement = spiderApiList.isNotEmpty()
            var notifiedSupplementStart = false
            try {
                // 尾部覆盖波：补搜被首轮名额截断的 HTTP 站点第 1 页
                if (tailApis.isNotEmpty() && needsSupplementalSearch(VodMerger.merge(mergedItemList, strictKeyword), paging)) {
                    if (!notifiedSupplementStart) {
                        notifiedSupplementStart = true
                        runCatching { onSupplementalSearchState?.invoke(true) }
                    }
                    val tailDeadline = System.currentTimeMillis() + Constants.VOD_SEARCH_EXTRA_BUDGET
                    log.i("尾部覆盖波：${tailApis.size} 个站点（strict 卡 ${strictCardCount()}）")
                    runCatching {
                        runVodSearchPool(
                            apiList = tailApis,
                            concurrency = Constants.VOD_SEARCH_CONCURRENCY,
                            deadline = tailDeadline,
                            searchOne = { api, budgetMs ->
                                searchOne(
                                    api = api,
                                    budgetMs = budgetMs,
                                    pageNum = page,
                                    isFirstRound = true,
                                    forceDetailQuery = isDetailSupplementCandidate(api),
                                )
                            },
                        )
                    }.onFailure { ex ->
                        if (ex is CancellationException) throw ex
                        log.e("尾部覆盖波失败", ex)
                    }
                }

                // Spider 命中不足时追加一次 quick=false（仅实验开关开启才会有 spiderApiList）
                if (hasSpiderSupplement && needsSupplementalSearch(VodMerger.merge(mergedItemList, strictKeyword), paging)) {
                    if (!notifiedSupplementStart) {
                        notifiedSupplementStart = true
                        runCatching { onSupplementalSearchState?.invoke(true) }
                    }
                    val spiderDeadline = System.currentTimeMillis() + Constants.VOD_SEARCH_EXTRA_BUDGET
                    log.i("Spider quick=false 补搜：${spiderApiList.size} 个站点")
                    for (api in spiderApiList) {
                        val remain = spiderDeadline - System.currentTimeMillis()
                        if (remain <= 0) break
                        searchOne(
                            api = api,
                            budgetMs = minOf(Constants.VOD_SEARCH_TIMEOUT, remain),
                            pageNum = page,
                            isFirstRound = true,
                            spiderQuick = false,
                        )
                    }
                }

                // 已入选站点的 pg=2/pg=3 翻页补搜：主力满页站点同时追加 ac=detail
                if (eligibleApis.isNotEmpty() &&
                    needsSupplementalSearch(VodMerger.merge(mergedItemList, strictKeyword), paging)
                ) {
                    if (!notifiedSupplementStart) {
                        notifiedSupplementStart = true
                        runCatching { onSupplementalSearchState?.invoke(true) }
                    }
                    val supplementDeadline = System.currentTimeMillis() + Constants.VOD_SEARCH_EXTRA_BUDGET
                    var currentPage = page + 1
                    var activeApis = eligibleApis
                    while (
                        currentPage <= paging.maxPage &&
                        activeApis.isNotEmpty() &&
                        System.currentTimeMillis() < supplementDeadline &&
                        needsSupplementalSearch(VodMerger.merge(mergedItemList, strictKeyword), paging)
                    ) {
                        val roundApis = activeApis.filter { api ->
                            val key = VodSearchApiRanking.keyOf(api)
                            if (stoppedSupplementApis.contains(key)) return@filter false
                            val meta = lastPageByApi[key] ?: return@filter false
                            canFetchNextSearchPage(currentPage - 1, meta.pageCount, meta.rawItemCount)
                        }
                        if (roundApis.isEmpty()) break
                        log.i("按需补搜第 $currentPage 页：${roundApis.size} 个站点（strict 卡 ${strictCardCount()}）")
                        runCatching {
                            runVodSearchPool(
                                apiList = roundApis,
                                concurrency = Constants.VOD_SEARCH_CONCURRENCY,
                                deadline = supplementDeadline,
                                searchOne = { api, budgetMs ->
                                    searchOne(
                                        api = api,
                                        budgetMs = budgetMs,
                                        pageNum = currentPage,
                                        isFirstRound = false,
                                        forceDetailQuery = true,
                                    )
                                },
                            )
                        }.onFailure { ex ->
                            if (ex is CancellationException) throw ex
                            log.e("按需补搜第 $currentPage 页失败", ex)
                        }
                        activeApis = roundApis
                        currentPage++
                    }
                }
            } finally {
                if (notifiedSupplementStart) {
                    runCatching { onSupplementalSearchState?.invoke(false) }
                }
                log.i("聚合搜索诊断：补搜结束，strict 卡 ${strictCardCount()}，总条目 ${mergedItemList.size}")
            }
        }

        // 5. 记录命中情况，供下次搜索按命中率优先
        runCatching { VodSearchApiRanking.record(hitMap) }

        // 6. 把命中的中文片名回流到拼音检索词库，让遥控器首字母检索「越用越准」（失败静默忽略）
        runCatching {
            VodSearchTitleIndex.recordTitles(mergedItemList.map { it.name })
        }
        }
    }

    /**
     * 聚合搜索（一次性返回最终快照）
     * 详情页等非交互场景直接复用流式实现，取最后一次归并结果；总耗时同样受上限约束
     */
    suspend fun searchVodListAggregated(
        keyword: String,
        page: Int = 1,
        paging: VodSearchPaging? = null,
    ): List<VodAggregatedItem> = withContext(Dispatchers.Default) {
        runCatching {
            searchVodListAggregatedFlow(keyword, page, paging).lastOrNull().orEmpty()
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            log.e("聚合搜索失败", ex)
            emptyList()
        }
    }

    /**
     * 拉取「分集列表」：先聚合搜索定位影片，再并发拉取前几条线路的详情
     *
     * 两条解析路径都覆盖：
     * 1. 苹果CMS / TVBox JSON 站点：`ac=detail` 返回的 `vod_play_from` + `vod_play_url`（XML 接口同样支持）；
     * 2. TVBox 第三方 spider：`detailContent` 返回的 `vod_play_from/url` 按 flag 分线路。
     *
     * 单条线路失败只跳过该线路，最终返回可播放的线路集合，绝不抛异常。
     *
     * 一次性版：复用流式实现 [getVodPlayLinesFlow]，取最后一次累计快照。
     * 详情页已改走流式（先到先播），本方法保留给需要一次性完整结果的调用方。
     */
    suspend fun getVodPlayLines(
        keyword: String,
        contentType: String? = null,
        targetYear: String? = null,
    ): List<VodPlayLine> =
        runCatching {
            getVodPlayLinesFlow(keyword, contentType, targetYear).lastOrNull().orEmpty()
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            log.e("分集解析失败", ex)
            emptyList()
        }

    /**
     * 流式拉取「分集列表」：与 [getVodPlayLines] 逻辑一致，但改成分批返回累计快照。
     *
     * 为什么需要流式：详情页原先要等「聚合搜索 + 前 N 条线路的 ac=detail 全部拉完」才一次性显示，
     * 电影类（1 集）也要陪等 6 条线路全跑完，白等好几秒。改成逐条 emit 后：
     * - 第一条线路的详情一返回，立即 emit 含 1 条线路的快照，详情页马上能显示选集并起播；
     * - 后续线路边拉边补，emit 后续累计快照，详情页增量追加线路，不打断已选中的焦点与测速。
     *
     * 质量闸门与顺延：
     * - 正常命中正片时不增加任何额外耗时；
     * - 首张目标卡拉完详情若仍是「全 >2 集的同名剧集」（无效命中），才在剩余同名且形态兼容的候选卡里
     *   顺延再试最多 [FALLBACK_CARD_LIMIT] 张（共用总预算，不无限等待）；
     * - 降级结果只用于本次展示，绝不写入缓存；命中缓存时同样过闸门，不合格立即作废重搜。
     *
     * 单条线路失败/超时静默跳过，不影响已 emit 的线路；调用方取消（离开详情页）时 channelFlow 自动终止。
     *
     * @param forceRefresh 为 true 时跳过并移除当前影片缓存（详情页「重新获取」用），只影响当前 cacheKey
     * @param onFallbackDescription 可选：命中目标聚合卡片时回传该卡片简介，供详情页在豆瓣简介为空时兜底；
     *   复用本次聚合搜索结果，不产生额外网络请求，回调异常静默忽略
     */
    fun getVodPlayLinesFlow(
        keyword: String,
        contentType: String? = null,
        targetYear: String? = null,
        forceRefresh: Boolean = false,
        onFallbackDescription: ((String) -> Unit)? = null,
    ): Flow<List<VodPlayLine>> = channelFlow {
        // 缓存读写、聚合搜索与详情解析全部切到 IO，详情页可在 Main 协程安全 collect
        withContext(Dispatchers.IO) {
        fun notifyFallbackDescription(description: String) {
            val text = description.trim()
            if (text.isEmpty()) return
            runCatching { onFallbackDescription?.invoke(text) }
        }
        val searchKeyword = keyword.trim()
        if (searchKeyword.isBlank()) return@withContext

        // 缓存键带上内容类型与目标年份：电影/剧集、同名异年的线路顺序不同，不能互相复用
        val year = VodMerger.cleanYear(targetYear.orEmpty())
        val cacheKey = "${searchKeyword}|${contentType.orEmpty()}|$year"

        // 缓存读取：强制刷新直接移除；否则命中后还要过「有效命中」闸门，
        // 降级剧集（电影目标下全 >2 集）不能当成有效结果复用
        if (forceRefresh) {
            playLineCache.remove(cacheKey)
        } else {
            playLineCache[cacheKey]?.let { entry ->
                val fresh = System.currentTimeMillis() - entry.timestamp <= VOD_PLAY_LINE_CACHE_TTL_MS
                if (fresh && VodMovieLinePriority.isEffectiveHit(entry.lines, contentType)) {
                    notifyFallbackDescription(entry.description)
                    send(entry.lines)
                    return@withContext
                }
                playLineCache.remove(cacheKey)
            }
        }

        // 1. 先聚合搜索定位影片（复用一次性搜索，这一步是定位目标影片的必经之路）
        // 定位优先级：年份+形态双重匹配 > 形态兼容 > 年份匹配 > 最短片名回退（纯函数见 VodMerger.selectTargetCandidates）
        // 豆瓣电影榜带来的 contentType/year 必须在这里生效，否则同名电视剧卡片会被当成目标
        val aggregated = searchVodListAggregated(
            keyword = searchKeyword,
            paging = VodSearchPaging(
                strictKeyword = searchKeyword,
                targetYear = year.ifBlank { null },
                maxPage = Constants.VOD_SEARCH_PAGING_MAX_PAGE,
            ),
        )
        val candidateCards = VodMerger.selectTargetCandidates(
            candidates = aggregated,
            keyword = searchKeyword,
            targetYear = year,
            contentType = contentType,
            limit = 1 + FALLBACK_CARD_LIMIT,
        )
        if (candidateCards.isEmpty()) {
            send(emptyList())
            return@withContext
        }
        val target = candidateCards.first()
        // 目标卡简介回传给详情页做豆瓣简介为空时的兜底（零额外请求）
        notifyFallbackDescription(target.description)

        // 2. 逐条拉详情并流式 emit 累计快照；首卡降级时先同卡顺延、再换下一张候选卡（共享总预算）
        val result = mutableListOf<VodPlayLine>()
        val startedAt = System.currentTimeMillis()
        val budgetMs = Constants.VOD_DETAIL_TOTAL_BUDGET
        fun budgetLeft(): Long = budgetMs - (System.currentTimeMillis() - startedAt)
        var triedCards = 0
        var triedLines = 0
        for ((cardIndex, card) in candidateCards.withIndex()) {
            if (cardIndex > 0) {
                // 已经捞到正片就不再顺延，保持正常路径零额外耗时
                if (VodMovieLinePriority.isEffectiveHit(result, contentType)) break
                // 顺延只吃剩余总预算，不无限等待
                if (budgetLeft() <= 0) break
                log.i("首张目标卡未命中正片，顺延候选卡：${card.name}（${card.year}/${card.contentType}）")
            }
            triedCards++

            // 跨卡预算公平：后面还有未尝试的候选卡、且本卡不是显式电影正片卡时，
            // 本卡最多消耗剩余预算的一半（首卡最多约 10 秒），给排在后面的正片卡留保底预算；
            // 整体总耗时仍严格封顶 [Constants.VOD_DETAIL_TOTAL_BUDGET]
            val remainingBeforeCard = budgetLeft()
            val isDefiniteFeatureCard = VodMovieLinePriority.isMovieTarget(contentType) &&
                    card.contentType?.trim() == "电影"
            val cardBudgetMs = if (cardIndex < candidateCards.lastIndex && !isDefiniteFeatureCard) {
                remainingBeforeCard / 2
            } else {
                remainingBeforeCard
            }
            val cardDeadline = System.currentTimeMillis() + cardBudgetMs
            fun cardBudgetLeft(): Long = minOf(budgetLeft(), cardDeadline - System.currentTimeMillis())

            // 截断前先按目标形态/年份预排序：正片/≤2 集源排最前、剧集信号排后、异年沉底，
            // 避免「正片源排在第 N 条之后被 take 截断」（真机《末代皇帝》）
            val sortedLines = VodMerger.sortLinesForTarget(card.lines, year, contentType)
            val firstRound = Constants.VOD_DETAIL_MAX_LINE
            val cardCap = minOf(sortedLines.size, Constants.VOD_DETAIL_MAX_LINE_TOTAL)

            // 单条线路拉取：按本卡剩余预算裁剪单条超时，失败/超时静默跳过
            suspend fun fetchLine(line: VodItem): List<VodPlayLine> {
                val remaining = cardBudgetLeft()
                if (remaining <= 0) return emptyList()
                val detail = runCatching {
                    withTimeoutOrNull(minOf(Constants.VOD_DETAIL_TIMEOUT, remaining)) {
                        getVodDetail(line)
                    }
                }.getOrNull()

                // 一条来源线路可能解析出多个播放组（苹果CMS from / spider flag），逐个展平并入
                return detail?.lines.orEmpty()
                    .filter { it.episodes.isNotEmpty() }
                    .map { playLine ->
                        VodPlayLine(
                            name = listOf(
                                line.apiName.ifBlank { line.apiUrl },
                                playLine.name,
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            episodes = playLine.episodes,
                            // 年份来自来源条目本身：目标年份优先排序靠它区分同名异年线路
                            year = VodMerger.cleanYear(line.year),
                            pan = line.pan,
                        )
                    }
            }

            // 首轮：最多 8 条串行逐条拉取并流式 emit（保持既有「先到先播」行为）
            var index = 0
            val firstEnd = minOf(firstRound, cardCap)
            while (index < firstEnd) {
                if (cardBudgetLeft() <= 0) {
                    log.i("本卡预算或详情总预算用尽，停止拉取（已尝试 $triedLines 条线路 / $triedCards 张卡）")
                    break
                }
                val line = sortedLines[index]
                index++
                triedLines++
                result.addAll(fetchLine(line))
                // 每完成一条线路，就把当前累计结果发出去，让详情页「先到先播」
                // 按「目标年份 + 电影正片」重排：同名异年/多集电视剧降权但不删除（见 VodMovieLinePriority）
                send(VodMovieLinePriority.sort(result.toList(), contentType, year))
            }

            // 同卡顺延：首轮未命中正片时，对 drop(8) 至总上限 14 条按每批 2 条并发补拉，捞到正片即停
            while (index >= firstEnd && index < cardCap &&
                !VodMovieLinePriority.isEffectiveHit(result, contentType)
            ) {
                if (cardBudgetLeft() <= 0) {
                    log.i("本卡预算或详情总预算用尽，停止顺延（已尝试 $triedLines 条线路 / $triedCards 张卡）")
                    break
                }
                val batchEnd = minOf(index + SAME_CARD_EXTEND_BATCH_SIZE, cardCap)
                val batch = sortedLines.subList(index, batchEnd)
                index = batchEnd
                triedLines += batch.size
                val fetched = coroutineScope {
                    batch.map { line -> async { fetchLine(line) } }.awaitAll()
                }
                fetched.forEach { result.addAll(it) }
                send(VodMovieLinePriority.sort(result.toList(), contentType, year))
            }
        }

        val finalLines = VodMovieLinePriority.sort(result.toList(), contentType, year)
        log.i("分集解析完成：《${target.name}》${result.size} 条线路（尝试候选卡 $triedCards 张 / 线路 $triedLines 条）")
        // 质量闸门：只有真正命中目标形态才写缓存；降级结果（电影目标下全为剧集）绝不写入，
        // 否则下次进入详情页会秒出同名剧集（真机《末代皇帝》）
        if (VodMovieLinePriority.isEffectiveHit(finalLines, contentType)) {
            if (playLineCache.size >= VOD_PLAY_LINE_CACHE_SIZE) playLineCache.clear()
            playLineCache[cacheKey] = PlayLineCacheEntry(
                lines = finalLines,
                timestamp = System.currentTimeMillis(),
                description = target.description,
            )
        } else if (finalLines.isNotEmpty()) {
            log.w(
                "降级结果不入缓存：《${target.name}》$contentType/$year，" +
                        "候选卡诊断：" + candidateCards.joinToString(" | ") { card ->
                    "${card.name}/${card.year}/${card.contentType}/${card.lineCount}线"
                } + "；已尝试 $triedCards 张，线路集数：" +
                        finalLines.joinToString(",") { "${it.name}:${it.episodes.size}集" }
            )
        }
        }
    }

    /**
     * 拉取单条线路的分集详情
     * spider 走 detailContent；m3u 源本身只有单集；其余按苹果CMS 的 ac=detail 解析
     */
    suspend fun getVodDetail(item: VodItem): VodDetail = withContext(Dispatchers.Default) {
        runCatching { loadVodDetail(item) }.getOrElse {
            log.e("获取分集失败：${item.name}（${item.apiName}）", it)
            VodDetail(item = item)
        }
    }

    private suspend fun loadVodDetail(item: VodItem): VodDetail {
        // 1. 第三方 spider 站点：detailContent → 按 flag 分线路
        if (item.sourceType == VodSourceType.TVBOX_SPIDER) {
            if (item.vodId.isBlank()) return VodDetail(item = item)

            val api = VodApi(
                name = item.apiName,
                url = item.apiUrl,
                type = item.sourceType,
                spiderClass = item.spiderClass,
                ext = item.ext,
            )
            val spiderDetail = SpiderVodRepository.detail(api, item.vodId)
                ?: return VodDetail(item = item)

            val lineList = spiderDetail.episodes
                .filter { it.url.isNotBlank() }
                .groupBy { it.flag.ifBlank { "线路" } }
                .map { (flag, episodes) ->
                    VodPlayLine(
                        name = flag,
                        episodes = episodes.map { VodEpisode(name = it.name, url = it.url) },
                        pan = item.pan,
                    )
                }

            return VodDetail(item = spiderDetail.item, lines = lineList)
        }

        // 2. m3u 列表源：一条地址就是一集，没有服务端分集接口
        if (item.sourceType == VodSourceType.M3U) {
            return VodDetail(
                item = item,
                lines = listOf(
                    VodPlayLine(
                        name = item.apiName.ifBlank { "M3U列表" },
                        episodes = listOf(VodEpisode(name = "正片", url = item.playUrl)),
                        pan = item.pan,
                    )
                ),
            )
        }

        // 3. 苹果CMS JSON / XML（含 TVBox type=1 站点）：ac=detail 查询分集
        val api = VodApi(
            name = item.apiName,
            url = item.apiUrl,
            type = item.sourceType,
            spiderClass = item.spiderClass,
        )
        val detailUrl = MacCmsVodParser().buildDetailUrl(api, item.vodId, item.name)
        val detailData = runCatching { fetch(detailUrl) }.getOrNull().orEmpty()

        val lineList = if (detailData.isBlank()) {
            emptyList()
        } else {
            MacCmsVodParser().parseVodDetail(detailData)
        }

        // 4. 兜底：详情接口拿不到分集时，把搜索阶段带回的首集直链当成单集线路，保证还能播
        // 再做一次防御性清洗，避免 $$$ 线路组粘连的脏地址进入播放链路
        val fallbackUrl = sanitizePlayUrl(item.playUrl)
        if (lineList.isEmpty() && fallbackUrl.isNotBlank()) {
            return VodDetail(
                item = item,
                lines = listOf(
                    VodPlayLine(
                        name = item.apiName.ifBlank { "线路" },
                        episodes = listOf(VodEpisode(name = "正片", url = fallbackUrl)),
                        pan = item.pan,
                    )
                ),
            )
        }

        return VodDetail(item = item, lines = lineList)
    }
}

/**
 * 聚合搜索的流式调度（worker 池）
 *
 * 旧的「首发 6 个 + 后续每批 10 个，一批跑完再开下一批」有两个结构性问题：
 * 1. 批栅栏：只要批里有 1 个接口吃满 5 秒超时，同批其它早已返回的接口也要等它，
 *    10 秒预算内最多只能真实执行 2 批（约 16 个）接口，40 个名额形同虚设；
 * 2. 慢接口挤占：spider 站点这类高失败接口会把整批拖住，排在后面的 JSON 接口根本轮不到。
 *
 * 现在改成固定 [concurrency] 个 worker（与全局网络闸门 Semaphore(6) 对齐）从同一个队列里领取：
 * 谁先结束谁先领下一个，慢接口只占用自己那一个 worker，与实际网络耗时无关。
 * 每个接口的预算取「单接口预算」与「总预算剩余」的较小值，保证尾部接口不会让总耗时失控。
 *
 * @param deadline 总预算的绝对截止时间（毫秒时间戳）
 * @param perApiTimeout 单接口预算上限
 * @param now 取当前时间（单测注入假时钟用）
 * @param searchOne 执行单个接口，budgetMs 为本次允许使用的毫秒数
 */
internal suspend fun runVodSearchPool(
    apiList: List<VodApi>,
    concurrency: Int,
    deadline: Long,
    perApiTimeout: Long = Constants.VOD_SEARCH_TIMEOUT,
    now: () -> Long = { System.currentTimeMillis() },
    searchOne: suspend (api: VodApi, budgetMs: Long) -> Unit,
) = coroutineScope {
    if (apiList.isEmpty()) return@coroutineScope

    // 线程安全队列：多个 worker 并发领取，保证一个接口只会被执行一次
    val queue = java.util.concurrent.ConcurrentLinkedQueue(apiList)
    val workerCount = concurrency.coerceIn(1, apiList.size)

    repeat(workerCount) {
        launch {
            while (true) {
                val remain = deadline - now()
                if (remain <= 0) return@launch
                val api = queue.poll() ?: return@launch
                searchOne(api, minOf(perApiTimeout, remain))
            }
        }
    }
}

/**
 * 点播接口搜索优先级
 *
 * 目的：让「更可能命中」的接口先拿到全局并发许可（Semaphore(6)），使首个结果尽量早出现。
 * 排序依据：① 当前选中的点播源优先；② 其余按历史命中率、最近命中时间降序；③ 从未命中的接口排最后。
 * 命中记录持久化在 SP（最多 200 条，超出丢弃最久未命中的记录），读写全部 runCatching 兜底。
 */
internal object VodSearchApiRanking {
    /** SP 中最多保留的接口统计条数 */
    private const val MAX_STAT_SIZE = 200

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 统计写入锁：搜索、详情页等多个协程都可能回写 */
    private val writeLock = Any()

    /** 单个接口的命中统计 */
    @Serializable
    private data class Stat(
        /** 有结果的次数 */
        val hit: Int = 0,
        /** 无结果的次数 */
        val miss: Int = 0,
        /** 最近一次命中的时间戳（毫秒） */
        val lastHitAt: Long = 0L,
    ) {
        /** 命中率（0~1），无记录时为 0 */
        val hitRate: Double get() = if (hit + miss <= 0) 0.0 else hit.toDouble() / (hit + miss)
    }

    /** 接口唯一 key：spider 站点共用同一个包地址，必须带上格式与类名 */
    fun keyOf(api: VodApi): String = "${api.type}|${api.url}|${api.spiderClass}"

    /** 单个接口的命中摘要（供「源健康度」面板展示，只读） */
    data class ApiHitSummary(
        val url: String,
        val hit: Int,
        val miss: Int,
        val hitRate: Double,
    )

    /**
     * 读取全部接口的命中统计摘要，按命中率降序（供「源健康度」面板展示）
     * 数据损坏时返回空表，绝不崩溃
     */
    fun summary(): List<ApiHitSummary> = load().map { (key, stat) ->
        // key 形如 "type|url|spiderClass"，取第 2 段作为展示地址
        val url = key.split("|").getOrNull(1).orEmpty()
        ApiHitSummary(url = url, hit = stat.hit, miss = stat.miss, hitRate = stat.hitRate)
    }.sortedByDescending { it.hitRate }

    /** 读取统计（数据损坏时返回空表，绝不崩溃） */
    private fun load(): Map<String, Stat> = runCatching {
        val raw = SP.vodSearchApiStatJson
        if (raw.isBlank()) emptyMap() else json.decodeFromString<Map<String, Stat>>(raw)
    }.getOrDefault(emptyMap())

    /**
     * 按优先级排序（稳定排序，同分接口保持配置里的原始顺序）
     */
    fun sortByPriority(apiList: List<VodApi>, currentSourceUrl: String): List<VodApi> {
        val stats = load()
        val currentUrl = currentSourceUrl.trim()

        fun groupOf(api: VodApi): Int = when {
            // 当前选中的源优先：用户主动选过，命中概率通常最高
            currentUrl.isNotBlank() && api.sourceUrl.trim() == currentUrl -> 0
            // 历史上出过结果的接口次之
            (stats[keyOf(api)]?.hit ?: 0) > 0 -> 1
            else -> 2
        }

        return apiList.sortedWith(
            compareBy<VodApi> { groupOf(it) }
                .thenByDescending { stats[keyOf(it)]?.hitRate ?: 0.0 }
                .thenByDescending { stats[keyOf(it)]?.lastHitAt ?: 0L }
                // 富数据次级排序：无历史命中记录时，按生产端实测延迟/健康度/连续不可用天数排序，
                // 让低延迟、高健康度的站点优先；未知延迟（0）排最后
                .thenBy { it.latencyMs.takeIf { l -> l > 0 } ?: Int.MAX_VALUE }
                .thenByDescending { it.healthScore }
                .thenBy { it.unavailableDays }
        )
    }

    /**
     * 是否从未被搜索过（无命中/无未命中记录）
     * 用于首轮探索位：避免新站因没有历史命中记录永远排在 40 名之外
     */
    fun isUntested(api: VodApi): Boolean {
        val stat = load()[keyOf(api)] ?: return true
        return stat.hit + stat.miss <= 0
    }

    /**
     * 批量计算探索位 key（只解析一次命中统计，避免逐接口重复读 SP）
     */
    fun explorationCandidateKeys(apiList: List<VodApi>, currentSourceUrl: String): Set<String> {
        val stats = load()
        val currentUrl = currentSourceUrl.trim()
        return apiList.filter { api ->
            val isCurrent = currentUrl.isNotBlank() && api.sourceUrl.trim() == currentUrl
            val stat = stats[keyOf(api)]
            !isCurrent && (stat == null || stat.hit + stat.miss <= 0)
        }.map(::keyOf).toSet()
    }

    /**
     * 是否可作为首轮探索位：未测试且不是当前选中的源
     */
    fun isExplorationCandidate(api: VodApi, currentSourceUrl: String): Boolean {
        val currentUrl = currentSourceUrl.trim()
        if (currentUrl.isNotBlank() && api.sourceUrl.trim() == currentUrl) return false
        return isUntested(api)
    }

    /**
     * 按「HTTP 接口优先、spider 站点限量」分配搜索名额
     *
     * 为什么需要它：TVBox 全量配置里 spider 站点（type=3）数量常是 JSON 接口的 2~3 倍，
     * 且配置顺序通常把 spider 排在前面；直接按顺序截断 [maxApi] 个会让 spider 占满名额，
     * 大量可用的 JSON 接口在 10 秒预算内永远轮不到（实测 325 站的配置：83 个 JSON 接口只有 9 个能进名单，
     * 而 37 站的精简配置 12 个 JSON 接口全部能进）——表现就是「精简配置搜得到，全量配置反而搜不到」。
     *
     * spider 是实验性渠道（依赖第三方 jar、失败率高、单次调用可能吃满数秒），
     * 因此只保留 [spiderMaxApi] 个尾巴名额，其余名额全部留给 HTTP 接口；
     * 接口总数本来就少于名额时不裁剪，保持配置里的原始顺序与完整覆盖。
     *
     * @param exploreSlots 强制预留给未测试 HTTP 站点的探索位数量，避免历史命中站占满全部名额
     * @param isExploration 判定接口是否属于探索位（由调用方注入，便于单测）
     */
    fun selectForSearch(
        sortedApiList: List<VodApi>,
        maxApi: Int,
        spiderMaxApi: Int,
        exploreSlots: Int = 0,
        isExploration: (VodApi) -> Boolean = { false },
    ): List<VodApi> {
        if (maxApi <= 0) return emptyList()
        if (sortedApiList.size <= maxApi) return sortedApiList

        val spiderQuota = spiderMaxApi.coerceIn(0, maxApi)
        val httpQuota = maxApi - spiderQuota

        val httpApiList = sortedApiList.filter { it.type != VodSourceType.TVBOX_SPIDER }
        val spiderApiList = sortedApiList.filter { it.type == VodSourceType.TVBOX_SPIDER }

        // 先锁定探索位，再从剩余接口按既有优先级补满 HTTP 名额
        val exploreSelected = httpApiList.filter(isExploration).take(exploreSlots.coerceIn(0, httpQuota))
        val exploreKeys = exploreSelected.map(::keyOf).toSet()
        val httpSelected = mutableListOf<VodApi>()
        httpSelected += httpApiList.filterNot { keyOf(it) in exploreKeys }
            .take(httpQuota - exploreSelected.size)
        httpSelected += exploreSelected
        if (httpSelected.size < httpQuota) {
            val selectedKeys = httpSelected.map(::keyOf).toSet()
            httpSelected += httpApiList.filterNot { keyOf(it) in selectedKeys }
                .take(httpQuota - httpSelected.size)
        }

        // HTTP 接口不足时把空出来的名额补给 spider，避免名额浪费
        val spiderCapacity = spiderQuota + (httpQuota - httpSelected.size)
        val spiderSelected = spiderApiList.take(spiderCapacity.coerceAtMost(maxApi - httpSelected.size))

        return httpSelected + spiderSelected
    }

    /**
     * 记录一次搜索结果：key 为 [keyOf]，value 为本次是否有结果
     * 只写一次 SP（整表序列化），失败时静默忽略
     */
    fun record(hitMap: Map<String, Boolean>) = synchronized(writeLock) {
        if (hitMap.isEmpty()) return@synchronized
        runCatching {
            val stats = load().toMutableMap()
            val now = System.currentTimeMillis()
            hitMap.forEach { (key, hit) ->
                val old = stats[key] ?: Stat()
                stats[key] = if (hit) {
                    old.copy(hit = old.hit + 1, lastHitAt = now)
                } else {
                    old.copy(miss = old.miss + 1)
                }
            }

            // 超出上限时按「最近命中时间」保留最新的记录，避免 SP 无限膨胀
            val trimmed = if (stats.size > MAX_STAT_SIZE) {
                stats.entries.sortedByDescending { it.value.lastHitAt }
                    .take(MAX_STAT_SIZE)
                    .associate { it.key to it.value }
            } else {
                stats
            }
            SP.vodSearchApiStatJson = json.encodeToString(trimmed)
        }
    }
}
