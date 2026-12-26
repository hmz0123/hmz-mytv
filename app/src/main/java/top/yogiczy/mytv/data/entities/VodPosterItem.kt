package top.yogiczy.mytv.data.entities

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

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
) {
    /**
     * 归并/去重/收藏判重唯一 Key：清洗后片名 + 年份
     * 剔除空格与标点，避免「片名 · 国语版」这类噪声导致同一部影片重复入收藏
     */
    val uniqueKey: String
        get() = name.replace(Regex("[\\s\\p{Punct}，。、！？：；“”‘’《》·]"), "") + "|" + year
}
