package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodPlayLine

/**
 * 电影 + 目标年份优先的线路排序（纯函数，可单测）
 *
 * 背景：从豆瓣电影榜点进详情页时，聚合搜索只按片名匹配，
 * 同名电视剧（几十集）常常把真正的电影线路挤到后面，甚至让人以为「搜不到这部电影」。
 *
 * 规则（稳定排序，组内保持到达次序）：
 * 1. 目标年份明确时，先按年份权重：明确匹配目标年 > 空年 > 不同年份；
 * 2. 目标为电影时，集数 ≤ 2 的「正片线路」优先，> 2 集的多集剧沉底（不删除）；
 * 3. 目标为剧集或未知类型且没有目标年份时原样返回，不破坏「先到先播」的到达顺序。
 */
object VodMovieLinePriority {

    /** 电影正片线路的集数上限（含）：超过即视为同名电视剧 */
    const val MOVIE_EPISODE_MAX = 2

    /** 目标是否为电影（"电影" 视为电影，其它一律不重排） */
    fun isMovieTarget(contentType: String?): Boolean =
        contentType?.trim() == "电影"

    /** 年份权重：明确匹配 0 > 空年 1 > 异年 2；无目标年份时全部同权 */
    private fun yearRank(line: VodPlayLine, targetYear: String): Int {
        if (targetYear.isEmpty()) return 0
        val year = VodMerger.cleanYear(line.year)
        return when {
            year == targetYear -> 0
            year.isEmpty() -> 1
            else -> 2
        }
    }

    /**
     * 按「目标年份 + 电影正片」两级权重重排线路
     * @param contentType 目标内容类型（"电影" / "剧集" / null）
     * @param targetYear 豆瓣卡片自带的上映年份（如 1997）
     */
    fun sort(
        lines: List<VodPlayLine>,
        contentType: String?,
        targetYear: String? = null,
    ): List<VodPlayLine> {
        val isMovie = isMovieTarget(contentType)
        val year = VodMerger.cleanYear(targetYear.orEmpty())
        if (!isMovie && year.isEmpty()) return lines

        return lines.sortedWith(
            compareBy<VodPlayLine> { yearRank(it, year) }
                .thenBy { if (isMovie && it.episodes.size > MOVIE_EPISODE_MAX) 1 else 0 }
        )
    }

    /**
     * 有效命中质量闸门（纯函数，可单测）
     *
     * 用于缓存读写与详情页降级判定：
     * - 电影目标：结果非空且至少一条线路集数 ≤ [MOVIE_EPISODE_MAX] 才算真正命中正片；
     *   全为 >2 集的同名剧集属于「降级结果」，禁止写缓存、命中缓存时也要作废重搜。
     * - 其它目标（剧集 / 未声明形态）：非空即视为有效命中，保持既有缓存行为。
     */
    fun isEffectiveHit(lines: List<VodPlayLine>, contentType: String?): Boolean {
        if (lines.isEmpty()) return false
        if (!isMovieTarget(contentType)) return true
        return lines.any { it.episodes.size <= MOVIE_EPISODE_MAX }
    }
}
