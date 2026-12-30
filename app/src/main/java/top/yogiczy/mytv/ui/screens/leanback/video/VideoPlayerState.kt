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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackMedia3VideoPlayer
import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackVideoPlayer

/**
 * 播放器状态
 */
@Stable
class LeanbackVideoPlayerState(
    private val instance: LeanbackVideoPlayer,
    private val defaultAspectRatioProvider: () -> Float? = { null },
) {
    /** 视频宽高比 */
    var aspectRatio by mutableFloatStateOf(16f / 9f)

    /** 错误 */
    var error by mutableStateOf<String?>(null)

    /** 元数据 */
    var metadata by mutableStateOf(LeanbackVideoPlayer.Metadata())

    /** 播放意图（暂停/播放）：点播确认键切换播放暂停时用于展示正确状态 */
    var isPlaying by mutableStateOf(true)

    /**
     * 起播指定地址
     * @param live true=直播（收紧缓冲档位），false=点播（沿用 Media3 默认缓冲）
     */
    fun prepare(url: String, live: Boolean = true) {
        error = null
        isPlaying = true
        instance.prepare(url, live)
    }

    fun play() {
        instance.play()
        isPlaying = true
    }

    fun pause() {
        instance.pause()
        isPlaying = false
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
        instance.rebuild(url, live)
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
            val defaultAspectRatio = defaultAspectRatioProvider()

            if (defaultAspectRatio == null) {
                if (width > 0 && height > 0) aspectRatio = width.toFloat() / height
            } else {
                aspectRatio = defaultAspectRatio
            }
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
        instance.release()
    }
}

@Composable
fun rememberLeanbackVideoPlayerState(
    defaultAspectRatioProvider: () -> Float? = { null },
): LeanbackVideoPlayerState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val state = remember {
        LeanbackVideoPlayerState(
            LeanbackMedia3VideoPlayer(context, coroutineScope),
            defaultAspectRatioProvider = defaultAspectRatioProvider,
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
            if (event == Lifecycle.Event.ON_RESUME) {
                state.play()
            } else if (event == Lifecycle.Event.ON_STOP) {
                state.pause()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    return state
}
