package top.yogiczy.mytv.ui.screens.leanback.video

import org.junit.Assert.assertEquals
import org.junit.Test
import top.yogiczy.mytv.ui.utils.SP

/**
 * 画面比例纯策略回归：四档循环、自动拉伸宽高方向、切回原始恢复片源真实比例
 */
class VideoAspectRatioPolicyTest {

    @Test
    fun `四档按固定顺序循环且文案正确`() {
        assertEquals(
            SP.VideoPlayerAspectRatio.SIXTEEN_NINE,
            VideoAspectRatioPolicy.next(SP.VideoPlayerAspectRatio.ORIGINAL),
        )
        assertEquals(
            SP.VideoPlayerAspectRatio.FOUR_THREE,
            VideoAspectRatioPolicy.next(SP.VideoPlayerAspectRatio.SIXTEEN_NINE),
        )
        assertEquals(
            SP.VideoPlayerAspectRatio.AUTO,
            VideoAspectRatioPolicy.next(SP.VideoPlayerAspectRatio.FOUR_THREE),
        )
        assertEquals(
            SP.VideoPlayerAspectRatio.ORIGINAL,
            VideoAspectRatioPolicy.next(SP.VideoPlayerAspectRatio.AUTO),
        )

        assertEquals("原始", VideoAspectRatioPolicy.label(SP.VideoPlayerAspectRatio.ORIGINAL))
        assertEquals("16:9", VideoAspectRatioPolicy.label(SP.VideoPlayerAspectRatio.SIXTEEN_NINE))
        assertEquals("4:3", VideoAspectRatioPolicy.label(SP.VideoPlayerAspectRatio.FOUR_THREE))
        assertEquals("自动拉伸", VideoAspectRatioPolicy.label(SP.VideoPlayerAspectRatio.AUTO))
    }

    @Test
    fun `自动拉伸使用屏幕宽度除以高度而非历史反向值`() {
        // 1920x1080 屏幕：宽/高 ≈ 1.777（>1），历史实现误用高/宽会得到 0.5625
        val ratio = VideoAspectRatioPolicy.resolve(
            mode = SP.VideoPlayerAspectRatio.AUTO,
            videoAspectRatio = 4f / 3f,
            screenWidthDp = 1920,
            screenHeightDp = 1080,
        )
        assertEquals(1920f / 1080f, ratio, 0.0001f)

        // 非 16:9 屏幕也保持宽/高方向
        val wider = VideoAspectRatioPolicy.resolve(
            mode = SP.VideoPlayerAspectRatio.AUTO,
            videoAspectRatio = 16f / 9f,
            screenWidthDp = 1000,
            screenHeightDp = 600,
        )
        assertEquals(1000f / 600f, wider, 0.0001f)
    }

    @Test
    fun `固定档位忽略片源与屏幕尺寸`() {
        assertEquals(
            16f / 9f,
            VideoAspectRatioPolicy.resolve(
                SP.VideoPlayerAspectRatio.SIXTEEN_NINE, 4f / 3f, 1000, 600
            ),
            0.0001f,
        )
        assertEquals(
            4f / 3f,
            VideoAspectRatioPolicy.resolve(
                SP.VideoPlayerAspectRatio.FOUR_THREE, 16f / 9f, 1920, 1080
            ),
            0.0001f,
        )
    }

    @Test
    fun `切回原始立即恢复片源真实比例且缺失时回退16比9`() {
        val source = 4f / 3f
        // 先切到固定宽屏档位，再切回原始：应立即恢复 4:3 片源真实比例，无需等待下一次分辨率回调
        assertEquals(
            16f / 9f,
            VideoAspectRatioPolicy.resolve(
                SP.VideoPlayerAspectRatio.SIXTEEN_NINE, source, 1920, 1080
            ),
            0.0001f,
        )
        assertEquals(
            source,
            VideoAspectRatioPolicy.resolve(
                SP.VideoPlayerAspectRatio.ORIGINAL, source, 1920, 1080
            ),
            0.0001f,
        )

        // 片源宽高未知或非法时回退 16:9
        assertEquals(
            16f / 9f,
            VideoAspectRatioPolicy.resolve(SP.VideoPlayerAspectRatio.ORIGINAL, null, 1920, 1080),
            0.0001f,
        )
        assertEquals(
            16f / 9f,
            VideoAspectRatioPolicy.resolve(SP.VideoPlayerAspectRatio.ORIGINAL, 0f, 1920, 1080),
            0.0001f,
        )
    }
}
