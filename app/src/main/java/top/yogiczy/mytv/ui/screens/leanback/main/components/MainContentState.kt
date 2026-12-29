package top.yogiczy.mytv.ui.screens.leanback.main.components

import androidx.compose.runtime.Composable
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
import top.yogiczy.mytv.data.repositories.vod.VodLocalRecordRepository
import top.yogiczy.mytv.data.repositories.vod.VodPanPolicy
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.screens.leanback.video.LeanbackVideoPlayerState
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
    fun currentIptvGroupIdx(): Int = maxOf(0, iptvGroupList.iptvGroupIdx(_currentIptv))

    /** 分组级行 key */
    fun channelListGroupRowKey(groupIdx: Int): String = "g_$groupIdx"

    /**
     * 指定分组内「正在播放频道」的行 key（无匹配时取该组首个频道）
     * 用于直播态首次返回直接定位到当前频道的频道行
     */
    fun channelListPlayingChannelRowKey(groupIdx: Int = currentIptvGroupIdx()): String? {
        val channels = iptvGroupList.getOrNull(groupIdx)?.iptvList ?: return null
        if (channels.isEmpty()) return null
        val idx = channels.indexOfFirst { it == _currentIptv }.takeIf { it >= 0 } ?: 0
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

    /** 上一次点播进度落库时间：按 [Constants.VOD_PROGRESS_SAVE_INTERVAL] 节流 */
    private var lastVodProgressSaveAt = 0L

    /** 上一次落库的播放位置：暂停时位置不变，避免反复写同一份进度 */
    private var lastSavedVodPositionMs = -1L

    init {
        changeCurrentIptv(iptvGroupList.iptvList.getOrElse(SP.iptvLastIptvIdx) {
            iptvGroupList.firstOrNull()?.iptvList?.firstOrNull() ?: Iptv()
        })

        videoPlayerState.onReady {
            // 点播：就绪后执行一次断点续播，并跳过直播侧的健康分/临时面板逻辑
            if (_isVodPlayback) {
                applyPendingVodSeek()
                return@onReady
            }

            // 播放成功：该线路恢复健康分（异步落库），并刷新沉底排序
            currentUrl()?.let { url ->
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

            handlePlaybackFault(reason = "线路异常")
        }

        videoPlayerState.onCutoff {
            // 点播不做直播卡顿判定（缓冲/拖动引起的停滞不应触发换台）
            if (_isVodPlayback) return@onCutoff

            // 播放位置停滞超过 4 秒即判定卡顿：扣分后按分数门槛决定是否切源
            handlePlaybackFault(reason = "线路卡顿")
        }

        // 播放进度心跳：点播态按节流落库，用于断点续播
        videoPlayerState.onProgress { positionMs, durationMs ->
            handleVodProgress(positionMs, durationMs)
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
            LeanbackToastState.I.showToast("当前线路无声音，正在自动切换线路")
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
     * 统一处理一次播放故障（加载失败 / 播放错误 / 卡顿）
     *
     * 1. 去重：线上断流时 onError 与 onCutoff 常先后触发，同一线路 [Constants.LIVE_FAULT_DEDUPE_INTERVAL] 内只处理一次；
     * 2. 扣分在后台线程完成后再刷新排序，保证切源时的「分数门槛」用的是扣分后的最新分数；
     * 3. 全程不阻塞主线程。
     */
    private fun handlePlaybackFault(reason: String) {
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
            switchToBestUrl(reason)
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
            LeanbackToastState.I.showToast("画面异常（有声无画），正在重建播放器…")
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
        LeanbackToastState.I.showToast("该线路无画面，正在自动切换线路")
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
        _urlOrder = IptvHealthRepository.orderUrlIndices(_currentIptv.urlList)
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
    private fun switchToBestUrl(reason: String) {
        val playingUrl = currentUrl() ?: return
        val currentScore = IptvHealthRepository.scoreOf(playingUrl)

        val bestUrlIdx = _urlOrder.firstOrNull { idx ->
            idx != _currentIptvUrlIdx &&
                    IptvHealthRepository.scoreOf(_currentIptv.urlList[idx]) > currentScore
        }
            // 无更高分时先试其它未沉底线路（分数可略低），仍受下方自动切源窗口限流
            ?: _urlOrder.firstOrNull { idx ->
                idx != _currentIptvUrlIdx &&
                        !IptvHealthRepository.isSunk(_currentIptv.urlList[idx])
            }

        if (bestUrlIdx == null) {
            // 音视频双轨缺失时重连同一条线路不可能恢复，直接结束单轨播放并持续提示
            if (reason == "无画面" || reason == "无声音") {
                stopAndNotifyAvIncomplete(reason)
                return
            }
            if (reconnectWithoutBetterCount >= Constants.LIVE_RECONNECT_MAX_WITHOUT_BETTER) {
                log.w("$reason，线路均不可用，已停止自动切换与重连")
                LeanbackToastState.I.showToast("线路均不可用，请手动选择线路")
                return
            }

            reconnectWithoutBetterCount++
            log.i("$reason，无更高分线路，静默重连当前线路（第 $reconnectWithoutBetterCount 次）")
            videoPlayerState.prepare(playingUrl)
            return
        }

        val now = System.currentTimeMillis()
        if (now - autoSwitchWindowStart > Constants.LIVE_AUTO_SWITCH_WINDOW) {
            autoSwitchWindowStart = now
            autoSwitchCount = 0
        }
        if (autoSwitchCount >= Constants.LIVE_AUTO_SWITCH_MAX_PER_WINDOW) {
            log.w(
                "$reason，自动切源已达上限" +
                        "（${Constants.LIVE_AUTO_SWITCH_MAX_PER_WINDOW} 次/分钟），停止自动切换"
            )
            LeanbackToastState.I.showToast("线路均不可用，请手动选择线路")
            return
        }

        autoSwitchCount++
        reconnectWithoutBetterCount = 0

        log.i("$reason，自动切换线路：${_currentIptvUrlIdx + 1} -> ${bestUrlIdx + 1}")
        LeanbackToastState.I.showToast("$reason，已自动切换线路")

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
            runCatching { IptvHealthRepository.probe(urlList, excludeUrl = currentUrl) }
                .onSuccess {
                    // 频道已切换时不再刷新排序，避免把上一个频道的顺序套到新频道上
                    if (_currentIptv.urlList === urlList) refreshUrlOrder()
                }
                .onFailure { log.e("直播源探活失败", it) }
        }
    }

    /**
     * 同步最新直播源分组列表（异步加载完成后调用）
     * 若当前还没有可播放频道（启动时列表为空），自动选择上次播放的频道并起播；
     * 已有频道在播时不打断播放
     */
    fun updateIptvGroupList(iptvGroupList: IptvGroupList) {
        this.iptvGroupList = iptvGroupList

        // 点播播放中不自动起播直播频道，避免直播源晚于点播加载完成时把点播顶掉
        if (_isVodPlayback) return
        if (iptvGroupList.iptvList.isEmpty()) return
        if (_currentIptv.urlList.isNotEmpty()) return

        changeCurrentIptv(iptvGroupList.iptvList.getOrElse(SP.iptvLastIptvIdx) {
            iptvGroupList.firstOrNull()?.iptvList?.firstOrNull() ?: Iptv()
        })
    }

    private fun getPrevIptv(): Iptv {

        val currentIndex = iptvGroupList.iptvIdx(_currentIptv)
        return iptvGroupList.iptvList.getOrElse(currentIndex - 1) {
            iptvGroupList.lastOrNull()?.iptvList?.lastOrNull() ?: Iptv()
        }
    }

    private fun getNextIptv(): Iptv {
        val currentIndex = iptvGroupList.iptvIdx(_currentIptv)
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
        }
        // 离开点播/换台时一并关掉网盘说明面板，避免它继续压在新界面上
        _vodPanBlockedRequest = null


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
        SP.iptvLastIptvIdx = iptvGroupList.iptvIdx(_currentIptv)

        // 没有可用播放地址时直接返回，避免下标越界闪退（例如直播源解析异常/为空）
        if (_currentIptv.urlList.isEmpty()) {
            _urlOrder = emptyList()
            return
        }

        _currentIptvUrlIdx = if (urlIdx == null) {
            // 优先从记忆中选择可播放的域名；没有记忆时按健康分取第一路高分线路（低分线路已沉底）
            val rememberedIdx = _currentIptv.urlList.indexOfFirst {
                SP.iptvPlayableHostList.contains(getUrlHost(it))
            }
            if (rememberedIdx >= 0) rememberedIdx
            else IptvHealthRepository.orderUrlIndices(_currentIptv.urlList).firstOrNull() ?: 0
        } else {
            (urlIdx + _currentIptv.urlList.size) % _currentIptv.urlList.size
        }

        val url = iptv.urlList[_currentIptvUrlIdx]
        log.d("播放${iptv.name}（${_currentIptvUrlIdx + 1}/${_currentIptv.urlList.size}）: $url")

        // 手动同频道切线路时明确提示「线路 X/N」，让用户清楚当前播的是第几路、共几路；
        // 自动切源已自行提示、换台（iptv 变化）由临时面板展示，这里都不重复弹
        if (!byAuto && urlIdx != null && iptv === _currentIptv && _currentIptv.urlList.size > 1) {
            LeanbackToastState.I.showToast("线路 ${_currentIptvUrlIdx + 1}/${_currentIptv.urlList.size}")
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

    /** ==================== 点播播放控制 ==================== */

    /**
     * 起播点播（详情页选集 / 搜索页线路）
     * 复用直播的同一个播放器，但进入点播态：屏蔽直播换台与自动切源，并开启断点续播
     */
    fun playVod(request: VodPlaybackRequest) {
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
        lastVodFaultUrl = null
        lastVodFaultAt = 0L
        _isVodPanelVisible = false
        _isQuickPanelVisible = false
        _isTempPanelVisible = false
        probeJob?.cancel()
        resetSwitchGuards()

        pendingVodSeekMs = request.startPositionMs.coerceAtLeast(0)
        lastVodProgressSaveAt = 0L
        lastSavedVodPositionMs = -1L
        // 起播新片/换线路时清空数字跳转输入、连续快进与倍速，避免上一次的状态残留
        cancelVodSeekInput()
        stopVodSeekRepeat()
        hideVodSeekBar()
        // 起播新片/换线路时倍速回到原速，避免上一次的倍速残留到下一部片
        _vodPlaybackSpeed = 1f
        videoPlayerState.setPlaybackSpeed(1f)
        videoPlayerState.prepare(request.playUrl)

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
     *    新线路优先沿用当前集下标，越界则回到第一集）；
     * 3. 全部线路都失败才进入失败态，由失败面板让用户手动换线路 / 选集 / 返回详情。
     */
    private fun handleVodLineFault(reason: String) {
        if (!_isVodPlayback) return

        val failedUrl = _vodRequest.playUrl
        val now = System.currentTimeMillis()
        if (failedUrl == lastVodFaultUrl && now - lastVodFaultAt < Constants.LIVE_FAULT_DEDUPE_INTERVAL) {
            return
        }
        lastVodFaultUrl = failedUrl
        lastVodFaultAt = now

        val nextLine = nextVodLine(_vodRequest)
        if (nextLine == null) {
            _isVodPlaybackFailed = true
            LeanbackToastState.I.showToast("$reason：全部线路均不可用，可按「确定」换线路或返回详情")
            log.w("点播全部线路播放失败：${_vodRequest.title}")
            return
        }

        LeanbackToastState.I.showToast("$reason，正在自动切换下一线路")
        // 不在播放器自己的错误回调里同步 prepare（避免重入），交给主线程协程下一帧执行
        val request = _vodRequest
        coroutineScope.launch { playVod(request.switchToLine(nextLine)) }
    }

    /** 手动「换线路」（失败面板按钮 / 点播失败态确认键） */
    fun retryVodNextLine() {
        if (!_isVodPlayback) return

        val nextLine = nextVodLine(_vodRequest)
        if (nextLine == null) {
            LeanbackToastState.I.showToast("没有其它可用线路，请返回详情换片源")
            return
        }

        lastVodFaultUrl = null
        lastVodFaultAt = 0L
        playVod(_vodRequest.switchToLine(nextLine))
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
        playVod(blocked.switchToLine(nextLine))
    }

    /** 关闭网盘说明面板（返回详情页由界面层负责跳转） */
    fun dismissVodPanNotice() {
        _vodPanBlockedRequest = null
    }

    /**
     * 切到指定线路：保留当前集下标（越界退回第一集），
     * 并把当前线路与新线路都移出候选，保证自动换线最多尝试「线路数量」次，不会无限循环
     *
     * 线路级兜底：若当前集在新线路上是需要网盘授权的分享链接/空地址（或者同名集只有占位地址），
     * 则改用该线路里第一条可直接播放的直链，避免「明明有直链却仍被拦下」。
     */
    private fun VodPlaybackRequest.switchToLine(line: VodPlayLine): VodPlaybackRequest {
        val targetIndex = episodeIndex.coerceIn(0, (line.episodes.size - 1).coerceAtLeast(0))
        val preferredEpisode = line.episodes.getOrNull(targetIndex)
        val targetEpisode = preferredEpisode
            ?.takeIf { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }
            ?: line.episodes.firstOrNull { VodPanPolicy.isPlayableEpisode(line.pan, it.url) }
            ?: preferredEpisode
            ?: line.episodes.first()

        val targetEpisodeIndex = line.episodes.indexOfFirst { it.url == targetEpisode.url }
            .takeIf { it >= 0 } ?: targetIndex

        return copy(
            lineName = line.name,
            playUrl = targetEpisode.url,
            episodes = line.episodes,
            episodeIndex = targetEpisodeIndex,
            startPositionMs = 0L,
            // 网盘标记必须跟着新线路走：否则从网盘线路切到普通线路后仍会被当成网盘站拦下
            pan = line.pan,
            lines = lines.filterNot { it.name == line.name || it.name == lineName },
        )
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
        // 无论单次还是长按连续快进都刷新进度条，让跳转过程实时可见
        showVodSeekBar(target, duration, deltaMs)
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
        LeanbackToastState.I.showToast(if (videoPlayerState.isPlaying) "继续播放" else "已暂停")
    }

    /**
     * 循环切换点播倍速（0.75x → 1.0x → 1.25x → 1.5x → 2.0x）
     * 倍速对直播流无意义，只在点播态可用；切到下一档立即生效并提示
     */
    fun cycleVodPlaybackSpeed() {
        if (!_isVodPlayback) return

        val speeds = Constants.VOD_PLAYBACK_SPEEDS
        val nextIndex = (speeds.indexOfFirst { it == _vodPlaybackSpeed } + 1)
            .let { if (it >= speeds.size || it <= 0) 0 else it }
        val next = speeds[nextIndex]
        _vodPlaybackSpeed = next
        videoPlayerState.setPlaybackSpeed(next)
        LeanbackToastState.I.showToast("倍速 ${formatSpeed(next)}")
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

        if (!_isVodPlayback) return

        saveVodProgress(force = true)
        _isVodPlayback = false
        _isVodPanelVisible = false
        _isVodPlaybackFailed = false
        _vodRequest = VodPlaybackRequest()
        pendingVodSeekMs = 0L
        cancelVodSeekInput()
        stopVodSeekRepeat()
        hideVodSeekBar()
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

    /** 就绪后执行一次断点续播定位 */
    private fun applyPendingVodSeek() {
        val position = pendingVodSeekMs
        pendingVodSeekMs = 0L
        if (position <= 0) return

        videoPlayerState.seekTo(position)
        log.i("点播断点续播：定位到 ${formatDuration(position)}")
    }

    /**
     * 点播进度落库（节流）
     * 只在点播态且有有效位置时写入，按「影片 key + 集 key」归并，换线路也能续播
     */
    private fun handleVodProgress(positionMs: Long, durationMs: Long) {
        if (!_isVodPlayback) return
        if (positionMs <= 0) return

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
            )
        )
    }
}

/** 点播快进/快退进度条快照：目标位置、总时长与方向，供浮层只读渲染 */
data class VodSeekBarState(
    val positionMs: Long,
    val durationMs: Long,
    val forward: Boolean,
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
}

private fun getUrlHost(url: String): String {
    return url.split("://").getOrElse(1) { "" }.split("/").firstOrNull() ?: url
}