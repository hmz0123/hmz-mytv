package top.yogiczy.mytv.data.repositories.vod

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateListOf
import top.yogiczy.mytv.ui.utils.SP

/**
 * 待确认的「点播源内含直播源」提示
 *
 * 用户在源库里维护 TVBox 配置时，一份点播配置通常已经把直播源（lives 字段）配好了，
 * 这里把它当作「要不要顺手把直播源也配好」的一次性询问。
 */
@Immutable
data class VodLiveSourceHint(
    /** 触发提示的点播源地址 */
    val sourceUrl: String = "",

    /** 配置内声明的第一个直播源地址（提示展示与切换当前源都用它） */
    val liveUrl: String = "",

    /** 该配置声明的直播源总数（大于 1 时界面说明会全部加入历史） */
    val liveCount: Int = 1,

    /** 该配置声明的完整直播源地址列表（确认后全部加入历史直播源，形成多线路灾备） */
    val liveUrlList: List<String> = emptyList(),
) {
    /** 已应答标记键：同一个点播源的同一个直播地址只询问一次 */
    val handledKey: String get() = "$sourceUrl|$liveUrl"
}

/**
 * 点播源与直播源的联动（lives 字段）
 *
 * 职责只有两件事：
 * 1. 把点播源配置里声明的直播源地址持久化到该点播源上（[VodSourceRepository.updateLiveUrlList]）；
 * 2. 需要用户确认时排一次轻量提示（[currentHint]），确认后加入直播源历史并切换为当前直播源，
 *    拒绝后记住「已忽略」，同一个源不再重复询问。
 *
 * 提示队列用 Compose 快照列表承载：界面直接读 [currentHint] 即可感知新增/应答，
 * 数据侧（[VodRepository]）在后台线程写入也是安全的（快照状态本身线程安全）。
 */
object VodLiveSourceLinker {
    /** 待用户确认的提示队列（一次只展示队首） */
    private val pendingList = mutableStateListOf<VodLiveSourceHint>()

    /** 当前要展示的提示；没有待确认项时为 null（界面据此决定是否显示弹窗） */
    val currentHint: VodLiveSourceHint?
        get() = pendingList.firstOrNull()

    /**
     * 点播源加载成功后调用
     *
     * 只在「设置页添加/加载点播源」这类用户主动流程里调用（聚合搜索路径不调用），
     * 避免用户只是想搜片就被弹窗打断。
     */
    fun onVodSourceLoaded(sourceUrl: String, liveUrlList: List<String>) {
        if (liveUrlList.isEmpty()) return

        // 1. 提取结果落到点播源上：即使用户拒绝，下次也能从点播源记录里看到这条直播地址
        runCatching { VodSourceRepository.updateLiveUrlList(sourceUrl, liveUrlList) }

        // 2. 是否还需要询问用户
        val hint = VodLiveSourceHint(
            sourceUrl = sourceUrl,
            liveUrl = liveUrlList.first(),
            liveCount = liveUrlList.size,
            liveUrlList = liveUrlList,
        )
        // 已经是当前直播源：没有可问的
        if (SP.iptvSourceUrl == hint.liveUrl) return
        // 已经答过（添加或忽略）：不再打扰
        if (SP.vodLiveSourceHintHandledList.contains(hint.handledKey)) return
        // 已经在队列里等着：不重复入队
        if (pendingList.any { it.handledKey == hint.handledKey }) return

        pendingList.add(hint)
    }

    /**
     * 用户确认：把该配置声明的全部直播源加入历史列表（多线路灾备），
     * 并切换为第一个作为当前直播源。历史列表走 SP 的原子更新方法，
     * 避免与批量导入/扫码推送并发时丢源。
     */
    fun accept(hint: VodLiveSourceHint) {
        val urls = hint.liveUrlList.ifEmpty { listOf(hint.liveUrl) }
        SP.updateIptvSourceUrlHistoryList { it + urls }
        SP.iptvSourceUrl = hint.liveUrl
        markHandled(hint)
    }

    /** 用户拒绝（含返回键关闭）：只记住已忽略，不再对这个源重复询问 */
    fun reject(hint: VodLiveSourceHint) = markHandled(hint)

    /** 记下已应答 + 出队 */
    private fun markHandled(hint: VodLiveSourceHint) {
        SP.updateVodLiveSourceHintHandledList { it + hint.handledKey }
        pendingList.removeAll { it.handledKey == hint.handledKey }
    }
}
