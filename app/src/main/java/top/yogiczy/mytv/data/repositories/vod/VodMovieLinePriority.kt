package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodPlayLine

/**
 * 电影优先的线路排序（纯函数，可单测）
 *
 * 背景：从豆瓣电影榜点进详情页时，聚合搜索按片名匹配，
 * 同名电视剧（几十集）常常把真正的电影线路挤到后面，甚至让人以为「搜不到这部电影」。
 *
 * 规则（只在目标为电影时生效）：
 * 1. 集数 ≤ 2 的线路视为「正片线路」，排到前面（电影正片通常 1 集，少数带花絮/上下集为 2 集）；
 * 2. 多集线路（同名电视剧）降权排到后面，**不删除**——用户仍可手动切过去看剧集；
 * 3. 组内保持原有顺序（稳定排序），不破坏「先到先播」的到达次序。
 *
 * 目标为剧集或未知类型时原样返回，不做任何重排。
 */
object VodMovieLinePriority {

    /** 电影正片线路的集数上限（含）：超过即视为同名电视剧 */
    const val MOVIE_EPISODE_MAX = 2

    /** 目标是否为电影（"电影" 视为电影，其它一律不重排） */
    fun isMovieTarget(contentType: String?): Boolean =
        contentType?.trim() == "电影"

    /**
     * 按「电影正片优先」重排线路
     * @param lines 原始线路顺序（聚合搜索/详情到达顺序）
     * @param contentType 目标内容类型（"电影" / "剧集" / null）
     */
    fun sort(lines: List<VodPlayLine>, contentType: String?): List<VodPlayLine> {
        if (!isMovieTarget(contentType)) return lines

        // 稳定排序：只把「正片线路」整体提到前面，组内次序不变
        return lines.sortedBy { line ->
            if (line.episodes.size <= MOVIE_EPISODE_MAX) 0 else 1
        }
    }
}
