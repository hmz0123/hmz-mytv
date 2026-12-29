package top.yogiczy.mytv.data.repositories.iptv.parser

/**
 * 直播频道名归一化（与生产端 core/live.py 的 normalize_channel_name 规则保持一致）
 *
 * 用于兜底合并历史缓存产物中的同频道多名变体（如 CCTV1 / CCTV-1 / CCTV-1 综合 / CCTV1新闻综合），
 * 使同一频道的全部 URL 聚合为单张卡片的多条线路；同时保留 CCTV4 地区版与东方卫视4K 独立频道，
 * 避免把不同频道强行合并。
 */
internal object LiveChannelNameNormalizer {
    private val uhdKeepNames = setOf("东方卫视4K", "看东方4K", "东方卫视4K超高清", "看东方4K超高清")

    private val cgtnLanguageAliases = mapOf(
        "ENGLISH" to "英语",
        "FRENCH" to "法语",
        "SPANISH" to "西语",
        "ARABIC" to "阿语",
        "RUSSIAN" to "俄语",
        "DOCUMENTARY" to "纪录",
        "记录" to "纪录",
        "GLOBALBIZ" to "环球商务",
    )

    private val cctvRegionAliases = mapOf(
        "AMERICA" to "美洲", "美洲" to "美洲",
        "EUROPE" to "欧洲", "欧洲" to "欧洲",
        "ASIA" to "亚洲", "亚洲" to "亚洲",
    )

    private val qualitySuffix = Regex(
        "[-_\\s]*(?:4k|2160p?|1080p?|720p?|uhd|fhd|hd|sd|超清|高清|标清|蓝光|高码|ipv6|ipv4|备用\\d*)$",
        RegexOption.IGNORE_CASE,
    )
    private val bracketContent = Regex("[\\[\\(（【][^\\]\\)）】]*[\\]\\)）】]")
    private val regionPattern = Regex(
        "^CCTV[\\s\\-]*(\\d{1,2}\\+?)(?:[\\s\\-]+(AMERICA|EUROPE|ASIA|美洲|欧洲|亚洲)|[\\s]*中文国际(美洲|欧洲|亚洲))",
        RegexOption.IGNORE_CASE,
    )
    private val cctvMainPattern = Regex("^CCTV[\\s\\-]*(\\d{1,2}\\+?)(?=$|[\\s]|[\\u4e00-\\u9fff])", RegexOption.IGNORE_CASE)

    fun normalize(rawName: String): String {
        val original = rawName.trim().trim('"', '\'')
        if (original in uhdKeepNames) return "东方卫视4K"

        var name = bracketContent.replace(original, "").trim()
        name = qualitySuffix.replace(name, "").trim()
        val upper = name.uppercase()

        // 地区版先于主号归一，避免 CCTV4 美洲被并入 CCTV4
        regionPattern.find(upper)?.let { m ->
            val num = m.groupValues[1]
            val region = m.groupValues[2].ifEmpty { m.groupValues[3] }
            return "CCTV$num${cctvRegionAliases[region.uppercase()] ?: region}"
        }
        // CCTV 主号归一：忽略数字后的中文栏目名与空格；CCTV+ 1 等非标准写法不误并
        cctvMainPattern.find(upper)?.let { m ->
            return "CCTV${m.groupValues[1]}"
        }
        if (upper.startsWith("CGTN")) {
            val suffix = name.substring(4).trimStart('-', '_', ' ', '\t')
            val alias = cgtnLanguageAliases[suffix.uppercase()] ?: cgtnLanguageAliases[suffix]
            if (alias != null) return "CGTN$alias"
            return "CGTN" + suffix.replace(Regex("[-\\s]+"), "")
        }
        if ("卫视" in name) {
            name = name.replace(Regex("(?:高清|频道)$"), "").trim()
        }
        return name.ifEmpty { original }
    }
}
