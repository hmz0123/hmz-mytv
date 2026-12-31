package top.yogiczy.mytv.data.repositories.vod

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.repositories.vod.parser.sanitizePlayUrl
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * 线路测速状态
 * 失败时必须能区分原因，界面不能把「超时/无法解析」笼统显示成「未测速」
 */
enum class VodLineStatus(val title: String) {
    /** 还没测过 */
    UNTESTED("未测速"),

    /** 正在测速 */
    TESTING("测速中…"),

    /** 测速成功 */
    OK("已测速"),

    /** 线路没有可用的直链地址 */
    NO_URL("无播放地址"),

    /** 整体超时 */
    TIMEOUT("测速超时"),

    /** m3u8 解析不出首个分片 */
    UNPARSABLE("无法解析分片"),

    /** 请求返回失败（非 2xx / 读到 0 字节） */
    HTTP_ERROR("请求失败"),

    /** 其它异常 */
    FAILED("测速失败"),
}

/**
 * 线路测速结果
 * speedKb 为 null 表示未测出速率，具体原因见 [status]
 */
data class VodLineSpeed(
    val item: VodItem,
    val speedKb: Long? = null,
    val status: VodLineStatus = VodLineStatus.UNTESTED,
)

/**
 * 点播线路测速
 * 做法：先异步解析 .m3u8 取出首个 .ts 分片，再对该分片发起「Range: bytes=0-524288」的采样请求，
 * 按「读取字节数 / 耗时」折算下载速率（KB/s）。单次请求超时严格 3000ms。
 * 所有网络与解析都在 IO 线程执行，并统一走全局网络闸门（最多 6 路并发）。
 */
object VodSpeedTester {
    private val log = Logger.create("VodSpeedTester")

    /**
     * 测速专用并发闸门：最多 [Constants.VOD_SPEED_TEST_CONCURRENCY] 条线路同时测速，
     * 避免弱网下几十条线路同时抢带宽互相拖成假超时；仍然叠加全局 6 路网络闸门。
     */
    private val speedSemaphore = Semaphore(Constants.VOD_SPEED_TEST_CONCURRENCY.toInt())

    /** 测速专用客户端：连接/读取超时严格 3000ms，整调用超时放宽到 5000ms（放行合法 302/稍大列表） */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(Constants.VOD_SPEED_TEST_TIMEOUT, TimeUnit.MILLISECONDS)
            .readTimeout(Constants.VOD_SPEED_TEST_TIMEOUT, TimeUnit.MILLISECONDS)
            .callTimeout(Constants.VOD_SPEED_TEST_CALL_TIMEOUT, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * 单线路测速：完整兜底，任何失败都折算成带原因的状态返回，绝不向上抛异常
     *
     * 关键点：先拿到测速并发名额，**再**启动单条超时计时，
     * 排队等待名额的时间不再计入单条预算（否则线路一多就成片假超时）。
     */
    suspend fun test(item: VodItem): VodLineSpeed = withContext(Dispatchers.IO) {
        // 测速前防御性清洗：隔离 $$$ 线路组与残留 $ 尾巴，避免拿脏地址发请求
        val playUrl = sanitizePlayUrl(item.playUrl)
        if (playUrl.isBlank()) {
            return@withContext VodLineSpeed(item = item, status = VodLineStatus.NO_URL)
        }

        // 名额到手后才起算单条整体超时
        speedSemaphore.withPermit {
            try {
                withTimeout(Constants.VOD_SPEED_TEST_LINE_TIMEOUT) {
                    AppGlobal.networkSemaphore.withPermit { runOnce(item, playUrl) }
                }
            } catch (ex: TimeoutCancellationException) {
                log.e("点播测速超时: ${item.playUrl}", ex)
                VodLineSpeed(item = item, status = VodLineStatus.TIMEOUT)
            } catch (ex: CancellationException) {
                // 上层主动取消（离开界面等）必须继续向上传播，不能被吞成「测速失败」
                throw ex
            } catch (ex: Exception) {
                log.e("点播测速失败: ${item.playUrl}", ex)
                VodLineSpeed(item = item, status = VodLineStatus.FAILED)
            }
        }
    }

    /**
     * 单次尝试：解析首个分片（失败最多轻量重试 1 次）+ 采样（失败最多轻量重试 1 次）
     * 重试只针对失败的步骤，间隔 [Constants.VOD_SPEED_TEST_RETRY_DELAY]，且计入单条总预算。
     */
    private suspend fun runOnce(item: VodItem, playUrl: String): VodLineSpeed {
        val targetUrl = if (playUrl.isM3u8()) {
            resolveFirstSegment(playUrl)
                ?: run {
                    delay(Constants.VOD_SPEED_TEST_RETRY_DELAY)
                    resolveFirstSegment(playUrl)
                }
                ?: return VodLineSpeed(item = item, status = VodLineStatus.UNPARSABLE)
        } else {
            playUrl
        }

        val speed = measureSpeed(targetUrl)
            ?: run {
                delay(Constants.VOD_SPEED_TEST_RETRY_DELAY)
                measureSpeed(targetUrl)
            }
            ?: return VodLineSpeed(item = item, status = VodLineStatus.HTTP_ERROR)

        return VodLineSpeed(item = item, speedKb = speed, status = VodLineStatus.OK)
    }

    /**
     * 批量测速并按速率降序重排线路
     * 关键点：
     * 1. 使用 supervisorScope：单条线路超时/异常不会取消其它线路，全部线路都会拿到结果；
     * 2. 每条线路独立协程并发（实际并发由全局网络闸门限制为 6），且各自有显式超时；
     * 3. 每测完一条就通过 [onLineTested] 回传，界面可逐条刷新，不必等到最后一次性更新；
     * 4. 每条线路都会回传具体状态（超时/无法解析/无直链…），界面直接展示原因。
     */
    suspend fun testAndSort(
        itemList: List<VodItem>,
        onLineTested: ((VodLineSpeed) -> Unit)? = null,
    ): List<VodLineSpeed> =
        withContext(Dispatchers.Default) {
            val lineList = supervisorScope {
                itemList.map { item ->
                    async {
                        // 双保险：即使 test 内部意外抛出，也只影响这一条线路
                        val result = runCatching { test(item) }.getOrElse {
                            VodLineSpeed(item = item, status = VodLineStatus.FAILED)
                        }
                        onLineTested?.invoke(result)
                        result
                    }
                }.awaitAll()
            }

            sortBySpeed(lineList)
        }

    /**
     * 按速率降序重排：未测出速率的线路排在最后，且保持原有顺序（稳定排序）
     */
    fun sortBySpeed(lineList: List<VodLineSpeed>): List<VodLineSpeed> =
        lineList.sortedByDescending { it.speedKb ?: -1L }

    private fun String.isM3u8(): Boolean = contains(".m3u8", ignoreCase = true)

    /**
     * 解析 m3u8 播放列表，返回首个 .ts 分片的绝对地址
     * 兼容两种列表：媒体列表（直接列出分片）、主列表（#EXT-X-STREAM-INF 指向子列表）
     */
    private fun resolveFirstSegment(m3u8Url: String, depth: Int = 0): String? {
        if (depth > 2) return null

        val request = Request.Builder()
            .url(m3u8Url)
            .header("User-Agent", SP.videoPlayerUserAgent)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null

            val lines = response.body?.string()
                ?.lineSequence()
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toList()
                ?: return null

            // 主列表：取第一个码流的子播放列表地址后递归解析
            val streamIdx = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
            if (streamIdx >= 0) {
                val childUrl = lines.drop(streamIdx + 1).firstOrNull { !it.startsWith("#") }
                    ?: return null
                return resolveFirstSegment(resolveUrl(m3u8Url, childUrl) ?: return null, depth + 1)
            }

            // 媒体列表：第一个非注释行即首个分片
            val segmentUrl = lines.firstOrNull { !it.startsWith("#") } ?: return null
            return resolveUrl(m3u8Url, segmentUrl)
        }
    }

    /** 把列表中的相对地址补全为绝对地址 */
    private fun resolveUrl(baseUrl: String, childUrl: String): String? {
        if (childUrl.startsWith("http", ignoreCase = true)) return childUrl
        return baseUrl.toHttpUrlOrNull()?.resolve(childUrl)?.toString()
    }

    /**
     * 对目标地址发起 Range 采样请求，读取约 512KB 数据并折算下载速率（KB/s）
     */
    private fun measureSpeed(url: String): Long? {
        val warmupBytes = Constants.VOD_SPEED_TEST_WARMUP_BYTES
        val measureBytes = Constants.VOD_SPEED_TEST_RANGE_BYTES
        val request = Request.Builder()
            .url(url)
            // 预热 + 正式采样一起请求，避免二次往返影响计时
            .header("Range", "bytes=0-${warmupBytes + measureBytes}")
            .header("User-Agent", SP.videoPlayerUserAgent)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null

            val input = response.body?.byteStream() ?: return null
            val buffer = ByteArray(16 * 1024)

            input.use {
                // 预热：跳过 TCP 慢启动与首包波动，读到的字节直接抛弃，不计入速率
                val readStartNs = System.nanoTime()
                var warmed = 0L
                while (warmed < warmupBytes) {
                    val want = min(buffer.size.toLong(), warmupBytes - warmed).toInt()
                    val read = it.read(buffer, 0, want)
                    if (read <= 0) break
                    warmed += read
                }

                // 小切片兜底：流在预热窗口内提前正常结束，用已读到的预热字节数与耗时直接折算速率，
                // 不误判为 HTTP_ERROR
                if (warmed < warmupBytes) {
                    if (warmed <= 0) return null
                    val elapsedMs = max(1L, (System.nanoTime() - readStartNs) / 1_000_000)
                    return warmed * 1000L / 1024L / elapsedMs
                }

                // 正式采样：最多 512KB 且纯读取时长封顶 2000ms
                var total = 0L
                val startNs = System.nanoTime()
                while (total < measureBytes) {
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                    if (elapsedMs >= Constants.VOD_SPEED_TEST_MEASURE_WINDOW_MS) break
                    val want = min(buffer.size.toLong(), measureBytes - total).toInt()
                    val read = it.read(buffer, 0, want)
                    if (read <= 0) break
                    total += read
                }

                val elapsedMs = max(1L, (System.nanoTime() - startNs) / 1_000_000)
                if (total <= 0) return null

                // KB/s = 正式读取字节数 / 1024 / 正式读取纯耗时
                return total * 1000L / 1024L / elapsedMs
            }
        }
    }
}
