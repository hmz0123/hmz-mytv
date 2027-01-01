package top.yogiczy.mytv.ui.screens.leanback.home.components

/**
 * 海报网格尺寸计算（纯函数，无 Android 依赖，便于单测）
 *
 * 海报卡片固定 2:3 海报 + 片名一行 + 年份/副标题一行；
 * 7 列比 6 列让单卡宽度与海报高度下降约 15%，保证首页「继续观看」行与搜索类型胶囊行
 * 占用垂直空间后，网格单行卡片（含底部文字）仍能完整落在可视视口内不被裁切。
 */
object PosterGridMetrics {
    /** 海报宽高比（宽 / 高） */
    const val POSTER_ASPECT_RATIO = 2f / 3f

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

    /** 海报高度（2:3 宽高比） */
    fun posterHeightDp(cardWidthDp: Float): Float =
        cardWidthDp.coerceAtLeast(0f) * 3f / 2f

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
