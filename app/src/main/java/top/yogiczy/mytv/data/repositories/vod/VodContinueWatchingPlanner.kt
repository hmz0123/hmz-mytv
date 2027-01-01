package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 「继续观看」条目：历史里的海报展示字段 + 该影片最近一次播放进度
 */
data class VodContinueWatchingEntry(
    val item: VodPosterItem,
    val progress: VodPlaybackProgress,
) {
    /** 懒列表稳定 key：与历史/进度同一口径（片名 + 年份） */
    val key: String get() = item.uniqueKey

    /** 进度角标文案：剧集显示「看到 第X集」，单集/电影显示「已看 xx%」 */
    val progressLabel: String get() = VodContinueWatchingPlanner.progressLabel(progress)
}

/**
 * 首页「继续观看」归属规则（纯函数，可单测）
 *
 * 1. 历史条目按片名 + 年份关联最近一次播放进度（同片多集取 updatedAt 最大的一条）；
 * 2. 仅保留有有效播放进度（positionMs > 0）的条目，只打开过详情未播放的不展示；
 * 3. 按进度 updatedAt 倒序（最近观看在前），最多取 8 条。
 */
object VodContinueWatchingPlanner {
    /** 首页横向条最多展示条数 */
    const val MAX_ITEMS = 8

    fun build(
        historyList: List<VodPosterItem>,
        progressList: List<VodPlaybackProgress>,
        limit: Int = MAX_ITEMS,
    ): List<VodContinueWatchingEntry> {
        if (historyList.isEmpty() || progressList.isEmpty() || limit <= 0) return emptyList()

        // 同一影片多集/多线路进度：只认 updatedAt 最新的一条
        val latestByVodKey = progressList
            .filter { it.vodKey.isNotBlank() }
            .groupBy { it.vodKey }
            .mapValues { (_, list) -> list.maxByOrNull { it.updatedAt } }

        return historyList
            .distinctBy { it.uniqueKey }
            .mapNotNull { item ->
                val progress = latestByVodKey[item.uniqueKey] ?: return@mapNotNull null
                if (progress.positionMs <= 0L) return@mapNotNull null
                VodContinueWatchingEntry(item = item, progress = progress)
            }
            .sortedByDescending { it.progress.updatedAt }
            .take(limit)
    }

    /** 进度角标文案（纯函数，可单测） */
    fun progressLabel(progress: VodPlaybackProgress): String {
        val episodeIndex = (progress.episodeIndex ?: 0).coerceAtLeast(0)
        val episodeName = progress.episodeName.trim()
        // 有集下标或集名不是占位「正片」：视为分集内容，直接展示看到哪一集
        val isEpisode = episodeIndex > 0 || (episodeName.isNotBlank() && episodeName != "正片")
        if (isEpisode) {
            val label = episodeName.ifBlank { "第${episodeIndex + 1}集" }
            return "看到 $label"
        }
        val duration = progress.durationMs
        if (duration > 0 && progress.positionMs > 0) {
            val percent = ((progress.positionMs.toFloat() / duration) * 100)
                .toInt()
                .coerceIn(1, 100)
            return "已看 $percent%"
        }
        return "继续观看"
    }
}
