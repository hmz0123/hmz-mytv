package top.yogiczy.mytv.data.repositories.vod

import androidx.compose.runtime.Immutable
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodPanInfo

/**
 * 网盘站点策略（纯函数，可单测）
 *
 * 这一层只做两件事，把「站点标记」收敛成「有资源优先、再看质量」的判定：
 * 1. **站点级**：网盘站点默认不进搜索接口表（它们播放需要网盘 App 授权，本应用拿不到授权态），
 *    但仍要单独计数，让用户在导入说明/点播源管理里知道「接口数为什么比站点数少」；
 * 2. **线路级**：起播时不再只看站点标签，而是看这条线路最终拿到的地址——
 *    是 http(s) 直链媒体（.m3u8/.mp4/.flv…）就照常播放，即使是网盘站点；
 *    只有分享链接、私有协议或空地址才拦下走网盘说明面板。
 */
object VodPanPolicy {
    /**
     * 可直接交给播放器的媒体后缀
     * 覆盖 Media3 内置的解复用器（HLS/TS/MP4/MKV/FLV…）与常见封装；判断时忽略 query 与锚点
     */
    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        "m3u8", "m3u", "mp4", "mkv", "flv", "ts", "mov", "avi", "wmv", "webm",
        "mpd", "m4v", "f4v", "rmvb", "rm", "3gp", "mpg", "mpeg", "ogv", "m2ts",
    )

    /**
     * 已知网盘分享链接的域名特征
     * 这类地址指向「网盘里的文件页面」而不是媒体本身，交给 Media3 只会抛
     * UnrecognizedInputFormatException，因此必须走拦截面板
     */
    private val PAN_SHARE_HOST_KEYWORDS = listOf(
        "pan.baidu.com", "yun.baidu.com", "eyun.baidu.com",
        "pan.quark.cn", "drive.uc.cn", "fast.uc.cn",
        "aliyundrive.com", "alipan.com",
        "cloud.189.cn", "h5.cloud.189.cn",
        "pan.xunlei.com", "mypikpak.com",
        "115.com", "115cdn.com", "anxia.com",
        "weiyun.com", "123pan.com", "123684.com", "lanzou",
    )

    /** ==================== 站点级：搜索接口表过滤 ==================== */

    /** 单个接口是否参与聚合搜索（开关打开时网盘站点也参与） */
    fun isSearchable(pan: VodPanInfo, includePanSites: Boolean): Boolean =
        includePanSites || !pan.isPanSite

    /**
     * 把接口列表拆成「参与搜索」与「被剔除的网盘站点」两部分
     * 去重口径由调用方在此之前完成（保持既有 `dedupKey` 实现不变）
     */
    fun splitForSearch(apiList: List<VodApi>, includePanSites: Boolean): VodSearchApiSplit {
        if (includePanSites) return VodSearchApiSplit(searchable = apiList, excludedPan = emptyList())

        val searchable = mutableListOf<VodApi>()
        val excludedPan = mutableListOf<VodApi>()
        apiList.forEach { api ->
            if (api.pan.isPanSite) excludedPan.add(api) else searchable.add(api)
        }
        return VodSearchApiSplit(searchable = searchable, excludedPan = excludedPan)
    }

    /** 只要参与搜索的接口（保持原顺序） */
    fun filterSearchApiList(apiList: List<VodApi>, includePanSites: Boolean): List<VodApi> =
        splitForSearch(apiList, includePanSites).searchable

    /**
     * 网盘站点数量说明：拼在导入说明/识别说明的末尾
     * @return 空串表示没有网盘站点，调用方不需要拼接
     */
    fun panSearchTip(panSiteCount: Int, includePanSites: Boolean): String = when {
        panSiteCount <= 0 -> ""
        includePanSites -> "，$panSiteCount 个网盘站点已参与搜索（播放仍需对应网盘 App 授权）"
        else -> "，$panSiteCount 个网盘站点默认不参与搜索（可在设置中开启）"
    }

    /** ==================== 线路级：起播前是否拦截 ==================== */

    /**
     * 是否为 http(s) 地址
     * 网盘 App 的私有协议（`pikpak://`、`magnet:`、`thunder://` 等）一律不算
     */
    fun isHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
    }

    /** 是否为 http(s) 直链媒体地址（忽略 query 与锚点，按后缀判定） */
    fun isDirectMediaUrl(url: String): Boolean {
        if (!isHttpUrl(url)) return false

        val path = url.trim()
            .substringBefore('#')
            .substringBefore('?')
            .trimEnd('/')
            .lowercase()
        val extension = path.substringAfterLast('.', "")
        return extension in DIRECT_MEDIA_EXTENSIONS
    }

    /** 是否为已知网盘分享链接（网盘文件页面，而不是媒体直链） */
    fun isPanShareUrl(url: String): Boolean {
        val normalized = url.trim().lowercase()
        if (normalized.isBlank()) return false
        return PAN_SHARE_HOST_KEYWORDS.any { normalized.contains(it) }
    }

    /**
     * 线路级判定：这条线路是否需要先取得网盘授权（即是否必须拦截）
     *
     * 规则（「有资源优先、再看质量」）：
     * 1. 非网盘站点：不拦截（保持原行为，网站本身能不能播交给播放器的失败换线逻辑）；
     * 2. 网盘站点 + 地址为空：拦截（没有地址可播，面板里说明需要授权）；
     * 3. 网盘站点 + 非 http(s)：拦截（私有协议/磁力等只能由网盘 App 处理）；
     * 4. 网盘站点 + 已知网盘分享链接：拦截；
     * 5. 其余 http(s) 地址（.m3u8/.mp4/.flv… 或无后缀直链）：照常播放。
     */
    fun needsPanAuthorization(pan: VodPanInfo, playUrl: String): Boolean {
        if (!pan.isPanSite) return false

        val url = playUrl.trim()
        if (url.isBlank()) return true
        // 直链媒体（.m3u8/.mp4/.flv…）：即使是网盘站点也照常播放
        if (isDirectMediaUrl(url)) return false
        // 已知网盘分享链接：必须在网盘 App 里授权后才能取到真实直链
        if (isPanShareUrl(url)) return true
        // 私有协议（pikpak://、magnet:、thunder:// 等）只能由网盘 App 处理；
        // 其余 http(s) 地址（无后缀的流媒体网关）交给播放器自行尝试
        return !isHttpUrl(url)
    }

    /**
     * 单集地址能否在这条线路上直接播放（供自动换线挑选候选线路/候选集使用）
     * 空白地址视为不可播，避免换到「只有集名没有地址」的占位线路
     */
    fun isPlayableEpisode(pan: VodPanInfo, playUrl: String): Boolean =
        playUrl.isNotBlank() && !needsPanAuthorization(pan, playUrl)
}

/**
 * 搜索接口拆分结果
 * @param searchable 实际参与聚合搜索的接口
 * @param excludedPan 因「网盘站点默认不参与搜索」被剔除的接口（仍用于数量与网盘名展示）
 */
@Immutable
data class VodSearchApiSplit(
    val searchable: List<VodApi> = emptyList(),
    val excludedPan: List<VodApi> = emptyList(),
)

/**
 * 「网盘站点参与搜索」开关状态（纯数据，可单测）
 *
 * 默认关闭：网盘站点会占掉有限的搜索名额（40 个接口/10 秒），而其分享链接在本应用里必然播不了；
 * 用户确实想检索 4K 网盘资源时再手动打开，打开后搜索结果会带「网盘」角标，
 * 确认键仍会弹出网盘说明面板（不静默跳过）。
 */
@Immutable
data class VodPanSearchSwitch(
    val enabled: Boolean = DEFAULT_ENABLED,
) {
    /** 切换后的状态（开关只有两种取值，切换即取反） */
    fun toggled(): VodPanSearchSwitch = copy(enabled = !enabled)

    companion object {
        /** 默认值：网盘站点不参与聚合搜索 */
        const val DEFAULT_ENABLED = false

        val DEFAULT = VodPanSearchSwitch()
    }
}
