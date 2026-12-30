package top.yogiczy.mytv.ui.screens.leanback.video.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放缓冲档位测试
 *
 * 核心约束：
 * 1. 直播档参数必须满足 DefaultLoadControl 的合法性约束（否则 Media3 构造时直接抛异常）；
 * 2. 直播档起播缓冲与缓冲上限都要比 Media3 默认更小（首帧更快、内存更省）；
 * 3. 点播档不得定制，沿用 Media3 默认，避免改动既有观看行为。
 */
class PlaybackBufferProfileTest {

    /** Media3 DefaultLoadControl 的默认值，仅用于对比 */
    private val media3DefaultBufferForPlaybackMs = 2500
    private val media3DefaultMaxBufferMs = 50_000

    @Test
    fun `直播档参数满足 DefaultLoadControl 约束`() {
        assertTrue(PlaybackBufferProfile.isValid(PlaybackBufferProfile.LIVE))
    }

    @Test
    fun `直播档比 Media3 默认更快更省`() {
        val live = PlaybackBufferProfile.LIVE

        assertTrue(live.bufferForPlaybackMs < media3DefaultBufferForPlaybackMs)
        assertTrue(live.maxBufferMs < media3DefaultMaxBufferMs)
        // 重缓冲阈值同样不应大于默认的 5000ms
        assertTrue(live.bufferForPlaybackAfterRebufferMs <= 5000)
    }

    @Test
    fun `点播档沿用 Media3 默认`() {
        assertNull(PlaybackBufferProfile.of(live = false))
        assertEquals(PlaybackBufferProfile.LIVE, PlaybackBufferProfile.of(live = true))
    }

    @Test
    fun `非法参数被识别`() {
        // 缓冲下限小于起播缓冲
        assertFalse(
            PlaybackBufferProfile.isValid(
                BufferDurations(
                    minBufferMs = 1000,
                    maxBufferMs = 20_000,
                    bufferForPlaybackMs = 2000,
                    bufferForPlaybackAfterRebufferMs = 2000,
                )
            )
        )
        // 缓冲上限小于缓冲下限
        assertFalse(
            PlaybackBufferProfile.isValid(
                BufferDurations(
                    minBufferMs = 10_000,
                    maxBufferMs = 5_000,
                    bufferForPlaybackMs = 1200,
                    bufferForPlaybackAfterRebufferMs = 2000,
                )
            )
        )
        // 起播缓冲必须为正
        assertFalse(
            PlaybackBufferProfile.isValid(
                BufferDurations(
                    minBufferMs = 5_000,
                    maxBufferMs = 20_000,
                    bufferForPlaybackMs = 0,
                    bufferForPlaybackAfterRebufferMs = 2000,
                )
            )
        )
    }
}
