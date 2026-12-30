package top.yogiczy.mytv.data.repositories.iptv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.local.IptvHealth
import top.yogiczy.mytv.data.local.IptvHealthDao
import top.yogiczy.mytv.data.local.IptvHealthDatabase
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 直播源（线路）健康分仓库
 *
 * 规则：
 * - 每条线路初始 100 分，超时（探活失败、加载超时、播放卡顿）扣 30 分，最低 0 分；
 * - 播放成功 / 探活成功恢复 10 分，最高 100 分；
 * - 分数低于 40 分的线路自动沉底（排到线路列表最后），不再优先被选中；
 * - 分数持久化在本地 Room 数据库，内存中保留一份镜像，主线程只读内存、不做任何磁盘/网络操作。
 */
object IptvHealthRepository {
    private val log = Logger.create("IptvHealthRepository")

    /** 内存分数镜像：主线程排序/读分只访问这里，避免主线程碰磁盘 */
    private val scoreCache = ConcurrentHashMap<String, Int>()

    /** 「刚失败」冷却表：冷却期内不参与自动选源、也不接受探活恢复分数 */
    private val failureCooldown = LiveFailureCooldown(Constants.LIVE_FAILED_COOLDOWN_MS)

    /** 「地址失效」名单：401/403/404/410 的线路 24 小时内不参与自动选源，落 SP 跨重启生效 */
    private val urlInvalidList = LiveUrlInvalidList(Constants.LIVE_URL_INVALID_TTL_MS)

    /**
     * 「遥控器拉黑」黑名单：按「归一化频道名 + URL」记录，24 小时内只在当前频道名下跳过并沉底，
     * 不对该 URL 做全局封杀（串台线路可能本身属于其它频道），落 SP 跨重启生效
     */
    private val channelBlacklist = LiveChannelUrlBlacklist(Constants.LIVE_URL_INVALID_TTL_MS)

    /** 写库串行化，避免同一条线路并发写入乱序 */
    private val writeMutex = Mutex()

    @Volatile
    private var dao: IptvHealthDao? = null

    /** 探活专用客户端：严格 3 秒超时，失败即扣分，不长时间挂起 */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(Constants.LIVE_HEALTH_PROBE_TIMEOUT, TimeUnit.MILLISECONDS)
            .readTimeout(Constants.LIVE_HEALTH_PROBE_TIMEOUT, TimeUnit.MILLISECONDS)
            .callTimeout(Constants.LIVE_HEALTH_PROBE_TIMEOUT, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * 初始化数据库（Application 启动时调用，仅建立实例，不做磁盘 IO）
     */
    fun init(context: Context) {
        runCatching {
            dao = IptvHealthDatabase.getInstance(context).iptvHealthDao()
        }.onFailure {
            log.e("初始化直播源健康分数据库失败", it)
        }
    }

    /**
     * 从数据库加载历史健康分到内存镜像（IO 线程执行，失败静默跳过）
     */
    suspend fun preload() = withContext(Dispatchers.IO) {
        runCatching {
            dao?.getAll()?.forEach { scoreCache[it.url] = it.healthScore }
            urlInvalidList.restore(SP.iptvInvalidUrlLines)
            channelBlacklist.restore(SP.iptvChannelUrlBlacklistLines)
            log.i("直播源健康分加载完成：${scoreCache.size}条")
        }.onFailure {
            log.e("加载直播源健康分失败", it)
        }
    }

    /**
     * 标记线路地址失效（播放地址返回 401/403/404/410）
     * 失效期内不参与自动选源、也不接受探活恢复分数；名单落 SP，重启后仍然生效
     */
    fun markUrlInvalid(url: String) {
        if (url.isBlank()) return
        urlInvalidList.markInvalid(url)
        persistInvalidList()
    }

    /** 线路地址是否仍在失效期（纯内存读取） */
    fun isUrlInvalid(url: String): Boolean = urlInvalidList.isInvalid(url)

    /**
     * 遥控器「拉黑当前线路」：把该 URL 记入当前归一化频道名下的 24 小时黑名单并落 SP。
     * 不改全局健康分、不加入全局失效名单——只在这个频道里扣分沉底，避免误伤其它频道。
     */
    fun blacklistForChannel(channelName: String, url: String) {
        if (channelName.isBlank() || url.isBlank()) return
        channelBlacklist.mark(channelName, url)
        persistChannelBlacklist()
    }

    /** 该线路在当前频道名下是否被拉黑（纯内存读取） */
    fun isBlacklistedForChannel(channelName: String, url: String): Boolean =
        channelBlacklist.isBlacklisted(channelName, url)

    /** 频道维度黑名单落 SP（apply 异步写入，不阻塞调用线程） */
    private fun persistChannelBlacklist() {
        runCatching { SP.iptvChannelUrlBlacklistLines = channelBlacklist.serialize() }
            .onFailure { log.e("写入频道维度黑名单失败", it) }
    }

    /**
     * 订阅源文本更新后清理过期记录
     *
     * - 解除「已不在源里」的地址失效标记（源端重新下发新地址时不应被旧标记拖累）；
     * - 删除「已不在源里」的健康分，避免历史分数污染新线路池的排序。
     */
    suspend fun pruneToUrls(validUrls: Set<String>) = withContext(Dispatchers.IO) {
        runCatching {
            val prunedInvalid = urlInvalidList.prune(validUrls)
            if (prunedInvalid > 0) persistInvalidList()
            val prunedBlacklisted = channelBlacklist.pruneUrls(validUrls)
            if (prunedBlacklisted > 0) persistChannelBlacklist()

            val staleScores = scoreCache.keys.filter { it !in validUrls }
            staleScores.forEach { url ->
                scoreCache.remove(url)
                dao?.deleteByUrl(url)
            }

            if (prunedInvalid > 0 || staleScores.isNotEmpty()) {
                log.i("订阅源更新后清理：解除失效地址 $prunedInvalid 条、删除过期健康分 ${staleScores.size} 条")
            }
        }.onFailure {
            log.e("清理过期线路记录失败", it)
        }
    }

    /** 失效名单落 SP（apply 异步写入，不阻塞调用线程） */
    private fun persistInvalidList() {
        runCatching { SP.iptvInvalidUrlLines = urlInvalidList.serialize() }
            .onFailure { log.e("写入地址失效名单失败", it) }
    }

    /**
     * 读取线路健康分（未记录过视为初始 100 分），纯内存读取
     *
     * 传 [channelName] 时叠加「频道维度黑名单」：被当前频道拉黑的线路按 0 分（沉底）处理，
     * 只在本次频道排序里扣分，不写回全局分数镜像，也不影响其它频道。
     */
    fun scoreOf(url: String, channelName: String = ""): Int =
        if (channelName.isNotBlank() && isBlacklistedForChannel(channelName, url)) 0
        else scoreCache[url] ?: Constants.LIVE_HEALTH_INITIAL

    /**
     * 读取全部线路健康分快照（供「源健康度」面板展示），纯内存读取，只返回已记录过的线路
     */
    fun snapshot(): Map<String, Int> = scoreCache.toMap()

    /**
     * 线路是否已低于沉底阈值
     */
    fun isSunk(url: String, channelName: String = ""): Boolean =
        scoreOf(url, channelName) < Constants.LIVE_HEALTH_SINK_THRESHOLD

    /**
     * 标记线路刚刚播放失败：冷却期内不参与自动选源（手动切线路不受限制）
     */
    fun markPlayFailed(url: String) = failureCooldown.markFailed(url)

    /**
     * 线路是否仍在「刚失败」冷却期（自动选源据此跳过，纯内存读取）
     */
    fun isCoolingDown(url: String): Boolean = failureCooldown.isCoolingDown(url)

    /**
     * 列表中仍在冷却期的线路数量：自动切源窗口上限按「未尝试线路数」放宽时使用
     */
    fun coolingDownCount(urlList: List<String>): Int = failureCooldown.coolingDownCount(urlList)

    /**
     * 按健康分对线路下标排序（稳定排序，主线程可直接调用，只读内存）
     * 排序规则：未沉底（>=40 分）的线路排在前面，同组内按分数降序；低于 40 分的线路统一沉底
     */
    fun orderUrlIndices(urlList: List<String>, channelName: String = ""): List<Int> =
        urlList.indices.sortedWith(
            compareByDescending<Int> { if (isSunk(urlList[it], channelName)) 0 else 1 }
                .thenByDescending { scoreOf(urlList[it], channelName) }
        )

    /**
     * 播放成功：恢复健康分（异步写库）
     * 同时解除「刚失败」冷却：真正能播的线路应立刻重新参与自动选源
     */
    suspend fun recordPlaySuccess(url: String) {
        failureCooldown.clear(url)
        updateScore(url, Constants.LIVE_HEALTH_RECOVER_STEP)
    }

    /**
     * 超时/卡顿：扣分（异步写库）
     * @param reason 仅用于日志，便于排查是哪一类异常触发扣分
     */
    suspend fun recordTimeout(url: String, reason: String) {
        log.w("直播源超时扣分（$reason）: ${scoreOf(url)} -> " +
                "${(scoreOf(url) - Constants.LIVE_HEALTH_TIMEOUT_PENALTY).coerceAtLeast(0)} $url")
        updateScore(url, -Constants.LIVE_HEALTH_TIMEOUT_PENALTY)
    }

    /**
     * 线路探活：并发探测（实际并发受 AppGlobal.networkSemaphore 限制为最多 6 路）
     * 通不过即扣分，探通恢复分数；单条线路异常只影响自己，绝不抛出
     *
     * 「刚失败」冷却期内的线路直接跳过：既不让探活把刚被播放判定失败的线路分数拉回，
     * 也不重复扣分（播放表现比探活更可信），顺带省下这次请求的带宽。
     */
    suspend fun probe(urlList: List<String>, excludeUrl: String? = null, channelName: String = "") =
        withContext(Dispatchers.IO) {
            val targets = urlList.filter {
                it.isNotBlank() &&
                        it != excludeUrl &&
                        !failureCooldown.isCoolingDown(it) &&
                        !urlInvalidList.isInvalid(it) &&
                        !channelBlacklist.isBlacklisted(channelName, it)
            }.distinct()
            if (targets.isEmpty()) return@withContext

            coroutineScope {
                targets.forEach { url ->
                    launch {
                        runCatching {
                            AppGlobal.networkSemaphore.withPermit { isAlive(url) }
                        }.onSuccess { alive ->
                            if (alive) recordPlaySuccess(url)
                            else recordTimeout(url, "探活超时")
                        }.onFailure {
                            // 探活失败属于预期内情况（源站限制/地址失效），只记日志不抛出
                            log.e("直播源探活异常，静默跳过: $url", it)
                            recordTimeout(url, "探活异常")
                        }
                    }
                }
            }
        }

    /**
     * 单条线路连通性探测：请求播放地址并检查响应状态，不读取完整响应体
     */
    private fun isAlive(url: String): Boolean {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", SP.videoPlayerUserAgent)
            .build()

        return client.newCall(request).execute().use { it.isSuccessful }
    }

    /**
     * 分数变更：更新内存镜像并异步落库，失败只记日志（健康分只是辅助信息，绝不因此崩溃）
     */
    private suspend fun updateScore(url: String, delta: Int) {
        if (url.isBlank()) return

        withContext(Dispatchers.IO) {
            runCatching {
                writeMutex.withLock {
                    val newScore = (scoreOf(url) + delta)
                        .coerceIn(0, Constants.LIVE_HEALTH_INITIAL)
                    scoreCache[url] = newScore
                    dao?.upsert(
                        IptvHealth(
                            url = url,
                            healthScore = newScore,
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                }
            }.onFailure {
                log.e("写入直播源健康分失败: $url", it)
            }
        }
    }
}
