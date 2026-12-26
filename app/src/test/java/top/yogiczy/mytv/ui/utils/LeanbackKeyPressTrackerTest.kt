package top.yogiczy.mytv.ui.utils

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 遥控器确认键状态机测试
 *
 * 用真实的按键序列（ACTION_DOWN / 系统重复 DOWN / ACTION_UP）驱动状态机，断言：
 * 1. DPAD_CENTER 与 ENTER 都能触发，且一次物理按下只触发一次；
 * 2. DOWN 丢失（只剩 UP）、首个 DOWN 被上层吞掉（只剩重复 DOWN）时依然能触发一次；
 * 3. 抬起与重组重建都不会造成重复触发。
 */
class LeanbackKeyPressTrackerTest {

    /** 确认键：遥控器确定键 */
    private val centerKey = KeyEvent.KEYCODE_DPAD_CENTER

    /** 确认键：键盘/注入 ENTER */
    private val enterKey = KeyEvent.KEYCODE_ENTER

    private val tracker = LeanbackKeyPressTracker()

    /** 去重记录是进程级的（跨重组/节点重建共享），每个用例开始前清空，避免互相影响 */
    @Before
    fun resetSharedFiredHistory() {
        LeanbackKeyPressTracker.clearSharedFiredHistory()
    }

    /** 记录一次按键序列里实际触发的动作 */
    private class Counter {
        var taps = 0
        var longTaps = 0
    }

    private fun LeanbackKeyPressTracker.feed(
        counter: Counter,
        keyCode: Int = centerKey,
        action: Int = KeyEvent.ACTION_DOWN,
        repeatCount: Int = 0,
        downTime: Long = 1000L,
        hasLongTap: Boolean = false,
    ) {
        when (onKeyEvent(keyCode, action, repeatCount, downTime, hasLongTap)) {
            LeanbackKeyAction.TAP -> counter.taps++
            LeanbackKeyAction.LONG_TAP -> counter.longTaps++
            LeanbackKeyAction.NONE -> Unit
        }
    }

    /** 一次完整的物理按键：按下（repeatCount = 0）+ 抬起（downTime 相同） */
    private fun LeanbackKeyPressTracker.fullPress(
        counter: Counter,
        keyCode: Int = centerKey,
        downTime: Long = 1000L,
        hasLongTap: Boolean = false,
    ) {
        feed(counter, keyCode, KeyEvent.ACTION_DOWN, 0, downTime, hasLongTap)
        feed(counter, keyCode, KeyEvent.ACTION_UP, 0, downTime, hasLongTap)
    }

    @Test
    fun `方向键保持原语义不被兜底影响`() {
        val counter = Counter()
        val directionKey = KeyEvent.KEYCODE_DPAD_DOWN

        // 长按方向键的重复 DOWN 不能重复触发（否则会连续换台/连续移焦）
        tracker.feed(counter, keyCode = directionKey, action = KeyEvent.ACTION_DOWN, repeatCount = 0, downTime = 1000L)
        tracker.feed(counter, keyCode = directionKey, action = KeyEvent.ACTION_DOWN, repeatCount = 1, downTime = 1000L)
        tracker.feed(counter, keyCode = directionKey, action = KeyEvent.ACTION_DOWN, repeatCount = 2, downTime = 1000L)
        assertEquals(1, counter.taps)

        // 方向键不注册长按：孤立的 UP 不补触发
        tracker.feed(counter, keyCode = directionKey, action = KeyEvent.ACTION_UP, downTime = 2000L)
        assertEquals("方向键孤立的 UP 不应触发动作", 1, counter.taps)
    }

    @Test
    fun `确认键映射同时包含 DPAD_CENTER 与 ENTER`() {
        assertTrue(
            "DPAD_CENTER 必须绑定确认动作",
            LeanbackConfirmKeyCodes.contains(KeyEvent.KEYCODE_DPAD_CENTER),
        )
        assertTrue(
            "ENTER 必须绑定确认动作",
            LeanbackConfirmKeyCodes.contains(KeyEvent.KEYCODE_ENTER),
        )
        assertTrue(
            "NUMPAD_ENTER 必须绑定确认动作",
            LeanbackConfirmKeyCodes.contains(KeyEvent.KEYCODE_NUMPAD_ENTER),
        )
    }

    @Test
    fun `DPAD_CENTER 一次按下只触发一次`() {
        val counter = Counter()

        tracker.fullPress(counter, keyCode = centerKey)

        assertEquals("一次确认键只应触发一次动作", 1, counter.taps)
        assertEquals("不该触发长按", 0, counter.longTaps)
    }

    @Test
    fun `ENTER 一次按下只触发一次`() {
        val counter = Counter()

        tracker.fullPress(counter, keyCode = enterKey)

        assertEquals("ENTER 必须与 DPAD_CENTER 行为一致", 1, counter.taps)
        assertEquals(0, counter.longTaps)
    }

    @Test
    fun `连续按三次确认触发三次`() {
        val counter = Counter()

        repeat(3) { index -> tracker.fullPress(counter, downTime = 1000L + index * 100) }

        assertEquals(3, counter.taps)
    }

    @Test
    fun `抬起事件丢失时不丢触发`() {
        val counter = Counter()

        // 模拟 Up 被 Compose FocusOwnerImpl 丢弃：只有 DOWN 到达
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, downTime = 1000L)
        assertEquals("DOWN 就应该触发动作", 1, counter.taps)

        // 下一次物理按键正常收发，不能因为上一次的 UP 丢失而多触发
        tracker.fullPress(counter, downTime = 2000L)
        assertEquals(2, counter.taps)
    }

    @Test
    fun `首个 DOWN 被上层吞掉只剩重复 DOWN 时依然触发一次`() {
        val counter = Counter()

        // 真机取证场景：第一个 DOWN 被系统/上层消费，应用只收到 repeatCount >= 1 的 DOWN
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 1, downTime = 5000L)
        assertEquals("只剩重复 DOWN 也必须触发一次确认", 1, counter.taps)

        // 同一次按下的后续重复 DOWN 与抬起都不能再触发
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 2, downTime = 5000L)
        tracker.feed(counter, action = KeyEvent.ACTION_UP, downTime = 5000L)
        assertEquals("同一次按下只触发一次", 1, counter.taps)
    }

    @Test
    fun `只收到抬起事件时补触发一次`() {
        val counter = Counter()

        // DOWN 落在上一个焦点元素、只有 UP 落在当前元素（焦点刚切换时常见）
        tracker.feed(counter, action = KeyEvent.ACTION_UP, downTime = 7000L)
        assertEquals("孤立的 UP 也要补一次确认", 1, counter.taps)

        // 重复投递的同一个 UP 不能再次触发
        tracker.feed(counter, action = KeyEvent.ACTION_UP, downTime = 7000L)
        assertEquals(1, counter.taps)
    }

    @Test
    fun `DOWN 与 UP 之间发生重组重建状态机也不会重复触发`() {
        val counter = Counter()

        // UP 时用全新的 tracker，模拟重组后 Modifier 链重建
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, downTime = 1000L)
        LeanbackKeyPressTracker().feed(
            counter,
            action = KeyEvent.ACTION_UP,
            downTime = 1000L,
            hasLongTap = false,
        )

        assertEquals("按下已触发，抬起不得再触发", 1, counter.taps)
    }

    @Test
    fun `系统重复下发 DOWN 不会连开`() {
        val counter = Counter()

        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 0, downTime = 1000L)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 1, downTime = 1000L)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 2, downTime = 1000L)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 3, downTime = 1000L)

        assertEquals("长按期间的重复 DOWN 不能连续触发", 1, counter.taps)
    }

    @Test
    fun `downTime 不可用时按住期间只触发一次且抬起后可再触发`() {
        val counter = Counter()

        // downTime 恒为 0（部分注入/虚拟按键）：同一次按住期间仍只触发一次
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, downTime = 0L)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 1, downTime = 0L)
        assertEquals(1, counter.taps)

        tracker.feed(counter, action = KeyEvent.ACTION_UP, downTime = 0L)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, downTime = 0L)
        assertEquals("抬起复位后下一次按下应再次触发", 2, counter.taps)
    }

    @Test
    fun `注册了长按的确认键短按仍只触发一次`() {
        val counter = Counter()

        tracker.fullPress(counter, hasLongTap = true)

        assertEquals(1, counter.taps)
        assertEquals(0, counter.longTaps)
    }

    @Test
    fun `注册了长按的确认键长按只触发长按一次`() {
        val counter = Counter()

        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 0, downTime = 1000L, hasLongTap = true)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 1, downTime = 1000L, hasLongTap = true)
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 2, downTime = 1000L, hasLongTap = true)
        tracker.feed(counter, action = KeyEvent.ACTION_UP, downTime = 1000L, hasLongTap = true)

        assertEquals("长按不应先触发一次短按", 0, counter.taps)
        assertEquals("长按只触发一次", 1, counter.longTaps)
    }

    @Test
    fun `长按键只收到重复 DOWN 时按确认处理`() {
        val counter = Counter()

        // 首个 DOWN 被吞掉：不能既不长按也不确认，否则就是「按了没反应」
        tracker.feed(counter, action = KeyEvent.ACTION_DOWN, repeatCount = 1, downTime = 1000L, hasLongTap = true)

        assertEquals("只剩重复 DOWN 时长按键也要有一次确认", 1, counter.taps)
        assertEquals(0, counter.longTaps)
    }

    /**
     * 去重是「同一次物理按下（downTime 相同）在全进程只触发一次」，跨 tracker 实例共享。
     *
     * 这条用例锁定「详情页确认键失效」的根因机制：Compose 的 onPreviewKeyEvent 由根节点向焦点节点派发，
     * 祖先容器先收到按键；只要祖先也走了状态机，哪怕它根本没有该键的回调，
     * 这次按下也会被登记成「已触发」，真正持有该键的子控件随后就被静默丢弃。
     *
     * 因此修复落在 Modifier 层：没注册该键的节点完全不参与状态机（见 handleLeanbackKeyEvents），
     * 这里的机制本身保持不变 —— 它正是防止「一次按键触发两次」所必需的。
     */
    @Test
    fun `同一次按下跨节点共享去重 祖先登记后子节点会被丢弃`() {
        val ancestorTracker = LeanbackKeyPressTracker()
        val childTracker = LeanbackKeyPressTracker()
        val ancestorCounter = Counter()
        val childCounter = Counter()

        // 祖先先收到这次按下（详情页根节点只绑了信息键/菜单键，却仍然走了状态机）
        ancestorTracker.feed(ancestorCounter, action = KeyEvent.ACTION_DOWN, downTime = 9000L)

        // 子控件随后收到同一次按下
        childTracker.feed(childCounter, action = KeyEvent.ACTION_DOWN, downTime = 9000L)
        childTracker.feed(childCounter, action = KeyEvent.ACTION_UP, downTime = 9000L)

        assertEquals("祖先登记后子控件的确认动作会被当成重复事件丢弃", 0, childCounter.taps)
    }
}
