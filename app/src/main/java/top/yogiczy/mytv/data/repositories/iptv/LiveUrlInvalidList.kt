package top.yogiczy.mytv.data.repositories.iptv

import java.util.concurrent.ConcurrentHashMap

/**
 * 直播线路「地址失效」名单（纯逻辑，可单测）
 *
 * 背景：防盗链 token 过期、源站下架线路时，播放地址会返回 401/403/404/410。
 * 这类失败**重连同一地址永远无效**，且不该只扣 30 分后过 10 分钟又回到候选。
 * 这里给它们一个更长的失效期（默认 24 小时），并支持「订阅源文本更新后自动解除」。
 *
 * 持久化由调用方负责（本类只提供 [serialize] / [restore]），保证本文件无 Android 依赖。
 */
internal class LiveUrlInvalidList(
    private val ttlMs: Long,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    /** 线路地址 → 失效截止时间戳（毫秒） */
    private val untilMap = ConcurrentHashMap<String, Long>()

    /** 标记地址失效：从现在起 [ttlMs] 内不参与自动选源 */
    fun markInvalid(url: String) {
        if (url.isBlank()) return
        untilMap[url] = nowProvider() + ttlMs
    }

    /** 地址是否仍在失效期（到期顺手清掉，避免长期累积） */
    fun isInvalid(url: String): Boolean {
        if (url.isBlank()) return false
        val until = untilMap[url] ?: return false
        if (nowProvider() < until) return true

        untilMap.remove(url, until)
        return false
    }

    /**
     * 订阅源文本更新后解除「已不在源里」的地址
     * 源端重新下发同一频道的新地址时，旧地址的失效标记不应继续影响新池排序
     *
     * @return 实际解除的条数
     */
    fun prune(keepUrls: Set<String>): Int {
        val stale = untilMap.keys.filter { it !in keepUrls }
        stale.forEach { untilMap.remove(it) }
        return stale.size
    }

    /** 序列化为「地址\t截止时间戳」换行拼接（用于落 SP） */
    fun serialize(): String = untilMap.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    /** 从持久化文本恢复（脏数据静默跳过，绝不抛异常） */
    fun restore(text: String) {
        untilMap.clear()
        text.lineSequence().forEach { line ->
            val parts = line.split('\t')
            if (parts.size != 2) return@forEach
            val url = parts[0].trim()
            val until = parts[1].trim().toLongOrNull() ?: return@forEach
            if (url.isNotEmpty() && until > nowProvider()) untilMap[url] = until
        }
    }
}
