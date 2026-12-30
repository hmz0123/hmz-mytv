package top.yogiczy.mytv.ui.utils

import java.io.File

/**
 * 海报磁盘缓存的容量治理（纯文件操作，可单测）
 *
 * 背景：海报缓存原先只写不删，只有用户在快捷面板手动「清缓存」才会清理，
 * 长期使用后 cacheDir 会无限膨胀。这里给一个按总大小封顶的淘汰策略：
 * 超出上限时按「最后修改时间最早」删除，直到回到上限以内。
 *
 * 只处理指定前缀的缓存文件，绝不触碰 cacheDir 下的其它文件（直播源、节目单、spider 包等）。
 */
internal object PosterDiskCache {

    /**
     * 把目录 [dir] 下以 [prefix] 开头的文件总大小压回 [maxBytes] 以内
     *
     * @return 实际删除的文件数量；目录不可读或没有超限时返回 0
     */
    fun enforceLimit(dir: File, prefix: String, maxBytes: Long): Int {
        if (maxBytes <= 0) return 0

        val files = runCatching {
            dir.listFiles { file -> file.isFile && file.name.startsWith(prefix) }
        }.getOrNull() ?: return 0

        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return 0

        // 最旧的先淘汰；同一时间戳时按文件名稳定排序，保证行为可复现
        val oldestFirst = files.sortedWith(
            compareBy<File> { it.lastModified() }.thenBy { it.name }
        )

        var removed = 0
        for (file in oldestFirst) {
            if (total <= maxBytes) break
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                total -= size
                removed++
            }
        }
        return removed
    }
}
