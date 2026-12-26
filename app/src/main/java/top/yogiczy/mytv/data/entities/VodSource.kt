package top.yogiczy.mytv.data.entities

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * 点播源格式
 */
@Serializable
enum class VodSourceType(val title: String) {
    /** 苹果CMS（maccms v10）JSON 接口 */
    MACCMS("苹果CMS JSON"),

    /** 苹果CMS（maccms v10）XML 接口 */
    MACCMS_XML("苹果CMS XML"),

    /** TVBox 单仓 JSON 配置（配置内的多个 JSON 站点接口） */
    TVBOX("TVBox单仓"),

    /** TVBox 多仓配置（配置内是仓库列表，需要递归展开成多个单仓配置） */
    TVBOX_MULTI("TVBox多仓"),

    /** TVBox type=3 第三方 spider（jar/dex），实验性支持，需在设置中显式开启 */
    TVBOX_SPIDER("TVBox Spider(实验)"),

    /** TVBox type=0 XML 接口站点（苹果CMS XML 为主，需 XML 规则引擎的站点暂不支持） */
    TVBOX_XML("TVBox XML接口"),

    /** m3u/m3u8 播放列表 */
    M3U("M3U列表"),

    /** 未知（还未成功解析过该源） */
    UNKNOWN("未知"),
}

/**
 * 点播源
 * 仅保存最小信息，聚合搜索时按 url 复用仓库层重新获取接口列表
 */
@Immutable
@Serializable
data class VodSource(
    /** 点播源地址 */
    val url: String = "",

    /** 点播源名称（为空时展示地址） */
    val name: String = "",

    /** 点播源格式（成功解析后回写，未加载过时为 UNKNOWN） */
    val type: VodSourceType = VodSourceType.UNKNOWN,

    /**
     * 该源里识别出的网盘站点（网盘名去重，如「百度网盘」「夸克网盘」）
     * 解析成功时回写，供「点播源管理」列表直接显示「网盘」标记，不需要每次进入设置页都重新联网识别
     */
    val panProviderList: List<String> = emptyList(),

    /**
     * 是否已完成网盘站识别
     * 老数据（该字段为 false）在下次进入点播源管理时会补做一次识别，之后不再重复
     */
    val panDetected: Boolean = false,

    /**
     * 该配置内声明的直播源地址（TVBox 的 lives 字段，已补成绝对地址）
     * 解析成功时回写：点播源顺带把直播源配好，不用用户再手动填一次直播地址
     */
    val liveUrlList: List<String> = emptyList(),
) {
    /** 界面展示名称 */
    val displayName: String get() = name.ifBlank { url }

    /** 是否包含网盘站点（网盘站点需网盘 App 授权，本应用不支持直接播放） */
    val hasPanSite: Boolean get() = panProviderList.isNotEmpty()
}

/**
 * 点播接口
 * 一个点播源可解析出多个接口（如 TVBox 配置里的多个站点），聚合搜索时逐个并发请求
 */
@Immutable
data class VodApi(
    /** 所属点播源地址 */
    val sourceUrl: String = "",

    /** 接口名称 */
    val name: String = "",

    /** 接口地址 */
    val url: String = "",

    /** 接口数据格式 */
    val type: VodSourceType = VodSourceType.UNKNOWN,

    /** TVBox type=3 站点类名（如 csp_XBPQ），非 spider 接口为空 */
    val spiderClass: String = "",

    /** TVBox type=3 站点 ext 透传参数，非 spider 接口为空 */
    val ext: String = "",

    /**
     * 生产端实测延迟（毫秒），由 mytv.json 富数据下发；0 表示未下发/未知
     * 用于聚合搜索的初始排序，让低延迟站点优先，避免每次从零测速踩坑
     */
    val latencyMs: Int = 0,

    /**
     * 生产端健康分（数值越大越健康），由 mytv.json 富数据下发；0 表示未知
     */
    val healthScore: Float = 0f,

    /**
     * 生产端记录的连续不可用天数，由 mytv.json 富数据下发；0 表示当前健康
     */
    val unavailableDays: Int = 0,

    /**
     * 网盘站识别结果（解析阶段写入）
     * 非网盘站为 [VodPanInfo.NONE]；网盘站记录具体是哪家网盘，供设置页标记与播放前拦截
     */
    val pan: VodPanInfo = VodPanInfo.NONE,
)

/**
 * 点播源解析结果
 * 除接口列表外，附带一句可直接展示给用户的识别说明（格式、展开的仓库数与接口数）
 */
@Immutable
data class VodParseResult(
    /** 解析出的点播接口列表（按「网盘站点参与搜索」开关过滤后，默认已剔除网盘站点） */
    val apiList: List<VodApi> = emptyList(),

    /** 识别说明，如「多仓配置，展开 4 个仓库配置，共 46 个 JSON 接口」 */
    val detail: String = "",

    /**
     * 因「网盘站点默认不参与搜索」被剔除出接口表的网盘站点
     * 仍要保留下来：导入说明与点播源管理需要按它显示「N 个网盘站点默认不参与搜索」
     */
    val excludedPanApiList: List<VodApi> = emptyList(),

    /**
     * 配置内声明的直播源地址（TVBox 的 lives 字段）
     * 解析阶段只提取、不影响接口列表；由调用方决定是否提示用户添加为当前直播源
     */
    val liveUrlList: List<String> = emptyList(),
)

/**
 * 点播源加载结果
 */
@Immutable
data class VodSourceLoadResult(
    /** 识别出的点播源格式 */
    val type: VodSourceType = VodSourceType.UNKNOWN,

    /** 解析出的点播接口列表（默认已剔除网盘站点，只有开关打开时网盘站点才在内） */
    val apiList: List<VodApi> = emptyList(),

    /** 识别说明（单仓/多仓、展开的接口数量、被跳过的站点说明） */
    val detail: String = "",

    /** 被剔除出搜索接口表的网盘站点（默认不参与搜索时用于展示数量与网盘名） */
    val excludedPanApiList: List<VodApi> = emptyList(),

    /** 配置内声明的直播源地址（TVBox 的 lives 字段，已补成绝对地址） */
    val liveUrlList: List<String> = emptyList(),
) {
    /** 该源里的网盘站点数量（含未参与搜索的） */
    val panSiteCount: Int
        get() = apiList.count { it.pan.isPanSite } + excludedPanApiList.count { it.pan.isPanSite }

    /**
     * 该源里识别出的网盘名（去重、保持出现顺序）
     * 如「百度网盘」「未知网盘」，用于设置页「网盘」标记与识别说明
     */
    val panProviderList: List<String>
        get() = (apiList + excludedPanApiList).mapNotNull { it.pan.provider?.title }.distinct()
}
