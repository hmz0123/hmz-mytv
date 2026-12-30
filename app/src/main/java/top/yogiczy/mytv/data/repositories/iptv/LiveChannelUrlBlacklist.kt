package top.yogiczy.mytv.data.repositories.iptv

import top.yogiczy.mytv.data.repositories.iptv.parser.LiveChannelNameNormalizer
import top.yogiczy.mytv.data.utils.Constants
import java.util.concurrent.ConcurrentHashMap

/**
 * 直播「劣质线路」黑名单（纯逻辑，可单测，无 Android 依赖）
 *
 * 与 [LiveUrlInvalidList] 的关键区别：这里按「归一化频道名 + URL」二元组记录，24 小时内
 * 只在**当前频道名下**跳过并沉底该线路，绝不全局封杀这个 URL。
 * 原因：马赛克/串台线路本身可能属于其它频道（源站把别的台的地址混进了这个频道），
 * 同一个 URL 在别的频道里是正常的，全局拉黑会误伤。频道名规则沿用生产端归一化，
 * CCTV1 / CCTV-1 综合 / CCTV-1 高清视为同一频道，东方卫视4K 等仍独立。
 *
 * 持久化由调用方负责（[serialize] / [restore]），落 SP 后重启仍生效。
 */
class LiveChannelUrlBlacklist(
    private val ttlMs: Long = Constants.LIVE_URL_INVALID_TTL_MS,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private data class Key(val channel: String, val url: String)

    /** （归一化频道名, 线路地址） → 失效截止时间戳（毫秒） */
    private val untilMap = ConcurrentHashMap<Key, Long>()

    private fun keyOf(channelName: String, url: String): Key =
        Key(LiveChannelNameNormalizer.normalize(channelName), url)

    /** 拉黑某频道下的某条线路：从现在起 [ttlMs] 内跳过并沉底（默认 24 小时） */
    fun mark(channelName: String, url: String) {
        val key = keyOf(channelName, url)
        if (key.channel.isBlank() || url.isBlank()) return
        untilMap[key] = nowProvider() + ttlMs
    }

    /** 该线路是否在**这个频道名下**仍处于失效期（到期顺手清掉，避免长期累积） */
    fun isBlacklisted(channelName: String, url: String): Boolean {
        val key = keyOf(channelName, url)
        val until = untilMap[key] ?: return false
        if (nowProvider() < until) return true

        untilMap.remove(key, until)
        return false
    }

    /**
     * 订阅源文本更新后清掉「地址已不在源里」的记录
     * @return 实际解除的条数
     */
    fun pruneUrls(keepUrls: Set<String>): Int {
        val stale = untilMap.keys.filter { it.url !in keepUrls }
        stale.forEach { untilMap.remove(it) }
        return stale.size
    }

    /** 序列化为「归一化频道名\t地址\t截止时间戳」换行拼接（用于落 SP） */
    fun serialize(): String = untilMap.entries.joinToString("\n") {
        "${it.key.channel}\t${it.key.url}\t${it.value}"
    }

    /** 从持久化文本恢复（脏数据/过期条目静默跳过，绝不抛异常） */
    fun restore(text: String) {
        untilMap.clear()
        text.lineSequence().forEach { line ->
            val parts = line.split('\t')
            if (parts.size != 3) return@forEach
            val channel = parts[0].trim()
            val url = parts[1].trim()
            val until = parts[2].trim().toLongOrNull() ?: return@forEach
            if (channel.isNotEmpty() && url.isNotEmpty() && until > nowProvider()) {
                untilMap[Key(channel, url)] = until
            }
        }
    }
}
