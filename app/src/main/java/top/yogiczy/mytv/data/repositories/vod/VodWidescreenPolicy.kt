package top.yogiczy.mytv.data.repositories.vod

/**
 * 宽屏优选策略（纯函数，可单测）
 *
 * 背景：采集站常把 4:3 的老画幅版本排在前面，用户从豆瓣点一部电影却看到「两边大黑边」的窄屏。
 * 这里只做判定与解析，不碰网络：
 * 1. [isNarrow]：首帧宽高比 ≤ 1.5 即判为 4:3 老画幅（16:9 ≈ 1.78，2.35:1 更宽）；
 * 2. [parseM3u8Resolution]：从 m3u8 主列表的 `#EXT-X-STREAM-INF` 里取 RESOLUTION，
 *    用于「不试播就能知道这条线路是不是宽屏」；媒体列表（只有分片）没有该字段，返回 null；
 * 3. [MAX_WIDESCREEN_PROBE_LINES]：最多自动切 2 条未试线路找 16:9，避免无限换线。
 */
object VodWidescreenPolicy {

    /** 宽高比 ≤ 该值即判为 4:3 老画幅 */
    const val NARROW_ASPECT_THRESHOLD = 1.5f

    /** 最多自动切换的未试线路条数 */
    const val MAX_WIDESCREEN_PROBE_LINES = 2

    /** 宽高均未知（0x0）时不参与判定 */
    fun isNarrow(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return width.toFloat() / height.toFloat() <= NARROW_ASPECT_THRESHOLD
    }

    /** 是否为宽屏（宽高已知且不是 4:3 老画幅） */
    fun isWide(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return !isNarrow(width, height)
    }

    /**
     * 从 m3u8 文本里解析主列表的 RESOLUTION
     * @return 宽 x 高；主列表没有 RESOLUTION 或格式异常时返回 null（交由上层试播首帧判定）
     */
    fun parseM3u8Resolution(text: String): Pair<Int, Int>? {
        val match = RESOLUTION_REGEX.find(text) ?: return null
        val width = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
        val height = match.groupValues.getOrNull(2)?.toIntOrNull() ?: return null
        if (width <= 0 || height <= 0) return null
        return width to height
    }

    /** `#EXT-X-STREAM-INF:...RESOLUTION=1920x1080`（大小写与空白都容忍） */
    private val RESOLUTION_REGEX =
        Regex("""RESOLUTION\s*=\s*(\d{2,5})\s*[xX]\s*(\d{2,5})""")
}

/**
 * 线路分辨率内存缓存（进程内，不落库）
 *
 * 探测到的分辨率（m3u8 主列表 RESOLUTION 或试播首帧）按播放地址记在这里，
 * 供选集 / 线路列表标注「宽屏 / 4:3」与具体分辨率；采集站地址几小时就失效，因此不落 SP。
 */
object VodLineResolutionMemory {

    /** 播放地址 → 「宽x高」 */
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** 记录一条线路地址的分辨率（宽高无效时忽略） */
    fun remember(url: String, width: Int, height: Int) {
        if (url.isBlank() || width <= 0 || height <= 0) return
        // 上限保护：避免长期运行累积过多地址
        if (map.size >= MAX_ENTRIES) map.clear()
        map[url] = "${width}x$height"
    }

    /** 该地址已知的分辨率文案（如 "1920x1080"）；未探测过返回 null */
    fun labelOf(url: String): String? = if (url.isBlank()) null else map[url]

    /** 该地址是否已探测为 4:3 老画幅（未探测过返回 false） */
    fun isNarrowKnown(url: String): Boolean {
        val label = labelOf(url) ?: return false
        val parts = label.split("x")
        val width = parts.getOrNull(0)?.toIntOrNull() ?: return false
        val height = parts.getOrNull(1)?.toIntOrNull() ?: return false
        return VodWidescreenPolicy.isNarrow(width, height)
    }

    /** 清空缓存（退出应用 / 清缓存等场景） */
    fun clear() = map.clear()

    /** 缓存上限 */
    private const val MAX_ENTRIES = 300
}
