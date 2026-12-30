package top.yogiczy.mytv.ui.screens.leanback.main.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 直播手动切线路顺序测试
 *
 * 核心约束：左右键在健康分序上前后移动，跳过已沉底线路；全部沉底时明确返回 null。
 */
class LiveLineOrderTest {

    /** 健康分序：下标 2 最好，其次 0、3，最后 1 */
    private val order = listOf(2, 0, 3, 1)

    @Test
    fun `按健康分序前后移动而不是原始下标`() {
        // 当前播下标 0（健康分序第 2 位）：向右是序里的下一条（下标 3），而不是原始下标 1
        assertEquals(3, LiveLineOrder.neighbor(order, currentIdx = 0, step = 1) { false })
        // 向左回到序里的前一条（下标 2），而不是原始下标 -1 环绕后的末尾
        assertEquals(2, LiveLineOrder.neighbor(order, currentIdx = 0, step = -1) { false })
    }

    @Test
    fun `到头后环绕`() {
        // 当前是序里最后一条（下标 1）：向右环绕到序首（下标 2）
        assertEquals(2, LiveLineOrder.neighbor(order, currentIdx = 1, step = 1) { false })
        // 当前是序首（下标 2）：向左环绕到序尾（下标 1）
        assertEquals(1, LiveLineOrder.neighbor(order, currentIdx = 2, step = -1) { false })
    }

    @Test
    fun `跳过已沉底线路`() {
        // 下标 3 沉底：向右应跳过它，落到下标 1
        assertEquals(1, LiveLineOrder.neighbor(order, currentIdx = 0, step = 1) { it == 3 })
        // 下标 0 沉底：向左应跳过它，落到下标 1
        assertEquals(1, LiveLineOrder.neighbor(order, currentIdx = 2, step = -1) { it == 0 })
    }

    @Test
    fun `除当前线路外全部沉底时返回null`() {
        assertNull(LiveLineOrder.neighbor(order, currentIdx = 2, step = 1) { it != 2 })
    }

    @Test
    fun `只有一条线路或找不到当前线路时返回null`() {
        assertNull(LiveLineOrder.neighbor(listOf(0), currentIdx = 0, step = 1) { false })
        assertNull(LiveLineOrder.neighbor(order, currentIdx = 9, step = 1) { false })
        assertNull(LiveLineOrder.neighbor(emptyList(), currentIdx = 0, step = 1) { false })
        assertNull(LiveLineOrder.neighbor(order, currentIdx = 0, step = 0) { false })
    }

    @Test
    fun `展示序号按健康分序计算`() {
        assertEquals(1, LiveLineOrder.displayPosition(order, currentIdx = 2))
        assertEquals(4, LiveLineOrder.displayPosition(order, currentIdx = 1))
        // 顺序里找不到时回落到原始下标 + 1
        assertEquals(10, LiveLineOrder.displayPosition(order, currentIdx = 9))
    }
}
