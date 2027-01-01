package top.yogiczy.mytv.ui.screens.leanback.home.components

import top.yogiczy.mytv.ui.screens.leanback.components.POSTER_CARD_ASPECT_RATIO

/**
 * 海报网格尺寸计算（纯函数，无 Android 依赖，便于单测）
 *
 * 海报卡片采用 0.78 宽高比（较 2:3 略紧凑）+ 片名一行 + 年份/副标题一行；
 * 7 列 + 0.78 比例让单卡总高较 6 列 2:3 下降约 30dp，保证首页「继续观看」行、
 * 搜索类型胶囊行占用垂直空间后，网格单行卡片（含底部文字）完整落在可视视口内不被裁切。
 */
object PosterGridMetrics {
    /** 海报宽高比（宽 / 高） */
    const val POSTER_ASPECT_RATIO = POSTER_CARD_ASPECT_RATIO

    /**
     * 海报下方文字区总高度（dp）：
     * 间距 4×2 + 片名 bodyMedium 约 20 + 年份 bodySmall 约 16 + 卡片底部 padding 2 ≈ 46dp
     */
    const val CARD_TEXT_BLOCK_DP = 46f

    /** 单卡宽度：可用宽度扣除网格左右 contentPadding 与列间距后均分 */
    fun cardWidthDp(
        availableWidthDp: Float,
        columns: Int = POSTER_WALL_COLUMNS,
        horizontalSpacingDp: Float = 12f,
        horizontalContentPaddingDp: Float = 8f,
    ): Float {
        if (columns <= 0) return 0f
        val inner = availableWidthDp - horizontalContentPaddingDp -
                horizontalSpacingDp * (columns - 1)
        return inner.coerceAtLeast(0f) / columns
    }

    /** 海报高度：按共享宽高比 0.78 反推（高 = 宽 / 0.78） */
    fun posterHeightDp(cardWidthDp: Float): Float =
        cardWidthDp.coerceAtLeast(0f) / POSTER_ASPECT_RATIO

    /** 单卡总高度（海报 + 底部文字区） */
    fun cardHeightDp(
        availableWidthDp: Float,
        columns: Int = POSTER_WALL_COLUMNS,
        horizontalSpacingDp: Float = 12f,
        horizontalContentPaddingDp: Float = 8f,
        textBlockDp: Float = CARD_TEXT_BLOCK_DP,
    ): Float = posterHeightDp(
        cardWidthDp(
            availableWidthDp = availableWidthDp,
            columns = columns,
            horizontalSpacingDp = horizontalSpacingDp,
            horizontalContentPaddingDp = horizontalContentPaddingDp,
        )
    ) + textBlockDp.coerceAtLeast(0f)

    /** 在当前可用宽度与网格视口高度下，整行卡片（含片名/年份）能否完整显示 */
    fun fitsRowViewport(
        availableWidthDp: Float,
        viewportHeightDp: Float,
        columns: Int = POSTER_WALL_COLUMNS,
        horizontalSpacingDp: Float = 12f,
        horizontalContentPaddingDp: Float = 8f,
        textBlockDp: Float = CARD_TEXT_BLOCK_DP,
    ): Boolean = cardHeightDp(
        availableWidthDp = availableWidthDp,
        columns = columns,
        horizontalSpacingDp = horizontalSpacingDp,
        horizontalContentPaddingDp = horizontalContentPaddingDp,
        textBlockDp = textBlockDp,
    ) <= viewportHeightDp
}
