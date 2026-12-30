package top.yogiczy.mytv.data.utils

/**
 * 片名末尾粘连年份的剥离与年份归一化（纯函数，无 Android 依赖）
 *
 * 放在 data.utils 供 entities / repositories 共用，避免 entities 反向依赖 repositories。
 * 背景：不少采集站把上映年份粘在片名末尾（「美丽人生1997」「美丽人生 1997」），
 * 而 year 字段为空，导致归并键分裂、详情页年份匹配与线路年份优排全部失效。
 */
object VodTitleYearNormalizer {

    /** 归一化年份：只认 1900~2099 的第一个 4 位数字，兼容「2023-01-01」「2023年」 */
    private val yearRegex = Regex("(?:19\\d{2}|20\\d{2})")

    /**
     * 片名末尾的年份（允许前置空白/标点，如空格、括号，允许尾部标点）：
     * 只匹配「结尾」，年份在开头（2026央视春晚）或不在末尾都不会命中。
     */
    private val trailingYearRegex = Regex("[\\s\\p{P}\\p{S}]*(\\d{4})[\\s\\p{P}\\p{S}]*$")

    /** 年份是否落在合理区间 */
    fun isPlausibleYear(value: Int): Boolean = value in 1900..2099

    /** 归一化年份：取不到合法年份时返回空串 */
    fun cleanYear(year: String): String = yearRegex.find(year)?.value.orEmpty()

    /**
     * 从片名末尾剥离 1900~2099 年份，并在 yearField 为空时回填
     *
     * 安全阀：
     * - yearField 已有合法年份时不覆盖，也不剥离片名；
     * - 年份前至少要有 2 个非数字字符，保护《2012》《1917》这类纯年份片名；
     * - 年份必须在末尾，保护「2026央视春晚」「流浪地球2」等非年份结尾片名。
     *
     * @return 规范化片名 to 规范化年份（取不到年份时年份为空串）
     */
    fun splitTitleYear(name: String, yearField: String = ""): Pair<String, String> {
        val trimmed = name.trim()
        val existingYear = cleanYear(yearField)
        if (existingYear.isNotEmpty()) return trimmed to existingYear

        val match = trailingYearRegex.find(trimmed) ?: return trimmed to ""
        val year = match.groupValues[1]
        if (!isPlausibleYear(year.toIntOrNull() ?: 0)) return trimmed to ""

        val prefix = trimmed.substring(0, match.range.first).trim()
        if (prefix.count { !it.isDigit() } < 2) return trimmed to ""
        return prefix to year
    }
}
