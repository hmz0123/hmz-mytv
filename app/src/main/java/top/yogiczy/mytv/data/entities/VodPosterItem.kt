package top.yogiczy.mytv.data.entities

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import top.yogiczy.mytv.data.utils.VodTitleYearNormalizer

/**
 * 豆瓣榜单标准化影片条目
 * 首页海报墙、详情页、收藏、历史统一使用该结构。
 * 按开发规范，详情页只传递以下四个标准字段：片名、上映年份、海报URL、简介。
 */
@Immutable
@Serializable
data class VodPosterItem(
    /** 片名 */
    val name: String = "",

    /** 上映年份 */
    val year: String = "",

    /** 海报地址 */
    val poster: String = "",

    /** 简介 */
    val description: String = "",

    /**
     * 内容类型（"电影" / "剧集"），可空：旧 JSON 没有该字段时按「未知」处理
     *
     * 破例增加：详情页要靠它区分「目标是一部电影」还是「剧集」，
     * 电影目标下把「集数 ≤2 的正片线路」排前、多集同名电视剧降权（不删除），
     * 避免搜一部电影却被同名电视剧线路霸屏。首页由豆瓣榜单分类（`DoubanChartCategory`）透传。
     */
    val contentType: String? = null,

    /**
     * 评分展示串（如 "9.4"，一位小数；无有效评分时为空串）
     *
     * 破例增加展示字段：仅用于海报角落角标，不参与 [uniqueKey] 计算与判重；
     * 豆瓣榜单取自 rating.value（过滤 null / 0），采集站取自 vod_douban_score / vod_score。
     * 带默认值，老版本 SP 中的收藏/历史 JSON 反序列化自动补空串，向后兼容。
     */
    val rating: String = "",
) {
    /**
     * 归并/去重/收藏判重唯一 Key：清洗后片名 + 年份
     * 剔除空格与标点，避免「片名 · 国语版」这类噪声导致同一部影片重复入收藏
     */
    val uniqueKey: String
        get() {
            // 先按同一套归一化口径剥离片名末尾年份并回填，避免
            // 「美丽人生1997|」与「美丽人生|1997」分裂成两套收藏/历史/续播进度
            val (normalizedName, normalizedYear) =
                VodTitleYearNormalizer.splitTitleYear(name, year)
            return normalizedName.replace(Regex("[\\s\\p{Punct}，。、！？：；“”‘’《》·]"), "") +
                    "|" + normalizedYear
        }
}
