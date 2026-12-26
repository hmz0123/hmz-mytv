package top.yogiczy.mytv.ui.screens.leanback.video.player

import android.content.Context
import android.net.Uri
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.util.EventLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yogiczy.mytv.TlsTrustOverride
import top.yogiczy.mytv.ui.utils.SP
import androidx.media3.common.PlaybackException as Media3PlaybackException

@OptIn(UnstableApi::class)
class LeanbackMedia3VideoPlayer(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
) : LeanbackVideoPlayer(coroutineScope) {
    /**
     * 播放器实例
     * 注意：这里必须是可变的——「有声无画」兜底需要整个重建实例（renderer、Surface 绑定、
     * 视频解码器都要重建），只重设 MediaSource 无法让被禁用的 video renderer 复活
     */
    private var videoPlayer = newPlayer()

    /** 当前绑定的 SurfaceView：重建播放器后需要重新绑定，否则新实例没有输出面（只剩声音） */
    private var surfaceView: SurfaceView? = null

    /** 本次起播后是否已经渲染过视频帧（onRenderedFirstFrame），用于判定「有声无画」 */
    private var hasRenderedVideoFrame = false

    /** 视频帧看门狗：持续没有视频帧但音频正常时触发兜底，起播时重置 */
    private var noVideoFrameWatchdogJob: Job? = null

    /** 本次起播的视频轨分辨率与解码器名（每次起播重置，避免上一条线路的旧值参与 4K 判定） */
    private var activeVideoWidth = 0
    private var activeVideoHeight = 0
    private var activeVideoDecoder = ""

    /** 本次起播是否已上报「4K 落到软解、放弃本线路」，同一故障只上报一次 */
    private var decoderFallbackRejected = false

    private fun newPlayer() = ExoPlayer.Builder(
        context,
        DefaultRenderersFactory(context)
            .setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
            // 硬解失败（初始化失败/解码失败）时自动降级到下一个可用解码器（通常是软解），
            // 不再出现「硬解报错直接黑屏」；项目规范第 1 条要求
            // 注意 1：decoderFallback 是全局开关，无法按分辨率动态关闭，所以 4K 片源落到软解后
            //        由 [rejectSoftwareDecodeForUhd] 主动放弃本线路换线，1080p 及以下继续用软解兜底
            // 注意 2：降级成功但视频轨不可用时 ExoPlayer 不会报错，只会静默只剩音频，
            //        这种情况由下方 noVideoFrameWatchdog 兜底重建/切源
            .setEnableDecoderFallback(true),
    ).build().apply {
        playWhenReady = true
    }

    private fun attachPlayerListeners(player: ExoPlayer) {
        player.addListener(playerListener)
        player.addAnalyticsListener(metadataListener)
        player.addAnalyticsListener(eventLogger)
    }

    private val contentTypeAttempts = mutableMapOf<Int, Boolean>()

    /** 已经因证书不受信任而按域名放开并重试过的域名，避免无限重试 */
    private val sslRetriedHosts = mutableSetOf<String>()
    private var updatePositionJob: Job? = null

    @OptIn(UnstableApi::class)
    private fun prepare(uri: Uri, contentType: Int? = null) {
        // 新一次起播：清空上一条线路的视频轨信息与「已拒绝软解」标记，避免旧值误判
        activeVideoWidth = 0
        activeVideoHeight = 0
        activeVideoDecoder = ""
        decoderFallbackRejected = false

        val dataSourceFactory =
            DefaultDataSource.Factory(context, DefaultHttpDataSource.Factory().apply {
                setUserAgent(SP.videoPlayerUserAgent)
                setConnectTimeoutMs(SP.videoPlayerLoadTimeout.toInt())
                setReadTimeoutMs(SP.videoPlayerLoadTimeout.toInt())
                setKeepPostFor302Redirects(true)
                setAllowCrossProtocolRedirects(true)
            })

        val mediaItem = MediaItem.fromUri(uri)

        val mediaSource = when (val type = contentType ?: Util.inferContentType(uri)) {
            C.CONTENT_TYPE_HLS -> {
                HlsMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
            }

            C.CONTENT_TYPE_RTSP -> {
                RtspMediaSource.Factory().createMediaSource(mediaItem)
            }

            C.CONTENT_TYPE_OTHER -> {
                ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
            }

            else -> {
                triggerError(
                    PlaybackException.UNSUPPORTED_TYPE.copy(
                        errorCodeName = "${PlaybackException.UNSUPPORTED_TYPE.message}_$type"
                    )
                )
                null
            }
        }

        if (mediaSource != null) {
            contentTypeAttempts[contentType ?: Util.inferContentType(uri)] = true
            videoPlayer.setMediaSource(mediaSource)
            // 重新起播时恢复播放意图：点播暂停后切集/换线路不应保持暂停状态
            videoPlayer.playWhenReady = true
            // 换台/换线路时重新绑定输出面：上一次 stop/重建后 Surface 可能已与 renderer 解绑，
            // 不解绑时会出现「有声音没画面」或停在上一帧
            surfaceView?.let { videoPlayer.setVideoSurfaceView(it) }
            videoPlayer.prepare()
            triggerPrepared()
            // 每次起播都重置「无视频帧」看门狗
            startNoVideoFrameWatchdog()
        }
        updatePositionJob?.cancel()
        updatePositionJob = null
    }

    /**
     * 启动「有声无画」看门狗
     * 判定条件见 [isAudioOnlyStall]；起播宽限期后每 1 秒复查一次，命中即回调一次后退出。
     * 典型场景：4K/HDR 直播流超出该机解码能力，硬解初始化失败被 decoderFallback 静默跳过只剩音频轨；
     * 或连续快速换台时同一个 player 实例复用，video renderer 被禁用。
     */
    private fun startNoVideoFrameWatchdog() {
        hasRenderedVideoFrame = false
        noVideoFrameWatchdogJob?.cancel()
        noVideoFrameWatchdogJob = coroutineScope.launch {
            // 先给足缓冲与首帧解码时间，避免把正常起播误判成无画面
            delay(NO_VIDEO_FRAME_TIMEOUT_MS)
            while (true) {
                if (isAudioOnlyStall()) {
                    triggerNoVideoFrame()
                    return@launch
                }
                delay(1000)
            }
        }
    }

    /**
     * 判定「有声无画」
     * 1. 已 READY 且允许播放（排除还没起播/暂停）；
     * 2. 音频解码器已初始化（排除整体没起来的黑屏）；
     * 3. 媒体里确实存在视频轨（纯音频流如广播频道不做兜底）；
     * 4. 起播至今没有任何视频帧渲染回调 —— 视频轨存在却一帧都没出，
     *    说明选轨/解码器初始化被静默跳过（硬解降级后 renderer disabled）。
     *
     * 已经因「4K 落到软解」上报过换线时不再兜底：那时重建成软解也一样放不动。
     */
    private fun isAudioOnlyStall(): Boolean {
        if (decoderFallbackRejected) return false
        if (hasRenderedVideoFrame) return false
        if (videoPlayer.playbackState != Player.STATE_READY) return false
        if (!videoPlayer.playWhenReady) return false
        if (metadata.audioDecoder.isEmpty()) return false

        return videoPlayer.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
    }

    /**
     * 4K 及以上内容落到软解时放弃本线路（不降软解，改走换线）
     *
     * 判定见 [DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode]：分辨率超出软解能力
     * 且当前解码器是软解，两个条件同时成立才算「硬解已失败、软解也放不动」。
     * 该机软解上限约 2048x2048，4K 软解只会更卡或直接无画面，因此交给上层走既有换线流程：
     * 点播 handleVodLineFault / retryVodNextLine，直播 switchToBestUrl。
     * 1080p 及以下即使落到软解也不会触发，软解兜底保持原样。
     */
    private fun rejectSoftwareDecodeForUhd() {
        if (decoderFallbackRejected) return
        if (!DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode(
                activeVideoWidth,
                activeVideoHeight,
                activeVideoDecoder,
            )
        ) return

        decoderFallbackRejected = true
        val size = "${activeVideoWidth}x$activeVideoHeight"
        log.w("4K 内容落到软解（$size / $activeVideoDecoder），放弃软解兜底并换线")
        triggerDecoderUnsupported("4K 超出本机软解能力（$size）")
    }

    private val playerListener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            triggerResolution(videoSize.width, videoSize.height)
        }

        // 暂停/退到后台时不再做 4 秒卡顿判定，避免后台反复切源
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            triggerPlayIntent(playWhenReady)
        }

        override fun onPlayerError(ex: Media3PlaybackException) {
            val currentUri = videoPlayer.currentMediaItem?.localConfiguration?.uri
            val sslHost = currentUri?.host

            // 证书不受系统信任（自签/过期/域名不符）：只按该域名放开校验后重试一次，
            // 不再像以前那样在启动时全局关闭 TLS，影响面被限制在这一个源上
            if (currentUri != null && sslHost != null && ex.isSslTrustFailure()
                && sslRetriedHosts.add(sslHost)
            ) {
                TlsTrustOverride.allowHost(sslHost)
                log.w("线路证书不受信任，已按域名放开校验并重试: $sslHost")
                prepare(currentUri)
                return
            }

            // 如果是直播加载位置错误，尝试重新播放
            if (ex.errorCode == Media3PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                videoPlayer.seekToDefaultPosition()
                videoPlayer.prepare()
            }
            // 当解析容器不支持时，尝试使用其他解析容器
            else if (ex.errorCode == Media3PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
                if (currentUri != null) {
                    if (contentTypeAttempts[C.CONTENT_TYPE_HLS] != true) {
                        prepare(currentUri, C.CONTENT_TYPE_HLS)
                    } else if (contentTypeAttempts[C.CONTENT_TYPE_OTHER] != true) {
                        prepare(currentUri, C.CONTENT_TYPE_OTHER)
                    } else {
                        triggerError(PlaybackException.UNSUPPORTED_TYPE)
                    }
                }
            } else {
                triggerError(
                    PlaybackException(ex.errorCodeName, ex.errorCode)
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_BUFFERING) {
                triggerError(null)
                triggerBuffering(true)
            } else if (playbackState == Player.STATE_READY) {
                triggerReady()
                // 就绪后按当前播放意图开始卡顿计时（缓冲卡住超过 4 秒同样会被判定卡顿）
                triggerPlayIntent(videoPlayer.playWhenReady)

                updatePositionJob?.cancel()
                updatePositionJob = coroutineScope.launch {
                    triggerCurrentPosition(-1)
                    while (true) {
                        val position = videoPlayer.currentPosition
                        triggerCurrentPosition(position)
                        // 每秒回报一次进度，点播断点续播据此落库（直播侧不使用）
                        triggerProgress(
                            positionMs = position,
                            durationMs = videoPlayer.duration.coerceAtLeast(0),
                        )
                        delay(1000)
                    }
                }
            } else if (playbackState == Player.STATE_IDLE) {
                triggerPlayIntent(false)
            }

            if (playbackState != Player.STATE_BUFFERING) {
                triggerBuffering(false)
            }
        }
    }

    private val metadataListener = @UnstableApi object : AnalyticsListener {
        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            activeVideoWidth = format.width
            activeVideoHeight = format.height
            metadata = metadata.copy(
                videoMimeType = format.sampleMimeType ?: "",
                videoWidth = format.width,
                videoHeight = format.height,
                videoColor = format.colorInfo?.toLogString() ?: "",
                // TODO 帧率、比特率目前是从tag中获取，有的返回空，后续需要实时计算
                videoFrameRate = format.frameRate,
                videoBitrate = format.bitrate,
            )
            triggerMetadata(metadata)
            // 自适应码流可能在播放中从 1080p 切到 4K，这里也要复查一次
            rejectSoftwareDecodeForUhd()
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            activeVideoDecoder = decoderName
            metadata = metadata.copy(videoDecoder = decoderName)
            triggerMetadata(metadata)
            // 硬解初始化失败被 decoderFallback 静默换成软解时，这里能拿到软解名
            rejectSoftwareDecodeForUhd()
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            metadata = metadata.copy(
                audioMimeType = format.sampleMimeType ?: "",
                audioChannels = format.channelCount,
                audioSampleRate = format.sampleRate,
            )
            triggerMetadata(metadata)
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            metadata = metadata.copy(audioDecoder = decoderName)
            triggerMetadata(metadata)
        }

        /** 真正有视频帧渲染到 Surface 才算「有画面」，用于区分「有声无画」 */
        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long,
        ) {
            hasRenderedVideoFrame = true
        }
    }

    private val eventLogger = EventLogger()

    override fun initialize() {
        super.initialize()
        attachPlayerListeners(videoPlayer)
    }

    override fun release() {
        noVideoFrameWatchdogJob?.cancel()
        noVideoFrameWatchdogJob = null
        videoPlayer.removeListener(playerListener)
        videoPlayer.removeAnalyticsListener(metadataListener)
        videoPlayer.removeAnalyticsListener(eventLogger)
        videoPlayer.release()
        super.release()
    }

    /**
     * 重建播放器实例并用同一个地址重新起播（「有声无画」兜底）
     *
     * 为什么不复用旧实例：硬解初始化失败后被 decoderFallback 静默跳过时，
     * ExoPlayer 的 video renderer 已处于 disabled 状态，仅重设 MediaSource 不会重新选轨；
     * 连续快速换台也可能让旧实例的 Surface/解码器停留在异常状态。
     * 这里整个换掉 player，并重新绑定当前 SurfaceView，再按原地址起播。
     *
     * 必须在主线程调用（ExoPlayer 只能在创建它的线程上操作）。
     */
    override fun rebuild(url: String) {
        val oldPlayer = videoPlayer
        videoPlayer = newPlayer()
        attachPlayerListeners(videoPlayer)
        runCatching { oldPlayer.removeListener(playerListener) }
        runCatching { oldPlayer.release() }
        surfaceView?.let { videoPlayer.setVideoSurfaceView(it) }
        prepare(url)
    }

    @UnstableApi
    override fun prepare(url: String) {
        contentTypeAttempts.clear()
        sslRetriedHosts.clear()
        prepare(Uri.parse(url))
    }

    override fun play() {
        videoPlayer.play()
    }

    override fun pause() {
        videoPlayer.pause()
    }

    override fun seekTo(positionMs: Long) {
        videoPlayer.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun setPlaybackSpeed(speed: Float) {
        // 倍速对直播流（m3u8 直播 / RTSP）无意义甚至可能导致卡顿，仅点播态由上层调用
        videoPlayer.setPlaybackSpeed(speed.coerceIn(0.25f, 3f))
    }

    override fun currentPosition(): Long = videoPlayer.currentPosition.coerceAtLeast(0)

    override fun duration(): Long = videoPlayer.duration.coerceAtLeast(0)

    override fun isPlaying(): Boolean = videoPlayer.isPlaying

    override fun setVideoSurfaceView(surfaceView: SurfaceView) {
        // 记录输出面：重建播放器 / 换台时需要重新绑定，避免新实例没有画面输出
        this.surfaceView = surfaceView
        videoPlayer.setVideoSurfaceView(surfaceView)
    }
}

/**
 * 「有声无画」判定阈值（毫秒）：起播后超过该时间仍没有任何视频帧渲染，
 * 且音频已正常解码，就认为画面异常（4K/HDR 硬解被降级跳过、换台时 renderer 被禁用）
 */
private const val NO_VIDEO_FRAME_TIMEOUT_MS = 8000L

/**
 * 判断播放异常是否由 TLS 证书/主机名校验失败引起（沿 cause 链最多查 8 层）
 * 命中后只对该域名放开校验并重试，避免误把普通网络错误当成证书问题
 */
private fun Throwable.isSslTrustFailure(): Boolean {
    var cause: Throwable? = this
    var depth = 0

    while (cause != null && depth < 8) {
        when (cause) {
            is javax.net.ssl.SSLPeerUnverifiedException,
            is javax.net.ssl.SSLHandshakeException,
            is java.security.cert.CertificateException -> return true
        }
        cause = cause.cause
        depth++
    }

    return false
}
