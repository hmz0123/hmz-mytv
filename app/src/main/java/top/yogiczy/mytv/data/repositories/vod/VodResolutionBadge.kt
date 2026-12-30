package top.yogiczy.mytv.data.repositories.vod

/**
 * 分辨率角标归一（纯函数，可单测）
 *
 * 暂停时在画面左上角显示的角标只按视频高度归一为四档：720P / 1080P / 2K / 4K，
 * 避免把 1920x800、3840x1600 这类非标准宽高直接当成分辨率文案。
 * 高度未知（0）或低于 720 时不显示角标，避免出现「0P」这种误导。
 */
object VodResolutionBadge {

    /** 2K 判定下限（1440 行及以上） */
    const val HEIGHT_2K = 1440

    /** 4K 判定下限（2160 行及以上） */
    const val HEIGHT_4K = 2160

    /** 1080P 判定下限 */
    const val HEIGHT_1080P = 1080

    /** 720P 判定下限（低于该值不显示角标） */
    const val HEIGHT_720P = 720

    /**
     * 按视频高度归一出角标文案
     * @return "4K" / "2K" / "1080P" / "720P"；高度未知或过低时返回 null（不显示角标）
     */
    fun of(videoHeight: Int): String? = when {
        videoHeight <= 0 -> null
        videoHeight >= HEIGHT_4K -> "4K"
        videoHeight >= HEIGHT_2K -> "2K"
        videoHeight >= HEIGHT_1080P -> "1080P"
        videoHeight >= HEIGHT_720P -> "720P"
        else -> null
    }
}
