package top.yogiczy.mytv.ui.screens.leanback.video.player

import android.content.Context
import android.net.Uri
import android.util.Log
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
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.util.EventLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yogiczy.mytv.TlsTrustOverride
import top.yogiczy.mytv.ui.screens.leanback.video.LeanbackPlayerRegistry
import top.yogiczy.mytv.ui.utils.SP
import androidx.media3.common.PlaybackException as Media3PlaybackException

@OptIn(UnstableApi::class)
class LeanbackMedia3VideoPlayer(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
) : LeanbackVideoPlayer(coroutineScope) {
    // 声明顺序即执行顺序：必须先于下面的 videoPlayer 初始化执行，
    // 保证「新建播放器实例前强制 release 旧实例」，杜绝旧实例在后台继续出声（幽灵声音）
    init {
        LeanbackPlayerRegistry.registerPlayer(this)
    }

    /**
     * 播放器实例
     * 注意：这里必须是可变的——「有声无画」兜底需要整个重建实例（renderer、Surface 绑定、
     * 视频解码器都要重建），只重设 MediaSource 无法让被禁用的 video renderer 复活
     */
    private var videoPlayer = newPlayer()

    /** 看门狗判定条件诊断只打印一次，避免每秒刷日志 */
    private var noVideoFrameDiagnosed = false
    private var noAudioFrameDiagnosed = false

    /** 当前绑定的 SurfaceView：重建播放器后需要重新绑定，否则新实例没有输出面（只剩声音） */
    private var surfaceView: SurfaceView? = null

    /**
     * 当前 player 是否已绑定输出面：重复 setVideoSurfaceView 会让电视 vsyncbridge
     * 执行 Wrapper_disconnect / MISVP_Close 断开显示窗口，导致视频解码器释放且不再恢复（只剩声音）
     */
    private var surfaceViewBound = false

    /** 触发过「有声无画」、需要软解优先的线路地址：按线路记忆并落 SP，重启后仍然生效 */
    private val softwareDecodeUrls = LinkedHashSet(SP.videoPlayerSoftwareDecodeUrlList)

    /**
     * 历史上真实渲染出视频帧的线路地址：用于「先有画面、中途视频轨消失」的诊断与判定
     *
     * 真机取证（江苏卫视）：TS/PES 持续报 Unexpected start code prefix 后，PMT 不再包含视频轨，
     * currentTracks 里 hasVideoTrack=false，原看门狗都要求 hasVideoTrack=true 而全部失效，
     * 造成无限有声黑屏、永不自动换线。音视频双轨门禁下纯音频流同样判为异常，
     * 该记忆主要用于区分「起播即无视频」与「中途丢视频轨」以便日志定位。
     */
    private val videoSeenUrls = LinkedHashSet<String>()

    /** 当前底层 player 是否处于软解优先模式 */
    private var softwareDecodeEnabled = false

    /** 已因「易绿屏 Format Profile」自动切过软解的线路：同一次播放不重复重建，用户手动切回硬解也尊重 */
    private var greenScreenProfileHandledUrl: String? = null

    /**
     * 当前播放器实例使用的缓冲档位：true=直播档（收紧起播缓冲与缓冲上限），false=点播档（沿用 Media3 默认）
     * LoadControl 只能在构建实例时指定，因此档位变化时走 [replacePlayer] 重建
     */
    private var liveProfile = true

    /** 本次起播后是否已经渲染过视频帧（onRenderedFirstFrame），用于判定「有声无画」 */
    private var hasRenderedVideoFrame = false

    /** 视频解码器输出帧计数心跳：识别「先有画面、中途视频输出归零」的有声黑屏 */
    private var videoCounters: DecoderCounters? = null
    private var lastRenderedOutputCount = -1
    private var lastVideoOutputAtMs = 0L

    /** 视频帧看门狗：持续没有视频帧但音频正常时触发兜底，起播时重置 */
    private var noVideoFrameWatchdogJob: Job? = null

    /** 本次起播的视频轨分辨率与解码器名（每次起播重置，避免上一条线路的旧值参与 4K 判定） */
    private var activeVideoWidth = 0
    private var activeVideoHeight = 0
    private var activeVideoDecoder = ""

    /** 本次起播是否已上报「4K 落到软解、放弃本线路」，同一故障只上报一次 */
    private var decoderFallbackRejected = false

    /** 是否已释放：release 可能被 onDispose / onDestroy / 注册表重复触发，必须幂等 */
    private var released = false

    private fun newPlayer(preferSoftwareDecode: Boolean = false, live: Boolean = true) = ExoPlayer.Builder(
        context,
        DefaultRenderersFactory(context)
            .setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
            // 硬解失败（初始化失败/解码失败）时自动降级到下一个可用解码器（通常是软解），
            // 不再出现「硬解报错直接黑屏」；项目规范第 1 条要求
            // 注意 1：decoderFallback 是全局开关，无法按分辨率动态关闭，所以 4K 片源落到软解后
            //        由 [rejectSoftwareDecodeForUhd] 主动放弃本线路换线，1080p 及以下继续用软解兜底
            // 注意 2：降级成功但视频轨不可用时 ExoPlayer 不会报错，只会静默只剩音频，
            //        这种情况由下方 noVideoFrameWatchdog 兜底重建/切源
            .setEnableDecoderFallback(true)
            .apply {
                // 硬解未报错却始终不出帧（如本机 HEVC 硬解输出绑定失败）时，
                // 由看门狗重建并启用官方软解优先选择器，落实「1080p 及以下保留软解兜底」
                if (preferSoftwareDecode) {
                    setMediaCodecSelector(MediaCodecSelector.PREFER_SOFTWARE)
                }
            },
    ).apply {
        // 缓冲档位：直播收紧起播缓冲与缓冲上限（切台首帧更快、内存占用更小），点播沿用 Media3 默认
        PlaybackBufferProfile.of(live)?.let { setLoadControl(buildLoadControl(it)) }
    }.build().apply {
        playWhenReady = true
    }

    /** 按档位构建 LoadControl（参数合法性由 [PlaybackBufferProfile.isValid] 保证） */
    private fun buildLoadControl(durations: BufferDurations): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                durations.minBufferMs,
                durations.maxBufferMs,
                durations.bufferForPlaybackMs,
                durations.bufferForPlaybackAfterRebufferMs,
            )
            .build()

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
        // 清空上一条线路的解码器名，避免旧值让新线路的「有画无声」判定失效
        metadata = metadata.copy(audioDecoder = "", videoDecoder = "")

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
            // 仅在播放器尚未绑定输出面时绑定一次：同一实例上重复 setVideoSurfaceView
            // 会触发电视显示窗口断开（Wrapper_disconnect），造成视频解码停止、只剩音频
            if (!surfaceViewBound) {
                surfaceView?.let {
                    videoPlayer.setVideoSurfaceView(it)
                    surfaceViewBound = true
                }
            }
            videoPlayer.prepare()
            triggerPrepared()
            // 每次起播都重置「无视频帧」看门狗与视频输出心跳
            lastRenderedOutputCount = -1
            lastVideoOutputAtMs = 0L
            startNoVideoFrameWatchdog()
        }
        updatePositionJob?.cancel()
        updatePositionJob = null
    }

    /**
     * 启动「音视频双轨完整性」看门狗（直播与点播统一生效）
     *
     * 策略：玩家要求画面与声音同时存在，不允许「有声无画」或「有画无声」默默播放。
     * 起播宽限 [NO_VIDEO_FRAME_TIMEOUT_MS] 后每 1 秒复查一次，命中即回调一次后退出：
     * - [isAudioOnlyStall] / [isMidPlaybackVideoStall] → [triggerNoVideoFrame]（缺画面，含纯音频流、视频轨消失）
     * - [isMissingAudioTrack] → [triggerNoAudioFrame]（缺声音，画面正常但无音频轨）
     */
    private fun startNoVideoFrameWatchdog() {
        hasRenderedVideoFrame = false
        noVideoFrameDiagnosed = false
        noAudioFrameDiagnosed = false
        noVideoFrameWatchdogJob?.cancel()
        noVideoFrameWatchdogJob = coroutineScope.launch {
            // 先给足缓冲与首帧解码时间，避免把正常起播误判成无画面/无声音
            delay(NO_VIDEO_FRAME_TIMEOUT_MS)
            while (true) {
                // 以视频解码器渲染输出计数作为帧心跳：正常播放持续增长，PES 损坏/解码停摆则冻结
                val rendered = videoCounters?.renderedOutputBufferCount ?: 0
                if (rendered != lastRenderedOutputCount) {
                    lastRenderedOutputCount = rendered
                    lastVideoOutputAtMs = System.currentTimeMillis()
                }
                if (videoPlayer.playbackState == Player.STATE_READY && videoPlayer.playWhenReady) {
                    if (isAudioOnlyStall() || isMidPlaybackVideoStall()) {
                        triggerNoVideoFrame()
                        return@launch
                    }
                    if (isMissingAudioTrack()) {
                        triggerNoAudioFrame()
                        return@launch
                    }
                }
                delay(1000)
            }
        }
    }

    /** 当前线路历史上是否曾真实出过画面（用于视频轨中途消失的判定） */
    private fun currentUrlHadVideo(): Boolean {
        val url = videoPlayer.currentMediaItem?.localConfiguration?.uri?.toString() ?: return false
        return synchronized(videoSeenUrls) { url in videoSeenUrls }
    }

    /** 当前轨道是否仍存在视频轨 */
    private fun hasVideoTrackNow(): Boolean = videoPlayer.currentTracks.groups.any {
        it.type == C.TRACK_TYPE_VIDEO
    }

    /** 音频是否仍在正常解码（用于排除整路断流/已暂停） */
    private fun isAudioActive(): Boolean = metadata.audioDecoder.isNotEmpty() ||
            videoPlayer.currentTracks.groups.any {
                it.type == C.TRACK_TYPE_AUDIO && it.isSelected
            }

    /**
     * 判定「中途失画」：曾渲染过视频帧，但最近 [NO_VIDEO_FRAME_TIMEOUT_MS] 内
     * 视频解码器渲染输出计数不再增长，同时音频仍在正常解码（典型：HLS TS/PES 分片损坏、
     * 视频轨从 PMT 中消失）。原 [isAudioOnlyStall] 只覆盖「从未出帧」，
     * 无法识别播一会后视频停摆或视频轨被移除的场景。
     */
    private fun isMidPlaybackVideoStall(): Boolean {
        if (decoderFallbackRejected || !hasRenderedVideoFrame) return false
        if (videoPlayer.playbackState != Player.STATE_READY || !videoPlayer.playWhenReady) return false
        if (!isAudioActive()) return false
        // 音视频双轨门禁：音频正常但视频输出停摆即异常，不再豁免纯音频流
        val silentMs = System.currentTimeMillis() - lastVideoOutputAtMs
        val stalled = lastVideoOutputAtMs > 0 && silentMs >= NO_VIDEO_FRAME_TIMEOUT_MS
        if (stalled && !noVideoFrameDiagnosed) {
            noVideoFrameDiagnosed = true
            Log.w(
                "Media3VideoPlayer",
                "检测到中途失画(视频输出停滞): url=${videoPlayer.currentMediaItem?.localConfiguration?.uri}, " +
                        "renderedOutput=$lastRenderedOutputCount, silentMs=$silentMs, " +
                        "hasVideoTrack=${hasVideoTrackNow()}, hadVideoBefore=${currentUrlHadVideo()}"
            )
        }
        return stalled
    }

    /**
     * 判定「有声无画」（直播与点播统一生效）
     * 1. 已 READY 且允许播放（排除还没起播/暂停）；
     * 2. 音频解码器已初始化或存在已选中音轨；
     * 3. 起播至今没有任何视频帧渲染回调 —— 包括「线路本身无视频轨（如江苏卫视纯音频 HLS）」
     *    与「视频轨存在但选轨/解码器被静默跳过」两类。
     *
     * 按用户要求，播放器要求画面与声音同时存在，因此不再对纯音频流豁免：
     * 音频正常却长时间无画面，一律交由上层重建或换线并明确提示。
     * 已经因「4K 落到软解」上报过换线时不再兜底：那时重建成软解也一样放不动。
     */
    private fun isAudioOnlyStall(): Boolean {
        if (decoderFallbackRejected) return false
        if (hasRenderedVideoFrame) return false
        if (videoPlayer.playbackState != Player.STATE_READY) return false
        if (!videoPlayer.playWhenReady) return false
        // 音频正常：解码器名已知，或存在已选中的音轨（避免 metadata 事件漏报导致看门狗失效）
        val audioActive = isAudioActive()
        if (!audioActive && !noVideoFrameDiagnosed) {
            noVideoFrameDiagnosed = true
            Log.w(
                "Media3VideoPlayer",
                "无画面判定未触发(音频也未就绪): audioDecoder=${metadata.audioDecoder}, " +
                        "hasVideoTrack=${hasVideoTrackNow()}, state=${videoPlayer.playbackState}, " +
                        "playWhenReady=${videoPlayer.playWhenReady}"
            )
        }
        return audioActive
    }

    /**
     * 判定「有画无声」：视频已持续渲染，但超过宽限期始终没有音频轨/音频解码器。
     * 与 [isAudioOnlyStall] 对称，落实直播/点播画面与声音同时存在的要求。
     */
    private fun isMissingAudioTrack(): Boolean {
        if (!hasRenderedVideoFrame) return false
        if (isAudioActive()) return false
        if (!noAudioFrameDiagnosed) {
            noAudioFrameDiagnosed = true
            Log.w(
                "Media3VideoPlayer",
                "检测到有画无声: url=${videoPlayer.currentMediaItem?.localConfiguration?.uri}, " +
                        "renderedOutput=$lastRenderedOutputCount, " +
                        "hasAudioTrack=${videoPlayer.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }}"
            )
        }
        return true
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

    /**
     * 已知易绿屏的 Format Profile 自动走软解（判定见 [GreenScreenProfilePolicy]）
     *
     * 不在 AnalyticsListener 回调里直接释放 player：发到主线程下一帧再重建，
     * 避免在 ExoPlayer 回调栈中 release 自身。同一线路只自动切一次，用户手动切回硬解后不再抢回控制权。
     */
    private fun detectGreenScreenProneProfile(format: Format) {
        if (softwareDecodeEnabled || released) return
        if (!GreenScreenProfilePolicy.isProne(
                format.codecs,
                format.sampleMimeType,
                format.initializationData.firstOrNull(),
            )
        ) return
        // 4K 及以上落软解违反解码器兜底策略，仍走既有的换线流程
        if (DecoderFallbackPolicy.exceedsSoftDecodeCapability(format.width, format.height)) return

        val url = videoPlayer.currentMediaItem?.localConfiguration?.uri?.toString() ?: return
        if (greenScreenProfileHandledUrl == url) return
        greenScreenProfileHandledUrl = url
        log.w("检测到电视硬解易绿屏档位（${format.codecs ?: format.sampleMimeType}），直接切软解: $url")
        // 显式用 Dispatchers.Main（非 immediate）：保证一定 post 到下一帧，不在此回调栈内释放 player
        coroutineScope.launch(Dispatchers.Main) {
            runCatching { setDecoderMode(url, true, liveProfile) }
                .onFailure { log.e("易绿屏档位切软解失败", it) }
        }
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

            // 播放地址失效（防盗链 token 过期 / 源站下架）：重连同一地址永远无效，
            // 交给上层标记失效（24 小时）并直接换线，不走普通故障的静默重连
            if (ex.isHttpAddressExpired()) {
                triggerError(PlaybackException.URL_EXPIRED)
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
            } else if (playbackState == Player.STATE_ENDED) {
                // 直播流「意外结束」：源站截断 / 防盗链过期时，ExoPlayer 播完已缓存切片就会进入 ENDED，
                // 既不报错也不推进位置。直播立即停掉位置心跳与卡顿判定（避免 4 秒后再重复报一次「卡顿」），
                // 并把结束事件交给上层立刻换线；点播 ENDED 属于正常播完，心跳与进度落库保持原样。
                if (liveProfile) {
                    updatePositionJob?.cancel()
                    updatePositionJob = null
                    triggerPlayIntent(false)
                }
                triggerEnded()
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
            // H.264 High 10 等档位在本机硬解下会「声音正常、画面全绿」，Media3 不报错、
            // 8 秒无画看门狗也不会触发；命中即写软解记忆名单并直接走软解（4K 仍按换线策略处理）
            detectGreenScreenProneProfile(format)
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
            videoPlayer.currentMediaItem?.localConfiguration?.uri?.toString()?.let { url ->
                synchronized(videoSeenUrls) {
                    videoSeenUrls.add(url)
                    // 上限保护：避免长期运行累积过多线路地址
                    while (videoSeenUrls.size > 64) {
                        videoSeenUrls.remove(videoSeenUrls.first())
                    }
                }
            }
        }

        override fun onVideoEnabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: DecoderCounters,
        ) {
            videoCounters = decoderCounters
        }

        override fun onVideoDisabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: DecoderCounters,
        ) {
            videoCounters = null
        }
    }

    private val eventLogger = EventLogger()

    // 放在所有监听器属性之后执行：首次起播可能在 initialize() 之前发生，
    // 若等 DisposableEffect 再注册会漏掉 onAudioDecoderInitialized，导致「有声无画」看门狗永不触发
    init {
        attachPlayerListeners(videoPlayer)
    }

    override fun initialize() {
        super.initialize()
        // 监听器已在构造完成后的 init 块中挂载，这里不重复注册（避免重复 EventLogger 与回调）
    }

    override fun release() {
        // 幂等：Compose onDispose、Activity onDestroy 与进程级注册表都可能触发释放，重复释放必须安全
        if (released) return
        released = true

        // 位置心跳必须一并取消：否则 release 之后协程仍在每秒读已释放的 player，既是幽灵声音的隐患也可能崩溃
        updatePositionJob?.cancel()
        updatePositionJob = null
        noVideoFrameWatchdogJob?.cancel()
        noVideoFrameWatchdogJob = null
        runCatching { videoPlayer.removeListener(playerListener) }
        runCatching { videoPlayer.removeAnalyticsListener(metadataListener) }
        runCatching { videoPlayer.removeAnalyticsListener(eventLogger) }
        runCatching { videoPlayer.release() }
        LeanbackPlayerRegistry.unregisterPlayer(this)
        super.release()
    }

    /**
     * 退到后台：停掉「音视频双轨」看门狗与位置心跳
     * 后台不做卡顿/双轨判定，避免在后台反复触发换线与重新起播（幽灵声音的根源之一）
     */
    override fun stopBackgroundWork() {
        updatePositionJob?.cancel()
        updatePositionJob = null
        noVideoFrameWatchdogJob?.cancel()
        noVideoFrameWatchdogJob = null
        super.stopBackgroundWork()
    }

    /**
     * 回到前台：恢复位置心跳（进度落库与卡顿判定依赖它）
     *
     * 只恢复心跳、不重启「音视频双轨」看门狗：看门狗以「起播后是否出过视频帧」为判据，
     * 中途重启会把已出过帧的播放误判成「有声无画」；它在下一次起播（prepare）时自然会重新计时。
     */
    override fun resumeBackgroundWork() {
        if (released) return
        if (videoPlayer.playbackState != Player.STATE_READY) return
        if (updatePositionJob?.isActive == true) return

        updatePositionJob = coroutineScope.launch {
            triggerCurrentPosition(-1)
            while (true) {
                val position = videoPlayer.currentPosition
                triggerCurrentPosition(position)
                triggerProgress(
                    positionMs = position,
                    durationMs = videoPlayer.duration.coerceAtLeast(0),
                )
                delay(1000)
            }
        }
    }

    /**
     * 是否仍在等待首帧：仍未就绪（BUFFERING / IDLE）且仍打算播放
     *
     * 供基类首帧超时（[top.yogiczy.mytv.data.utils.Constants.VIDEO_PLAYER_FIRST_FRAME_TIMEOUT_WITH_VIDEO_TRACK]）判定；
     * 暂停/退到后台时不参与判定，避免误触发换线。
     *
     * 线路本身没有视频轨（纯音频/广播流）时返回 false：不触发首帧超时，
     * 交给 8 秒「有声无画」看门狗按「无画面」处理，避免两套机制重复/过早介入。
     */
    override fun isWaitingForFirstFrame(): Boolean {
        if (!videoPlayer.playWhenReady) return false
        if (videoPlayer.playbackState == Player.STATE_READY) return false
        return hasVideoTrackNow()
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
    /** 替换底层 player 实例（输出面由下一次 prepare 按幂等规则统一绑定一次） */
    private fun replacePlayer(preferSoftwareDecode: Boolean, live: Boolean = liveProfile) {
        val oldPlayer = videoPlayer
        videoPlayer = newPlayer(preferSoftwareDecode, live)
        attachPlayerListeners(videoPlayer)
        runCatching { oldPlayer.removeListener(playerListener) }
        runCatching { oldPlayer.release() }
        surfaceViewBound = false
        softwareDecodeEnabled = preferSoftwareDecode
        liveProfile = live
    }

    override fun rebuild(url: String, live: Boolean) {
        // 仅在 1080p 及以下启用软解优先（4K 及以上仍由 DecoderFallbackPolicy 放弃本线路换线）
        val preferSoftwareDecode = !DecoderFallbackPolicy.exceedsSoftDecodeCapability(
            activeVideoWidth, activeVideoHeight
        )
        if (preferSoftwareDecode) rememberSoftwareDecodeUrl(url)
        replacePlayer(preferSoftwareDecode, live)
        prepare(url, live)
    }

    /** 记忆一条需要软解优先的线路（去重 + 上限 + 落 SP），重启后沿用同一解码器模式 */
    private fun rememberSoftwareDecodeUrl(url: String) {
        val updated = synchronized(softwareDecodeUrls) {
            val next = SoftwareDecodePreference.remember(softwareDecodeUrls.toList(), url)
            softwareDecodeUrls.clear()
            softwareDecodeUrls.addAll(next)
            SP.videoPlayerSoftwareDecodeUrlList = next
            next
        }
        log.i("线路已加入软解记忆名单（${updated.size} 条）: $url")
    }

    override fun isSoftwareDecode(url: String): Boolean =
        synchronized(softwareDecodeUrls) { url in softwareDecodeUrls }

    /**
     * 播放控制菜单「解码器：硬解 / 软解（绿屏修复）」的共用入口
     *
     * 切软解：立即写 SP 记忆名单并用软解优先选择器重建当前地址（下次重启自动沿用）；
     * 切硬解：从名单移除并恢复硬解优先。4K 及以上不降软解，按 [DecoderFallbackPolicy] 走换线策略。
     */
    override fun setDecoderMode(url: String, preferSoftwareDecode: Boolean, live: Boolean) {
        val allowed = !DecoderFallbackPolicy.exceedsSoftDecodeCapability(
            activeVideoWidth, activeVideoHeight
        )
        val soft = preferSoftwareDecode && allowed
        synchronized(softwareDecodeUrls) {
            val next = if (soft) {
                SoftwareDecodePreference.remember(softwareDecodeUrls.toList(), url)
            } else {
                // 4K 或用户切回硬解：都不保留软解记忆
                SoftwareDecodePreference.forget(softwareDecodeUrls.toList(), url)
            }
            softwareDecodeUrls.clear()
            softwareDecodeUrls.addAll(next)
            SP.videoPlayerSoftwareDecodeUrlList = next
        }
        replacePlayer(soft, live)
        prepare(url, live)
    }

    @UnstableApi
    override fun prepare(url: String, live: Boolean) {
        contentTypeAttempts.clear()
        sslRetriedHosts.clear()
        // 按线路自动切换硬解/软解实例：换到其它频道自动恢复硬解优先，
        // 切回曾触发「有声无画」的线路才沿用软解；
        // 缓冲档位（直播/点播）变化时同样需要重建：LoadControl 只能在构建实例时指定
        val needSoftwareDecode = synchronized(softwareDecodeUrls) { url in softwareDecodeUrls }
        if (needSoftwareDecode != softwareDecodeEnabled || live != liveProfile) {
            replacePlayer(needSoftwareDecode, live)
        }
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
        // 同一输出面已绑定时跳过：Compose AndroidView.update 每次重组都会调用此方法，
        // 重复绑定会断开电视显示窗口并释放视频解码器（只剩声音）
        if (surfaceViewBound && this.surfaceView === surfaceView) return
        this.surfaceView = surfaceView
        videoPlayer.setVideoSurfaceView(surfaceView)
        surfaceViewBound = true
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

/**
 * 判断播放异常是否属于「播放地址失效」（沿 cause 链最多查 8 层）
 *
 * 只认 401/403/404/410：防盗链 token 过期、源站下架线路；重连同一地址永远无效，
 * 因此交由上层标记失效并直接换线。408/429 属于临时限流、5xx 属于源站故障，仍按普通故障处理。
 */
private fun Throwable.isHttpAddressExpired(): Boolean {
    var cause: Throwable? = this
    var depth = 0

    while (cause != null && depth < 8) {
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            val code = cause.responseCode
            return code == 401 || code == 403 || code == 404 || code == 410
        }
        cause = cause.cause
        depth++
    }

    return false
}
