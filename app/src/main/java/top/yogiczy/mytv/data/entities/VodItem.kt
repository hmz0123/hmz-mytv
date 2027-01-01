package top.yogiczy.mytv.data.entities

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * 点播条目
 * 聚合搜索的归并结果与详情页卡片都复用该结构
 */
@Immutable
data class VodItem(
    /** 片名 */
    val name: String = "",

    /** 上映年份 */
    val year: String = "",

    /** 海报地址 */
    val poster: String = "",

    /** 备注（更新状态/集数等） */
    val remarks: String = "",

    /** 简介 */
    val description: String = "",

    /** 评分展示串（如 "9.4"，无有效评分为空串）：来自采集站 vod_douban_score / vod_score */
    val rating: String = "",

    /** 来源接口地址 */
    val apiUrl: String = "",

    /** 来源接口名称（聚合搜索时区分线路来源） */
    val apiName: String = "",

    /** 源内片单 id（请求详情/播放列表需要） */
    val vodId: String = "",

    /** 直接播放地址（m3u 类源使用，JSON 类源为空） */
    val playUrl: String = "",

    /** 来源接口格式（详情/分集按格式分流：苹果CMS JSON/XML、spider、m3u） */
    val sourceType: VodSourceType = VodSourceType.UNKNOWN,

    /** TVBox spider 站点类名（第三方 jar 站点解析详情/播放地址需要） */
    val spiderClass: String = "",

    /** TVBox spider 站点 ext 透传参数 */
    val ext: String = "",

    /**
     * 该条目所属站点是否网盘站（解析阶段已判定）
     * 网盘站播放需要网盘 App 授权，起播前必须拦下，不能当成「线路坏了」
     */
    val pan: VodPanInfo = VodPanInfo.NONE,
)

/**
 * 聚合搜索归并后的影片卡片
 * 一部影片可合并多个点播源的条目，lines 即这张卡片下所有可用线路
 */
@Immutable
data class VodAggregatedItem(
    /** 片名（取首个来源的原始片名） */
    val name: String = "",

    /** 上映年份 */
    val year: String = "",

    /** 海报地址 */
    val poster: String = "",

    /** 备注（更新状态/集数等） */
    val remarks: String = "",

    /** 简介 */
    val description: String = "",

    /** 评分展示串（如 "9.4"，无有效评分为空串）：取自主条目或组内首个有效评分线路 */
    val rating: String = "",

    /** 所有可用线路（每条线路对应一个点播源接口的条目） */
    val lines: List<VodItem> = emptyList(),

    /**
     * 归并稳定 key（清洗片名 + 锚点年份），由 VodMerger 写入
     * 流式回填年份时该 key 不变，界面用它做懒列表 key 避免焦点跳动
     */
    val mergeKey: String = "",

    /** 内容类型提示（"电影" / "剧集" / ""）：由组内形态信号推断，用于详情页定位与海报辨识 */
    val contentType: String = "",

    /** 组内已知最大集数（0 表示无集数信号） */
    val maxEpisodeCount: Int = 0,

    /** 集数/形态原文提示（如「全50集」「更新至12集」「正片」），供辨识副标题展示 */
    val episodeHint: String = "",
) {
    /** 线路数量 */
    val lineCount: Int get() = lines.size

    /** 懒列表稳定 key：兼容未走归并的数据 */
    val stableKey: String get() = mergeKey.ifBlank { "$name|$year" }
}

/**
 * 点播分集
 * name 为「第01集」「正片」这类展示名，url 为该集实际播放地址
 */
@Immutable
data class VodEpisode(
    val name: String = "",
    val url: String = "",
)

/**
 * 点播线路：一条线路（一个来源/一个播放组）及其分集列表
 * 线路之间互为备份，分集顺序即播放顺序
 */
@Immutable
data class VodPlayLine(
    val name: String = "",
    val episodes: List<VodEpisode> = emptyList(),

    /**
     * 来源条目的年份（4 位数字，取不到为空）
     * 详情页按目标年份优先排序线路时用，避免同名异年剧集线路抢先起播
     */
    val year: String = "",

    /**
     * 该线路所属站点是否网盘站
     * 详情页据此在起播前拦下，并把网盘信息带到播放请求里
     */
    val pan: VodPanInfo = VodPanInfo.NONE,
)

/**
 * 点播详情（分集列表）
 * 苹果CMS 的 vod_play_url 与 spider 的 detailContent 都会归一到该结构
 */
@Immutable
data class VodDetail(
    val item: VodItem = VodItem(),
    val lines: List<VodPlayLine> = emptyList(),
)

/**
 * 点播播放请求
 * 由详情页/搜索页发起，交给直播界面复用的同一个播放器起播；
 * 携带分集列表用于播放中切集，携带 vodKey 用于断点续播归并。
 */
@Immutable
data class VodPlaybackRequest(
    /** 影片唯一 key（清洗后片名 + 年份），断点续播按此归并 */
    val vodKey: String = "",

    /** 影片名（提示文案用） */
    val title: String = "",

    /** 线路名称（提示文案用） */
    val lineName: String = "",

    /** 当前播放地址 */
    val playUrl: String = "",

    /** 当前线路的分集列表（为空表示只有单集） */
    val episodes: List<VodEpisode> = emptyList(),

    /**
     * 同一影片的其它候选线路（按详情页给出的顺序，已尝试失败的线路会被移除）
     * 仅用于点播播放失败时自动换下一条线路，不参与直播侧的健康分与切源逻辑
     */
    val lines: List<VodPlayLine> = emptyList(),

    /** 当前集下标（越界时按 0 处理） */
    val episodeIndex: Int = 0,

    /** 起播位置（毫秒，0 表示从头播放；断点续播时由详情页传入） */
    val startPositionMs: Long = 0L,

    /**
     * 当前线路所属站点的网盘识别结果
     * 非空网盘站点在起播前被拦下：不尝试播放、不计入自动换线的失败次数，
     * 改为展示「需在网盘 App 内登录授权」的说明面板
     */
    val pan: VodPanInfo = VodPanInfo.NONE,

    /**
     * 是否来自「观看历史直达续播」
     * 历史里只留了上次那一条线路：全部线路失败时不展示失败面板，
     * 直接回退详情页重新聚合搜索（由上层消费该标记）
     */
    val fromHistoryDirect: Boolean = false,

    /**
     * 收藏载体：播放请求对应的完整影片条目（片名/年份/海报/简介/形态）
     * 播放器暂停栏与选集面板据此写入同一份「我的收藏」，避免从 vodKey 反推字段
     */
    val favoriteItem: VodPosterItem? = null,
) {
    /** 当前集（无分集时返回一个占位集，保证播放与进度记录有稳定的名字） */
    val currentEpisode: VodEpisode
        get() = episodes.getOrNull(episodeIndex)
            ?: episodes.firstOrNull()
            ?: VodEpisode(name = "正片", url = playUrl)

    /** 是否是分集播放（超过 1 集才提供上下键切集） */
    val hasMultipleEpisode: Boolean get() = episodes.size > 1
}

/**
 * 点播播放进度（断点续播）
 * 按「影片 key + 集 key」归并：换线路后同一集仍然能续播
 */
@Immutable
@Serializable
data class VodPlaybackProgress(
    /** 影片唯一 key */
    val vodKey: String = "",

    /** 集唯一 key（见 [episodeKeyOf]） */
    val episodeKey: String = "",

    /** 影片名 */
    val title: String = "",

    /** 集名 */
    val episodeName: String = "",

    /** 上次播放位置（毫秒） */
    val positionMs: Long = 0L,

    /** 总时长（毫秒，未知时为 0） */
    val durationMs: Long = 0L,

    /** 更新时间（毫秒时间戳） */
    val updatedAt: Long = 0L,

    /**
     * 上次播放所在线路名（可空：旧 JSON 没有该字段，缺失时按「未知线路」处理）
     * 观看历史据此直达续播，并在原线路失效时沿用自动换线
     */
    val lineName: String? = null,

    /**
     * 上次播放的直链地址（可空：旧 JSON 没有该字段）
     * 观看历史点击时若有有效地址则直接秒开续播，省掉详情页的聚合搜索等待
     */
    val playUrl: String? = null,

    /** 上次播放的集下标（可空：旧 JSON 没有该字段） */
    val episodeIndex: Int? = null,
) {
    /**
     * 进度是否值得续播：位置太靠前（刚打开就退出）或已接近结尾都视为「不用续播」
     */
    fun isResumable(minPositionMs: Long, tailMarginMs: Long): Boolean {
        if (positionMs < minPositionMs) return false
        if (durationMs > 0 && durationMs - positionMs < tailMarginMs) return false
        return true
    }

    companion object {
        /**
         * 计算集唯一 key：优先取集名里的数字（第01集 / 第1集 都归一为 "1"），
         * 取不到时回退到下标，保证电影（正片）与不同线路的同名集都能对齐
         */
        fun episodeKeyOf(episodeName: String, episodeIndex: Int): String {
            // 去掉前导 0，避免同一集在不同站点写成「第01集」「第1集」时识别成两集
            val digits = episodeName.filter { it.isDigit() }.trimStart('0')
            return digits.ifBlank { (episodeIndex + 1).toString() }
        }
    }
}
