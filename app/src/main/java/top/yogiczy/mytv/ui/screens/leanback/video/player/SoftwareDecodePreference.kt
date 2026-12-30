package top.yogiczy.mytv.ui.screens.leanback.video.player

import top.yogiczy.mytv.data.utils.Constants

/**
 * 「需要软解优先」的线路记忆与解码器选择（纯逻辑，可单测，无 Android 依赖）
 *
 * 背景：部分直播流在电视硬解下「声音正常、画面全绿」，Media3 仍判定有画面渲染，
 * 8 秒无画看门狗不会触发。用户在播放控制菜单手动切软解后，要把当前线路地址记进
 * [top.yogiczy.mytv.ui.utils.SP.videoPlayerSoftwareDecodeUrlList] 并立即用软解重建；
 * 名单按加入顺序保存、上限 [Constants.VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX]，重启后自动沿用。
 */
internal object SoftwareDecodePreference {

    /** 记住该线路要走软解：去重后放到末尾（最近使用），超出上限淘汰最早加入的地址 */
    fun remember(
        urls: List<String>,
        url: String,
        max: Int = Constants.VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX,
    ): List<String> {
        val valid = urls.filter { it.isNotBlank() }
        if (url.isBlank() || max <= 0) return valid.takeLast(max.coerceAtLeast(1))
        val ordered = LinkedHashSet(valid)
        ordered.remove(url)
        ordered.add(url)
        return ordered.toList().takeLast(max)
    }

    /** 手动切回硬解：只把该线路从记忆里移除，不影响其它线路 */
    fun forget(urls: List<String>, url: String): List<String> =
        urls.filter { it.isNotBlank() && it != url }

    /**
     * 该线路是否需要软解优先：手动记忆命中，或 Format Profile 属于电视硬解易绿屏档位。
     * 4K 及以上仍由 [DecoderFallbackPolicy] 约束，调用方需在重建前复核分辨率。
     */
    fun needsSoftwareDecode(
        urls: List<String>,
        url: String,
        codecs: String?,
        mimeType: String?,
        sps: ByteArray? = null,
    ): Boolean = url in urls || GreenScreenProfilePolicy.isProne(codecs, mimeType, sps)
}

/**
 * 电视硬解易绿屏的 Format Profile 判定（纯逻辑，可单测）
 *
 * H.264 的 profile_idc 写在 codecs 字符串里（如 avc1.640028=High、avc1.6E0028=High 10），
 * 也在 SPS NAL（0x67）的第二字节。本机 MT9952 硬解对 High 10 / High 4:2:2 / High 4:4:4
 * 这类非标准 8bit 档位常输出整屏绿色且不报错，因此命中即直接走软解。
 * HEVC Main 10（4K HDR10）由硬解正常支持，不在此列，避免误伤硬解链路。
 */
internal object GreenScreenProfilePolicy {
    /** H.264 profile_idc：High 10(110)、High 10 Intra(110)、High 4:2:2(122)、High 4:4:4(244) */
    private val riskyAvcProfiles = setOf(0x6E, 0x7A, 0xF4)

    fun isProne(codecs: String?, mimeType: String?, sps: ByteArray? = null): Boolean {
        if (mimeType?.startsWith("video/hevc", ignoreCase = true) == true ||
            mimeType?.startsWith("video/dolby", ignoreCase = true) == true
        ) return false

        val codec = codecs?.trim()?.lowercase().orEmpty()
        if (codec.startsWith("hvc") || codec.startsWith("hev") || codec.startsWith("dvh")) return false
        if (codec.startsWith("avc")) {
            // avc1.6E0028 / avc3.6E0028：profile_idc 是点号后两位十六进制
            val profile = codec.substringAfter('.', "").take(2).toIntOrNull(16)
            return profile != null && profile in riskyAvcProfiles
        }

        // HLS/DASH 有时不下发 codecs，只给 mimeType + SPS：从 SPS NAL 里兜底读 profile_idc
        if (mimeType?.equals("video/avc", ignoreCase = true) != true || sps == null) return false
        val nalIndex = sps.indexOf(0x67.toByte()).takeIf { it >= 0 } ?: return false
        val profile = sps.getOrNull(nalIndex + 1)?.toInt()?.and(0xFF) ?: return false
        return profile in riskyAvcProfiles
    }
}
