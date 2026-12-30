package top.yogiczy.mytv.ui.screens.leanback.video.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.utils.Constants

/**
 * 绿屏一键切软解的持久记忆与 Format Profile 判定测试
 *
 * 目标机上「声音正常、画面全绿」不会触发 8 秒无画看门狗，只能靠用户手动切软解或
 * 从 H.264 codecs/SPS 里识别易绿屏档位；名单上限 32 条、按最早加入淘汰。
 */
class SoftwareDecodePreferenceTest {

    @Test
    fun `记忆名单去重并保持最近加入在末尾`() {
        val urls = SoftwareDecodePreference.remember(
            SoftwareDecodePreference.remember(listOf("u1"), "u2"), "u1"
        )

        assertEquals(listOf("u2", "u1"), urls)
        assertTrue(SoftwareDecodePreference.needsSoftwareDecode(urls, "u1", null, null))
        assertFalse(SoftwareDecodePreference.needsSoftwareDecode(urls, "u3", null, null))
    }

    @Test
    fun `超过 32 条按最早加入顺序淘汰`() {
        var urls = emptyList<String>()
        repeat(Constants.VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX + 4) {
            urls = SoftwareDecodePreference.remember(urls, "u$it")
        }

        assertEquals(Constants.VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX, urls.size)
        assertFalse(urls.contains("u0"))
        assertFalse(urls.contains("u3"))
        assertEquals("u${Constants.VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX + 3}", urls.last())
    }

    @Test
    fun `切回硬解只移除该线路`() {
        val urls = SoftwareDecodePreference.remember(
            SoftwareDecodePreference.remember(emptyList(), "u1"), "u2"
        )

        assertEquals(listOf("u2"), SoftwareDecodePreference.forget(urls, "u1"))
        assertEquals(urls, SoftwareDecodePreference.forget(urls, "u9"))
    }

    @Test
    fun `空白地址安全忽略`() {
        val urls = emptyList<String>()

        assertEquals(urls, SoftwareDecodePreference.remember(urls, ""))
        assertFalse(SoftwareDecodePreference.needsSoftwareDecode(urls, "  ", null, null))
    }

    @Test
    fun `H264 High 10 等易绿屏档位直接走软解`() {
        assertTrue(GreenScreenProfilePolicy.isProne("avc1.6E0028", "video/avc"))
        assertTrue(GreenScreenProfilePolicy.isProne("avc3.7A0028", "video/avc"))
        assertTrue(GreenScreenProfilePolicy.isProne("avc1.F40028", "video/avc"))
        assertTrue(SoftwareDecodePreference.needsSoftwareDecode(
            emptyList(), "u1", "avc1.6E0028", "video/avc"
        ))
    }

    @Test
    fun `普通 H264 High 与 HEVC Main10 不误判`() {
        assertFalse(GreenScreenProfilePolicy.isProne("avc1.640028", "video/avc"))
        assertFalse(GreenScreenProfilePolicy.isProne("hvc1.2.4.L120.B0", "video/hevc"))
        assertFalse(GreenScreenProfilePolicy.isProne("hvc1.1.6.L93.B0", "video/hevc"))
        assertFalse(GreenScreenProfilePolicy.isProne("dvh1.05.06", "video/dolby-vision"))
        assertFalse(GreenScreenProfilePolicy.isProne(null, "video/hevc"))
        assertFalse(GreenScreenProfilePolicy.isProne(null, null))
    }

    @Test
    fun `没有 codecs 时从 SPS 兜底识别 High 10`() {
        val high10Sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x6E, 0x00, 0x28)
        val highSps = byteArrayOf(0, 0, 0, 1, 0x67, 0x64, 0x00, 0x28)

        assertTrue(GreenScreenProfilePolicy.isProne(null, "video/avc", high10Sps))
        assertFalse(GreenScreenProfilePolicy.isProne(null, "video/avc", highSps))
        assertFalse(GreenScreenProfilePolicy.isProne(null, "video/avc", null))
        assertFalse(GreenScreenProfilePolicy.isProne(null, null, high10Sps))
    }

    @Test
    fun `4K 及以上仍受解码器兜底策略约束`() {
        assertTrue(DecoderFallbackPolicy.exceedsSoftDecodeCapability(3840, 2160))
        assertFalse(DecoderFallbackPolicy.exceedsSoftDecodeCapability(1920, 1080))
    }
}
