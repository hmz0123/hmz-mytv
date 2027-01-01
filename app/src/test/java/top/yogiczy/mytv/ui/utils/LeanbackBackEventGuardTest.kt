package top.yogiczy.mytv.ui.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 双通道返回（根容器 onPreviewKeyEvent + BackHandler）同一次按键防重复触发回归
 */
class LeanbackBackEventGuardTest {

    @Test
    fun `同一次返回在去重窗口内只处理一次`() {
        val guard = LeanbackBackEventGuard(dedupeWindowMs = 150L)

        assertTrue(guard.shouldHandle(1_000L))
        // 同一物理按键的另一条通道在窗口内到达：丢弃
        assertFalse(guard.shouldHandle(1_000L))
        assertFalse(guard.shouldHandle(1_050L))
        assertFalse(guard.shouldHandle(1_149L))

        // 超过窗口后的下一次返回正常处理
        assertTrue(guard.shouldHandle(1_150L))
        assertFalse(guard.shouldHandle(1_200L))
    }

    @Test
    fun `reset 后可立即处理下一次返回`() {
        val guard = LeanbackBackEventGuard(dedupeWindowMs = 200L)
        assertTrue(guard.shouldHandle(10L))
        assertFalse(guard.shouldHandle(20L))
        guard.reset()
        assertTrue(guard.shouldHandle(30L))
    }
}
