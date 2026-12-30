package top.yogiczy.mytv.data.utils

/**
 * 片名末尾粘连年份的剥离与年份归一化（纯函数，无 Android 依赖）
 *
 * 放在 data.utils 供 entities / repositories 共用，避免 entities 反向依赖 repositories。
 * 背景：不少采集站把上映年份粘在片名末尾（「美丽人生1997」「《美丽人生1997》」），
 * 而 year 字段为空或已提取，导致归并键分裂、详情页年份匹配与线路年份优排全部失效。
 */
object VodTitleYearNormalizer {

    /** 归一化年份：只认 1900~2099 的第一个 4 位数字，兼容「2023-01-01」「2023年」 */
    private val yearRegex = Regex("(?:19\\d{2}|20\\d{2})")

    /**
     * 片名末尾的年份（允许前置空白/标点，如空格、括号，允许尾部标点）：
     * 只匹配「结尾」，年份在开头（2026央视春晚）或不在末尾都不会命中。
     */
    private val trailingYearRegex = Regex("[\\s\\p{P}\\p{S}]*(\\d{4})[\\s\\p{P}\\p{S}]*$")

    /** 首尾成对中文书名号：《》与「」 */
    private val bookTitleRegex = Regex("^[《「](.*)[》」]$")

    /** 年份是否落在合理区间 */
    fun isPlausibleYear(value: Int): Boolean = value in 1900..2099

    /** 归一化年份：取不到合法年份时返回空串 */
    fun cleanYear(year: String): String = yearRegex.find(year)?.value.orEmpty()

    /** 剥除首尾成对书名号，返回不带书名号的片名（可叠加嵌套） */
    private fun stripBookTitle(name: String): String {
        var result = name.trim()
        while (true) {
            val inner = bookTitleRegex.find(result)?.groupValues?.get(1)?.trim() ?: break
            if (inner.isEmpty()) break
            result = inner
        }
        return result
    }

    /**
     * 从片名末尾剥离 1900~2099 年份，并在 yearField 为空时回填
     *
     * 流程：① 先剥除首尾成对中文书名号《》/「」；② 无论 yearField 是否为空，
     * 都按安全阀剥离末尾年份（避免「《美丽人生1997》 · 1997」因 year 已提取就不剥离）；
     * ③ 年份以 yearField 为准，为空时回填剥出的年份。
     *
     * 安全阀：
     * - 年份前至少要有 2 个非数字字符，保护《2012》《1917》这类纯年份片名；
     * - 年份必须是 1900~2099 且在末尾，保护「2026央视春晚」「流浪地球2」等非年份结尾片名。
     *
     * @return 规范化片名 to 规范化年份（取不到年份时年份为空串）
     */
    fun splitTitleYear(name: String, yearField: String = ""): Pair<String, String> {
        val trimmed = stripBookTitle(name)
        val existingYear = cleanYear(yearField)

        var normalizedName = trimmed
        var extractedYear = ""
        val match = trailingYearRegex.find(trimmed)
        if (match != null && isPlausibleYear(match.groupValues[1].toIntOrNull() ?: 0)) {
            val prefix = trimmed.substring(0, match.range.first).trim()
            if (prefix.count { !it.isDigit() } >= 2) {
                normalizedName = prefix
                extractedYear = match.groupValues[1]
            }
        }
        return normalizedName to existingYear.ifEmpty { extractedYear }
    }
}
