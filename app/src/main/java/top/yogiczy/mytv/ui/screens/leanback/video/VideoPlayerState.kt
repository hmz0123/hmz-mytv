package top.yogiczy.mytv.ui.screens.leanback.video

import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackMedia3VideoPlayer
import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackVideoPlayer
import top.yogiczy.mytv.ui.utils.SP

/**
 * 播放器状态
 */
@Stable
class LeanbackVideoPlayerState(
    private val instance: LeanbackVideoPlayer,
    private val screenSizeProvider: () -> Pair<Int, Int> = { 0 to 0 },
) {
    /** 视频宽高比（SurfaceView 容器比例，宽/高） */
    var aspectRatio by mutableFloatStateOf(
        VideoAspectRatioPolicy.resolve(
            mode = VideoAspectRatioStore.mode.value,
            videoAspectRatio = null,
            screenWidthDp = 0,
            screenHeightDp = 0,
        )
    )

    /** 当前画面比例档位（与全局设置/快捷面板/暂停栏/选集面板共用同一真源） */
    var aspectRatioMode by mutableStateOf(VideoAspectRatioStore.mode.value)
        private set

    /** 当前片源真实宽高比（onVideoSizeChanged 更新）：切回「原始」时立即恢复，不等下一次回调 */
    private var sourceAspectRatio: Float? = null

    /** 切换画面比例档位：立即重算容器比例（不重建播放器、不打断播放） */
    fun applyAspectRatioMode(mode: SP.VideoPlayerAspectRatio) {
        aspectRatioMode = mode
        refreshAspectRatio()
    }

    /** 按当前档位 + 片源真实宽高比 + 屏幕尺寸重算容器宽高比 */
    private fun refreshAspectRatio() {
        val (screenWidthDp, screenHeightDp) = screenSizeProvider()
        aspectRatio = VideoAspectRatioPolicy.resolve(
            mode = aspectRatioMode,
            videoAspectRatio = sourceAspectRatio,
            screenWidthDp = screenWidthDp,
            screenHeightDp = screenHeightDp,
        )
    }

    /** 错误 */
    var error by mutableStateOf<String?>(null)

    /** 元数据 */
    var metadata by mutableStateOf(LeanbackVideoPlayer.Metadata())

    /** 播放意图（暂停/播放）：点播确认键切换播放暂停时用于展示正确状态 */
    var isPlaying by mutableStateOf(true)

    /** 当前线路是否处于软解优先模式：播放控制菜单（直播/点播通用）据此显示「硬解 / 软解」 */
    var isSoftwareDecode by mutableStateOf(false)
        private set

    /**
     * 本次暂停是否由「退到后台」自动触发
     * ON_RESUME 只恢复这类暂停，绝不覆盖用户手动按确认键造成的暂停
     */
    private var pausedByBackground = false

    /**
     * 起播指定地址
     * @param live true=直播（收紧缓冲档位），false=点播（沿用 Media3 默认缓冲）
     */
    fun prepare(url: String, live: Boolean = true) {
        error = null
        isPlaying = true
        pausedByBackground = false
        instance.prepare(url, live)
        isSoftwareDecode = instance.isSoftwareDecode(url)
    }

    fun play() {
        instance.play()
        isPlaying = true
        pausedByBackground = false
    }

    fun pause() {
        instance.pause()
        isPlaying = false
        // 用户/上层主动暂停：回到前台时不得自动恢复
        pausedByBackground = false
    }

    /**
     * 退到后台立即暂停（onPause）
     * 标记为「后台自动暂停」，回到前台时可自动恢复；不会覆盖用户手动暂停的状态
     */
    fun pauseForBackground() {
        if (!isPlaying) return
        instance.pause()
        isPlaying = false
        pausedByBackground = true
    }

    /** 回到前台：仅恢复由后台自动暂停的播放，用户手动暂停保持暂停 */
    fun resumeIfPausedByBackground() {
        if (!pausedByBackground) return
        pausedByBackground = false
        instance.play()
        isPlaying = true
    }

    /** 退到后台：停止看门狗与位置心跳（后台不做卡顿/双轨判定） */
    fun stopBackgroundWork() {
        instance.stopBackgroundWork()
    }

    /** 回到前台：恢复位置心跳（进度落库与卡顿判定依赖它） */
    fun resumeBackgroundWork() {
        instance.resumeBackgroundWork()
    }

    /**
     * 展示持续可见的播放失败提示（不触发 onError 回调，避免重新进入故障切换链路）
     * 用于音视频双轨缺失且频道无其它可用线路时，明确中止单轨播放并告知用户换台
     */
    fun showPlaybackError(message: String) {
        error = message
    }

    /** 播放/暂停切换（点播确认键） */
    fun togglePlay() {
        if (isPlaying) pause() else play()
    }

    fun seekTo(positionMs: Long) {
        instance.seekTo(positionMs)
    }

    /** 设置播放倍速（点播刷剧用） */
    fun setPlaybackSpeed(speed: Float) {
        instance.setPlaybackSpeed(speed)
    }

    fun currentPosition(): Long = instance.currentPosition()

    fun duration(): Long = instance.duration()

    fun setVideoSurfaceView(surfaceView: SurfaceView) {
        instance.setVideoSurfaceView(surfaceView)
    }

    /** 重建播放器实例后再起播同一地址（直播「有声无画」兜底） */
    fun rebuild(url: String, live: Boolean = true) {
        error = null
        isPlaying = true
        pausedByBackground = false
        instance.rebuild(url, live)
        isSoftwareDecode = instance.isSoftwareDecode(url)
    }

    /**
     * 手动切换硬解/软解（绿屏修复）：写持久记忆名单并用新的解码器模式重建当前地址。
     * 状态从播放器实例回读，4K 及以上被 [top.yogiczy.mytv.ui.screens.leanback.video.player.DecoderFallbackPolicy]
     * 拒绝降软解时菜单仍显示硬解，避免出现「按了却没生效」的假状态。
     */
    fun setDecoderMode(url: String, preferSoftwareDecode: Boolean, live: Boolean = true) {
        error = null
        isPlaying = true
        pausedByBackground = false
        instance.setDecoderMode(url, preferSoftwareDecode, live)
        isSoftwareDecode = instance.isSoftwareDecode(url)
    }

    private val onReadyListeners = mutableListOf<() -> Unit>()
    private val onErrorListeners = mutableListOf<() -> Unit>()
    private val onCutoffListeners = mutableListOf<() -> Unit>()
    private val onProgressListeners = mutableListOf<(positionMs: Long, durationMs: Long) -> Unit>()
    private val onNoVideoFrameListeners = mutableListOf<() -> Unit>()
    private val onNoAudioFrameListeners = mutableListOf<() -> Unit>()

    /** 「解码能力不足」（4K 落到软解）回调：交给上层直接换线 */
    private val onDecoderUnsupportedListeners = mutableListOf<(reason: String) -> Unit>()

    /** 「播放结束」回调：直播用于识别「流意外结束」，点播由上层忽略 */
    private val onEndedListeners = mutableListOf<() -> Unit>()

    /** 视频尺寸回调（首帧 onVideoSizeChanged）：点播据此识别 4:3 老画幅并优选宽屏线路 */
    private val onResolutionListeners = mutableListOf<(width: Int, height: Int) -> Unit>()

    /** 视频尺寸回调（宽, 高）：首帧出画时触发，用于画幅判定 */
    fun onResolution(listener: (width: Int, height: Int) -> Unit) {
        onResolutionListeners.add(listener)
    }

    fun onReady(listener: () -> Unit) {
        onReadyListeners.add(listener)
    }

    fun onError(listener: () -> Unit) {
        onErrorListeners.add(listener)
    }

    fun onCutoff(listener: () -> Unit) {
        onCutoffListeners.add(listener)
    }

    fun onProgress(listener: (positionMs: Long, durationMs: Long) -> Unit) {
        onProgressListeners.add(listener)
    }

    /** 「有声无画」回调：交给上层决定重建播放器还是切换线路 */
    fun onNoVideoFrame(listener: () -> Unit) {
        onNoVideoFrameListeners.add(listener)
    }

    /** 「有画无声」回调：交给上层自动切换其它音视频双全的线路 */
    fun onNoAudioFrame(listener: () -> Unit) {
        onNoAudioFrameListeners.add(listener)
    }

    /** 「解码能力不足」（4K 落到软解）回调：交给上层直接换线，不做软解兜底 */
    fun onDecoderUnsupported(listener: (reason: String) -> Unit) {
        onDecoderUnsupportedListeners.add(listener)
    }

    /** 「播放结束」回调：直播用于识别「流意外结束」（源站截断 / 防盗链过期），点播保持现状 */
    fun onEnded(listener: () -> Unit) {
        onEndedListeners.add(listener)
    }

    fun initialize() {
        instance.initialize()
        instance.onResolution { width, height ->
            // 只记录片源真实宽高比，不覆盖用户/全局选择的档位（换台、换片源分辨率后比例不被冲掉）
            if (width > 0 && height > 0) sourceAspectRatio = width.toFloat() / height
            refreshAspectRatio()

            // 上层（点播）据此识别 4:3 老画幅并优选宽屏线路
            onResolutionListeners.forEach { it.invoke(width, height) }
        }
        instance.onError { ex ->
            error = if (ex != null) "${ex.errorCodeName}(${ex.errorCode})"
            else null

            if (error != null) onErrorListeners.forEach { it.invoke() }

        }
        instance.onReady { onReadyListeners.forEach { it.invoke() } }
        instance.onBuffering { if (it) error = null }
        instance.onPrepared { }
        instance.onMetadata { metadata = it }
        instance.onCutoff { onCutoffListeners.forEach { it.invoke() } }
        instance.onProgress { positionMs, durationMs ->
            onProgressListeners.forEach { it.invoke(positionMs, durationMs) }
        }
        instance.onNoVideoFrame { onNoVideoFrameListeners.forEach { it.invoke() } }
        instance.onNoAudioFrame { onNoAudioFrameListeners.forEach { it.invoke() } }
        instance.onDecoderUnsupported { reason ->
            onDecoderUnsupportedListeners.forEach { it.invoke(reason) }
        }
        instance.onEnded { onEndedListeners.forEach { it.invoke() } }
    }

    fun release() {
        onReadyListeners.clear()
        onErrorListeners.clear()
        onCutoffListeners.clear()
        onProgressListeners.clear()
        onNoVideoFrameListeners.clear()
        onNoAudioFrameListeners.clear()
        onDecoderUnsupportedListeners.clear()
        onEndedListeners.clear()
        onResolutionListeners.clear()
        LeanbackPlayerRegistry.unregisterState(this)
        instance.release()
    }
}

@Composable
fun rememberLeanbackVideoPlayerState(): LeanbackVideoPlayerState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val coroutineScope = rememberCoroutineScope()
    val state = remember {
        LeanbackVideoPlayerState(
            LeanbackMedia3VideoPlayer(context, coroutineScope),
            // 自动拉伸档位按当前屏幕宽高计算（配置变化时由刷新逻辑重新读取最新 configuration）
            screenSizeProvider = {
                configuration.screenWidthDp to configuration.screenHeightDp
            },
        )
    }

    DisposableEffect(Unit) {
        state.initialize()

        onDispose {
            state.release()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // 回到前台：只恢复「由后台自动暂停」的播放，用户手动暂停保持暂停；
                // 同时恢复被 onStop 停掉的位置心跳（否则进度不再落库、卡顿不再判定）
                Lifecycle.Event.ON_RESUME -> {
                    LeanbackPlayerRegistry.onForeground()
                    state.resumeIfPausedByBackground()
                    state.resumeBackgroundWork()
                }

                // TV 待机 / 退到桌面往往只触发 ON_PAUSE：必须立即暂停，否则后台继续出声
                Lifecycle.Event.ON_PAUSE -> {
                    LeanbackPlayerRegistry.onBackground()
                    state.pauseForBackground()
                }

                // onStop：停掉看门狗与心跳，后台不再做卡顿/双轨判定（进度落库由 Activity 侧收尾）
                Lifecycle.Event.ON_STOP -> {
                    LeanbackPlayerRegistry.onBackground()
                    state.pauseForBackground()
                    state.stopBackgroundWork()
                }

                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    return state
}
