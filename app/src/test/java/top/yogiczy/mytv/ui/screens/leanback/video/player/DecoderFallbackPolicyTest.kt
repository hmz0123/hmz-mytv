package top.yogiczy.mytv.ui.screens.leanback.video.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「4K 硬解失败后不降软解、改换线」的判定测试
 *
 * 目标机（雷鸟鹤6 / MT9952）软解上限约 2048x2048，4K 片源降软解只会更糟；
 * 但 Media3 的 decoderFallback 是全局开关，无法按分辨率动态关闭，
 * 所以这里限定判定口径：只有「内容超软解能力 + 已落到软解」才放弃线路，
 * 1080p 及以下必须继续保留软解兜底。
 */
class DecoderFallbackPolicyTest {

    @Test
    fun `超出软解能力的判定以 2048 为界`() {
        assertTrue(DecoderFallbackPolicy.exceedsSoftDecodeCapability(3840, 2160))
        assertTrue(DecoderFallbackPolicy.exceedsSoftDecodeCapability(2560, 1440))

        assertFalse(DecoderFallbackPolicy.exceedsSoftDecodeCapability(1920, 1080))
        assertFalse(DecoderFallbackPolicy.exceedsSoftDecodeCapability(1280, 720))
        // 分辨率未知时保持旧行为（允许软解兜底），不误伤读不到分辨率的源
        assertFalse(DecoderFallbackPolicy.exceedsSoftDecodeCapability(0, 0))
    }

    @Test
    fun `软解解码器名识别`() {
        assertTrue(DecoderFallbackPolicy.isSoftwareDecoder("OMX.google.h264.decoder"))
        assertTrue(DecoderFallbackPolicy.isSoftwareDecoder("c2.android.hevc.decoder"))

        assertFalse(DecoderFallbackPolicy.isSoftwareDecoder("OMX.MTK.VIDEO.DECODER.HEVC"))
        assertFalse(DecoderFallbackPolicy.isSoftwareDecoder("c2.mtk.avc.decoder"))
        assertFalse(DecoderFallbackPolicy.isSoftwareDecoder(""))
    }

    @Test
    fun `4K 落到软解时放弃线路换线`() {
        assertTrue(
            DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode(
                3840, 2160, "OMX.google.h264.decoder"
            )
        )
        assertTrue(
            DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode(
                2560, 1440, "c2.android.hevc.decoder"
            )
        )
    }

    @Test
    fun `1080p 仍走软解兜底 4K 硬解时不干预`() {
        // 1080p 落到软解：保留 Media3 的软解降级
        assertFalse(
            DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode(
                1920, 1080, "OMX.google.h264.decoder"
            )
        )
        // 4K 仍在硬解：不做任何干预
        assertFalse(
            DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode(
                3840, 2160, "OMX.MTK.VIDEO.DECODER.HEVC"
            )
        )
        // 分辨率未知：交给既有的「有声无画」看门狗兜底
        assertFalse(
            DecoderFallbackPolicy.shouldSwitchLineInsteadOfSoftwareDecode(
                0, 0, "OMX.google.h264.decoder"
            )
        )
    }
}
