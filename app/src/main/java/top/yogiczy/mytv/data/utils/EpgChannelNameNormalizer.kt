package top.yogiczy.mytv.data.utils

/**
 * EPG 频道名归一化（直播源频道名 ↔ 51zmt 节目单频道名）
 *
 * 两侧写法并不统一，直接字符串相等匹配会漏掉大量频道：
 * - 直播源（#genre# 列表）：`CCTV-1 综合`、`CCTV-4 中文国际`、`CCTV-12 社会与法`、`湖南卫视高清`
 * - 51zmt 节目单：`CCTV1`、`CCTV4`、`CCTV12`、`湖南卫视`
 *
 * 因此统一把两侧名字归一化成同一个 key 再匹配。归一化顺序：
 * 1. 基础清洗：全角转半角、转小写、去空白与标点（保留 `+`，用于 CCTV5+）；
 * 2. 别名表 [ALIASES] 命中（表内 key 均为「清洗后」写法，便于维护）；
 * 3. 央视系规则：`CCTV-1`/`CCTV1`/`中央一台`/`央视1套` 统一为 `cctv1`，`CCTV5+` 统一为 `cctv5+`；
 * 4. 剔除画质/线路类噪声后缀（高清、超高清、4K、备用…，可叠加）；
 * 5. 去后缀后再查一次别名表（如「中国教育1台高清」）。
 */
object EpgChannelNameNormalizer {

    /**
     * 画质 / 线路类噪声后缀
     * 从名称尾部反复剔除，例如「湖南卫视高清备用」最终归一化为「湖南卫视」
     */
    private val NOISE_SUFFIXES = listOf(
        "超高清", "高清", "标清", "超清", "蓝光", "4k", "8k",
        "uhd", "fhd", "hd", "sd", "hdr", "h265", "hevc",
        "频道", "直播", "备用", "线路", "测试",
    )

    /**
     * 常见频道别名表
     * key 为 [basicClean] 处理后的写法（小写、无空格标点），value 为统一后的标准名；
     * 两边写法不一致、又无法用规则推导的频道放这里，新增条目请以实际源文本为准
     */
    private val ALIASES: Map<String, String> = mapOf(
        // ---- 中国教育电视台（CETV） ----
        "中国教育电视台1台" to "cetv1",
        "中国教育1台" to "cetv1",
        "中国教育1" to "cetv1",
        "中国教育一台" to "cetv1",
        "中国教育电视台2台" to "cetv2",
        "中国教育2台" to "cetv2",
        "中国教育2" to "cetv2",
        "中国教育二台" to "cetv2",
        "中国教育电视台4台" to "cetv4",
        "中国教育4台" to "cetv4",
        "中国教育4" to "cetv4",
        // ---- 卫视台名简写 ----
        "东南卫视" to "福建东南卫视",
        "福建卫视" to "福建东南卫视",
        "福建海峡卫视" to "海峡卫视",
        "brtv北京卫视" to "北京卫视",
        // ---- CGTN ----
        "中国国际电视台" to "cgtn",
        "中国国际电视台新闻" to "cgtn",
        "cgtn记录" to "cgtn纪录",
        "中国国际电视台纪录" to "cgtn纪录",
        // ---- CCTV 国际频道（EPG 用缩写，避免被通用规则误并入 CCTV4） ----
        "cctv4america" to "cctv4ame",
        "cctv4europe" to "cctv4euo",
        // ---- 付费频道（EPG 名称与源里写法不同） ----
        "cctv第一剧场" to "第一剧场",
        "chc家庭影院" to "chc家庭电影",
        // ---- 凤凰卫视 ----
        "凤凰中文" to "凤凰卫视中文台",
        "凤凰资讯" to "凤凰卫视资讯台",
        "凤凰香港" to "凤凰卫视香港台",
        // ---- 卡通频道 ----
        "金鹰卡通卫视" to "金鹰卡通",
        "卡酷少儿卫视" to "卡酷少儿",
        "优漫卡通卫视" to "优漫卡通",
        "嘉佳卡通卫视" to "嘉佳卡通",
        "哈哈炫动卫视" to "哈哈炫动",
    )

    /** 央视超高清：CCTV-4K / CCTV-8K 必须先于「CCTV+数字」规则处理，否则会被误判成 CCTV4 / CCTV8 */
    private val CCTV_K_REGEX = Regex("""cctv(4k|8k)""")

    /** 央视系：CCTV-1 综合 / CCTV1 / CCTV5+ / CCTV5PLUS，忽略后面的频道定位后缀；`(?!\d)` 防止把「CCTV20241」误判成 CCTV20 */
    private val CCTV_REGEX = Regex("""cctv(\d{1,2})(?!\d)(\+|plus)?""")

    /** 「中央5套」「央视12台」这类阿拉伯数字写法 */
    private val CCTV_ARABIC_REGEX = Regex("""(?:中央|央视)(\d{1,2})套?台?""")

    /** 「中央一台」「央视八套」这类中文数字写法 */
    private val CCTV_CN_REGEX = Regex("""(?:中央|央视)([一二三四五六七八九十]{1,2})套?台?""")

    /** 清洗时需要丢弃的标点与分隔符（`+` 单独保留，用于 CCTV5+） */
    private const val PUNCTUATION = "·•-—_.,，。:：;；、/\\|()（）[]【】「」『』《》<>\"“”‘’!?！？"

    /**
     * 频道名归一化（无网络、纯字符串处理，可在任意线程调用）
     * @return 归一化后的频道 key；输入为空时返回空串
     */
    fun normalize(rawChannelName: String): String {
        val cleaned = basicClean(rawChannelName)
        if (cleaned.isEmpty()) return ""

        ALIASES[cleaned]?.let { return it }

        cctvKeyOf(cleaned)?.let { return it }

        // 剔除画质/线路后缀，可能叠加多层（如「湖南卫视高清备用」）
        var result = cleaned
        while (true) {
            val suffix = NOISE_SUFFIXES.firstOrNull { result.length > it.length && result.endsWith(it) }
                ?: break
            result = result.dropLast(suffix.length)
        }

        // 去后缀后再查一次别名（如「中国教育1台高清」）
        return ALIASES[result] ?: result
    }

    /**
     * 基础清洗：全角转半角、转小写、去空白与标点
     * 例：`CCTV-1 综合（高清）` → `cctv1综合高清`
     */
    private fun basicClean(raw: String): String {
        val sb = StringBuilder(raw.length)
        raw.forEach { ch ->
            // 全角 ASCII（！～）转半角；全角空格单独处理
            val c = when {
                ch in '\uFF01'..'\uFF5E' -> (ch.code - 0xFEE0).toChar()
                ch == '\u3000' -> ' '
                else -> ch
            }

            when {
                c.isWhitespace() -> Unit
                c == '+' -> sb.append('+')
                PUNCTUATION.indexOf(c) >= 0 -> Unit
                else -> sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }

    /** 央视系归一化：统一成 `cctvN` / `cctvN+` / `cctv4k`，非央视系返回 null */
    private fun cctvKeyOf(cleaned: String): String? {
        CCTV_K_REGEX.find(cleaned)?.let { m -> return "cctv${m.groupValues[1]}" }

        CCTV_REGEX.find(cleaned)?.let { m ->
            val plus = if (m.groupValues[2].isNotEmpty()) "+" else ""
            return "cctv${m.groupValues[1]}$plus"
        }

        CCTV_ARABIC_REGEX.find(cleaned)?.let { m -> return "cctv${m.groupValues[1]}" }

        CCTV_CN_REGEX.find(cleaned)?.let { m ->
            val number = chineseNumeralToInt(m.groupValues[1])
            if (number > 0) return "cctv$number"
        }

        return null
    }

    /** 中文数字转整数，仅覆盖频道号会用到的 1~99（如「一」「十二」「十七」） */
    private fun chineseNumeralToInt(text: String): Int {
        fun digit(c: Char): Int = when (c) {
            '一' -> 1
            '二' -> 2
            '三' -> 3
            '四' -> 4
            '五' -> 5
            '六' -> 6
            '七' -> 7
            '八' -> 8
            '九' -> 9
            else -> 0
        }

        return when (text.length) {
            1 -> if (text[0] == '十') 10 else digit(text[0])
            2 -> when {
                text[0] == '十' -> 10 + digit(text[1])
                text[1] == '十' -> digit(text[0]) * 10
                else -> 0
            }

            else -> 0
        }
    }
}
