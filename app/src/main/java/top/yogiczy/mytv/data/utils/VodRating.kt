package top.yogiczy.mytv.data.utils

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/**
 * 评分归一化（纯函数，无 Android 依赖）
 * 豆瓣榜单与采集站返回的评分形态各异（Double / 字符串 / 0 / 0.0 / null / 空串），
 * 统一归一为「一位小数展示串」（如 "9.4"），无效值一律返回空串，
 * 保证界面口径一致：没有有效评分就不渲染角标。
 */
object VodRating {
    /** 合理评分区间：(0, 10]，0 分代表未评分占位 */
    private const val MAX_SCORE = 10.0

    /** 归一化单个评分原值：仅接受 (0, 10] 的数字，统一保留一位小数；其余返回空串 */
    fun normalize(raw: String?): String {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: return ""
        if (!value.isFinite() || value <= 0.0 || value > MAX_SCORE) return ""
        return String.format(Locale.US, "%.1f", value)
    }

    /** 从 JSON 元素取评分：兼容数字与字符串；null（JsonNull 或缺失）返回空串 */
    fun fromJson(element: JsonElement?): String = when (element) {
        is JsonPrimitive -> normalize(element.contentOrNull)
        else -> ""
    }

    /** 豆瓣评分对象：rating = { value: 9.4, count: ..., max: 10 } 或 null；未评分/0 分返回空串 */
    fun fromDoubanRating(rating: JsonObject?): String = fromJson(rating?.get("value"))

    /** 苹果CMS：优先 vod_douban_score，无效（空 / 0 / 0.0 / 超出范围）时回退 vod_score */
    fun fromMacCms(doubanScore: String?, score: String?): String =
        normalize(doubanScore).ifBlank { normalize(score) }
}
