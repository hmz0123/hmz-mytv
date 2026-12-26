package top.yogiczy.mytv.ui.screens.leanback.video.player

/**
 * 硬解失败后的兜底策略：4K 及以上放弃软解、改走换线；1080p 及以下保留软解兜底
 *
 * 背景：目标机（雷鸟鹤6 / MT9952）软解上限只有约 2K（OMX.google.h264.decoder 最大 2048x2048），
 * 4K 片源被 Media3 的 decoderFallback 静默降到软解只会更糟（更卡、甚至只剩音频）。
 * 而 decoderFallback 是构造 RenderersFactory 时的全局开关，无法按分辨率动态开关，
 * 因此只能在运行期按「内容是否超出软解能力」+「当前是否已落到软解」两个条件来判断：
 * 一旦 4K 内容落到软解，就主动放弃这条线路，交给上层既有的换线流程
 * （点播 handleVodLineFault / 直播 switchToBestUrl）。
 *
 * 本文件只用 Kotlin 标准库（不依赖 Android API），判定逻辑可直接单测。
 */
internal object DecoderFallbackPolicy {
    /** 软解能力上限（该机 OMX.google.h264.decoder 最大 2048x2048） */
    const val SOFT_DECODE_MAX_EDGE = 2048

    /**
     * 内容是否超出软解能力（4K 及以上）
     *
     * 任一边超过 [SOFT_DECODE_MAX_EDGE] 即视为超出：3840x2160、2560x1440 命中，1920x1080 不命中。
     * 分辨率未知（<= 0，例如视频轨已被禁用、拿不到 Format）时返回 false，
     * 保持旧的「允许软解兜底」行为，避免误伤读取不到分辨率的源。
     */
    fun exceedsSoftDecodeCapability(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return width > SOFT_DECODE_MAX_EDGE || height > SOFT_DECODE_MAX_EDGE
    }

    /**
     * 解码器名是否为软解
     *
     * Android 上软解的命名是固定的几类：OMX.google.*（Stagefright 软件解码）、
     * c2.android.*（Codec2 软件解码）、以及名字里带 .sw. / software 的厂商软解。
     */
    fun isSoftwareDecoder(decoderName: String): Boolean {
        val name = decoderName.trim().lowercase()
        if (name.isEmpty()) return false
        return name.startsWith("omx.google.") ||
                name.startsWith("c2.android.") ||
                ".sw." in name ||
                "software" in name
    }

    /**
     * 是否应放弃软解、改走换线
     *
     * 只有「内容超出软解能力」且「当前解码器是软解」同时成立才返回 true：
     * - 4K 仍在硬解播放时不做任何干预（硬解能跑就别动）；
     * - 1080p 落到软解时返回 false，软解兜底保持原样；
     * - 分辨率未知时返回 false，走旧的「有声无画」看门狗兜底。
     */
    fun shouldSwitchLineInsteadOfSoftwareDecode(
        width: Int,
        height: Int,
        decoderName: String,
    ): Boolean = exceedsSoftDecodeCapability(width, height) && isSoftwareDecoder(decoderName)
}
