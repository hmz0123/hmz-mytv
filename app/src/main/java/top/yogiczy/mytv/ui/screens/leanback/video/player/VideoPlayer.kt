package top.yogiczy.mytv.ui.screens.leanback.video.player

import android.view.SurfaceView
import androidx.media3.common.PlaybackException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Loggable

abstract class LeanbackVideoPlayer(
    private val coroutineScope: CoroutineScope,
) : Loggable() {
    private var loadTimeoutJob: Job? = null
    private var firstFrameTimeoutJob: Job? = null
    private var cutoffTimeoutJob: Job? = null
    private var currentPosition = -1L

    /** 播放意图：暂停/退到后台时为 false，此时不做卡顿判定，避免后台误判反复切源 */
    private var playIntent = false

    protected var metadata = Metadata()

    open fun initialize() {
        clearAllListeners()
    }

    open fun release() {
        loadTimeoutJob?.cancel()
        loadTimeoutJob = null
        firstFrameTimeoutJob?.cancel()
        firstFrameTimeoutJob = null
        cutoffTimeoutJob?.cancel()
        cutoffTimeoutJob = null
        clearAllListeners()
    }

    /**
     * 退到后台时停掉本播放器的计时任务（加载超时 / 首帧超时 / 卡顿判定）
     *
     * 后台既不该继续出声，也不该继续做卡顿判定（否则会在后台反复触发换线并重新起播）。
     * 回到前台后由上层重新起播或恢复播放时再重新计时。
     */
    open fun stopBackgroundWork() {
        loadTimeoutJob?.cancel()
        loadTimeoutJob = null
        firstFrameTimeoutJob?.cancel()
        firstFrameTimeoutJob = null
        cutoffTimeoutJob?.cancel()
        cutoffTimeoutJob = null
    }

    /**
     * 回到前台时恢复被 [stopBackgroundWork] 停掉的心跳
     * 默认空实现：只有需要后台/前台切换的播放器才覆盖
     */
    open fun resumeBackgroundWork() = Unit

    /**
     * 起播指定地址
     *
     * @param live true=直播（使用收紧的直播缓冲档位：首帧更快、缓冲上限更小），
     *             false=点播（沿用 Media3 默认缓冲，不改动既有观看行为）
     */
    abstract fun prepare(url: String, live: Boolean = true)

    abstract fun play()

    abstract fun pause()

    /** 跳转到指定播放位置（毫秒）：点播快进/快退、断点续播使用 */
    abstract fun seekTo(positionMs: Long)

    /** 设置播放倍速（点播刷剧用，1.0 为原速） */
    abstract fun setPlaybackSpeed(speed: Float)

    /** 当前播放位置（毫秒），未知时返回 0 */
    abstract fun currentPosition(): Long

    /** 当前媒体总时长（毫秒），直播或未知时返回 0 */
    abstract fun duration(): Long

    /** 当前是否处于播放状态 */
    abstract fun isPlaying(): Boolean

    abstract fun setVideoSurfaceView(surfaceView: SurfaceView)

    /**
     * 重建播放器实例并用同一个地址重新起播（「有声无画」兜底）
     * 说明：硬解初始化失败被 enableDecoderFallback 静默跳过、或快速换台时同一个 player
     * 复用导致 video renderer 被禁用后，只有换一个全新的 player 才能重新完成选轨与解码器初始化
     */
    abstract fun rebuild(url: String, live: Boolean = true)

    /** 当前线路是否处于软解优先模式（播放控制菜单据此显示「硬解 / 软解」） */
    abstract fun isSoftwareDecode(url: String): Boolean

    /**
     * 手动切换解码器：写「需要软解优先」持久名单，并用新的解码器模式重建当前地址。
     * 直播与点播共用同一入口，由 [live] 决定是否使用收紧的直播缓冲档位。
     */
    abstract fun setDecoderMode(url: String, preferSoftwareDecode: Boolean, live: Boolean = true)

    private val onResolutionListeners = mutableListOf<(width: Int, height: Int) -> Unit>()
    private val onErrorListeners = mutableListOf<(error: PlaybackException?) -> Unit>()
    private val onReadyListeners = mutableListOf<() -> Unit>()
    private val onBufferingListeners = mutableListOf<(buffering: Boolean) -> Unit>()
    private val onPreparedListeners = mutableListOf<() -> Unit>()
    private val onMetadataListeners = mutableListOf<(metadata: Metadata) -> Unit>()
    private val onCutoffListeners = mutableListOf<() -> Unit>()

    /** 播放进度回调（位置, 时长）：点播断点续播按此持久化进度 */
    private val onProgressListeners = mutableListOf<(positionMs: Long, durationMs: Long) -> Unit>()

    /** 「有声无画」回调：已就绪、音频正常，但长时间没有任何视频帧被渲染，或线路本身无视频轨 */
    private val onNoVideoFrameListeners = mutableListOf<() -> Unit>()

    /** 「有画无声」回调：已就绪、视频持续渲染，但始终没有音频轨/音频解码器 */
    private val onNoAudioFrameListeners = mutableListOf<() -> Unit>()

    /** 「解码能力不足」回调：4K 内容硬解失败后落到软解，上层应直接换线而不是继续软解 */
    private val onDecoderUnsupportedListeners = mutableListOf<(reason: String) -> Unit>()

    /**
     * 「播放结束」回调（`Player.STATE_ENDED`）
     *
     * 直播流因源站截断 / 防盗链过期而播完已缓存切片时，ExoPlayer 会进入 ENDED 且**不报任何错误**，
     * 只能靠上层显式监听才能立刻换线；点播 ENDED 属于正常播完，由上层忽略。
     */
    private val onEndedListeners = mutableListOf<() -> Unit>()

    private fun clearAllListeners() {
        onResolutionListeners.clear()
        onErrorListeners.clear()
        onReadyListeners.clear()
        onBufferingListeners.clear()
        onPreparedListeners.clear()
        onMetadataListeners.clear()
        onCutoffListeners.clear()
        onProgressListeners.clear()
        onNoVideoFrameListeners.clear()
        onNoAudioFrameListeners.clear()
        onDecoderUnsupportedListeners.clear()
        onEndedListeners.clear()
    }

    protected fun triggerEnded() {
        onEndedListeners.forEach { it() }
    }

    protected fun triggerResolution(width: Int, height: Int) {
        onResolutionListeners.forEach { it(width, height) }
    }

    protected fun triggerError(error: PlaybackException?) {
        onErrorListeners.forEach { it(error) }
        if(error != PlaybackException.LOAD_TIMEOUT) {
            loadTimeoutJob?.cancel()
            loadTimeoutJob = null
        }
        // 任何明确错误都意味着本次起播已经结束：首帧计时随之取消（与加载超时互斥，先到者生效）
        if (error != null) {
            firstFrameTimeoutJob?.cancel()
            firstFrameTimeoutJob = null
        }
    }

    protected fun triggerReady() {
        onReadyListeners.forEach { it() }
        loadTimeoutJob?.cancel()
        firstFrameTimeoutJob?.cancel()
        firstFrameTimeoutJob = null
    }

    protected fun triggerBuffering(buffering: Boolean) {
        onBufferingListeners.forEach { it(buffering) }
    }

    protected fun triggerPrepared() {
        onPreparedListeners.forEach { it() }
        loadTimeoutJob?.cancel()
        loadTimeoutJob = coroutineScope.launch {
            delay(SP.videoPlayerLoadTimeout)
            triggerError(PlaybackException.LOAD_TIMEOUT)
        }

        // 首帧超时：时长由具体播放器按轨道情况给出（无视频轨的纯音频/广播流不启用，交给 8 秒看门狗）
        firstFrameTimeoutJob?.cancel()
        val firstFrameTimeout = firstFrameTimeoutMs()
        firstFrameTimeoutJob = if (firstFrameTimeout > 0) coroutineScope.launch {
            delay(firstFrameTimeout)
            if (isWaitingForFirstFrame()) {
                triggerError(PlaybackException.FIRST_FRAME_TIMEOUT)
            }
        } else {
            null
        }

        cutoffTimeoutJob?.cancel()
        cutoffTimeoutJob = null
    }

    /**
     * 首帧超时时长（毫秒）：由具体播放器按轨道情况给出，返回 <= 0 表示本次起播不启用首帧超时
     */
    protected open fun firstFrameTimeoutMs(): Long =
        Constants.VIDEO_PLAYER_FIRST_FRAME_TIMEOUT_WITH_VIDEO_TRACK

    /**
     * 当前是否仍在等待首帧（未就绪）
     *
     * 由具体播放器实现，首帧超时据此判定；默认返回 false（等价于不启用首帧超时），
     * 避免影响未实现该能力的播放器。
     */
    protected open fun isWaitingForFirstFrame(): Boolean = false

    protected fun triggerMetadata(metadata: Metadata) {
        onMetadataListeners.forEach { it(metadata) }
    }

    /** 播放进度心跳：每秒一次，供点播持久化断点 */
    protected fun triggerProgress(positionMs: Long, durationMs: Long) {
        onProgressListeners.forEach { it(positionMs, durationMs) }
    }

    /** 触发「有声无画」事件（只在线路缺视频或没有视频帧渲染时触发，具体兜底策略由上层决定） */
    protected fun triggerNoVideoFrame() {
        onNoVideoFrameListeners.forEach { it() }
    }

    /** 触发「有画无声」事件（画面正常但线路缺音频轨） */
    protected fun triggerNoAudioFrame() {
        onNoAudioFrameListeners.forEach { it() }
    }

    /**
     * 触发「解码能力不足」事件（4K 内容硬解失败后落到软解）
     * 上层据此直接走既有换线流程（点播换线路 / 直播切高分源），不再依赖软解兜底
     */
    protected fun triggerDecoderUnsupported(reason: String) {
        onDecoderUnsupportedListeners.forEach { it(reason) }
    }

    /**
     * 更新播放意图（playWhenReady）：暂停/退到后台时取消卡顿计时
     */
    protected fun triggerPlayIntent(playWhenReady: Boolean) {
        playIntent = playWhenReady
        if (!playWhenReady) {
            cutoffTimeoutJob?.cancel()
            cutoffTimeoutJob = null
        }
    }

    /**
     * 播放位置心跳
     * 位置超过 [Constants.LIVE_STALL_TIMEOUT]（4 秒）没有推进即判定为卡顿（含缓冲卡住、画面冻住），
     * 触发 onCutoff 回调；只有「打算播放」时才计时，暂停与退到后台期间不参与判定
     */
    protected fun triggerCurrentPosition(newPosition: Long) {
        if (currentPosition != newPosition) {
            cutoffTimeoutJob?.cancel()
            cutoffTimeoutJob = coroutineScope.launch {
                delay(Constants.LIVE_STALL_TIMEOUT)
                if (playIntent) onCutoffListeners.forEach { it() }
            }
        }
        currentPosition = newPosition
    }

    fun onResolution(listener: (width: Int, height: Int) -> Unit) {
        onResolutionListeners.add(listener)
    }

    fun onError(listener: (error: PlaybackException?) -> Unit) {
        onErrorListeners.add(listener)
    }

    fun onReady(listener: () -> Unit) {
        onReadyListeners.add(listener)
    }

    fun onBuffering(listener: (buffering: Boolean) -> Unit) {
        onBufferingListeners.add(listener)
    }

    fun onPrepared(listener: () -> Unit) {
        onPreparedListeners.add(listener)
    }

    fun onMetadata(listener: (metadata: Metadata) -> Unit) {
        onMetadataListeners.add(listener)
    }

    fun onCutoff(listener: () -> Unit) {
        onCutoffListeners.add(listener)
    }

    fun onProgress(listener: (positionMs: Long, durationMs: Long) -> Unit) {
        onProgressListeners.add(listener)
    }

    fun onNoVideoFrame(listener: () -> Unit) {
        onNoVideoFrameListeners.add(listener)
    }

    fun onNoAudioFrame(listener: () -> Unit) {
        onNoAudioFrameListeners.add(listener)
    }

    /** 「播放结束」回调：直播用于识别「流意外结束」，点播由上层忽略 */
    fun onEnded(listener: () -> Unit) {
        onEndedListeners.add(listener)
    }

    /** 「解码能力不足」回调（4K 落到软解）：由上层决定换到哪条线路 */
    fun onDecoderUnsupported(listener: (reason: String) -> Unit) {
        onDecoderUnsupportedListeners.add(listener)
    }

    data class PlaybackException(
        val errorCodeName: String,
        val errorCode: Int,
    ) : Exception(errorCodeName) {
        companion object {
            val UNSUPPORTED_TYPE =
                PlaybackException("UNSUPPORTED_TYPE", 10002)
            val LOAD_TIMEOUT =
                PlaybackException("LOAD_TIMEOUT", 10003)

            /** 首帧超时：prepare 后迟迟没有出首帧（未就绪），交由上层换线 */
            val FIRST_FRAME_TIMEOUT =
                PlaybackException("FIRST_FRAME_TIMEOUT", 10004)

            /** 播放地址失效（HTTP 401/403/404/410）：重连同一地址永远无效，上层应标记失效并直接换线 */
            val URL_EXPIRED =
                PlaybackException("URL_EXPIRED", 10005)
        }
    }

    /** 元数据 */
    data class Metadata(
        /** 视频编码 */
        val videoMimeType: String = "",
        /** 视频宽度 */
        val videoWidth: Int = 0,
        /** 视频高度 */
        val videoHeight: Int = 0,
        /** 视频颜色 */
        val videoColor: String = "",
        /** 视频帧率 */
        val videoFrameRate: Float = 0f,
        /** 视频比特率 */
        val videoBitrate: Int = 0,
        /** 视频解码器 */
        val videoDecoder: String = "",

        /** 音频编码 */
        val audioMimeType: String = "",
        /** 音频通道 */
        val audioChannels: Int = 0,
        /** 音频采样率 */
        val audioSampleRate: Int = 0,
        /** 音频解码器 */
        val audioDecoder: String = "",
    )
}