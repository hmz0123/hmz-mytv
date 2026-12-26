package top.yogiczy.mytv.data.repositories.vod

import java.util.concurrent.ConcurrentHashMap

/**
 * 站点不可用的原因分类
 *
 * 用户侧看到的只是「线路变少」，不知道是站点类缺失还是包下载失败。
 * 这里把第三方/加载器抛出的原因文案归成有限几类，界面按类别统计后一行展示，
 * 具体站点与原因放到「信息键」里按需查看，不打断遥控器焦点链。
 */
internal enum class VodSiteIssueCategory(val title: String) {
    /** jar 包内没有配置声明的站点类（加固/加密包，或类名与包不匹配） */
    CLASS_MISSING("站点类缺失"),

    /** spider 包下载失败（HTTP 非 2xx、内容为空、超过大小上限、缓存失败等） */
    JAR_DOWNLOAD_FAILED("包下载失败"),

    /** spider 包 md5 与配置声明不一致（包被替换或为加固壳） */
    MD5_MISMATCH("md5 校验失败"),

    /**
     * spider 包 md5 与配置声明不一致，但已忽略校验并**成功加载**（站点仍可用，只算告警）
     * 真实配置里声明的 md5 经常过期，这类站点不应被算进「站点不可用」
     */
    MD5_MISMATCH_IGNORED("md5 不符仍加载"),

    /** python 站点：本应用未内置 Python 运行时 */
    PYTHON_UNSUPPORTED("Python 站点不支持"),

    /** js 站点：当前设备 ABI 没有 quickjs 原生库 */
    QUICKJS_MISSING("缺少 quickjs 原生库"),

    /** 站点 init/调用失败、超时、类型不支持等其它原因 */
    OTHER("其它原因"),
}

/** 一个不可用站点的归类结果 */
internal data class VodSiteIssue(
    val siteName: String,
    val category: VodSiteIssueCategory,
    val reason: String,
)

/**
 * 该类原因是否属于「站点仍可用」的告警（不计入「站点不可用」数量，只作为信息展示）
 */
internal fun VodSiteIssueCategory.isWarningCategory(): Boolean =
    this == VodSiteIssueCategory.MD5_MISMATCH_IGNORED

/**
 * 把站点不可用的原因文案归类（纯函数，可单测）
 *
 * 判定顺序有意义：md5 不符但已加载的「告警」要先于 md5 失败判定，
 * 其余「确定性原因」也优先，避免被宽泛的「包加载失败」吃掉。
 */
internal fun classifyVodSiteIssue(reason: String): VodSiteIssueCategory {
    val text = reason.lowercase()
    return when {
        // md5 不符但已忽略校验继续加载：与「md5 校验失败=不可用」是两回事，必须先判定
        "md5 不符" in text || "md5 不匹配" in text -> VodSiteIssueCategory.MD5_MISMATCH_IGNORED

        "md5" in text -> VodSiteIssueCategory.MD5_MISMATCH

        "没有站点类" in text ||
                "未找到站点类" in text ||
                "类缺失" in text ||
                "缺少类" in text ||
                "classnotfound" in text ||
                "noclassdeffound" in text -> VodSiteIssueCategory.CLASS_MISSING

        "quickjs" in text || "native 库" in text -> VodSiteIssueCategory.QUICKJS_MISSING

        "python" in text -> VodSiteIssueCategory.PYTHON_UNSUPPORTED

        "下载 spider 包失败" in text ||
                "包加载失败" in text ||
                "包地址无效" in text ||
                "包内容为空" in text ||
                "大小上限" in text ||
                "缓存失败" in text ||
                "http " in text -> VodSiteIssueCategory.JAR_DOWNLOAD_FAILED

        else -> VodSiteIssueCategory.OTHER
    }
}

/**
 * 站点不可用汇总：数量 + 按原因统计 + 明细
 *
 * 界面只展示 [summaryLine]（一行、不抢焦点），用户按「信息键」时再看 [detailText]。
 */
internal data class VodSiteUnavailableSummary(val issues: List<VodSiteIssue>) {
    val total: Int get() = issues.size

    /** 结果区一行提示，例如「3 个站点不可用（站点类缺失 2、md5 校验失败 1）· 按信息键查看」 */
    fun summaryLine(): String {
        if (issues.isEmpty()) return ""

        // 告警类原因（如 md5 不符但仍加载成功）单独统计，不能算进「站点不可用」数量，避免误导
        val unavailableIssues = issues.filterNot { it.category.isWarningCategory() }
        val warningCount = issues.size - unavailableIssues.size

        val parts = mutableListOf<String>()
        if (unavailableIssues.isNotEmpty()) {
            val categoryText = unavailableIssues.groupingBy { it.category }.eachCount()
                .entries.sortedByDescending { it.value }
                .joinToString("、") { "${it.key.title} ${it.value}" }
            parts += "${unavailableIssues.size} 个站点不可用（$categoryText）"
        }
        if (warningCount > 0) {
            parts += "$warningCount 个站点 md5 不符已忽略校验（仍可用）"
        }

        return parts.joinToString(" · ") + " · 按确定键查看明细（信息键亦可）"
    }

    /** 明细（信息键 / 提示条展示），最多列出 [maxDetail] 个站点，避免文字过长 */
    fun detailText(maxDetail: Int = 6): String {
        if (issues.isEmpty()) return ""
        val detail = issues.take(maxDetail).joinToString("；") { issue ->
            "${issue.siteName}（${issue.category.title}：${issue.reason}）"
        }
        val rest = issues.size - maxDetail
        return "站点不可用 $total 个：$detail" + if (rest > 0) "…另 $rest 个" else ""
    }
}

/**
 * 站点级不可用提示收集器
 *
 * 部分站点（如 TVBox type=0 的 XML 规则站点）在**搜索时**才能确定本应用无法处理，
 * 此时不能静默返回空结果，否则用户只看到「没搜到」而不知道原因。
 * 这里把原因暂存起来，由搜索结束后统一取走展示，与 spider 站点不可用提示一致。
 */
internal object VodSiteTips {
    /** 最多保留的提示条数，避免一次搜索写入几十条把提示文字撑爆 */
    private const val MAX_ENTRIES = 20

    /** 站点名 → 原因（同一站点重复失败只保留最后一次原因） */
    private val tipMap = ConcurrentHashMap<String, String>()

    /**
     * 记录一条站点不可用原因（只影响提示文案，不影响搜索结果）
     */
    fun report(siteName: String, reason: String) {
        val name = siteName.ifBlank { "未命名站点" }
        if (tipMap.size >= MAX_ENTRIES && !tipMap.containsKey(name)) return
        tipMap[name] = reason.take(80)
    }

    /**
     * 取走并清空提示明细（带原因分类），没有内容时返回空列表
     */
    fun consumeIssues(): List<VodSiteIssue> {
        if (tipMap.isEmpty()) return emptyList()

        val issues = tipMap.map { (name, reason) ->
            VodSiteIssue(
                siteName = name,
                category = classifyVodSiteIssue(reason),
                reason = reason,
            )
        }
        tipMap.clear()
        return issues
    }

    /**
     * 取走并清空提示，没有内容时返回 null（搜索页提示条用的纯文本口径）
     */
    fun consume(): String? {
        val issues = consumeIssues()
        if (issues.isEmpty()) return null

        val names = issues.take(2).joinToString("；") { "${it.siteName}（${it.reason}）" }
        return "站点不支持 ${issues.size} 个：$names" + if (issues.size > 2) "…" else ""
    }
}
