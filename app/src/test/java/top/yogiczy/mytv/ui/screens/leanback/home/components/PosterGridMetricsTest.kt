package top.yogiczy.mytv.ui.screens.leanback.home.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 海报网格 7 列高度计算回归：确保首页「继续观看」+ 分类栏占位后单行卡片仍完整可见
 */
class PosterGridMetricsTest {

    @Test
    fun `七列相对六列显著降低单卡高度`() {
        val width = 896f // 1080p@2x 常见内容宽度（扣除左右 32dp 边距）
        val height6 = PosterGridMetrics.cardHeightDp(width, columns = 6)
        val height7 = PosterGridMetrics.cardHeightDp(width, columns = 7)

        assertTrue(height7 < height6)
        // 7 列较 6 列单卡总高下降约 12%~16%（宽度同步缩小，文字区高度固定）
        val ratio = height7 / height6
        assertTrue(ratio in 0.84f..0.90f)
    }

    @Test
    fun `海报保持二比三比例`() {
        val cardWidth = PosterGridMetrics.cardWidthDp(896f, columns = 7)
        val posterHeight = PosterGridMetrics.posterHeightDp(cardWidth)
        assertEquals(cardWidth * 1.5f, posterHeight, 0.001f)
        assertEquals(
            posterHeight + PosterGridMetrics.CARD_TEXT_BLOCK_DP,
            PosterGridMetrics.cardHeightDp(896f, columns = 7),
            0.001f,
        )
    }

    @Test
    fun `首页继续观看占用后七列单行可完整显示六列放不下`() {
        // 首页：540dp 高 - 上下内边距24 - 工具栏56 - 间距10 - 继续观看区约160 - 间距10
        //      - 豆瓣分类栏36 - 间距8 ≈ 236dp 网格视口；取 232dp 保守值验证
        val width = 896f
        val viewport = 232f

        assertTrue(PosterGridMetrics.fitsRowViewport(width, viewport, columns = 7))
        assertFalse(PosterGridMetrics.fitsRowViewport(width, viewport, columns = 6))
    }
}
