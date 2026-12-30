package top.yogiczy.mytv.data.repositories.vod

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.yogiczy.mytv.ui.utils.SP

/**
 * 点播搜索历史关键词（最近搜索在前）
 *
 * 读写含 JSON 序列化，调用方必须在 IO 线程执行（见 [load] / [record] / [clear]）；
 * 顺序、去重与条数裁剪全部收敛在纯函数 [append] 里，便于离线单测。
 * 数据损坏时回落为空列表，绝不影响搜索主流程。
 */
object VodSearchHistory {
    /** 最多保留的关键词条数，避免 SP 无限膨胀 */
    const val MAX_SIZE = 12

    private val json = Json { ignoreUnknownKeys = true }

    /** 解析历史：过滤空词、去重、裁剪到上限 */
    fun decode(text: String): List<String> = runCatching {
        if (text.isBlank()) emptyList() else json.decodeFromString<List<String>>(text)
    }.getOrDefault(emptyList())
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .take(MAX_SIZE)

    fun encode(list: List<String>): String =
        runCatching { json.encodeToString(list) }.getOrDefault("")

    /** 新词置顶、同词去重、超出上限淘汰最旧 */
    fun append(history: List<String>, keyword: String, limit: Int = MAX_SIZE): List<String> {
        val key = keyword.trim()
        val trimmed = history.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(limit)
        if (key.isEmpty()) return trimmed
        return (listOf(key) + trimmed.filterNot { it == key }).take(limit)
    }

    /** IO 线程调用：从 SP 读取 */
    fun load(): List<String> = decode(SP.vodSearchHistoryJson)

    /** IO 线程调用：记录一次搜索并返回最新列表，供界面刷新状态 */
    fun record(keyword: String): List<String> {
        val updated = append(load(), keyword)
        SP.vodSearchHistoryJson = encode(updated)
        return updated
    }

    /** IO 线程调用：清空历史 */
    fun clear() {
        SP.vodSearchHistoryJson = ""
    }
}
