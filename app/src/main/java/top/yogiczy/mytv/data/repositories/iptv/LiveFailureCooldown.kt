package top.yogiczy.mytv.data.repositories.iptv

import java.util.concurrent.ConcurrentHashMap

/**
 * 直播线路「刚失败」冷却表（进程内，不落库）
 *
 * 背景：健康分只表达「长期可用性」，一条线路刚被播放判定失败（加载超时 / 报错 / 卡顿 /
 * 有声无画 / 4K 落软解）时，它的分数可能还很高（100 分只扣 30），自动切源很可能马上又选回它，
 * 造成「同一条坏线路反复重试」。冷却表补上这一层短期记忆：
 * 冷却期内该线路不参与自动选源，也不接受探活恢复分数（避免刚失败的线路被探活拉回）。
 *
 * 只影响**自动**选择：用户手动切线路不受限制。
 * 进程内保存即可——重启后重新观察线路表现比带着旧冷却更安全，也避免与源日更后的地址漂移冲突。
 *
 * 纯内存实现（无 Android 依赖），可直接单测。
 */
class LiveFailureCooldown(
    private val cooldownMs: Long,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    /** 线路地址 → 冷却结束时间戳（毫秒） */
    private val untilMap = ConcurrentHashMap<String, Long>()

    /** 标记一条线路刚刚失败：从现在起冷却 [cooldownMs] */
    fun markFailed(url: String) {
        if (url.isBlank()) return
        untilMap[url] = nowProvider() + cooldownMs
    }

    /** 该线路是否仍在冷却期（冷却期已过的记录顺手清掉，避免长期运行累积） */
    fun isCoolingDown(url: String): Boolean {
        if (url.isBlank()) return false
        val until = untilMap[url] ?: return false
        if (nowProvider() < until) return true

        untilMap.remove(url, until)
        return false
    }

    /** 解除冷却：用户手动选中并真正播放成功时调用，让该线路重新参与自动选源 */
    fun clear(url: String) {
        if (url.isBlank()) return
        untilMap.remove(url)
    }

    /** 列表中仍在冷却期的线路数量（自动切源窗口上限按「未尝试线路数」放宽时使用） */
    fun coolingDownCount(urlList: List<String>): Int = urlList.count { isCoolingDown(it) }
}
