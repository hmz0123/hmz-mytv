package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPlaybackRequest

/**
 * 点播换线路规划（纯函数，可单测）
 *
 * 解决两个长期痛点：
 * 1. **换源必须继承播放进度**：换线路后原来从头播，等于把用户看到一半的进度丢掉；
 *    这里把「继承位置」做成显式入参，由调用方给出（正在播就取播放器位置，未起播就沿用请求里的续播位置）；
 * 2. **跨站集序不一致**：不同资源站的集名写法（「第01集」/「第1集」/「01」）与集序都可能不同，
 *    只按原下标对齐会换到另一集；这里改为「集名数字优先、下标兜底」。
 *
 * 本文件只用 Kotlin 标准库与项目内纯数据类，判定逻辑可直接单测。
 */
object VodLineSwitchPlanner {

    /**
     * 换线后在目标线路上的集下标
     *
     * 规则：
     * 1. 先按「集 key」对齐：集名里的数字归一后相同即视为同一集（[VodPlaybackProgress.episodeKeyOf]，
     *    「第01集」与「第1集」都归一为 "1"），命中即用目标线路的对应下标；
     * 2. 集名里没有数字（电影「正片」这类）时，集 key 自然退化为下标，与原行为一致；
     * 3. 都没命中则回落原下标（越界夹到合法范围）。
     */
    fun resolveEpisodeIndex(
        currentEpisodeName: String,
        currentIndex: Int,
        episodes: List<VodEpisode>,
    ): Int {
        if (episodes.isEmpty()) return 0

        val currentKey = VodPlaybackProgress.episodeKeyOf(currentEpisodeName, currentIndex)
        val matched = episodes.mapIndexed { index, episode ->
            index to VodPlaybackProgress.episodeKeyOf(episode.name, index)
        }.firstOrNull { it.second == currentKey }?.first

        return matched ?: currentIndex.coerceIn(0, episodes.lastIndex)
    }

    /**
     * 生成「切到指定线路」的新播放请求
     *
     * @param startPositionMs 换线后从该位置继续播放（毫秒，0 表示从头）
     * @param retainCurrentLine 是否保留原线路作为后续候选：
     *        自动换线为 false（当前线路与目标线路都移出候选，最多尝试「线路数量」次，不会无限循环）；
     *        播放中手动换源为 true（只移出目标线路，用户随时能切回原来的线路）。
     *
     * 线路级兜底保持原语义：目标集在这条线路上需要网盘授权（分享链接/空地址）时，
     * 改用该线路里第一条可直接播放的直链，避免「明明有直链却仍被拦下」。
     * 目标线路没有任何分集时返回空播放地址的请求，由上层按「该线路暂无可用剧集」提示，绝不抛异常。
     */
    fun switchToLine(
        request: VodPlaybackRequest,
        line: VodPlayLine,
        startPositionMs: Long,
        retainCurrentLine: Boolean = false,
    ): VodPlaybackRequest {
        val episodes = line.episodes
        val remainingLines = request.lines.filterNot {
            it.name == line.name || (!retainCurrentLine && it.name == request.lineName)
        }

        if (episodes.isEmpty()) {
            return request.copy(
                lineName = line.name,
                playUrl = "",
                episodes = emptyList(),
                episodeIndex = 0,
                startPositionMs = startPositionMs.coerceAtLeast(0),
                pan = line.pan,
                lines = remainingLines,
            )
        }

        val alignedIndex = resolveEpisodeIndex(request.currentEpisode.name, request.episodeIndex, episodes)
        val preferredEpisode = episodes[alignedIndex]
        val targetEpisode = preferredEpisode
            .takeIf { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }
            ?: episodes.firstOrNull { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }
            ?: preferredEpisode

        val targetEpisodeIndex = episodes.indexOfFirst { it.url == targetEpisode.url }
            .takeIf { it >= 0 } ?: alignedIndex

        return request.copy(
            lineName = line.name,
            playUrl = targetEpisode.url,
            episodes = episodes,
            episodeIndex = targetEpisodeIndex,
            startPositionMs = startPositionMs.coerceAtLeast(0),
            // 网盘标记必须跟着新线路走：否则从网盘线路切到普通线路后仍会被当成网盘站拦下
            pan = line.pan,
            lines = remainingLines,
        )
    }
}
