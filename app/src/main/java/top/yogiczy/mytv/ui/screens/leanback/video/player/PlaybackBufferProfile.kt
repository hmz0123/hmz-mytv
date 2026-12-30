package top.yogiczy.mytv.ui.screens.leanback.video.player

import top.yogiczy.mytv.data.utils.Constants

/**
 * 一档缓冲参数（毫秒），字段含义与 Media3 `DefaultLoadControl` 一致
 */
internal data class BufferDurations(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
)

/**
 * 播放缓冲档位（纯数据，可单测）
 *
 * 背景：项目原先完全没有定制 LoadControl，直播与点播都走 Media3 默认
 * （起播缓冲 2500ms、缓冲上限 50 秒）。切台首帧要等满 2.5 秒缓冲，
 * 50 秒的缓冲上限在 3GB 内存电视上也是不必要的常驻占用。
 *
 * 档位划分：
 * - 直播：收紧起播缓冲与缓冲上限（见 [Constants] 里的 LIVE_* 常量），换取更快的切台首帧与更小的内存占用；
 * - 点播：返回 null，**沿用 Media3 默认**，不改动既有观看行为（点播拖动/续播依赖更长的缓冲）。
 *
 * 本文件只用 Kotlin 标准库与项目常量，判定逻辑可直接单测。
 */
internal object PlaybackBufferProfile {

    /** 直播档：起播更快、缓冲上限更小 */
    val LIVE = BufferDurations(
        minBufferMs = Constants.LIVE_MIN_BUFFER_MS,
        maxBufferMs = Constants.LIVE_MAX_BUFFER_MS,
        bufferForPlaybackMs = Constants.LIVE_BUFFER_FOR_PLAYBACK_MS,
        bufferForPlaybackAfterRebufferMs = Constants.LIVE_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    )

    /** 点播档：null 表示不定制，沿用 Media3 默认 */
    val VOD: BufferDurations? = null

    /**
     * 按内容类型取缓冲档位
     * @param live true=直播（收紧缓冲），false=点播（保持默认）
     */
    fun of(live: Boolean): BufferDurations? = if (live) LIVE else VOD

    /**
     * 参数是否满足 `DefaultLoadControl` 的约束（不满足时 Media3 会直接抛 IllegalArgumentException）
     * 约束：minBufferMs 不小于两个起播阈值，且 maxBufferMs 不小于 minBufferMs。
     */
    fun isValid(durations: BufferDurations): Boolean =
        durations.bufferForPlaybackMs > 0 &&
                durations.bufferForPlaybackAfterRebufferMs > 0 &&
                durations.minBufferMs >= durations.bufferForPlaybackMs &&
                durations.minBufferMs >= durations.bufferForPlaybackAfterRebufferMs &&
                durations.maxBufferMs >= durations.minBufferMs
}
