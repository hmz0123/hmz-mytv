package top.yogiczy.mytv.data.repositories.vod

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.ui.utils.SP

/**
 * 点播本机记录（收藏 / 观看历史 / 播放进度）
 * 沿用项目现有持久化方式（SP + JSON 字符串），只保存「片名、年份、海报、简介」四个标准字段，
 * 重启后仍然可用；数据损坏时回落为空列表，绝不崩溃。
 */
object VodLocalRecordRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 历史最多保留条数，避免 SP 体积无限增长 */
    private const val MAX_HISTORY_SIZE = 60

    /** 播放进度最多保留条数（最近观看优先，超出淘汰最旧） */
    private const val MAX_PROGRESS_SIZE = 40

    /** 收藏列表（最近收藏在前） */
    fun getFavoriteList(): List<VodPosterItem> = decode(SP.vodFavoriteListJson)

    /** 是否已收藏 */
    fun isFavorite(item: VodPosterItem): Boolean =
        getFavoriteList().any { it.uniqueKey == item.uniqueKey }

    /**
     * 收藏 / 取消收藏
     * @return 操作后是否处于收藏状态
     */
    fun toggleFavorite(item: VodPosterItem): Boolean {
        val favoriteList = getFavoriteList()
        val exists = favoriteList.any { it.uniqueKey == item.uniqueKey }

        val newList = if (exists) {
            favoriteList.filterNot { it.uniqueKey == item.uniqueKey }
        } else {
            listOf(item) + favoriteList
        }

        SP.vodFavoriteListJson = json.encodeToString(newList)
        return !exists
    }

    /** 清空收藏 */
    fun clearFavorite() {
        SP.vodFavoriteListJson = ""
    }

    /** 观看历史（最近打开在前） */
    fun getHistoryList(): List<VodPosterItem> = decode(SP.vodHistoryListJson)

    /**
     * 记录一条观看历史：同一部影片去重后置顶，最多保留 [MAX_HISTORY_SIZE] 条
     */
    fun recordHistory(item: VodPosterItem) {
        if (item.name.isBlank()) return

        val newList = (listOf(item) + getHistoryList().filterNot { it.uniqueKey == item.uniqueKey })
            .take(MAX_HISTORY_SIZE)

        SP.vodHistoryListJson = json.encodeToString(newList)
    }

    /** 清空历史 */
    fun clearHistory() {
        SP.vodHistoryListJson = ""
    }

    /** ==================== 断点续播 ==================== */

    /**
     * 读取某影片某一集的播放进度
     * 按「影片 key + 集 key」匹配：换线路播放同一集时仍能续播
     */
    fun getProgress(vodKey: String, episodeKey: String): VodPlaybackProgress? {
        if (vodKey.isBlank()) return null
        return decodeProgress(SP.vodPlaybackProgressJson)
            .firstOrNull { it.vodKey == vodKey && it.episodeKey == episodeKey }
    }

    /** 某影片最近一次播放进度（详情页展示「上次看到」用） */
    fun getLatestProgress(vodKey: String): VodPlaybackProgress? {
        if (vodKey.isBlank()) return null
        return decodeProgress(SP.vodPlaybackProgressJson)
            .filter { it.vodKey == vodKey }
            .maxByOrNull { it.updatedAt }
    }

    /**
     * 某影片全部集的播放进度（详情页分集进度高亮用）
     * @return 按「集 key」归并的进度映射，供分集网格标记「已看/看到哪集」
     */
    fun getProgressMap(vodKey: String): Map<String, VodPlaybackProgress> {
        if (vodKey.isBlank()) return emptyMap()
        return decodeProgress(SP.vodPlaybackProgressJson)
            .filter { it.vodKey == vodKey }
            .associateBy { it.episodeKey }
    }

    /** 进度写入串行化：避免并发「读-改-写」互相覆盖 */
    private val progressWriteLock = Any()

    /** 播放进度落库的作用域：播放进度心跳在主线程，JSON 序列化必须挪到 IO */
    private val progressWriteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 异步保存播放进度（播放器心跳/退出播放时调用）
     * 落库在 IO 线程串行执行，主线程不做 JSON 序列化与 SP 写入，符合项目性能红线
     */
    fun saveProgressAsync(progress: VodPlaybackProgress) {
        if (progress.vodKey.isBlank()) return

        progressWriteScope.launch {
            runCatching { saveProgress(progress) }
        }
    }

    /**
     * 保存播放进度：同一「影片 + 集」覆盖，最近观看在前，最多保留 [MAX_PROGRESS_SIZE] 条
     * 数据异常时静默放弃本次写入，绝不影响播放
     */
    fun saveProgress(progress: VodPlaybackProgress) {
        if (progress.vodKey.isBlank()) return

        synchronized(progressWriteLock) {
            runCatching {
                val newList = (listOf(progress) + decodeProgress(SP.vodPlaybackProgressJson)
                    .filterNot {
                        it.vodKey == progress.vodKey && it.episodeKey == progress.episodeKey
                    })
                    .take(MAX_PROGRESS_SIZE)

                SP.vodPlaybackProgressJson = json.encodeToString(newList)
            }
        }
    }

    /** 清空全部播放进度 */
    fun clearProgress() {
        SP.vodPlaybackProgressJson = ""
    }

    private fun decodeProgress(text: String): List<VodPlaybackProgress> = runCatching {
        if (text.isBlank()) emptyList()
        else json.decodeFromString<List<VodPlaybackProgress>>(text)
    }.getOrDefault(emptyList())

    private fun decode(text: String): List<VodPosterItem> = runCatching {
        if (text.isBlank()) emptyList()
        else json.decodeFromString<List<VodPosterItem>>(text)
    }.getOrDefault(emptyList())
}
