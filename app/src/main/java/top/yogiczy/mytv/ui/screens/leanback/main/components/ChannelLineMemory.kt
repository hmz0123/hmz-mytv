package top.yogiczy.mytv.ui.screens.leanback.main.components

/**
 * 频道 → 最近一次真正播放成功的线路地址（进程内记忆，不落库）
 *
 * 背景：健康分只表达「长期可用性」，同分线路之间没有先后；换台时若只按健康分取第一条，
 * 用户上次明明已经播通的那条线路可能排在第二、第三位，每次换台都要重新试错。
 * 这里补一层短期记忆：某个频道最近播成功的线路优先复用。
 *
 * 只在进程内保存：
 * - 直播源日更后地址会漂移，跨重启记住具体 URL 反而可能指向已失效地址；
 * - 记忆只是「优先候选」，真正是否可用仍由冷却表与健康分把关（见调用方）。
 *
 * 纯内存实现（无 Android 依赖），可直接单测。
 */
internal class ChannelLineMemory(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    /** 频道名 → 最近成功的线路地址；LinkedHashMap 保持插入顺序，便于按最早写入淘汰 */
    private val map = LinkedHashMap<String, String>()

    /** 记录某频道最近一次播放成功的线路（空白频道名/地址忽略） */
    fun remember(channelName: String, url: String) {
        if (channelName.isBlank() || url.isBlank()) return

        // 重新记忆时先移除再写入，保证它成为「最近」的一条
        map.remove(channelName)
        map[channelName] = url

        while (map.size > maxEntries) {
            val eldest = map.keys.firstOrNull() ?: break
            map.remove(eldest)
        }
    }

    /** 该频道最近成功的线路地址；没有记录时返回 null */
    fun lastGoodUrl(channelName: String): String? =
        if (channelName.isBlank()) null else map[channelName]

    /** 清空全部记忆（退出应用/清缓存等场景） */
    fun clear() = map.clear()

    companion object {
        /** 记忆上限：全量直播源几百个频道，200 条足以覆盖常用频道且不会无限增长 */
        const val DEFAULT_MAX_ENTRIES = 200
    }
}
