package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 观看历史「直达续播」规划（纯函数，可单测）
 *
 * 目标：在观看历史里点一部片时，如果本机进度里还留着上次那条线路的直链，
 * 就直接构造播放请求秒开续播，不再先回详情页等聚合搜索与分集拉取（十几秒）。
 *
 * 约束：
 * 1. 只有「有效直链」（http/https 且非空）才直达；没有地址或地址无效时返回 null，由上层回详情页；
 * 2. 分集列表只带这一集（历史里只存了上次那一集的地址），集下标沿用进度里的下标，
 *    保证后续落库的「集 key」与原来一致，换线路/回详情页后仍能对上同一集；
 * 3. 候选线路留空：历史里没有其它线路，原线路失效时自动换线无可换，
 *    全部失败后由上层回退详情页重新聚合搜索（不假装还有备用线路）。
 */
object VodHistoryResumePlanner {

    /** 进度里的直链是否可用于直达续播 */
    fun isDirectResumable(progress: VodPlaybackProgress?): Boolean {
        val url = progress?.playUrl ?: return false
        return url.isNotBlank() &&
                (url.startsWith("http://", ignoreCase = true) ||
                        url.startsWith("https://", ignoreCase = true))
    }

    /**
     * 由「影片 + 最近一次进度」构造直达续播请求
     * @return 可直接交给播放器起播的请求；没有有效直链时返回 null（上层回详情页）
     */
    fun buildRequest(
        item: VodPosterItem,
        progress: VodPlaybackProgress?,
    ): VodPlaybackRequest? {
        if (!isDirectResumable(progress)) return null
        val record = progress ?: return null
        val playUrl = record.playUrl ?: return null

        val episodeName = record.episodeName.ifBlank { "正片" }
        // 进度里没有分集列表：只带这一集，集下标沿用原下标以保持「集 key」不变
        val episodeIndex = (record.episodeIndex ?: 0).coerceAtLeast(0)

        return VodPlaybackRequest(
            vodKey = item.uniqueKey,
            title = item.name.ifBlank { record.title },
            lineName = record.lineName.orEmpty(),
            playUrl = playUrl,
            episodes = listOf(VodEpisode(name = episodeName, url = playUrl)),
            // 历史里只有这一条线路：候选留空，失效即「全部失败」，由上层回退详情页聚合搜索
            lines = emptyList(),
            episodeIndex = episodeIndex,
            startPositionMs = record.positionMs.coerceAtLeast(0L),
            // 历史条目本身就是完整收藏载体，播放器可直接切换收藏
            favoriteItem = item,
        )
    }

    /**
     * 直达续播起播后，用后台补拉到的完整线路/分集回填当前播放请求（不中断当前播放）：
     * - 优先按线路名匹配当前线路，其次按当前播放地址匹配；
     * - 回填分集列表并用 [VodLineSwitchPlanner.resolveEpisodeIndex] 按集名对齐当前集下标；
     * - 当前 playUrl / lineName / 片名 / 播放进度保持不变，只把 episodes / lines 补全；
     * - 没有任何可用线路或分集时返回 null，由上层保持原请求不动。
     */
    fun mergeBackfill(
        current: VodPlaybackRequest,
        fetchedLines: List<VodPlayLine>,
    ): VodPlaybackRequest? {
        if (fetchedLines.isEmpty()) return null
        val playableLines = fetchedLines.filter { it.episodes.isNotEmpty() }
        if (playableLines.isEmpty()) return null

        val matchedLine = playableLines.firstOrNull { it.name == current.lineName }
            ?: playableLines.firstOrNull { line ->
                line.episodes.any { it.url == current.playUrl }
            }
            ?: playableLines.firstOrNull { it.episodes.size > 1 }
            ?: return null

        val alignedIndex = VodLineSwitchPlanner.resolveEpisodeIndex(
            currentEpisodeName = current.currentEpisode.name,
            currentIndex = current.episodeIndex,
            episodes = matchedLine.episodes,
        )
        val merged = current.copy(
            episodes = matchedLine.episodes,
            episodeIndex = alignedIndex,
            lines = fetchedLines,
        )
        return merged
    }
}
