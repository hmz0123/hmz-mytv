package top.yogiczy.mytv.data.repositories

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.repositories.iptv.IptvRepository
import top.yogiczy.mytv.data.repositories.iptv.IptvUrlFilter
import top.yogiczy.mytv.data.repositories.iptv.parser.DefaultIptvParser
import top.yogiczy.mytv.data.repositories.iptv.parser.IptvParser
import top.yogiczy.mytv.data.repositories.iptv.parser.M3uIptvParser
import top.yogiczy.mytv.data.repositories.iptv.parser.TvboxIptvParser
import top.yogiczy.mytv.data.repositories.vod.VodSourceRepository
import top.yogiczy.mytv.data.repositories.vod.parser.VodParser
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Loggable
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 批量添加源结果（可直接序列化给扫码 Web 设置页展示）
 */
@Serializable
data class BatchSourceImportResult(
    /** 实际参与识别的地址条数（TXT 展开后的条数） */
    val total: Int = 0,
    /** 成功入库条数 */
    val successCount: Int = 0,
    /** 重复（已存在或输入内重复）条数 */
    val duplicateCount: Int = 0,
    /** 未导入条数（仅「识别不到任何可用接口」或「整个配置下载/解析失败」两种情况） */
    val unsupportedCount: Int = 0,
    /** 成功入库的直播源条数 */
    val liveCount: Int = 0,
    /** 成功入库的点播源条数 */
    val vodCount: Int = 0,
    /** 一句话汇总，供 Toast / 弹窗直接展示 */
    val message: String = "",
    /** 成功条目（含识别出的格式与说明） */
    val successList: List<BatchSourceImportSuccess> = emptyList(),
    /** 未导入的条目（含原因），数量多时由界面自行截断展示 */
    val unsupportedList: List<BatchSourceImportFailure> = emptyList(),
    /** 重复的地址 */
    val duplicateList: List<String> = emptyList(),
)

/** 批量添加成功的单条源 */
@Serializable
data class BatchSourceImportSuccess(
    val url: String = "",
    /** 识别出的格式，如「直播 m3u」「苹果CMS JSON」 */
    val type: String = "",
    /** 识别说明，如「5 个分组，300 个频道」「单仓配置，解析出 12 个接口」 */
    val detail: String = "",
)

/** 批量添加不支持的单条源 */
@Serializable
data class BatchSourceImportFailure(
    val url: String = "",
    /** 不支持/失败原因 */
    val reason: String = "",
)

/**
 * 批量添加直播源 / 点播源
 *
 * 处理流程：
 * 1. 清洗输入：按行拆分、去首尾空白、忽略空行与 `#` / `//` 注释行；
 * 2. 展开 TXT 清单：`.txt` 地址先下载，再按行解析（限制递归层数，避免 TXT 内套 TXT 死循环）；
 * 3. 去重：同时对比「本次输入内」与「已入库的直播/点播源」，重复只计数不重复添加；
 * 4. 逐条识别格式（沿用现有 IptvParser / VodParser 识别逻辑），分别入库；
 * 5. 单条失败只记录原因，不影响其它条目，全程 runCatching 兜底，绝不抛异常导致闪退。
 *
 * 并发：所有网络请求都走 AppGlobal.networkSemaphore（最多 6 路），并显式设置超时。
 */
object SourceBatchImporter : Loggable() {
    /** 单条地址从下载到识别的整体超时（毫秒），超时即判定该条不支持 */
    private const val ITEM_TIMEOUT = 20_000L

    /** TXT 清单最大展开层数（TXT 里再套 TXT），防止异常配置无限递归 */
    private const val TXT_EXPAND_MAX_DEPTH = 2

    /** 单个源文本最大读取长度，避免超大播放列表撑爆低内存电视端 */
    private const val MAX_SOURCE_TEXT_LENGTH = 8 * 1024 * 1024

    /** 请求客户端：显式设置连接/读取/整体超时，避免弱网时单条请求长时间挂起 */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** m3u 中看起来像直播台的关键字（频道名） */
    private val liveChannelNameRegex = Regex("(?i)cctv|卫视|频道|电台|radio|tv")

    /** m3u 中明显的点播文件后缀 */
    private val vodFileRegex = Regex("(?i)\\.(mp4|mkv|avi|mov|wmv|rmvb)(\\?|#|$)")

    /** 识别阶段的单条结果状态 */
    private enum class Status { SUCCESS, DUPLICATE, UNSUPPORTED }

    /** 识别阶段的单条结果（内部使用，对外转换成可序列化的结果类） */
    private data class ItemResult(
        val url: String,
        val status: Status,
        val typeTitle: String = "",
        val detail: String = "",
        val reason: String = "",
        val isLive: Boolean = false,
        val vodType: VodSourceType? = null,
    )

    /** 格式识别结论 */
    private sealed interface SourceKind {
        /** 点播源（复用现有 VodParser） */
        data class Vod(val parser: VodParser) : SourceKind

        /** 直播源（复用现有 IptvParser） */
        data class Live(val parser: IptvParser, val typeTitle: String) : SourceKind

        /** 不支持该地址 */
        data class Unsupported(val reason: String) : SourceKind
    }

    /**
     * 批量导入入口
     * @param text 用户粘贴的多行地址或 TXT 地址（Web 设置页与电视设置页共用）
     */
    suspend fun importBatch(text: String): BatchSourceImportResult = withContext(Dispatchers.Default) {
        val rawLines = splitCandidates(text)
        if (rawLines.isEmpty()) {
            return@withContext BatchSourceImportResult(message = "没有可添加的地址，请每行粘贴一个源地址")
        }

        // 本次导入内共享的内容缓存：TXT 展开与格式识别命中同一地址时只下载一次
        val contentCache = ConcurrentHashMap<String, String>()

        // 1. 展开 TXT 清单（并发下载，实际并发数由全局 Semaphore(6) 限制）
        val candidateList = runCatching {
            val visited = Collections.synchronizedSet(mutableSetOf<String>())
            coroutineScope {
                rawLines.map { line ->
                    async { expandTxtCandidate(line, 0, visited, contentCache) }
                }.awaitAll()
            }.flatten()
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            log.e("展开 TXT 清单失败，按原始行处理", ex)
            rawLines
        }

        // 2. 已入库地址：直播历史清单 + 当前直播源 + 点播源列表，用于识别重复
        val existingUrls = buildSet {
            SP.iptvSourceUrlHistoryList.forEach { add(it.trim()) }
            add(SP.iptvSourceUrl.trim())
            VodSourceRepository.getSourceList().forEach { add(it.url.trim()) }
        }
        val seenUrls = Collections.synchronizedSet(mutableSetOf<String>())

        // 3. 并发识别每一条地址（单条失败/超时只影响自己那条）
        val itemResults = coroutineScope {
            candidateList.map { url ->
                async { identifyOne(url, contentCache, existingUrls, seenUrls) }
            }.awaitAll()
        }

        commit(itemResults, candidateList.size)
    }

    /**
     * 入库并生成汇总结果
     * 网络/解析阶段全部结束后再串行写 SP，避免并发读改写丢数据
     */
    private fun commit(itemResults: List<ItemResult>, total: Int): BatchSourceImportResult {
        val successItems = itemResults.filter { it.status == Status.SUCCESS }
        val vodSuccess = successItems.filterNot { it.isLive }
        val liveSuccess = successItems.filter { it.isLive }
        val duplicateItems = itemResults.filter { it.status == Status.DUPLICATE }
        val unsupportedItems = itemResults.filter { it.status == Status.UNSUPPORTED }

        // 点播源：逐条入库并回写识别出的格式，首条成功项自动切换为当前点播源
        vodSuccess.forEach { item ->
            runCatching {
                val source = VodSourceRepository.addSource(item.url) ?: return@runCatching
                val type = item.vodType ?: return@runCatching
                VodSourceRepository.updateSource(
                    source.copy(type = type, name = source.name.ifBlank { type.title })
                )
            }.onFailure { log.e("点播源入库失败: ${item.url}", it) }
        }
        vodSuccess.firstOrNull()?.let { VodSourceRepository.setCurrentSource(it.url) }

        // 直播源：加入历史源清单，首条成功项自动切换为当前直播源并清掉旧缓存
        if (liveSuccess.isNotEmpty()) {
            val liveUrls = liveSuccess.map { it.url }
            SP.updateIptvSourceUrlHistoryList { it + liveUrls }
            val firstLiveUrl = liveUrls.first()
            if (SP.iptvSourceUrl != firstLiveUrl) {
                SP.iptvSourceUrl = firstLiveUrl
                runCatching { IptvRepository().clearCache() }
            }
        }

        // 提示规则（与 TVBox 一致的体验）：
        // 只在这三种情况下提示：① 该地址识别不到任何可用接口 ② 整个配置下载/解析失败 ③ 重复地址；
        // 配置内「暂不支持的站点类型」属于正常跳过，只写在每条成功项的 detail 次要说明里，不作为错误横幅。
        val messageParts = mutableListOf<String>()
        if (successItems.isNotEmpty()) {
            messageParts += "已添加 ${successItems.size} 个源" +
                    "（直播 ${liveSuccess.size} / 点播 ${vodSuccess.size}）"
        }
        if (duplicateItems.isNotEmpty()) {
            messageParts += "${duplicateItems.size} 条地址已存在，已跳过"
        }
        if (unsupportedItems.isNotEmpty()) {
            messageParts += "${unsupportedItems.size} 条未识别到可用接口"
        }
        val message = if (messageParts.isEmpty()) "未添加任何源，请检查地址" else messageParts.joinToString("，")
        log.i("批量添加源完成：$message")

        return BatchSourceImportResult(
            total = total,
            successCount = successItems.size,
            duplicateCount = duplicateItems.size,
            unsupportedCount = unsupportedItems.size,
            liveCount = liveSuccess.size,
            vodCount = vodSuccess.size,
            message = message,
            successList = successItems.map {
                BatchSourceImportSuccess(url = it.url, type = it.typeTitle, detail = it.detail)
            },
            unsupportedList = unsupportedItems.map {
                BatchSourceImportFailure(url = it.url, reason = it.reason)
            },
            duplicateList = duplicateItems.map { it.url },
        )
    }

    /**
     * 清洗批量输入：按行拆分 → 去首尾空白 → 忽略空行与 `#`、`//` 开头的注释行
     * 同一行用空格或中文逗号粘贴多个地址时也拆成多条
     */
    private fun splitCandidates(text: String): List<String> =
        text.split("\r\n", "\n", "\r")
            .flatMap { it.trim().split(Regex("[\\s，]+")) }
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }

    /** 是否 TXT 清单地址（只看路径后缀，忽略查询参数与锚点） */
    private fun String.isTxtListUrl(): Boolean =
        substringBefore('#').substringBefore('?').lowercase().endsWith(".txt")

    /** 文本本身是否就是一份直播源（m3u 或 tvbox #genre# 列表） */
    private fun String.isLiveSourceText(): Boolean {
        val trimmed = trimStart().removePrefix("\uFEFF").trimStart()
        return trimmed.startsWith("#EXTM3U") || trimmed.contains("#genre#")
    }

    /**
     * TXT 清单展开
     * - TXT 内容本身是直播列表（m3u / #genre#）时，把这个 TXT 地址当成一个源，不再当 URL 清单拆；
     * - 否则按行取出地址继续递归（最多 [TXT_EXPAND_MAX_DEPTH] 层）；
     * - 下载失败时保留原地址，交给识别阶段给出可读的失败原因。
     */
    private suspend fun expandTxtCandidate(
        url: String,
        depth: Int,
        visited: MutableSet<String>,
        contentCache: MutableMap<String, String>,
    ): List<String> {
        if (depth > TXT_EXPAND_MAX_DEPTH || !url.isTxtListUrl() || !visited.add(url)) {
            return listOf(url)
        }

        val content = runCatching { fetchText(url, contentCache) }.getOrNull() ?: return listOf(url)
        if (content.isLiveSourceText()) return listOf(url)

        val lines = splitCandidates(content)
        if (lines.isEmpty()) return listOf(url)

        return coroutineScope {
            lines.map { line ->
                async { expandTxtCandidate(line, depth + 1, visited, contentCache) }
            }.awaitAll()
        }.flatten()
    }

    /**
     * 识别单条地址
     * 重复判定先做（避免重复下载），再下载内容识别格式；任何异常都转成「不支持 + 原因」
     */
    private suspend fun identifyOne(
        url: String,
        contentCache: MutableMap<String, String>,
        existingUrls: Set<String>,
        seenUrls: MutableSet<String>,
    ): ItemResult {
        val address = url.trim()
        if (!address.startsWith("http://", ignoreCase = true) &&
            !address.startsWith("https://", ignoreCase = true)
        ) {
            return ItemResult(address, Status.UNSUPPORTED, reason = "不是 http/https 地址")
        }

        // 本次输入内的重复：只有第一条会继续走识别
        if (!seenUrls.add(address)) {
            return ItemResult(address, Status.DUPLICATE, reason = "本次输入内重复")
        }
        // 已入库的重复：直播历史清单 / 当前直播源 / 点播源列表
        if (existingUrls.contains(address)) {
            return ItemResult(address, Status.DUPLICATE, reason = "已存在，未重复添加")
        }

        return runCatching {
            withTimeoutOrNull(ITEM_TIMEOUT) { identifyOnline(address, contentCache) }
                ?: ItemResult(
                    address,
                    Status.UNSUPPORTED,
                    reason = "识别超时（${ITEM_TIMEOUT / 1000} 秒），请检查网络或地址",
                )
        }.getOrElse { ex ->
            // 页面退出导致的协程取消需要原样抛出，不能当成识别失败
            if (ex is CancellationException) throw ex
            ItemResult(address, Status.UNSUPPORTED, reason = ex.message ?: "请检查地址与网络")
        }
    }

    /** 下载并识别单条地址（调用方已做超时与异常兜底） */
    private suspend fun identifyOnline(
        address: String,
        contentCache: MutableMap<String, String>,
    ): ItemResult {
        val content = fetchText(address, contentCache)

        return when (val kind = classify(address, content)) {
            is SourceKind.Vod -> {
                // 点播：复用现有解析器（TVBox 多仓会继续拉取子仓配置，全部走同一份缓存与并发闸门）
                val parseResult = kind.parser.parseApiList(
                    sourceUrl = address,
                    data = content,
                    fetcher = { childUrl -> fetchText(childUrl, contentCache) },
                )
                if (parseResult.apiList.isEmpty()) {
                    ItemResult(
                        address,
                        Status.UNSUPPORTED,
                        reason = parseResult.detail.ifBlank { "未解析到可用点播接口" },
                    )
                } else {
                    ItemResult(
                        address,
                        Status.SUCCESS,
                        typeTitle = kind.parser.sourceType.title,
                        detail = parseResult.detail,
                        isLive = false,
                        vodType = kind.parser.sourceType,
                    )
                }
            }

            is SourceKind.Live -> {
                // 直播：解析出分组频道数，一个频道都没有视为不支持。
                // 与 IptvRepository 保持一致，先丢掉家庭宽带播不了的线路（rtp/rtmp/udp 等），
                // 过滤条数写进源说明，用户能看出「频道数变少/线路变少」的原因
                val filtered = IptvUrlFilter.filter(kind.parser.parse(content))
                val groupList = filtered.groupList
                val channelCount = groupList.flatMap { it.iptvList }.size
                if (channelCount == 0) {
                    ItemResult(address, Status.UNSUPPORTED, reason = "解析后没有可用频道")
                } else {
                    val filteredTip = buildString {
                        if (filtered.removedUrlCount > 0) {
                            append("，已过滤 ${filtered.removedUrlCount} 条 rtp/rtmp/udp 线路")
                        }
                        if (filtered.removedChannelCount > 0) {
                            append("（另丢弃 ${filtered.removedChannelCount} 个无可用线路的频道）")
                        }
                    }
                    ItemResult(
                        address,
                        Status.SUCCESS,
                        typeTitle = kind.typeTitle,
                        detail = "${groupList.size} 个分组，${channelCount} 个频道$filteredTip",
                        isLive = true,
                    )
                }
            }

            is SourceKind.Unsupported -> ItemResult(address, Status.UNSUPPORTED, reason = kind.reason)
        }
    }

    /**
     * 格式识别（沿用现有解析器的识别逻辑）
     * m3u 既可能是直播也可能是点播，这里按列表内容特征区分：
     * 带 tvg-id/tvg-name/tvg-logo 属性，或频道名像 CCTV/卫视/频道 → 直播；否则按点播 m3u 处理。
     */
    private fun classify(url: String, data: String): SourceKind {
        val trimmed = data.trimStart().removePrefix("\uFEFF").trimStart()
        if (trimmed.isBlank()) return SourceKind.Unsupported("返回内容为空")

        if (trimmed.startsWith("#EXTM3U")) {
            return if (looksLikeLiveM3u(trimmed)) {
                SourceKind.Live(M3uIptvParser(), "直播 m3u")
            } else {
                // 点播 m3u 由 M3uVodParser 处理
                SourceKind.Vod(VodParser.instances.first { it.sourceType == VodSourceType.M3U })
            }
        }

        if (trimmed.contains("#genre#")) {
            val tvboxIptvParser = IptvParser.instances.firstOrNull { it is TvboxIptvParser }
                ?: return SourceKind.Unsupported("不支持 #genre# 直播列表")
            return SourceKind.Live(tvboxIptvParser, "直播 TXT(#genre#)")
        }

        // JSON / XML：TVBox 单仓/多仓、苹果CMS JSON/XML
        val vodParser = VodParser.instances.firstOrNull {
            runCatching { it.isSupport(url, trimmed) }.getOrDefault(false)
        }
        if (vodParser != null) return SourceKind.Vod(vodParser)

        // 兜底：除 DefaultIptvParser（它永远返回 true）之外的直播格式识别
        val liveParser = IptvParser.instances.firstOrNull {
            it !is DefaultIptvParser && runCatching { it.isSupport(url, trimmed) }.getOrDefault(false)
        }
        if (liveParser != null) return SourceKind.Live(liveParser, "直播列表")

        return SourceKind.Unsupported(
            "无法识别格式，支持：直播 m3u / #genre# 列表；点播 m3u、TVBox 单仓/多仓、苹果CMS JSON/XML"
        )
    }

    /**
     * 判断 m3u 更像直播台列表还是点播片单
     * 判定顺序：全是点播文件后缀 → 点播；有 tvg 属性 → 直播；频道名多为直播台 → 直播；否则点播
     */
    private fun looksLikeLiveM3u(data: String): Boolean {
        val lines = data.split("\r\n", "\n")
        var tvgAttrCount = 0
        var liveNameCount = 0
        var vodFileCount = 0
        var urlCount = 0

        lines.forEachIndexed { index, rawLine ->
            val line = rawLine.trim()
            if (!line.startsWith("#EXTINF")) return@forEachIndexed

            if (line.contains("tvg-id=") || line.contains("tvg-name=") || line.contains("tvg-logo=")) {
                tvgAttrCount++
            }

            val channelName = line.substringAfter(",", "")
            if (liveChannelNameRegex.containsMatchIn(channelName)) liveNameCount++

            val entryUrl = lines.getOrNull(index + 1)?.trim().orEmpty()
            if (entryUrl.startsWith("http", ignoreCase = true)) {
                urlCount++
                if (vodFileRegex.containsMatchIn(entryUrl)) vodFileCount++
            }
        }

        if (urlCount > 0 && vodFileCount == urlCount) return false
        return tvgAttrCount > 0 || liveNameCount * 2 >= urlCount.coerceAtLeast(1)
    }

    /**
     * 下载源文本
     * 走全局网络闸门（最多 6 路并发）并优先命中本次导入的内容缓存；
     * 失败抛出带可读信息的异常，由调用方转成「不支持」原因
     */
    private suspend fun fetchText(url: String, contentCache: MutableMap<String, String>): String {
        contentCache[url]?.let { return it }

        val data = withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", SP.videoPlayerUserAgent)
                .build()

            AppGlobal.networkSemaphore.withPermit {
                with(client.newCall(request).execute()) {
                    if (!isSuccessful) throw Exception("下载失败：HTTP $code")

                    val bodyText = body?.string() ?: throw Exception("返回内容为空")
                    bodyText.take(MAX_SOURCE_TEXT_LENGTH)
                }
            }
        }

        contentCache[url] = data
        return data
    }
}
