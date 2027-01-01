package top.yogiczy.mytv.ui.utils

/**
 * 返回键事件防重器（纯状态机，可单测）
 *
 * 双通道返回兜底中，同一物理返回键可能同时触发根容器 onPreviewKeyEvent 与 BackHandler，
 * 这里以毫秒级时间窗对同一次按键去重，确保返回逻辑（如关闭面板 / 弹二次确认）只执行一次。
 */
class LeanbackBackEventGuard(
    private val dedupeWindowMs: Long = 150L,
) {
    private var lastHandledAtMs: Long = Long.MIN_VALUE

    /** 是否应当处理本次返回事件：窗口内重复事件返回 false */
    fun shouldHandle(nowMs: Long): Boolean {
        if (lastHandledAtMs != Long.MIN_VALUE) {
            val elapsed = nowMs - lastHandledAtMs
            if (elapsed in 0 until dedupeWindowMs) return false
        }
        lastHandledAtMs = nowMs
        return true
    }

    /** 重新起播/测试场景手动复位 */
    fun reset() {
        lastHandledAtMs = Long.MIN_VALUE
    }
}
