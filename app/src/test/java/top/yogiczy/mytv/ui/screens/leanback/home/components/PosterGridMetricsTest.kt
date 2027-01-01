package top.yogiczy.mytv.ui.screens.leanback.home.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.ui.screens.leanback.components.POSTER_CARD_ASPECT_RATIO

/**
 * 海报网格高度计算回归：7 列 + 0.78 比例下确保首页「继续观看」/分类栏占位后单行完整可见
 */
class PosterGridMetricsTest {

    @Test
    fun `共享海报宽高比为0点78且卡片总高较旧2比3降低约25dp`() {
        assertEquals(0.78f, POSTER_CARD_ASPECT_RATIO, 0.0001f)
        assertEquals(POSTER_CARD_ASPECT_RATIO, PosterGridMetrics.POSTER_ASPECT_RATIO, 0.0001f)

        val width = 896f
        val height7 = PosterGridMetrics.cardHeightDp(width, columns = 7)
        val oldTwoThirdHeight = PosterGridMetrics.cardWidthDp(width, columns = 7) * 1.5f +
                PosterGridMetrics.CARD_TEXT_BLOCK_DP

        // 7 列单卡总高约 195.5dp：较旧 2:3 的约 220.9dp 降低约 25.4dp（符合 25~35dp 目标）
        assertEquals(195.5f, height7, 0.6f)
        val saved = oldTwoThirdHeight - height7
        assertTrue("saved=$saved", saved in 25f..30f)
    }

    @Test
    fun `海报与文字区高度按共享比例正确合成`() {
        val cardWidth = PosterGridMetrics.cardWidthDp(896f, columns = 7)
        val posterHeight = PosterGridMetrics.posterHeightDp(cardWidth)
        assertEquals(cardWidth / 0.78f, posterHeight, 0.001f)
        assertEquals(
            posterHeight + PosterGridMetrics.CARD_TEXT_BLOCK_DP,
            PosterGridMetrics.cardHeightDp(896f, columns = 7),
            0.001f,
        )
    }

    @Test
    fun `首页继续观看占用后七列单行完整显示并留有安全余量`() {
        val width = 896f
        val viewport = 232f

        assertTrue(PosterGridMetrics.fitsRowViewport(width, viewport, columns = 7))
        assertEquals(195.5f, PosterGridMetrics.cardHeightDp(width, 7), 0.6f)

        // 旧 2:3 比例下同宽 7 列总高约 220.9dp，距 232 视口仅约 11dp，字号/缩放波动即裁切文字
        val oldHeight = PosterGridMetrics.cardWidthDp(width, 7) * 1.5f +
                PosterGridMetrics.CARD_TEXT_BLOCK_DP
        assertTrue(oldHeight > 215f)
        // 0.78 比例下视口底部至少保留 30dp 安全余量，滚动到第 2、3 行也不裁切片名/年份
        assertTrue(viewport - PosterGridMetrics.cardHeightDp(width, 7) >= 30f)
    }
}
