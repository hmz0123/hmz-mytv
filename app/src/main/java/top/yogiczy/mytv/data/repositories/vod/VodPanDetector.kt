package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodPanInfo
import top.yogiczy.mytv.data.entities.VodPanProvider

/**
 * 网盘站点识别（纯函数，可单测）
 *
 * 背景：TVBox 生态里有一批「网盘站」——站点本身只是一个网盘客户端 spider（csp_Bdys / csp_AList /
 * csp_PanSearch …），搜索走网盘分享索引，播放必须先在该网盘 App 内登录授权、由 spider 换取真实直链。
 * 本应用没有网盘授权态，这类站点起播必然失败（Media3 报 UnrecognizedInputFormatException），
 * 用户只会看到一个技术味很重的「播放失败」，还会被自动换线当成「坏线路」反复重试。
 *
 * 因此在**站点解析阶段**就判定出网盘站，并把「哪家网盘」一起记下来，供两处使用：
 * 1. 设置 → 点播 → 点播源管理：显示「网盘」标记；
 * 2. 播放链路：起播前直接拦截，弹说明面板（不尝试播放、不计入自动换线的失败次数）。
 *
 * 判定优先级（强 → 弱），命中即返回，保证「能说出具体是哪家网盘」：
 * 1. 站点类名 / js 脚本名（spiderClass）——最可靠，如 csp_Bdys → 百度网盘；
 * 2. 站点 ext 配置——多数网盘 spider 用 ext 下发网盘类型与 cookie；
 * 3. 站点接口地址——地址是机器标识，里面的品牌词可直接作为证据；
 * 4. 站点展示名——最弱的信号，规则收紧（见下），否则会把普通采集站判成网盘站。
 *
 * 站点展示名的两条收紧规则（真实配置踩过的误判）：
 * - 先剥掉延迟/测速括号（`(115ms)`、`(2.3s)`、`（86毫秒）`），「⚡金鹰资源站(115ms)」里的 115 不是 115 网盘；
 * - 泛称（采集/资源/影视/在线/分享/网盘）不作为证据，品牌词必须与「盘」语义词共现，
 *   「⚡🎏百度┃采集」只是品牌词 + 泛称的组合，实际是普通采集站。
 */
object VodPanDetector {
    /**
     * 品牌关键字规则（顺序有意义，先匹配更具体的品牌词）
     * 说明：这里只放「足够独特」的词，单个英文缩写（ali / uc）走词边界匹配，避免 alist→阿里 这类误判；
     * 纯数字品牌（115 / 189）走整词匹配，避免命中 `115ms`、`5115`、`1150` 这类子串
     */
    private val BRAND_KEYWORDS: List<Pair<VodPanProvider, List<String>>> = listOf(
        VodPanProvider.QUARK to listOf("quark", "夸克"),
        VodPanProvider.BAIDU to listOf("bdys", "bdyun", "bdy", "baidu", "百度"),
        VodPanProvider.ALI to listOf("aliyundrive", "alipan", "aliyun", "阿里"),
        VodPanProvider.TIANYI to listOf("tianyi", "天翼", "189cloud", "cloud189", "cloud.189", "189"),
        VodPanProvider.PAN115 to listOf("115"),
        VodPanProvider.XUNLEI to listOf("xunlei", "迅雷", "thunder"),
        VodPanProvider.UC to listOf("ucpan", "ucyun", "ucshare", "uc网盘", "uc盘"),
    )

    /**
     * 网盘通用特征（中文）：命中即判定为「网盘站但品牌未知」
     * 「玩偶」是用户实测的网盘站名（玩偶哥哥），作为弱信号收录
     * 只用于机器标识与站点地址（ext / 类名 / 地址里写「网盘」基本就是网盘站）
     */
    private val GENERIC_CJK_KEYWORDS = listOf("网盘", "云盘", "盘搜", "盘分享", "玩偶")

    /**
     * 站点展示名里能独立成立的中文特征
     * 「采集 / 资源 / 影视 / 在线 / 分享 / 网盘」这类泛称是普通采集站的常用词，单独出现不算网盘证据；
     * 这里只留明确指向网盘的词
     */
    private val GENERIC_SITE_NAME_KEYWORDS = listOf("盘搜", "盘分享", "云盘", "玩偶")

    /**
     * 网盘通用特征（英文）：只在「机器标识」里匹配（类名 / js 脚本名 / ext 配置），
     * 站点展示名与地址不参与，避免片名/域名被误伤。
     * 这里只收「明确指向网盘」的词根，不做 pan 宽泛子串匹配：csp_Panda 这类正常站点不能判成网盘站。
     */
    private val GENERIC_IDENTIFIER_KEYWORDS = listOf(
        "pansearch", "panso", "panshare", "panweb", "pandownload",
        "netdisk", "clouddrive",
    )

    /**
     * 站点名里的延迟/测速括号，如 `(115ms)`、`(2.3s)`、`（86毫秒）`
     * 括号内必须带时间单位才算，避免把 `(115网盘)` 这类真实信息剥掉
     */
    private val LATENCY_SEGMENT_REGEX =
        Regex("""[(（][^()（）]*\d+(?:\.\d+)?\s*(?:ms|毫秒|秒|s)[^()（）]*[)）]""")

    /**
     * 文本来源的强弱：机器标识最可靠，站点地址次之，站点展示名最弱
     * 匹配强度由它决定，判定规则本身仍是纯函数
     */
    private enum class TextSignal { IDENTIFIER, ADDRESS, SITE_NAME }

    /**
     * 识别一个站点是不是网盘站
     *
     * @param siteName 站点展示名（如「玩偶哥哥」），弱信号
     * @param spiderClass TVBox 站点类名（如 csp_Bdys）或 js 脚本地址
     * @param ext 站点 ext 透传配置（网盘 spider 通常在这里下发网盘类型/cookie）
     * @param apiUrl 站点接口地址（http 接口或 js 脚本地址）
     */
    fun detect(
        siteName: String = "",
        spiderClass: String = "",
        ext: String = "",
        apiUrl: String = "",
    ): VodPanInfo {
        // 1. 站点类名 / js 脚本名：最可靠，允许匹配 pan/netdisk 这类英文通用词
        detectByText(spiderClass, "站点类名", TextSignal.IDENTIFIER)?.let { return it }

        // 2. 站点 ext 配置：同样按机器标识处理（JSON 里的 key/value 都是英文标识）
        detectByText(ext, "站点配置", TextSignal.IDENTIFIER)?.let { return it }

        // 3. 站点地址：机器标识，品牌词可直接作为证据，但不做 pan 这类宽泛英文匹配
        detectByText(apiUrl, "站点地址", TextSignal.ADDRESS)?.let { return it }

        // 4. 站点名：弱信号，先剥掉测速括号，泛称不单独作证据
        detectByText(stripLatencyTag(siteName), "站点名称", TextSignal.SITE_NAME)?.let { return it }

        return VodPanInfo.NONE
    }

    /**
     * 单个文本的判定
     * @param signal 该文本的来源强弱，决定品牌词是否需要与「盘」语义词共现、是否允许英文通用词
     */
    private fun detectByText(
        text: String,
        sourceLabel: String,
        signal: TextSignal,
    ): VodPanInfo? {
        val normalized = text.trim().lowercase()
        if (normalized.isBlank()) return null

        matchBrand(normalized, requirePanSemantic = signal == TextSignal.SITE_NAME)?.let { (provider, keyword) ->
            return VodPanInfo(provider = provider, evidence = "$sourceLabel「$keyword」")
        }

        matchGeneric(normalized, signal)?.let { keyword ->
            return VodPanInfo(provider = VodPanProvider.UNKNOWN, evidence = "$sourceLabel「$keyword」")
        }

        return null
    }

    /**
     * 品牌匹配
     * AList 这类聚合服务必须先于「阿里」判定：alist 里挂的可能是任意网盘（含阿里云盘），
     * 直接标成阿里云盘会给出错误的授权指引。
     *
     * @param requirePanSemantic 站点展示名场景：品牌词必须与「盘」语义词共现（「百度┃采集」不算），
     *   类名/ext/地址是机器标识，命中品牌词即可
     */
    private fun matchBrand(text: String, requirePanSemantic: Boolean): Pair<VodPanProvider, String>? {
        // AList 本身就是网盘聚合客户端，名字即证据，不受「语义词共现」限制
        if (text.contains("alist")) return VodPanProvider.UNKNOWN to "AList 网盘聚合"

        // 「盘」覆盖 网盘 / 云盘 / 盘搜 / 网盘分享 等说法
        if (requirePanSemantic && !text.contains("盘")) return null

        BRAND_KEYWORDS.forEach { (provider, keywords) ->
            keywords.firstOrNull { text.containsKeyword(it) }?.let { return provider to it }
        }

        // 单个英文缩写必须按词边界匹配：csp_Ali → 阿里云盘，csp_AList 已被上面的聚合规则拦下
        if (text.hasWord("ali")) return VodPanProvider.ALI to "ali"
        if (text.hasWord("uc")) return VodPanProvider.UC to "uc"

        return null
    }

    /** 通用网盘特征匹配：中文词按来源强弱取不同词表，英文词只认机器标识 */
    private fun matchGeneric(text: String, signal: TextSignal): String? {
        val cjkKeywords = if (signal == TextSignal.SITE_NAME) {
            GENERIC_SITE_NAME_KEYWORDS
        } else {
            GENERIC_CJK_KEYWORDS
        }
        cjkKeywords.firstOrNull { text.contains(it) }?.let { return it }
        if (signal != TextSignal.IDENTIFIER) return null

        GENERIC_IDENTIFIER_KEYWORDS.firstOrNull { text.contains(it) }?.let { return it }
        // 只有「独立的 pan 词」才算网盘（如 csp_Pan），csp_Panda 这类整体词不算
        if (text.hasWord("pan")) return "pan"
        return null
    }

    /**
     * 剥掉站点名里的延迟/测速括号
     * 例：「⚡金鹰资源站(115ms)」→「⚡金鹰资源站 」，括号里的测速结果不能被当成品牌词
     */
    private fun stripLatencyTag(siteName: String): String =
        LATENCY_SEGMENT_REGEX.replace(siteName.trim().lowercase(), " ")

    /** 品牌关键字匹配：纯数字品牌（115 / 189）必须整词，避免命中 115ms / 5115 / 1150 这类子串 */
    private fun String.containsKeyword(keyword: String): Boolean =
        if (keyword.all { it.isDigit() }) hasWord(keyword) else contains(keyword)

    /** 以「词边界」方式匹配英文关键字（前后不能紧挨字母/数字） */
    private fun String.hasWord(word: String): Boolean =
        Regex("(?<![a-z0-9])${Regex.escape(word)}(?![a-z0-9])").containsMatchIn(this)
}
