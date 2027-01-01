package top.yogiczy.mytv.ui.screens.leanback.main.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvGroupIdx
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvIdx
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository
import top.yogiczy.mytv.data.repositories.vod.VodHistoryResumePlanner
import top.yogiczy.mytv.data.repositories.vod.VodLineSwitchPlanner
import top.yogiczy.mytv.data.repositories.vod.VodLineResolutionMemory
import top.yogiczy.mytv.data.repositories.vod.VodLocalRecordRepository
import top.yogiczy.mytv.data.repositories.vod.VodOutroTriggerGuard
import top.yogiczy.mytv.data.repositories.vod.VodPanPolicy
import top.yogiczy.mytv.data.repositories.vod.VodRepository
import top.yogiczy.mytv.data.repositories.vod.VodResolutionBadge
import top.yogiczy.mytv.data.repositories.vod.VodSkipConfig
import top.yogiczy.mytv.data.repositories.vod.VodSkipPolicy
import top.yogiczy.mytv.data.repositories.vod.VodSkipRepository
import top.yogiczy.mytv.data.repositories.vod.VodWidescreenPolicy
import top.yogiczy.mytv.data.repositories.vod.VodWidescreenProbe
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.screens.leanback.video.LeanbackPlayerRegistry
import top.yogiczy.mytv.ui.screens.leanback.video.LeanbackVideoPlayerState
import top.yogiczy.mytv.ui.screens.leanback.video.VideoAspectRatioPolicy
import top.yogiczy.mytv.ui.screens.leanback.video.VideoAspectRatioStore
import top.yogiczy.mytv.ui.screens.leanback.video.rememberLeanbackVideoPlayerState
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Loggable

@Stable
class LeanbackMainContentState(
    private val coroutineScope: CoroutineScope,
    private val videoPlayerState: LeanbackVideoPlayerState,
    iptvGroupList: IptvGroupList,
) : Loggable() {
    /** 直播源分组列表，会在直播源异步加载完成后被更新 */
    private var iptvGroupList = iptvGroupList

    private var _currentIptv by mutableStateOf(Iptv())
    val currentIptv get() = _currentIptv

    private var _currentIptvUrlIdx by mutableIntStateOf(0)
    val currentIptvUrlIdx get() = _currentIptvUrlIdx

    /** 当前线路按下标给出的健康分排序结果（高分在前，低于 40 分自动沉底），供多线路列表展示与自动切源使用 */
    private var _urlOrder by mutableStateOf<List<Int>>(emptyList())
    val urlOrder get() = _urlOrder

    /** 当前频道的线路探活任务，换台时取消，避免请求堆积 */
    private var probeJob: Job? = null

    /** 频道 → 最近一次播放成功的线路（进程内记忆）：换台时优先复用，避免每次都重新试错 */
    private val channelLineMemory = ChannelLineMemory()

    /**
     * 直播是否已停在终态（线路均不可用 / 音视频双轨缺失 / 自动切源超限）
     * 后台刷新拿到新线路池时据此自动拯救；一旦重新就绪即清除
     */
    private var liveTerminalStopped = false

    /** 终态低频自检任务：45 秒后重新评估线路池并重试一次；换台 / 退出点播即取消 */
    private var terminalRetryJob: Job? = null

    /**
     * 进入终态（线路均不可用 / 音视频双轨缺失 / 切源超限）
     *
     * 标记终态并启动一次 45 秒低频自检：期间若后台刷新带来新线路池，会先由热更新拯救；
     * 自检到点仍停在终态则重新评估线路池重试一次，失败会再次进入终态并重新计时，
     * 避免「停播后一直躺平」与「无限重试刷提示」两个极端。
     */
    private fun enterTerminalState() {
        liveTerminalStopped = true
        terminalRetryJob?.cancel()
        terminalRetryJob = coroutineScope.launch {
            delay(Constants.LIVE_TERMINAL_RETRY_INTERVAL_MS)
            if (!liveTerminalStopped || _isVodPlayback) return@launch
            // 后台态不自动重播：避免退到后台后仍在换线起播（幽灵声音）
            if (!LeanbackPlayerRegistry.isForeground) {
                log.i("终态自检：当前处于后台，跳过自动重试")
                return@launch
            }

            log.i("终态自检：重新评估线路池并重试一次")
            resetSwitchGuards()
            changeCurrentIptv(_currentIptv, urlIdx = pickPreferredUrlIdx(_currentIptv), byAuto = true)
        }
    }

    /** 最近一次已处理的故障（线路地址 + 时间）：onError 与 onCutoff 往往连在一起，用于去重 */
    private var lastFaultUrl: String? = null
    private var lastFaultAt = 0L

    /** 自动切源节流：窗口起点与窗口内已切次数 */
    private var autoSwitchWindowStart = 0L
    private var autoSwitchCount = 0

    /** 没有更高分线路时，对当前线路的静默重连次数 */
    private var reconnectWithoutBetterCount = 0

    /** 「有声无画」兜底：已经重建过播放器的线路地址（同一线路只重建一次） */
    private var noVideoFrameRebuiltUrl: String? = null

    /** 「有声无画」兜底：是否已经提示过用户（每个故障周期只提示一次，避免刷屏） */
    private var noVideoFrameNoticeShown = false

    private var _isSettingsVisible by mutableStateOf(false)
    var isSettingsVisible
        get() = _isSettingsVisible
        set(value) {
            _isSettingsVisible = value
        }

    private var _isTempPanelVisible by mutableStateOf(false)
    var isTempPanelVisible
        get() = _isTempPanelVisible
        set(value) {
            _isTempPanelVisible = value
        }

    private var _isQuickPanelVisible by mutableStateOf(false)
    var isQuickPanelVisible
        get() = _isQuickPanelVisible
        set(value) {
            _isQuickPanelVisible = value
        }

    /** 全部频道列表（屏幕左侧，分组 + 频道名）是否可见 */
    private var _isChannelListVisible by mutableStateOf(false)
    var isChannelListVisible
        get() = _isChannelListVisible
        set(value) {
            _isChannelListVisible = value
            // 关闭列表时同步清除分组展开态，下次呼出回到分组级
            if (!value) channelListExpandedGroupIdx = null
        }

    /** 全部频道列表中当前展开的分组下标；null 表示处于分组级（未展开） */
    var channelListExpandedGroupIdx by mutableStateOf<Int?>(null)

    /**
     * 全部频道列表当前焦点行 key（"g_分组下标" / "c_分组下标_频道下标"）
     * 与列表高亮共用同一个真源，保证返回落位与上下键移动时高亮始终跟随焦点
     */
    var channelListFocusedRowKey by mutableStateOf<String?>(null)

    /** 当前播放频道所属分组下标（无匹配时回落到首个分组） */
    fun currentIptvGroupIdx(): Int =
        maxOf(0, LiveChannelLocator.groupIndexOfChannel(iptvGroupList, _currentIptv))

    /**
     * 当前播放频道在整份列表里的序号（0 起，无匹配时回落 0）
     * 供界面展示频道号；列表刷新后按频道名定位，避免线路池变化导致序号错乱
     */
    fun currentIptvIndex(): Int =
        maxOf(0, LiveChannelLocator.indexOfChannel(iptvGroupList, _currentIptv))

    /** 分组级行 key */
    fun channelListGroupRowKey(groupIdx: Int): String = "g_$groupIdx"

    /**
     * 指定分组内「正在播放频道」的行 key（无匹配时取该组首个频道）
     * 用于直播态首次返回直接定位到当前频道的频道行
     */
    fun channelListPlayingChannelRowKey(groupIdx: Int = currentIptvGroupIdx()): String? {
        val channels = iptvGroupList.getOrNull(groupIdx)?.iptvList ?: return null
        if (channels.isEmpty()) return null
        val idx = LiveChannelLocator.indexInGroup(channels, _currentIptv).takeIf { it >= 0 } ?: 0
        return "c_${groupIdx}_$idx"
    }

    private var _isVodSearchVisible by mutableStateOf(false)
    var isVodSearchVisible
        get() = _isVodSearchVisible
        set(value) {
            _isVodSearchVisible = value
        }

    /** ==================== 点播播放 ==================== */

    /**
     * 当前是否处于点播播放
     * 点播态下：上下键切集、左右键快进快退、确认键播放/暂停，
     * 同时屏蔽直播侧的自动切源/换台/探活逻辑，避免看剧时被打断
     */
    private var _isVodPlayback by mutableStateOf(false)
    val isVodPlayback get() = _isVodPlayback

    /** 当前点播请求（含分集列表与断点续播 key） */
    private var _vodRequest by mutableStateOf(VodPlaybackRequest())
    val vodRequest get() = _vodRequest

    /** 当前点播倍速（1.0 原速），切换后立即生效，退出点播/起播新片时重置 */
    private var _vodPlaybackSpeed by mutableFloatStateOf(1f)
    val vodPlaybackSpeed get() = _vodPlaybackSpeed

    /** 点播选集面板是否可见 */
    private var _isVodPanelVisible by mutableStateOf(false)
    var isVodPanelVisible
        get() = _isVodPanelVisible
        set(value) {
            _isVodPanelVisible = value
        }

    /** 点播线路是否已「全部失败」（自动换线也救不回来），用于展示失败操作面板 */
    private var _isVodPlaybackFailed by mutableStateOf(false)
    val isVodPlaybackFailed get() = _isVodPlaybackFailed

    /**
     * 「观看历史直达续播」全部线路失败：需要回退详情页重新聚合搜索（由界面层消费后复位）
     * 历史里只留了上次那一条线路，没有备用线路可换，继续停在失败面板没有意义
     */
    private var _vodHistoryFallbackPending by mutableStateOf(false)
    val vodHistoryFallbackPending get() = _vodHistoryFallbackPending

    /** 消费「历史直达续播失败回退详情页」标记（幂等） */
    fun consumeVodHistoryFallback() {
        _vodHistoryFallbackPending = false
    }

    /**
     * 网盘站点拦截：被拦下的播放请求（非空表示需要展示网盘说明面板）
     *
     * 网盘站（百度/夸克/阿里云盘…）的播放地址是网盘文件引用，必须先在该网盘 App 内登录授权，
     * 交给 Media3 只会得到 UnrecognizedInputFormatException。这里在起播前就拦下，
     * 既不算「线路坏了」，也不进入自动换线的失败次数统计。
     */
    private var _vodPanBlockedRequest by mutableStateOf<VodPlaybackRequest?>(null)
    val vodPanBlockedRequest get() = _vodPanBlockedRequest

    /** 网盘拦截面板里可换的下一条「非网盘」线路（没有则面板只保留返回出口） */
    val vodPanAlternativeLine: VodPlayLine? get() = _vodPanBlockedRequest?.let { nextVodLine(it) }

    /** 最近一次已处理的点播故障线路地址与时间：同一次失败可能连续回调多次，用于去重 */
    private var lastVodFaultUrl: String? = null
    private var lastVodFaultAt = 0L

    /** 起播后待执行的续播位置（毫秒，0 表示不续播），就绪后只执行一次 */
    private var pendingVodSeekMs = 0L

    /** 当前点播的片头/片尾跳过配置（按 vodKey 整部剧共享，IO 加载完成后回写） */
    private var _vodSkipConfig by mutableStateOf(VodSkipConfig())
    val vodSkipConfig get() = _vodSkipConfig

    /** 本次起播实际生效的跳过配置：null 表示仍在 IO 读取中（就绪后等读取完成再决定片头跳过） */
    private var activeSkipConfig: VodSkipConfig? = null

    /** 播放器是否已就绪等待执行起播定位（断点续播 / 片头跳过） */
    private var vodReadyForStartSeek = false

    /** 跳过配置异步读取任务：起播/退出时取消，避免旧影片配置回写 */
    private var vodSkipConfigJob: Job? = null

    /** 片尾自动切集防抖器：同一集只触发一次 */
    private val outroTriggerGuard = VodOutroTriggerGuard()

    /** 点播仓库：历史直达续播后台补拉完整分集/线路使用 */
    private val vodRepository = VodRepository()

    /** 历史直达续播的分集/线路回填任务：退出点播/换片时取消 */
    private var vodBackfillJob: Job? = null

    /** 回填后补做片头跳过是否已处理：每次起播/退出复位 */
    private var backfillIntroSkipHandled = false

    /** 长按左右键连续快进的任务（松开即取消），点播态专用 */
    private var vodSeekRepeatJob: Job? = null

    /** 当前连续快进的步长（含方向）：同向长按幂等，反向长按切换方向 */
    private var vodSeekRepeatDeltaMs: Long = 0L

    /** 点播数字跳转：正在输入的分钟数文案（空串表示未在输入），点播态专用 */
    private var _vodSeekInput by mutableStateOf("")
    val vodSeekInput get() = _vodSeekInput

    /** 点播数字跳转：输入超时自动确认的任务，重新输入时重置 */
    private var vodSeekInputJob: Job? = null

    /** 点播快进/快退进度条快照：null 表示隐藏，长按连续快进时随每次跳转刷新 */
    private var _vodSeekBar by mutableStateOf<VodSeekBarState?>(null)
    val vodSeekBar get() = _vodSeekBar

    /** 进度条自动隐藏任务：最后一次跳转后延迟隐藏，期间再次快进会重置计时 */
    private var vodSeekBarHideJob: Job? = null

    /** 点播是否处于「用户按确认键暂停」态：暂停进度条与分辨率角标据此显示 */
    private var _isVodPaused by mutableStateOf(false)
    val isVodPaused get() = _isVodPaused

    /** 暂停进度条快照（标题「已暂停」+ 实时当前时间/总时长）；null 表示隐藏 */
    private var _vodPauseBar by mutableStateOf<VodSeekBarState?>(null)
    val vodPauseBar get() = _vodPauseBar

    /**
     * 暂停时左上角的分辨率角标：按 [LeanbackVideoPlayerState.metadata] 的视频高度归一为
     * 720P / 1080P / 2K / 4K；恢复播放立即隐藏（与暂停进度条同生命周期）
     */
    val vodResolutionBadge: String?
        get() = if (_isVodPlayback && _isVodPaused) {
            VodResolutionBadge.of(videoPlayerState.metadata.videoHeight)
        } else {
            null
        }

    /** 上一次点播进度落库时间：按 [Constants.VOD_PROGRESS_SAVE_INTERVAL] 节流 */
    private var lastVodProgressSaveAt = 0L

    /** 上一次落库的播放位置：暂停时位置不变，避免反复写同一份进度 */
    private var lastSavedVodPositionMs = -1L

    /** ==================== 4:3 窄屏识别与宽屏优选 ==================== */

    /** 宽屏优选探测任务：同一时间只跑一个 */
    private var widescreenProbeJob: Job? = null

    /** 已探测过的备用线路名（不重复试）；上限即「最多自动切 2 条未试线路」 */
    private val widescreenTriedLineNames = mutableSetOf<String>()

    /** 本集是否已结束宽屏探测（找到宽屏 / 试完上限 / 无备用线路） */
    private var widescreenProbeFinished = false

    /** 试播首帧的等待者：切到某条线路后等它的首帧尺寸回调 */
    private var widescreenFrameWaiter: kotlinx.coroutines.CompletableDeferred<Pair<Int, Int>?>? = null

    /** 本次起播是否还没拿到首帧尺寸（拿到一次即不再重复判定，避免自适应码流中途变分辨率时反复探测） */
    private var widescreenFirstFramePending = false

    /** 重置宽屏优选状态（起播新片 / 用户主动换线路 / 退出点播时调用） */
    private fun resetWidescreenProbe() {
        widescreenProbeJob?.cancel()
        widescreenProbeJob = null
        widescreenTriedLineNames.clear()
        widescreenProbeFinished = false
        widescreenFirstFramePending = false
        widescreenFrameWaiter?.cancel()
        widescreenFrameWaiter = null
    }

    /**
     * 首帧尺寸回调：识别 4:3 老画幅并优选 16:9 宽屏线路
     *
     * 1. 每次起播只判定首帧（自适应码流中途变分辨率不重复触发）；
     * 2. 探测到的分辨率写入 [VodLineResolutionMemory]，供选集 / 线路列表标注；
     * 3. 窄屏时若同集还有未试备用线路，交给 [startWidescreenProbe]：
     *    优先读 m3u8 主列表 RESOLUTION（不试播），读不到才试播首帧，最多自动切 2 条未试线路；
     * 4. 全部非宽屏则保留当前线路并明确提示，不无限换线。
     */
    private fun handleVodVideoSize(width: Int, height: Int) {
        if (!_isVodPlayback) return
        if (width <= 0 || height <= 0) return

        val url = _vodRequest.playUrl
        if (url.isNotBlank()) VodLineResolutionMemory.remember(url, width, height)

        // 试播中的线路：把首帧尺寸交给等待者，由探测协程决定是否继续换线
        val waiter = widescreenFrameWaiter
        if (waiter != null && waiter.isActive) {
            waiter.complete(width to height)
            return
        }

        if (!widescreenFirstFramePending || widescreenProbeFinished) return
        widescreenFirstFramePending = false

        if (!VodWidescreenPolicy.isNarrow(width, height)) {
            // 已经是宽屏：探测结束
            widescreenProbeFinished = true
            return
        }

        log.i("首帧为 4:3 老画幅（${width}x$height），尝试寻找 16:9 宽屏线路")
        startWidescreenProbe()
    }

    /**
     * 宽屏优选探测：依次尝试未试过的备用线路，最多 [VodWidescreenPolicy.MAX_WIDESCREEN_PROBE_LINES] 条
     *
     * 每条线路先读 m3u8 主列表 RESOLUTION（不打断当前播放、不产生试播噪声），
     * 读不到才真正切过去试播首帧；找到宽屏即停，全部非宽屏则保留当前线路并提示。
     */
    private fun startWidescreenProbe() {
        if (widescreenProbeJob?.isActive == true) return
        if (!LeanbackPlayerRegistry.isForeground) {
            widescreenProbeFinished = true
            return
        }

        widescreenProbeJob = coroutineScope.launch {
            while (widescreenTriedLineNames.size < VodWidescreenPolicy.MAX_WIDESCREEN_PROBE_LINES) {
                val nextLine = _vodRequest.lines.firstOrNull { line ->
                    line.name != _vodRequest.lineName &&
                            line.name !in widescreenTriedLineNames &&
                            line.episodes.any { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }
                } ?: break

                widescreenTriedLineNames += nextLine.name
                val switched = switchVodLineRequest(_vodRequest, nextLine)
                if (switched.playUrl.isBlank()) continue

                // 1) 优先探测 m3u8 主列表 RESOLUTION：能判定就不必试播
                val probed = VodWidescreenProbe.probeResolution(switched.playUrl)
                if (probed != null) {
                    VodLineResolutionMemory.remember(switched.playUrl, probed.first, probed.second)
                    if (VodWidescreenPolicy.isWide(probed.first, probed.second)) {
                        log.i("探测到宽屏线路：${nextLine.name}（${probed.first}x${probed.second}），自动切换")
                        playVodInternal(switched, fromWidescreenProbe = true)
                        widescreenProbeFinished = true
                        return@launch
                    }
                    // 探测即知是窄屏：不浪费一次试播，继续看下一条
                    continue
                }

                // 2) 读不到 RESOLUTION：切过去试播首帧
                val waiter = kotlinx.coroutines.CompletableDeferred<Pair<Int, Int>?>()
                widescreenFrameWaiter = waiter
                playVodInternal(switched, fromWidescreenProbe = true)

                val size = kotlinx.coroutines.withTimeoutOrNull(
                    Constants.VOD_WIDESCREEN_FIRST_FRAME_TIMEOUT
                ) { waiter.await() }
                widescreenFrameWaiter = null

                if (size == null) {
                    // 首帧迟迟不出：交给既有故障链路处理，宽屏探测不再纠缠
                    log.i("宽屏探测：${nextLine.name} 首帧超时，停止探测")
                    widescreenProbeFinished = true
                    return@launch
                }

                if (VodWidescreenPolicy.isWide(size.first, size.second)) {
                    log.i("试播到宽屏线路：${nextLine.name}（${size.first}x${size.second}）")
                    widescreenProbeFinished = true
                    return@launch
                }
            }

            // 全部非宽屏：保留当前线路并明确提示
            widescreenProbeFinished = true
            LeanbackToastState.I.showToast("已尝试的线路均为 4:3 老画幅，保留当前线路")
            log.i("宽屏探测结束：未找到 16:9 线路，保留当前线路")
        }
    }

    init {
        changeCurrentIptv(iptvGroupList.iptvList.getOrElse(SP.iptvLastIptvIdx) {
            iptvGroupList.firstOrNull()?.iptvList?.firstOrNull() ?: Iptv()
        })

        videoPlayerState.onReady {
            // 点播：就绪后执行一次「片头跳过 / 断点续播」合并定位，并跳过直播侧的健康分/临时面板逻辑
            if (_isVodPlayback) {
                vodReadyForStartSeek = true
                tryApplyVodStartSeek()
                return@onReady
            }

            // 播放成功：该线路恢复健康分（异步落库），并刷新沉底排序
            currentUrl()?.let { url ->
                // 真正播通：解除终态标记（后续新线路池到达不再触发自动拯救）
                liveTerminalStopped = false
                // 记忆该频道最近一次真正播成功的线路：换台回来时优先复用
                channelLineMemory.remember(_currentIptv.name, url)
                coroutineScope.launch {
                    runCatching { IptvHealthRepository.recordPlaySuccess(url) }
                    refreshUrlOrder()
                }
            }

            coroutineScope.launch {
                val name = _currentIptv.name
                val urlIdx = _currentIptvUrlIdx
                delay(Constants.UI_TEMP_PANEL_SCREEN_SHOW_DURATION)
                if (name == _currentIptv.name && urlIdx == _currentIptvUrlIdx) {
                    _isTempPanelVisible = false
                }
            }

            // 记忆可播放的域名
            _currentIptv.urlList.getOrNull(_currentIptvUrlIdx)?.let {
                SP.updateIptvPlayableHostList { hosts -> hosts + getUrlHost(it) }
            }
        }

        videoPlayerState.onError {
            // 点播失败：自动尝试同一影片的下一条线路；与直播侧的健康分/换台/提示完全隔离
            if (_isVodPlayback) {
                handleVodLineFault(reason = "线路播放失败")
                return@onError
            }

            // 还没有任何可用频道（直播源未加载/加载失败）时直接返回，避免回调里下标越界
            if (_currentIptv.urlList.isEmpty()) return@onError

            val failedUrl = currentUrl() ?: return@onError

            // 从记忆中删除不可播放的域名
            SP.updateIptvPlayableHostList { hosts -> hosts - getUrlHost(failedUrl) }

            // 故障分级：只有「卡顿 / 普通异常」允许静默重连同一地址；
            // 地址失效与首帧超时重连同一地址无意义，直接换线
            val errorText = videoPlayerState.error.orEmpty()
            when {
                errorText.contains("URL_EXPIRED") -> {
                    // 401/403/404/410：地址本身不可用，标记 24 小时失效（落 SP）并跳过重连
                    IptvHealthRepository.markUrlInvalid(failedUrl)
                    handlePlaybackFault(reason = "线路地址已失效", allowReconnect = false)
                }

                errorText.contains("FIRST_FRAME_TIMEOUT") ->
                    handlePlaybackFault(reason = "首帧超时", allowReconnect = false)

                else -> handlePlaybackFault(reason = "线路异常")
            }
        }

        videoPlayerState.onCutoff {
            // 点播不做直播卡顿判定（缓冲/拖动引起的停滞不应触发换台）
            if (_isVodPlayback) return@onCutoff

            // 播放位置停滞超过 4 秒即判定卡顿：扣分后按分数门槛决定是否切源
            handlePlaybackFault(reason = "线路卡顿")
        }

        // 直播流「意外结束」（STATE_ENDED）：源站截断 / 防盗链过期时，ExoPlayer 播完已缓存切片就停在
        // ENDED——不报错、位置也不再推进。直播立即换线且**不重连同一地址**（同一地址重连无意义）；
        // 点播 ENDED 属于正常播完，保持现状不处理。
        videoPlayerState.onEnded {
            if (_isVodPlayback) return@onEnded
            if (_currentIptv.urlList.isEmpty()) return@onEnded

            handlePlaybackFault(reason = "直播流意外结束", allowReconnect = false)
        }

        // 播放进度心跳：点播态按节流落库，用于断点续播
        videoPlayerState.onProgress { positionMs, durationMs ->
            handleVodProgress(positionMs, durationMs)
        }

        // 首帧尺寸：点播据此识别 4:3 老画幅并优选 16:9 宽屏线路
        videoPlayerState.onResolution { width, height ->
            handleVodVideoSize(width, height)
        }

        // 音视频双轨门禁：直播与点播都要求画面与声音同时存在，缺画面即重建/换线
        videoPlayerState.onNoVideoFrame {
            if (_isVodPlayback) {
                handleVodLineFault(reason = "该线路无画面（有声无画）")
                return@onNoVideoFrame
            }
            handleNoVideoFrame()
        }

        // 「有画无声」：画面正常但缺音轨，直播扣分换线、点播自动换下一线路
        videoPlayerState.onNoAudioFrame {
            if (_isVodPlayback) {
                handleVodLineFault(reason = "该线路无声音（有画无声）")
                return@onNoAudioFrame
            }
            // 自动换线不弹 Toast（降噪），只记日志
            log.w("检测到有画无声，扣分并切换线路：$currentIptv")
            handlePlaybackFault(reason = "无声音")
        }

        // 4K 内容硬解失败后落到软解：本机软解上限约 2K，降软解只会更糟，
        // 因此不再走软解兜底，直接走既有换线流程（点播换下一线路 / 直播切高分源）
        videoPlayerState.onDecoderUnsupported { reason ->
            log.w("$reason，放弃软解兜底，改为换线")
            if (_isVodPlayback) {
                handleVodLineFault(reason = "该线路 4K 超出本机解码能力")
                return@onDecoderUnsupported
            }
            // 直播不走扣分：这是解码能力问题而非线路网络问题，扣分会把好线路误沉底
            switchToBestUrl(reason = "4K 超出本机解码能力")
        }
    }

    /**
     * 统一处理一次播放故障（加载失败 / 播放错误 / 卡顿 / 流意外结束）
     *
     * 1. 去重：线上断流时 onError 与 onCutoff 常先后触发，同一线路 [Constants.LIVE_FAULT_DEDUPE_INTERVAL] 内只处理一次；
     * 2. 扣分在后台线程完成后再刷新排序，保证切源时的「分数门槛」用的是扣分后的最新分数；
     * 3. 全程不阻塞主线程。
     *
     * @param allowReconnect 没有可用候选时是否允许静默重连当前地址；
     *        直播流 ENDED 这类「同一地址重连无意义」的故障传 false，直接进入终态。
     */
    private fun handlePlaybackFault(reason: String, allowReconnect: Boolean = true) {
        val failedUrl = currentUrl() ?: return

        val now = System.currentTimeMillis()
        if (failedUrl == lastFaultUrl && now - lastFaultAt < Constants.LIVE_FAULT_DEDUPE_INTERVAL) {
            log.i("$reason，同一次故障已处理过，跳过重复扣分/切源")
            return
        }
        lastFaultUrl = failedUrl
        lastFaultAt = now

        coroutineScope.launch {
            runCatching { IptvHealthRepository.recordTimeout(failedUrl, reason) }
            refreshUrlOrder()
            switchToBestUrl(reason, allowReconnect)
        }
    }

    /**
     * 「有声无画」兜底（直播；点播直接走 [handleVodLineFault] 换线）
     *
     * 触发条件：播放器已就绪、音频解码正常，但起播 8 秒内没有任何视频帧渲染回调
     * （含线路本身没有视频轨的纯音频流，如江苏卫视异常线路）。
     * 常见于三种情况：
     * 1. 线路无视频轨/纯音频流，或中途视频轨从 PMT 消失（TS/PES 损坏）；
     * 2. 4K/HDR 直播流超出本机解码能力，硬解初始化失败被 enableDecoderFallback 静默跳过，
     *    只剩音频轨在播，Surface 保持上一帧或黑屏；
     * 3. 连续快速换台时同一个 player 实例复用，video renderer 被禁用后不会自己恢复。
     *
     * 处理顺序（每个故障周期最多各一次）：
     * 1. 先重建播放器实例（重新选轨 + 重新初始化解码器）；
     * 2. 重建后仍无画面，则沿用既有故障链路扣健康分并自动切换下一路高分线路；
     * 3. 两次动作都各只提示一次，避免无限弹提示。
     */
    private fun handleNoVideoFrame() {
        val url = currentUrl() ?: return

        if (noVideoFrameRebuiltUrl != url) {
            noVideoFrameRebuiltUrl = url
            // 自动兜底不弹 Toast（降噪）：过程只记日志，线路变化由临时信息面板呈现
            log.w("检测到有声无画，重建播放器：$url")
            // 重建属于播放器操作，必须在主线程且轻量（仅 release + build），网络与解析仍在后台
            runCatching { videoPlayerState.rebuild(url) }
                .onFailure { log.e("重建播放器失败", it) }
            return
        }

        if (noVideoFrameNoticeShown) {
            // 重建 + 自动换线后仍无画面（如频道仅有一条纯音频线路）：停止单轨播放并持续提示
            stopAndNotifyAvIncomplete(reason = "无画面")
            return
        }
        noVideoFrameNoticeShown = true
        // 自动换线不弹 Toast（降噪），只记日志
        log.w("该线路无画面，自动切换线路：$url")
        handlePlaybackFault(reason = "无画面")
    }

    /**
     * 音视频双轨缺失且频道没有其它可用线路时的终态处理
     *
     * 不再静默重连同一条纯音频/无声音线路（否则会一直有声无画、且提示只弹两次后消失），
     * 而是暂停播放、展示持续可见的播放失败提示并弹 Toast，把换台选择权交还用户。
     */
    private fun stopAndNotifyAvIncomplete(reason: String) {
        val message = if (reason == "无声音") {
            "当前线路无声音且没有其它可用线路，请换台或按返回选台"
        } else {
            "当前线路无画面（纯音频）且没有其它可用线路，请换台或按返回选台"
        }
        // 进入终态：后台刷新拿到新线路池时可自动拯救，45 秒后还会做一次低频自检
        enterTerminalState()
        videoPlayerState.showPlaybackError(message)
        videoPlayerState.pause()
        LeanbackToastState.I.showToast(message)
        log.w("$reason，频道无其它可用线路，已停止播放并持续提示用户")
    }

    /** 手动换台/手动切线路时重置自动切源节流与重连计数 */
    private fun resetSwitchGuards() {
        lastFaultUrl = null
        lastFaultAt = 0L
        autoSwitchWindowStart = 0L
        autoSwitchCount = 0
        reconnectWithoutBetterCount = 0
        noVideoFrameRebuiltUrl = null
        noVideoFrameNoticeShown = false
    }

    /** 当前正在播放的线路地址 */
    private fun currentUrl(): String? = _currentIptv.urlList.getOrNull(_currentIptvUrlIdx)

    /**
     * 刷新沉底排序：按健康分重新计算线路显示顺序（只读内存，主线程可安全调用）
     */
    private fun refreshUrlOrder() {
        _urlOrder = IptvHealthRepository.orderUrlIndices(_currentIptv.urlList, _currentIptv.name)
    }

    /**
     * 无感切换线路（带健康分门槛、死流兜底与退避）
     *
     * 规则：
     * 1. 优先切到健康分【严格高于】当前线路的候选，多路全坏时不再每 4~15 秒无限互切；
     * 2. 没有更高分线路但有其它未沉底线路（>= [Constants.LIVE_HEALTH_SINK_THRESHOLD] 分）时，
     *    先尝试下一条未沉底线路，避免「冻结死流无更高分 → 反复重连同一条死流」卡在播放失败页；
     * 3. 同一频道 1 分钟内最多自动切 [Constants.LIVE_AUTO_SWITCH_MAX_PER_WINDOW] 次，超限即停止并提示；
     * 4. 确实没有其它可用线路时最多静默重连当前线路 [Constants.LIVE_RECONNECT_MAX_WITHOUT_BETTER] 次，
     *    仍失败则彻底停止自动重试，把选择权交还用户（避免无限重启播放、无限刷提示）。
     */
    private fun switchToBestUrl(reason: String, allowReconnect: Boolean = true) {
        val playingUrl = currentUrl() ?: return
        // 当前线路已被判定失败：进入「刚失败」冷却期，冷却内不再被自动选中（手动切线路不受影响）
        IptvHealthRepository.markPlayFailed(playingUrl)

        val channelName = _currentIptv.name
        val currentScore = IptvHealthRepository.scoreOf(playingUrl, channelName)

        val bestUrlIdx = _urlOrder.firstOrNull { idx ->
            idx != _currentIptvUrlIdx &&
                    !IptvHealthRepository.isCoolingDown(_currentIptv.urlList[idx]) &&
                    !IptvHealthRepository.isUrlInvalid(_currentIptv.urlList[idx]) &&
                    !IptvHealthRepository.isBlacklistedForChannel(channelName, _currentIptv.urlList[idx]) &&
                    IptvHealthRepository.scoreOf(_currentIptv.urlList[idx], channelName) > currentScore
        }
            // 无更高分时先试其它未沉底线路（分数可略低），仍受下方自动切源窗口限流
            ?: _urlOrder.firstOrNull { idx ->
                idx != _currentIptvUrlIdx &&
                        !IptvHealthRepository.isCoolingDown(_currentIptv.urlList[idx]) &&
                        !IptvHealthRepository.isUrlInvalid(_currentIptv.urlList[idx]) &&
                        !IptvHealthRepository.isSunk(_currentIptv.urlList[idx], channelName)
            }

        if (bestUrlIdx == null) {
            // 音视频双轨缺失时重连同一条线路不可能恢复，直接结束单轨播放并持续提示
            if (reason == "无画面" || reason == "无声音") {
                stopAndNotifyAvIncomplete(reason)
                return
            }
            // 同一地址重连无意义的故障（如直播流已 ENDED、防盗链过期）：不再浪费一次首帧超时
            if (!allowReconnect) {
                log.w("$reason，无可用线路且不允许重连同一地址，已停止自动切换")
                enterTerminalState()
                LeanbackToastState.I.showToast("线路均不可用，请手动选择线路")
                return
            }
            if (reconnectWithoutBetterCount >= Constants.LIVE_RECONNECT_MAX_WITHOUT_BETTER) {
                log.w("$reason，线路均不可用，已停止自动切换与重连")
                enterTerminalState()
                LeanbackToastState.I.showToast("线路均不可用，请手动选择线路")
                return
            }

            reconnectWithoutBetterCount++
            log.i("$reason，无更高分线路，静默重连当前线路（第 $reconnectWithoutBetterCount 次）")
            videoPlayerState.prepare(playingUrl)
            return
        }

        // 窗口上限按「未尝试线路数」放宽：源端给出 6~8 条备用线路时，
        // 固定 3 次/分钟会在还有可用线路没试过时就提前放弃自动切换
        val untriedCount = (
                _currentIptv.urlList.size - 1 -
                        IptvHealthRepository.coolingDownCount(_currentIptv.urlList)
                ).coerceAtLeast(1)
        val maxPerWindow = maxOf(Constants.LIVE_AUTO_SWITCH_MAX_PER_WINDOW, untriedCount)

        val now = System.currentTimeMillis()
        if (now - autoSwitchWindowStart > Constants.LIVE_AUTO_SWITCH_WINDOW) {
            autoSwitchWindowStart = now
            autoSwitchCount = 0
        }
        if (autoSwitchCount >= maxPerWindow) {
            log.w("$reason，自动切源已达上限（$maxPerWindow 次/分钟），停止自动切换")
            enterTerminalState()
            LeanbackToastState.I.showToast("线路均不可用，请手动选择线路")
            return
        }

        autoSwitchCount++
        reconnectWithoutBetterCount = 0

        log.i("$reason，自动切换线路：${_currentIptvUrlIdx + 1} -> ${bestUrlIdx + 1}")
        // 自动换源不再弹 Toast（降噪）：线路变化由临时信息面板的「线路 X/Y」呈现，
        // 终态（线路均不可用 / 音视频双轨缺失）才提示用户手动处理

        changeCurrentIptv(_currentIptv, bestUrlIdx, byAuto = true)
    }

    /**
     * 后台探活当前频道的其它线路（正在播放的线路以实际播放表现为准）
     * 并发数受全局网络闸门限制，单条线路异常静默跳过，不影响播放；
     * 换台时取消上一次探活，避免快速换台堆积请求
     */
    private fun probeOtherUrls(currentUrl: String) {
        val urlList = _currentIptv.urlList
        if (urlList.size <= 1) return

        probeJob?.cancel()
        probeJob = coroutineScope.launch {
            runCatching {
                IptvHealthRepository.probe(
                    urlList,
                    excludeUrl = currentUrl,
                    channelName = _currentIptv.name,
                )
            }
                .onSuccess {
                    // 频道已切换时不再刷新排序，避免把上一个频道的顺序套到新频道上
                    if (_currentIptv.urlList === urlList) refreshUrlOrder()
                }
                .onFailure { log.e("直播源探活失败", it) }
        }
    }

    /**
     * 同步最新直播源分组列表（异步加载完成后调用）
     *
     * - 当前还没有可播放频道（启动时列表为空）：自动选择上次播放的频道并起播；
     * - 已有频道在播：**热更新当前频道的备用线路池**（不打断正在播放的画面），
     *   若当前已停在终态则用新池自动拯救；点播态只更新列表、绝不自动起播。
     */
    fun updateIptvGroupList(iptvGroupList: IptvGroupList) {
        this.iptvGroupList = iptvGroupList

        if (iptvGroupList.iptvList.isEmpty()) return

        // 还没有可播放频道：点播播放中不自动起播直播频道，避免直播源晚于点播加载完成时把点播顶掉
        if (_currentIptv.urlList.isEmpty()) {
            if (_isVodPlayback) return

            changeCurrentIptv(iptvGroupList.iptvList.getOrElse(SP.iptvLastIptvIdx) {
                iptvGroupList.firstOrNull()?.iptvList?.firstOrNull() ?: Iptv()
            })
            return
        }

        hotUpdateCurrentIptvPool()
    }

    /**
     * 后台刷新拿到新订阅源后，热更新当前频道的备用线路池
     *
     * - 按频道名在新列表里匹配当前频道（解析层已归一化频道名），用新池替换旧池；
     * - 正在播放的地址若不在新池里，保留它（追加进新池），保证「当前线路」不丢、不打断播放；
     * - 线路池真的变了才继续，避免无意义的排序刷新；
     * - 若当前已停在终态（线路均不可用 / 双轨缺失 / 切源超限），立刻用新池重选起播（自动拯救）。
     */
    private fun hotUpdateCurrentIptvPool() {
        val playingUrl = currentUrl() ?: return
        val matched = LiveChannelLocator.findChannel(iptvGroupList, _currentIptv) ?: return
        if (matched.urlList == _currentIptv.urlList) return

        val newUrlList = if (matched.urlList.contains(playingUrl)) {
            matched.urlList
        } else {
            // 旧地址不在新池里：继续播它，同时把新池作为备用（避免热更新后「当前线路」丢失）
            matched.urlList + playingUrl
        }

        _currentIptv = matched.copy(urlList = newUrlList)
        _currentIptvUrlIdx = newUrlList.indexOf(playingUrl)
        refreshUrlOrder()
        // 热更新后同步修正「上次播放频道序号」：全等匹配会因线路池变化失效，必须按频道名定位
        LiveChannelLocator.indexOfChannel(iptvGroupList, _currentIptv)
            .takeIf { it >= 0 }
            ?.let { SP.iptvLastIptvIdx = it }
        log.i("热更新线路池：${_currentIptv.name} 共 ${newUrlList.size} 条（当前线路保持不变）")

        // 终态拯救：旧池已全部失效，新池到了就重新选路起播（点播态不触碰直播画面）
        if (liveTerminalStopped && !_isVodPlayback) {
            liveTerminalStopped = false
            resetSwitchGuards()
            // byAuto=true：不弹手动切线提示、不重复重置节流计数（上面已重置）
            changeCurrentIptv(_currentIptv, urlIdx = pickPreferredUrlIdx(_currentIptv), byAuto = true)
        }
    }

    /**
     * 自动选首选线路（优先级从高到低）：
     * 1. 该频道最近一次真正播成功的线路（进程内记忆），前提是它没在冷却期、也没沉底；
     * 2. 记忆里可播放的域名（跨频道的粗粒度记忆）；
     * 3. 按健康分取第一路高分线路（低分线路已沉底）。
     * 全程跳过「刚失败」冷却中的线路（手动切线路不受影响）。
     */
    private fun pickPreferredUrlIdx(iptv: Iptv): Int {
        val urlList = iptv.urlList
        if (urlList.isEmpty()) return 0

        val channelName = iptv.name
        val lastGoodIdx = channelLineMemory.lastGoodUrl(channelName)
            ?.let { urlList.indexOf(it) }
            ?.takeIf { idx ->
                idx >= 0 &&
                        !IptvHealthRepository.isCoolingDown(urlList[idx]) &&
                        !IptvHealthRepository.isUrlInvalid(urlList[idx]) &&
                        !IptvHealthRepository.isBlacklistedForChannel(channelName, urlList[idx]) &&
                        !IptvHealthRepository.isSunk(urlList[idx], channelName)
            } ?: -1
        val rememberedIdx = urlList.indexOfFirst {
            !IptvHealthRepository.isCoolingDown(it) &&
                    !IptvHealthRepository.isUrlInvalid(it) &&
                    !IptvHealthRepository.isBlacklistedForChannel(channelName, it) &&
                    SP.iptvPlayableHostList.contains(getUrlHost(it))
        }
        val orderedIndices = IptvHealthRepository.orderUrlIndices(urlList, channelName)

        return when {
            lastGoodIdx >= 0 -> lastGoodIdx
            rememberedIdx >= 0 -> rememberedIdx
            else -> orderedIndices.firstOrNull {
                !IptvHealthRepository.isCoolingDown(urlList[it]) &&
                        !IptvHealthRepository.isUrlInvalid(urlList[it]) &&
                        !IptvHealthRepository.isBlacklistedForChannel(channelName, urlList[it])
            }
                ?: orderedIndices.firstOrNull()
                ?: 0
        }
    }

    private fun getPrevIptv(): Iptv {
        // 按频道名定位（列表刷新后线路池会变，全等匹配会失效）；定位不到时保持当前频道，不乱跳首尾
        val currentIndex = LiveChannelLocator.indexOfChannel(iptvGroupList, _currentIptv)
        if (currentIndex < 0) return _currentIptv

        return iptvGroupList.iptvList.getOrElse(currentIndex - 1) {
            iptvGroupList.lastOrNull()?.iptvList?.lastOrNull() ?: Iptv()
        }
    }

    private fun getNextIptv(): Iptv {
        val currentIndex = LiveChannelLocator.indexOfChannel(iptvGroupList, _currentIptv)
        if (currentIndex < 0) return _currentIptv

        return iptvGroupList.iptvList.getOrElse(currentIndex + 1) {
            iptvGroupList.firstOrNull()?.iptvList?.firstOrNull() ?: Iptv()
        }
    }

    fun changeCurrentIptv(iptv: Iptv, urlIdx: Int? = null, byAuto: Boolean = false) {
        // 任何直播换台都意味着离开点播：先落库进度并清掉点播态，避免点播与直播状态互相污染
        if (_isVodPlayback) {
            saveVodProgress(force = true)
            _isVodPlayback = false
            _isVodPanelVisible = false
            _isVodPlaybackFailed = false
            _vodRequest = VodPlaybackRequest()
            pendingVodSeekMs = 0L
            resetWidescreenProbe()
            clearVodPausedState()
        }
        // 离开点播/换台时一并关掉网盘说明面板，避免它继续压在新界面上
        _vodPanBlockedRequest = null

        // 换台/切线路即放弃终态低频自检：已经做出新的选择，不该再被 45 秒后的旧自检打断
        terminalRetryJob?.cancel()
        terminalRetryJob = null

        if (iptv == _currentIptv && urlIdx == null) return

        // 手动换台/手动切线路时重置自动切源节流；自动切源本身不重置，否则退避永远不生效
        if (!byAuto) resetSwitchGuards()

        if (iptv == _currentIptv && urlIdx != _currentIptvUrlIdx
            && _currentIptv.urlList.isNotEmpty()
        ) {
            SP.updateIptvPlayableHostList { hosts ->
                hosts - getUrlHost(_currentIptv.urlList[_currentIptvUrlIdx])
            }
        }

        _isTempPanelVisible = true

        _currentIptv = iptv
        // 按频道名定位「上次播放频道序号」：全等匹配在列表刷新后会失效，写 -1 会让下次启动跳到末尾
        LiveChannelLocator.indexOfChannel(iptvGroupList, _currentIptv)
            .takeIf { it >= 0 }
            ?.let { SP.iptvLastIptvIdx = it }

        // 没有可用播放地址时直接返回，避免下标越界闪退（例如直播源解析异常/为空）
        if (_currentIptv.urlList.isEmpty()) {
            _urlOrder = emptyList()
            return
        }

        _currentIptvUrlIdx = if (urlIdx == null) {
            pickPreferredUrlIdx(_currentIptv)
        } else {
            (urlIdx + _currentIptv.urlList.size) % _currentIptv.urlList.size
        }

        val url = iptv.urlList[_currentIptvUrlIdx]
        log.d("播放${iptv.name}（${_currentIptvUrlIdx + 1}/${_currentIptv.urlList.size}）: $url")

        // 手动同频道切线路时明确提示「线路 X/N」，让用户清楚当前播的是第几路、共几路；
        // 自动切源已自行提示、换台（iptv 变化）由临时面板展示，这里都不重复弹。
        // X 取健康分序里的位置：排序后原始下标已经不能代表「当前是第几路」。
        if (!byAuto && urlIdx != null && iptv === _currentIptv && _currentIptv.urlList.size > 1) {
            val order = IptvHealthRepository.orderUrlIndices(_currentIptv.urlList, _currentIptv.name)
            val position = LiveLineOrder.displayPosition(order, _currentIptvUrlIdx)
            LeanbackToastState.I.showToast("线路 $position/${_currentIptv.urlList.size}")
        }

        // 刷新沉底排序，并在后台探活其它线路（两者都不在播放入口阻塞主线程）
        refreshUrlOrder()
        probeOtherUrls(url)

        videoPlayerState.prepare(url)
    }

    fun changeCurrentIptvToPrev() {
        changeCurrentIptv(getPrevIptv())
    }

    fun changeCurrentIptvToNext() {
        changeCurrentIptv(getNextIptv())
    }

    /**
     * 手动切线路（直播态左右键 / 滑动手势）
     *
     * 在健康分序上前后移动并跳过已沉底线路，避免手动切线把用户带到已知坏线路上；
     * 只有一条线路或其余线路全部沉底时给出明确提示，不做「按了没反应」的静默失败。
     *
     * @param step +1 切到健康分序的下一条，-1 切到上一条
     */
    fun changeCurrentIptvUrlByOrder(step: Int) {
        val urlList = _currentIptv.urlList
        if (urlList.size <= 1) {
            LeanbackToastState.I.showToast("当前频道只有一条线路")
            return
        }

        val order = IptvHealthRepository.orderUrlIndices(urlList, _currentIptv.name)
        val target = LiveLineOrder.neighbor(order, _currentIptvUrlIdx, step) { idx ->
            IptvHealthRepository.isSunk(urlList[idx], _currentIptv.name)
        }
        if (target == null) {
            LeanbackToastState.I.showToast("没有其它可用线路")
            return
        }

        changeCurrentIptv(_currentIptv, target)
    }

    /**
     * 遥控器「拉黑当前线路」（马赛克 / 串台）
     *
     * 按「当前归一化频道名 + URL」精准拉黑 24 小时：只在当前频道名下跳过并沉底，
     * 不写全局地址失效名单、不改全局健康分，因此同一 URL 属于其它频道时不会被误伤。
     * 拉黑后立即切到下一条健康备用线，避免下次切台又踩到同一条劣质线路。
     */
    fun blacklistCurrentLine() {
        val url = currentUrl() ?: return
        val channelName = _currentIptv.name
        IptvHealthRepository.blacklistForChannel(channelName, url)
        log.w("用户拉黑当前线路（频道维度 24 小时）: $channelName / $url")

        resetSwitchGuards()
        refreshUrlOrder()
        val nextIdx = _urlOrder.firstOrNull { idx ->
            idx != _currentIptvUrlIdx &&
                    !IptvHealthRepository.isCoolingDown(_currentIptv.urlList[idx]) &&
                    !IptvHealthRepository.isUrlInvalid(_currentIptv.urlList[idx]) &&
                    !IptvHealthRepository.isBlacklistedForChannel(channelName, _currentIptv.urlList[idx]) &&
                    !IptvHealthRepository.isSunk(_currentIptv.urlList[idx], channelName)
        }
        if (nextIdx == null) {
            LeanbackToastState.I.showToast("已拉黑当前线路（24 小时），但没有其它健康线路")
            return
        }

        LeanbackToastState.I.showToast("已拉黑当前线路（24 小时），正在切换备用线路")
        changeCurrentIptv(_currentIptv, nextIdx, byAuto = true)
    }

    /**
     * 播放控制菜单「解码器：硬解 / 软解（绿屏修复）」切换（直播与点播通用）
     *
     * 绿屏流在 Media3 里仍算「有画面渲染」，不会触发 8 秒无画看门狗，只能由用户一键切软解：
     * 播放器会立即把当前线路写入 SP 软解记忆名单（上限 32 条），并用软解重建当前地址，
     * 下次重启再播这条线路自动沿用软解。切回硬解则从名单移除。
     * 4K 及以上不降软解（本机软解上限约 2K），按既有解码器兜底策略走换线流程。
     */
    fun toggleDecoderMode() {
        val live = !_isVodPlayback
        val url = if (live) currentUrl() else _vodRequest.playUrl
        if (url.isNullOrBlank()) {
            LeanbackToastState.I.showToast("当前没有可切换的线路")
            return
        }

        val targetSoftware = !videoPlayerState.isSoftwareDecode
        videoPlayerState.setDecoderMode(url, targetSoftware, live)

        when {
            targetSoftware && !videoPlayerState.isSoftwareDecode -> {
                // 4K 及以上：软解也放不动，放弃这条线路而不是静默重连
                if (live) switchToBestUrl(reason = "4K 超出本机解码能力", allowReconnect = false)
                else handleVodLineFault(reason = "该线路 4K 超出本机解码能力")
                LeanbackToastState.I.showToast("4K 及以上不支持软解，正在切换线路")
            }

            videoPlayerState.isSoftwareDecode ->
                LeanbackToastState.I.showToast("已切换软解（绿屏修复），本线路将被持久记忆")

            else -> LeanbackToastState.I.showToast("已切换硬解")
        }
    }

    /** ==================== 点播播放控制 ==================== */

    /**
     * 起播点播（详情页选集 / 搜索页线路）
     * 复用直播的同一个播放器，但进入点播态：屏蔽直播换台与自动切源，并开启断点续播
     */
    fun playVod(request: VodPlaybackRequest) {
        playVodInternal(request, fromWidescreenProbe = false)
    }

    /**
     * 起播点播（内部）
     * @param fromWidescreenProbe 是否由「宽屏优选探测」触发：
     *        true 时不重置探测状态（否则探测自己会把已试线路清空，陷入无限换线）
     */
    private fun playVodInternal(
        request: VodPlaybackRequest,
        fromWidescreenProbe: Boolean,
    ) {
        // ===== 网盘线路：线路级判定（有资源优先） =====
        // 站点级 pan 只用来决定「提示哪家网盘」；是否拦下由这条线路最终拿到的地址决定：
        // 直链媒体（.m3u8/.mp4/.flv…）照常播放，即使它来自网盘站点；
        // 只有网盘分享链接、网盘私有协议或空地址才需要网盘 App 授权，直接交给 Media3 必然报
        // UnrecognizedInputFormatException，因此这里不调用播放器、不计入自动换线的失败次数，
        // 改为弹出「网盘说明面板」，把「真线路坏」与「缺少授权」明确区分开。
        if (VodPanPolicy.needsPanAuthorization(request.pan, request.playUrl)) {
            _vodPanBlockedRequest = request
            LeanbackToastState.I.showToast(
                "「${request.pan.providerTitle}」资源需在网盘 App 内登录授权，本应用不支持直接播放"
            )
            log.w(
                "网盘线路拦截：${request.lineName}（${request.pan.providerTitle}，" +
                        "${request.pan.evidence}）地址：${request.playUrl}"
            )
            return
        }

        if (request.playUrl.isBlank()) {
            LeanbackToastState.I.showToast("该线路暂无可用剧集/直链")
            return
        }

        _vodPanBlockedRequest = null
        _vodRequest = request
        _isVodPlayback = true
        _isVodPlaybackFailed = false
        _vodHistoryFallbackPending = false
        // 真正起播即补记观看历史：搜索页直达播放/历史续播也能进入「继续观看」与历史列表，
        // 历史落库涉及 JSON 序列化，放 IO 线程异步执行，不阻塞主线程起播
        request.favoriteItem?.takeIf { it.name.isNotBlank() }?.let { historyItem ->
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { VodLocalRecordRepository.recordHistory(historyItem) }
            }
        }
        lastVodFaultUrl = null
        lastVodFaultAt = 0L
        _isVodPanelVisible = false
        _isQuickPanelVisible = false
        _isTempPanelVisible = false
        probeJob?.cancel()
        resetSwitchGuards()

        pendingVodSeekMs = request.startPositionMs.coerceAtLeast(0)
        vodReadyForStartSeek = false
        backfillIntroSkipHandled = false
        outroTriggerGuard.reset()
        loadVodSkipConfigFor(request.vodKey)
        startHistoryBackfillIfNeeded(request)
        lastVodProgressSaveAt = 0L
        lastSavedVodPositionMs = -1L
        // 宽屏优选：用户主动起播/换线路时重置探测状态；探测自己触发的切换保留已试记录
        if (fromWidescreenProbe) {
            widescreenFirstFramePending = true
        } else {
            resetWidescreenProbe()
            widescreenFirstFramePending = true
        }
        // 起播新片/换线路时清空数字跳转输入、连续快进与倍速，避免上一次的状态残留
        cancelVodSeekInput()
        stopVodSeekRepeat()
        hideVodSeekBar()
        // 起播新片/换线路时清掉暂停态：暂停进度条与分辨率角标不能带到下一条线路
        clearVodPausedState()
        // 起播新片/换线路时倍速回到原速，避免上一次的倍速残留到下一部片
        _vodPlaybackSpeed = 1f
        videoPlayerState.setPlaybackSpeed(1f)
        // 点播沿用 Media3 默认缓冲档位（live=false），直播才使用收紧的起播缓冲
        videoPlayerState.prepare(request.playUrl, live = false)

        val episodeText = if (request.hasMultipleEpisode) " · ${request.currentEpisode.name}" else ""
        val resumeText = if (pendingVodSeekMs > 0) "（从 ${formatDuration(pendingVodSeekMs)} 继续）" else ""
        LeanbackToastState.I.showToast("正在播放：${request.title}$episodeText$resumeText")
        log.i("点播起播：${request.title}$episodeText ${request.playUrl}")
    }

    /**
     * 点播线路故障处理（与直播切源逻辑完全隔离：不扣直播健康分、不弹直播提示、不动直播线路）
     *
     * 规则：
     * 1. 同一线路 [Constants.LIVE_FAULT_DEDUPE_INTERVAL] 内只处理一次（断流时 onError 会连续回调）；
     * 2. 依次尝试同一影片的其它线路（请求里的 lines 按详情页顺序给出，尝试过的会被移除；
     *    新线路按集名数字对齐同一集，集名对不上才回落原下标，越界则回到第一集）；
     * 3. 换线继承当前播放进度，不把用户看到一半的位置丢掉；
     * 4. 全部线路都失败才进入失败态，由失败面板让用户手动换线路 / 选集 / 返回详情。
     */
    private fun handleVodLineFault(reason: String) {
        if (!_isVodPlayback) return

        // 后台态不自动换线重播：退到后台后继续起播只会造成幽灵声音，回到前台由用户自行处理
        if (!LeanbackPlayerRegistry.isForeground) {
            log.i("点播线路故障（$reason）：当前处于后台，抑制自动重播")
            return
        }

        val failedUrl = _vodRequest.playUrl
        val now = System.currentTimeMillis()
        if (failedUrl == lastVodFaultUrl && now - lastVodFaultAt < Constants.LIVE_FAULT_DEDUPE_INTERVAL) {
            return
        }
        lastVodFaultUrl = failedUrl
        lastVodFaultAt = now

        val nextLine = nextVodLine(_vodRequest)
        if (nextLine == null) {
            // 观看历史直达续播：历史里只有上次那一条线路，全部失败即回退详情页重新聚合搜索
            if (_vodRequest.fromHistoryDirect) {
                _vodHistoryFallbackPending = true
                LeanbackToastState.I.showToast("$reason：原线路已失效，正在返回详情页重新搜索线路")
                log.w("历史直达续播失败，回退详情页：${_vodRequest.title}")
                return
            }

            _isVodPlaybackFailed = true
            LeanbackToastState.I.showToast("$reason：全部线路均不可用，可按「确定」换线路或返回详情")
            log.w("点播全部线路播放失败：${_vodRequest.title}")
            return
        }

        // 换线前先落库当前进度：即使新线路再次失败，也不会丢掉已经看到的位置
        saveVodProgress(force = true)

        LeanbackToastState.I.showToast("$reason，正在自动切换下一线路")
        // 不在播放器自己的错误回调里同步 prepare（避免重入），交给主线程协程下一帧执行
        val request = _vodRequest
        coroutineScope.launch { playVod(switchVodLineRequest(request, nextLine)) }
    }

    /** 手动「换线路」（失败面板按钮 / 点播失败态确认键） */
    fun retryVodNextLine() {
        if (!_isVodPlayback) return

        // 后台态不换线重播（与自动换线同一约束），避免后台继续出声
        if (!LeanbackPlayerRegistry.isForeground) {
            log.i("手动换线路：当前处于后台，抑制重播")
            return
        }

        val nextLine = nextVodLine(_vodRequest)
        if (nextLine == null) {
            // 观看历史直达续播：历史里只有上次那一条线路，全部失败即回退详情页重新聚合搜索
            if (_vodRequest.fromHistoryDirect) {
                _vodHistoryFallbackPending = true
                LeanbackToastState.I.showToast("原线路已失效，正在返回详情页重新搜索线路")
                log.w("历史直达续播手动换线失败，回退详情页：${_vodRequest.title}")
                return
            }

            LeanbackToastState.I.showToast("没有其它可用线路，请返回详情换片源")
            return
        }

        lastVodFaultUrl = null
        lastVodFaultAt = 0L
        saveVodProgress(force = true)
        playVod(switchVodLineRequest(_vodRequest, nextLine))
    }

    /**
     * 下一条候选线路：与当前线路不同，且至少有一集能直接起播
     *
     * 按线路级判定挑选：网盘站点里给出 http(s) 直链的线路仍然算候选（能播就不跳过），
     * 只有分享链接/空地址（需要网盘授权）的线路才被排除，避免自动换线换到必然被拦的线路上。
     */
    private fun nextVodLine(request: VodPlaybackRequest): VodPlayLine? =
        request.lines.firstOrNull { line ->
            line.name != request.lineName &&
                    line.episodes.any { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }
        }

    /**
     * 网盘说明面板：「换其他线路」
     * 只切到非网盘的备用线路（nextVodLine 已过滤网盘线路）；没有备用线路时如实提示，不假装在换线
     */
    fun switchVodLineAfterPan() {
        val blocked = _vodPanBlockedRequest ?: return

        val nextLine = nextVodLine(blocked)
        if (nextLine == null) {
            LeanbackToastState.I.showToast("没有其它可用线路，请返回详情换片源或换关键词")
            return
        }

        _vodPanBlockedRequest = null
        lastVodFaultUrl = null
        lastVodFaultAt = 0L
        playVod(switchVodLineRequest(blocked, nextLine))
    }

    /** 关闭网盘说明面板（返回详情页由界面层负责跳转） */
    fun dismissVodPanNotice() {
        _vodPanBlockedRequest = null
    }

    /**
     * 生成「切到指定线路」的播放请求：继承当前播放进度，并按集名对齐目标集
     *
     * 进度来源：
     * 1. 点播正在播放时取播放器当前位置（换源后从同一位置继续）；
     * 2. 尚未进入点播态（如网盘说明面板里换线）时沿用请求里的续播位置——
     *    此时播放器可能还在播直播，绝不能把直播位置当成点播进度继承。
     *
     * 集对齐与线路级兜底统一交给 [VodLineSwitchPlanner]（纯函数，可单测）。
     *
     * @param retainCurrentLine 手动换源时保留原线路作为候选，方便用户随时切回
     */
    private fun switchVodLineRequest(
        base: VodPlaybackRequest,
        line: VodPlayLine,
        retainCurrentLine: Boolean = false,
    ): VodPlaybackRequest {
        val playingMs = if (_isVodPlayback) videoPlayerState.currentPosition() else 0L
        val inheritMs = when {
            playingMs > 0 -> playingMs
            base.startPositionMs > 0 -> base.startPositionMs
            else -> 0L
        }
        return VodLineSwitchPlanner.switchToLine(base, line, inheritMs, retainCurrentLine)
    }

    /**
     * 播放中主动换源（选集面板「线路」行）
     *
     * 与自动换线共用同一套「继承播放进度 + 按集名对齐」逻辑，区别只有两点：
     * 1. 手动换源保留原线路作为候选（自动换线会把当前线路移出候选，避免无限互切）；
     * 2. 选中当前线路时只提示不动作，避免「按了没反应」。
     * 起播后由 [playVod] 统一关闭选集面板，让用户直接看到换源后的画面。
     */
    fun switchVodLine(line: VodPlayLine) {
        if (!_isVodPlayback) return

        if (line.name == _vodRequest.lineName) {
            LeanbackToastState.I.showToast("已经是当前线路")
            return
        }

        if (line.episodes.none { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }) {
            LeanbackToastState.I.showToast("「${line.name.ifBlank { "该线路" }}」暂无可直接播放的剧集")
            return
        }

        saveVodProgress(force = true)
        lastVodFaultUrl = null
        lastVodFaultAt = 0L
        playVod(switchVodLineRequest(_vodRequest, line, retainCurrentLine = true))
    }

    /** 播完一集后按需切到指定集（0 延迟，不重新走详情页）；目标集有可续播进度时自动续播 */
    fun playVodEpisode(index: Int) {
        val request = _vodRequest
        val episode = request.episodes.getOrNull(index) ?: return
        if (episode.url.isBlank()) {
            LeanbackToastState.I.showToast("「${episode.name}」暂无播放地址")
            return
        }

        // 切集前先保存当前集进度，避免切集后进度丢失
        saveVodProgress(force = true)

        // 目标集进度读取（SP + JSON）放到 IO，主线程只负责起播，与详情页 selectEpisode 逻辑对齐：
        // 之前这里永远从头播，导致「看过 N+1 集再切过去」被重置，续播闭环断裂
        coroutineScope.launch {
            val progress = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    VodLocalRecordRepository.getProgress(
                        vodKey = request.vodKey,
                        episodeKey = VodPlaybackProgress.episodeKeyOf(episode.name, index),
                    )
                }.getOrNull()
            }

            val resumable = progress?.isResumable(
                minPositionMs = Constants.VOD_RESUME_MIN_POSITION,
                tailMarginMs = Constants.VOD_RESUME_TAIL_MARGIN,
            ) == true

            val startMs = if (resumable) progress!!.positionMs else 0L
            playVod(request.copy(episodeIndex = index, playUrl = episode.url, startPositionMs = startMs))
        }
    }

    /** 下一集（点播态「下键」） */
    fun changeVodEpisodeToNext() = changeVodEpisode(step = 1)

    /** 上一集（点播态「上键」） */
    fun changeVodEpisodeToPrev() = changeVodEpisode(step = -1)

    private fun changeVodEpisode(step: Int) {
        val request = _vodRequest
        if (!request.hasMultipleEpisode) {
            LeanbackToastState.I.showToast("当前线路只有一集，无法切集")
            return
        }

        val target = request.episodeIndex + step
        if (target !in request.episodes.indices) {
            LeanbackToastState.I.showToast(if (step > 0) "已经是最后一集" else "已经是第一集")
            return
        }

        playVodEpisode(target)
    }

    /**
     * 快进/快退（点播态左右键），步长 [Constants.VOD_SEEK_STEP]（小步长）；
     * 连续快进时 silent=true 不重复弹提示
     */
    fun vodSeekBy(deltaMs: Long, silent: Boolean = false) {
        if (!_isVodPlayback) return

        val position = videoPlayerState.currentPosition()
        val duration = videoPlayerState.duration()
        val target = (position + deltaMs).coerceAtLeast(0)
            .let { if (duration > 0) it.coerceAtMost(duration) else it }

        videoPlayerState.seekTo(target)
        // 暂停态：实时刷新暂停进度条（不弹快进条，避免两个浮层叠在一起）
        if (_isVodPaused) {
            refreshVodPauseBar()
        } else {
            // 无论单次还是长按连续快进都刷新进度条，让跳转过程实时可见
            showVodSeekBar(target, duration, deltaMs)
        }
        if (!silent) {
            LeanbackToastState.I.showToast(
                "${if (deltaMs > 0) "快进" else "快退"} ${kotlin.math.abs(deltaMs) / 1000} 秒" +
                        " · ${formatDuration(target)}"
            )
        }
    }

    /**
     * 显示/刷新快进进度条：停手 [Constants.VOD_SEEK_BAR_HIDE_DELAY] 后自动隐藏，
     * 长按期间每次跳转都重置计时，保证最后一次位置能停留足够时间供用户看清
     */
    private fun showVodSeekBar(positionMs: Long, durationMs: Long, deltaMs: Long) {
        _vodSeekBar = VodSeekBarState(
            positionMs = positionMs,
            durationMs = durationMs,
            forward = deltaMs > 0,
        )
        vodSeekBarHideJob?.cancel()
        vodSeekBarHideJob = coroutineScope.launch {
            delay(Constants.VOD_SEEK_BAR_HIDE_DELAY)
            _vodSeekBar = null
            vodSeekBarHideJob = null
        }
    }

    /** 隐藏快进进度条并取消自动隐藏任务（起播新片/退出点播时避免残留） */
    fun hideVodSeekBar() {
        vodSeekBarHideJob?.cancel()
        vodSeekBarHideJob = null
        _vodSeekBar = null
    }

    /**
     * 长按左右键开始连续快进/快退（点播态）：每 [Constants.VOD_SEEK_REPEAT_INTERVAL] 前进一步，
     * 方向由 deltaMs 正负决定；同一方向重复触发只保留一个任务（幂等），松开时由 [stopVodSeekRepeat] 取消。
     */
    fun startVodSeekRepeat(deltaMs: Long) {
        if (!_isVodPlayback) return
        // 同向长按幂等；反向长按先取消旧任务再按新方向启动，避免方向卡死
        if (vodSeekRepeatJob?.isActive == true) {
            if (vodSeekRepeatDeltaMs == deltaMs) return
            stopVodSeekRepeat()
        }
        vodSeekRepeatDeltaMs = deltaMs
        vodSeekRepeatJob = coroutineScope.launch {
            while (isActive) {
                vodSeekBy(deltaMs, silent = true)
                delay(Constants.VOD_SEEK_REPEAT_INTERVAL)
            }
        }
    }

    /** 松开左右键停止连续快进，并清除方向记录（由按键统一入口的释放回调触发） */
    fun stopVodSeekRepeat() {
        vodSeekRepeatJob?.cancel()
        vodSeekRepeatJob = null
        vodSeekRepeatDeltaMs = 0L
    }

    /**
     * 大步长快进/快退（点播态实体快进/快退键），步长 [Constants.VOD_SEEK_STEP_BIG]（60 秒）
     * 与左右键的小步长（10 秒）分开，方便「跳过片头」这类大跨度定位
     */
    fun vodSeekByBig(deltaMs: Long) {
        vodSeekBy(deltaMs)
    }

    /**
     * 点播数字跳转：输入分钟数，确认后跳到对应位置
     *
     * 遥控器数字键在点播态从「选台」复用为「输入分钟数定位」：
     * 逐位累积显示（最多 4 位，即 9999 分钟），停手 [Constants.VOD_SEEK_INPUT_TIMEOUT] 后自动确认跳转；
     * 输入中按确认键立即跳转、按返回键取消（由界面层调用 [confirmVodSeekInput]/[cancelVodSeekInput]）。
     */
    fun inputVodSeekDigit(digit: Int) {
        if (!_isVodPlayback) return

        // 输入中断/超时前先把上一次的输入清掉，避免残留
        if (_vodSeekInput.length >= 4) return

        _vodSeekInput += digit.toString()

        vodSeekInputJob?.cancel()
        vodSeekInputJob = coroutineScope.launch {
            delay(Constants.VOD_SEEK_INPUT_TIMEOUT)
            confirmVodSeekInput()
        }
    }

    /** 确认数字跳转：把已输入的分钟数换算成毫秒并 seek 过去（0 分钟或空输入视为取消） */
    fun confirmVodSeekInput() {
        if (!_isVodPlayback) return
        val input = _vodSeekInput
        _vodSeekInput = ""
        vodSeekInputJob?.cancel()
        vodSeekInputJob = null

        val minutes = input.toIntOrNull() ?: return
        if (minutes <= 0) return

        val duration = videoPlayerState.duration()
        val targetMs = minutes * 60_000L
        // 超出总时长时夹到结尾，避免 seek 越界
        val clamped = if (duration > 0) targetMs.coerceAtMost(duration) else targetMs

        videoPlayerState.seekTo(clamped)
        // 暂停态：数字跳转后同步刷新暂停进度条
        if (_isVodPaused) refreshVodPauseBar()
        LeanbackToastState.I.showToast("跳转到 ${formatDuration(clamped)}")
    }

    /** 取消数字跳转（返回键），清空已输入内容 */
    fun cancelVodSeekInput() {
        _vodSeekInput = ""
        vodSeekInputJob?.cancel()
        vodSeekInputJob = null
    }

    /** 播放/暂停切换（点播态确认键） */
    fun toggleVodPlayback() {
        videoPlayerState.togglePlay()
        val playing = videoPlayerState.isPlaying
        if (playing) {
            // 恢复播放立即隐藏暂停进度条与分辨率角标
            _isVodPaused = false
            _vodPauseBar = null
        } else {
            _isVodPaused = true
            refreshVodPauseBar()
        }
        LeanbackToastState.I.showToast(if (playing) "继续播放" else "已暂停")
    }

    /**
     * 刷新暂停进度条快照（当前时间 / 总时长）
     * 暂停期间位置不再推进，但拖动（左右键 seek）与时长变化都要实时反映出来
     */
    private fun refreshVodPauseBar() {
        if (!_isVodPlayback || !_isVodPaused) return
        _vodPauseBar = VodSeekBarState(
            positionMs = videoPlayerState.currentPosition(),
            durationMs = videoPlayerState.duration(),
            forward = true,
            title = "已暂停",
        )
    }

    /** 清除暂停态（起播新片 / 换线路 / 退出点播时调用，避免暂停浮层残留） */
    private fun clearVodPausedState() {
        _isVodPaused = false
        _vodPauseBar = null
    }

    /**
     * 循环切换点播倍速（0.75x → 1.0x → 1.25x → 1.5x → 2.0x）
     * 倍速对直播流无意义，只在点播态可用；切到下一档立即生效并提示
     */
    fun cycleVodPlaybackSpeed() {        if (!_isVodPlayback) return

        val speeds = Constants.VOD_PLAYBACK_SPEEDS
        val nextIndex = (speeds.indexOfFirst { it == _vodPlaybackSpeed } + 1)
            .let { if (it >= speeds.size || it <= 0) 0 else it }
        val next = speeds[nextIndex]
        _vodPlaybackSpeed = next
        videoPlayerState.setPlaybackSpeed(next)
        LeanbackToastState.I.showToast("倍速 ${formatSpeed(next)}")
    }

    /**
     * 循环切换画面比例（原始 → 16:9 → 4:3 → 自动拉伸 → 原始）
     * 直播与点播通用：写入单真源并落 SP，当前画面立即生效，暂停栏/选集面板/直播面板/设置页实时同步
     */
    fun cycleVideoAspectRatio() {
        val next = VideoAspectRatioStore.cycle()
        videoPlayerState.applyAspectRatioMode(next)
        LeanbackToastState.I.showToast("画面比例：${VideoAspectRatioPolicy.label(next)}")
    }

    /** 当前集从头播放 */
    fun restartVodEpisode() {
        if (!_isVodPlayback) return
        playVod(_vodRequest.copy(startPositionMs = 0L))
    }

    /**
     * 退出点播
     *
     * @param restoreLive true=恢复当前直播线路（用户自己从直播界面进的点播）；
     *                    false=不回落到直播，只停住画面，由上层退回首页的详情页/搜索页。
     *                    从首页点播进来的必须用 false，否则返回键会把用户直接丢到直播画面。
     */
    fun exitVodPlayback(restoreLive: Boolean = true) {
        // 网盘说明面板可能停在「未进入点播态」的状态，退出时一并清掉
        _vodPanBlockedRequest = null
        // 退出点播即放弃终态低频自检
        terminalRetryJob?.cancel()
        terminalRetryJob = null

        if (!_isVodPlayback) return

        saveVodProgress(force = true)
        _isVodPlayback = false
        _isVodPanelVisible = false
        _isVodPlaybackFailed = false
        _vodRequest = VodPlaybackRequest()
        pendingVodSeekMs = 0L
        vodSkipConfigJob?.cancel()
        vodSkipConfigJob = null
        vodBackfillJob?.cancel()
        vodBackfillJob = null
        vodReadyForStartSeek = false
        backfillIntroSkipHandled = false
        activeSkipConfig = null
        _vodSkipConfig = VodSkipConfig()
        outroTriggerGuard.reset()
        resetWidescreenProbe()
        cancelVodSeekInput()
        stopVodSeekRepeat()
        hideVodSeekBar()
        clearVodPausedState()
        // 退出点播后倍速回到原速，避免 2.0x 等高倍速残留到直播画面
        _vodPlaybackSpeed = 1f
        videoPlayerState.setPlaybackSpeed(1f)
        lastVodFaultUrl = null
        lastVodFaultAt = 0L

        if (!restoreLive) {
            // 不恢复直播：上层会把界面切回首页，这里只需停住播放，避免声音继续
            videoPlayerState.pause()
            return
        }

        LeanbackToastState.I.showToast("已退出点播，恢复直播")
        if (_currentIptv.urlList.isEmpty()) {
            // 直播源还没加载（启动零网络模式下直接点播）：先停住画面，等直播源加载完成自动起播
            videoPlayerState.pause()
            return
        }

        // 重新起播当前直播线路（同频道同线路，仅重建播放）
        changeCurrentIptv(_currentIptv, _currentIptvUrlIdx)
    }

    /**
     * 读取当前点播影片的片头/片尾跳过配置（新片在 IO 线程加载，同一部剧复用内存缓存）
     */
    private fun loadVodSkipConfigFor(vodKey: String) {
        vodSkipConfigJob?.cancel()
        vodSkipConfigJob = null
        if (vodKey.isBlank()) {
            activeSkipConfig = VodSkipConfig()
            return
        }
        val cached = _vodSkipConfig.takeIf { it.vodKey == vodKey }
        if (cached != null) {
            activeSkipConfig = cached
            tryApplyVodStartSeek()
            return
        }
        _vodSkipConfig = VodSkipConfig(vodKey = vodKey)
        activeSkipConfig = null
        vodSkipConfigJob = coroutineScope.launch {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { VodSkipRepository.getConfig(vodKey) }
                    .getOrDefault(VodSkipConfig(vodKey = vodKey))
            }
            if (_vodRequest.vodKey != vodKey) return@launch
            _vodSkipConfig = loaded
            activeSkipConfig = loaded
            // 配置读回时播放器可能已就绪：补一次起播定位判定
            tryApplyVodStartSeek()
            // 历史续播回填已完成但配置此时才读回：补做一次片头跳过判定
            applyBackfilledIntroSkipIfNeeded()
        }
    }

    /**
     * 历史「直达续播」请求只带了单集直链：后台按片名/年份/形态补拉完整分集与候选线路，
     * 每到达一批累计快照就合并回填到当前请求（不调用 prepare，不中断播放）
     */
    private fun startHistoryBackfillIfNeeded(request: VodPlaybackRequest) {
        vodBackfillJob?.cancel()
        vodBackfillJob = null
        val item = request.favoriteItem ?: return
        if (!request.fromHistoryDirect) return
        if (request.episodes.size > 1 || request.lines.isNotEmpty()) return
        if (item.name.isBlank()) return

        val baseVodKey = request.vodKey
        val basePlayUrl = request.playUrl
        vodBackfillJob = coroutineScope.launch {
            runCatching {
                vodRepository.getVodPlayLinesFlow(
                    keyword = item.name,
                    contentType = item.contentType,
                    targetYear = item.year,
                ).collect { partial ->
                    if (!_isVodPlayback) return@collect
                    val current = _vodRequest
                    // 用户已换片/换集/换线路：放弃本次回填，避免覆盖当前请求
                    if (current.vodKey != baseVodKey || current.playUrl != basePlayUrl) return@collect
                    val merged = VodHistoryResumePlanner.mergeBackfill(current, partial)
                        ?: return@collect
                    if (merged != current) {
                        _vodRequest = merged
                        applyBackfilledIntroSkipIfNeeded()
                    }
                }
            }
        }
    }

    /**
     * 历史续播回填出完整分集后，补做一次片头跳过判定（仅当仍在片头区间且配置了片头时长时）
     */
    private fun applyBackfilledIntroSkipIfNeeded() {
        if (backfillIntroSkipHandled) return
        if (!_isVodPlayback) return
        val request = _vodRequest
        if (!request.fromHistoryDirect || !request.hasMultipleEpisode) return
        if (_isVodPaused) return
        val config = activeSkipConfig ?: _vodSkipConfig.takeIf { it.vodKey == request.vodKey } ?: return
        if (config.introMs <= 0L) return
        backfillIntroSkipHandled = true

        val duration = videoPlayerState.duration()
        val resolution = VodSkipPolicy.resolveIntroStart(
            startPositionMs = videoPlayerState.currentPosition().coerceAtLeast(0L),
            introMs = config.introMs,
            durationMs = duration,
        )
        if (!resolution.skip) return
        val target = if (duration > 0) {
            resolution.targetPositionMs.coerceAtMost((duration - 1000L).coerceAtLeast(0L))
        } else {
            resolution.targetPositionMs
        }
        videoPlayerState.seekTo(target)
        log.i("历史续播回填后自动跳过片头：定位到 ${formatDuration(target)}")
        LeanbackToastState.I.showToast(
            "已跳过片头 ${formatDuration(resolution.skippedIntroMs)}"
        )
    }

    /**
     * 就绪后执行一次起播定位：合并「片头自动跳过」与「断点续播」
     * - 配置仍在 IO 读取中则等待读取完成后再执行
     * - 已有续播进度 >= 片头终点：保持原进度；从头或进度 < 片头终点：跳到片头终点并提示
     */
    private fun tryApplyVodStartSeek() {
        if (!_isVodPlayback || !vodReadyForStartSeek) return
        val config = activeSkipConfig ?: return
        vodReadyForStartSeek = false

        val request = _vodRequest
        val duration = videoPlayerState.duration()
        // 片头跳过仅对多集剧集生效；单集电影沿用原断点续播逻辑
        val introMs = if (request.hasMultipleEpisode) config.introMs else 0L
        val resolution = VodSkipPolicy.resolveIntroStart(
            startPositionMs = pendingVodSeekMs,
            introMs = introMs,
            durationMs = duration,
        )
        pendingVodSeekMs = 0L

        if (resolution.skip) {
            // 换线路后总时长可能不同：位置超出结尾时夹到「结尾前 1 秒」
            val target = if (duration > 0) {
                resolution.targetPositionMs.coerceAtMost((duration - 1000L).coerceAtLeast(0L))
            } else {
                resolution.targetPositionMs
            }
            videoPlayerState.seekTo(target)
            log.i("点播自动跳过片头：定位到 ${formatDuration(target)}")
            LeanbackToastState.I.showToast(
                "已跳过片头 ${formatDuration(resolution.skippedIntroMs)}"
            )
            return
        }

        val position = resolution.targetPositionMs
        if (position <= 0L) return
        val target = if (duration > 0) {
            position.coerceAtMost((duration - 1000L).coerceAtLeast(0L))
        } else {
            position
        }
        videoPlayerState.seekTo(target)
        log.i("点播断点续播：定位到 ${formatDuration(target)}")
    }

    /**
     * 把当前播放位置设为片头时长（仅多集剧集可用；非法位置直接提示不写库）
     */
    fun setVodIntroAtCurrentPosition() {
        val request = _vodRequest
        if (!_isVodPlayback || !request.hasMultipleEpisode) return
        val validation = VodSkipPolicy.validateIntro(
            positionMs = videoPlayerState.currentPosition(),
            durationMs = videoPlayerState.duration(),
        )
        if (!validation.ok) {
            LeanbackToastState.I.showToast(validation.message)
            return
        }
        val introMs = validation.valueMs
        updateVodSkipConfig(
            vodKey = request.vodKey,
            toastText = "已设置片头 ${formatDuration(introMs)}",
            action = { VodSkipRepository.setIntro(it, introMs) },
        )
    }

    /** 清除当前影片的片头跳过设置 */
    fun clearVodIntro() {
        val request = _vodRequest
        if (!_isVodPlayback || !request.hasMultipleEpisode) return
        updateVodSkipConfig(
            vodKey = request.vodKey,
            toastText = "已清除片头设置",
            action = { VodSkipRepository.clearIntro(it) },
        )
    }

    /**
     * 把当前距结尾的剩余时长设为片尾提前量（仅多集剧集可用；最后一个集除外仍可设置但不会自动切）
     */
    fun setVodOutroAtCurrentPosition() {
        val request = _vodRequest
        if (!_isVodPlayback || !request.hasMultipleEpisode) return
        val validation = VodSkipPolicy.validateOutro(
            positionMs = videoPlayerState.currentPosition(),
            durationMs = videoPlayerState.duration(),
        )
        if (!validation.ok) {
            LeanbackToastState.I.showToast(validation.message)
            return
        }
        val outroMs = validation.valueMs
        updateVodSkipConfig(
            vodKey = request.vodKey,
            toastText = "已设置片尾 ${formatDuration(outroMs)}",
            action = { VodSkipRepository.setOutro(it, outroMs) },
        )
    }

    /** 清除当前影片的片尾自动切集设置 */
    fun clearVodOutro() {
        val request = _vodRequest
        if (!_isVodPlayback || !request.hasMultipleEpisode) return
        updateVodSkipConfig(
            vodKey = request.vodKey,
            toastText = "已清除片尾设置",
            action = { VodSkipRepository.clearOutro(it) },
        )
    }

    /** 跳过配置写库统一走 IO 线程，成功后同步内存状态并提示 */
    private fun updateVodSkipConfig(
        vodKey: String,
        toastText: String,
        action: (String) -> VodSkipConfig,
    ) {
        if (vodKey.isBlank()) return
        coroutineScope.launch {
            val updated = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { action(vodKey) }.getOrNull()
            }
            if (updated == null) {
                LeanbackToastState.I.showToast("保存失败，请重试")
                return@launch
            }
            if (_vodRequest.vodKey == vodKey) {
                _vodSkipConfig = updated
                activeSkipConfig = updated
            }
            LeanbackToastState.I.showToast(toastText)
        }
    }

    /**
     * 点播进度落库（节流）与片尾自动切集（防抖：每集只触发一次，最后一集/暂停态不触发）
     */
    private fun handleVodProgress(positionMs: Long, durationMs: Long) {
        if (!_isVodPlayback) return
        if (positionMs <= 0) return

        val request = _vodRequest
        val hasNextEpisode = request.hasMultipleEpisode &&
                request.episodeIndex < request.episodes.lastIndex
        if (hasNextEpisode) {
            val episodeKey = "${request.vodKey}#${request.episodeIndex}"
            val triggered = outroTriggerGuard.tryTrigger(
                episodeKey = episodeKey,
                positionMs = positionMs,
                durationMs = durationMs,
                outroMs = _vodSkipConfig.outroMs,
                hasNextEpisode = hasNextEpisode,
                isPaused = _isVodPaused,
            )
            if (triggered) {
                LeanbackToastState.I.showToast("已跳过片尾，自动播放下一集")
                changeVodEpisodeToNext()
                return
            }
        }

        // 暂停态：位置不再推进，但总时长可能稍后就绪，心跳里同步刷新暂停进度条
        if (_isVodPaused) refreshVodPauseBar()

        saveVodProgress(force = false, positionMs = positionMs, durationMs = durationMs)
    }

    /** 保存点播进度（force=true 用于暂停/切集/退出等需要立即落库的时机） */
    fun saveVodProgress(
        force: Boolean,
        positionMs: Long = videoPlayerState.currentPosition(),
        durationMs: Long = videoPlayerState.duration(),
    ) {
        if (!_isVodPlayback) return

        val request = _vodRequest
        if (request.vodKey.isBlank()) return
        if (positionMs <= 0) return

        val now = System.currentTimeMillis()
        if (!force && now - lastVodProgressSaveAt < Constants.VOD_PROGRESS_SAVE_INTERVAL) return
        // 暂停时位置不变：非强制落库时跳过，避免反复写同一份进度
        if (!force && positionMs == lastSavedVodPositionMs) return
        lastVodProgressSaveAt = now
        lastSavedVodPositionMs = positionMs

        val episode = request.currentEpisode
        VodLocalRecordRepository.saveProgressAsync(
            VodPlaybackProgress(
                vodKey = request.vodKey,
                episodeKey = VodPlaybackProgress.episodeKeyOf(
                    episodeName = episode.name,
                    episodeIndex = request.episodeIndex,
                ),
                title = request.title,
                episodeName = episode.name,
                positionMs = positionMs,
                durationMs = durationMs,
                updatedAt = now,
                // 记录线路名 / 直链 / 集下标：观看历史据此「直达续播」，不必再回详情页等聚合搜索
                lineName = request.lineName,
                playUrl = request.playUrl,
                episodeIndex = request.episodeIndex,
            )
        )
    }
}

/** 点播快进/快退进度条快照：目标位置、总时长与方向，供浮层只读渲染 */
data class VodSeekBarState(
    val positionMs: Long,
    val durationMs: Long,
    val forward: Boolean,
    /** 标题文案：默认按方向显示「快进/快退」，暂停时显示「已暂停」 */
    val title: String? = null,
)

/** 毫秒 → 「时:分:秒」/「分:秒」，仅用于播放提示 */
internal fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val hour = totalSeconds / 3600
    val minute = (totalSeconds % 3600) / 60
    val second = totalSeconds % 60
    return if (hour > 0) "%d:%02d:%02d".format(hour, minute, second)
    else "%d:%02d".format(minute, second)
}

/** 倍速值 → 「1.0x」「1.25x」这类可读文案 */
internal fun formatSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100) / 100f
    return if (rounded == rounded.toLong().toFloat()) "${rounded.toLong()}x"
    else "${rounded}x"
}

@Composable
fun rememberLeanbackMainContentState(
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
    videoPlayerState: LeanbackVideoPlayerState = rememberLeanbackVideoPlayerState(),
    iptvGroupList: IptvGroupList = IptvGroupList(),
) = remember {
    LeanbackMainContentState(
        coroutineScope = coroutineScope,
        videoPlayerState = videoPlayerState,
        iptvGroupList = iptvGroupList,
    )
}.also { state ->
    // 直播源在进入直播页后才异步加载完成，列表变化时同步到状态中并自动起播
    LaunchedEffect(iptvGroupList) {
        state.updateIptvGroupList(iptvGroupList)
    }

    // 注册到进程级播放器注册表：退到后台（onStop）时强制落库点播进度，
    // 配合 Activity 侧的暂停 / 停看门狗 / 释放，彻底杜绝幽灵声音
    DisposableEffect(state) {
        LeanbackPlayerRegistry.registerState(videoPlayerState) {
            state.saveVodProgress(force = true)
        }
        onDispose {
            LeanbackPlayerRegistry.unregisterState(videoPlayerState)
        }
    }
}

private fun getUrlHost(url: String): String {
    return url.split("://").getOrElse(1) { "" }.split("/").firstOrNull() ?: url
}