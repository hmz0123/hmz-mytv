package top.yogiczy.mytv.ui.utils

import android.os.Build
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlin.math.absoluteValue
import top.yogiczy.mytv.ui.theme.LeanbackFocusVariant
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusOutline

/**
 * TV 可聚焦控件的统一入口：焦点状态 + 全局标准高亮 + 显式 .focusable()
 *
 * 新增或修改任何交互控件必须复用它（或直接调用 leanbackFocusHighlight/leanbackFocusOutline），
 * 由同一修饰器驱动单一视觉高亮；禁止在控件里再手写 border/background/scale 焦点样式，
 * 也不要给纯排版父容器加 .focusable()。
 *
 * @param variant FILL 高亮填充（按钮/列表项），OUTLINE 仅发光描边（海报卡/输入框）
 * @param onFocusChange 需要同步焦点态到业务状态（如文字展开）时传入
 */
@Composable
fun Modifier.leanbackFocusTarget(
    variant: LeanbackFocusVariant = LeanbackFocusVariant.FILL,
    shape: Shape = RoundedCornerShape(10.dp),
    focusRequester: FocusRequester? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
): Modifier {
    var isFocused by remember { mutableStateOf(false) }
    return this
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onFocusChanged { state ->
            isFocused = state.isFocused
            onFocusChange?.invoke(state.isFocused)
        }
        .then(
            when (variant) {
                LeanbackFocusVariant.FILL -> Modifier.leanbackFocusHighlight(isFocused, shape)
                LeanbackFocusVariant.OUTLINE -> Modifier.leanbackFocusOutline(isFocused, shape)
            }
        )
        .focusable()
}

/**
 * 遥控器确认键集合：DPAD_CENTER(23) / ENTER(66) / NUMPAD_ENTER(160) 一律视为「确认」
 *
 * 不同遥控器与不同厂商框架下发的确认键不同（真机 adb 注入 ENTER 生效、
 * 注入 DPAD_CENTER 无响应的情况已实测到），因此确认动作必须同时绑定这三个键码，
 * 任何一处只绑定其中一部分都会表现成「遥控器确定键没反应」。
 */
internal val LeanbackConfirmKeyCodes: IntArray = intArrayOf(
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
)

/** 遥控器按键本帧应触发的动作 */
internal enum class LeanbackKeyAction {
    NONE, TAP, LONG_TAP
}

/**
 * 遥控器「按下即触发」状态机（纯 Kotlin，不依赖 Compose，可单测）
 *
 * 一次**物理按下**用 `downTime` 标识：同一次按下期间（含系统重复下发的 DOWN）最多触发一次动作。
 *
 * 触发规则：
 * 1. 确认键（DPAD_CENTER / ENTER / NUMPAD_ENTER）：任意 ACTION_DOWN 都触发一次（不再要求 repeatCount == 0），
 *    ACTION_UP 只在「本次按下的 DOWN 丢失」时补触发一次；
 * 2. 其它键（方向键等）：保持原语义，只认 repeatCount == 0 的 DOWN，避免长按方向键重复换台/重复移焦；
 * 3. 同时注册长按动作的键：首次 DOWN（repeatCount == 0）只记录，repeatCount >= 1 触发长按，
 *    抬起才触发短按，避免长按（如长按确认呼出选源菜单）先误触发一次短按；
 * 4. 若确认键只收到重复 DOWN（首个 DOWN 被系统/上层吞掉），按一次「确认」处理，绝不静默丢弃。
 *
 * 为什么不能只认 ACTION_UP：Compose 的 FocusOwnerImpl 会丢弃「没有登记过 DOWN 的 UP」
 * （见 compose-ui 1.6.8 FocusOwnerImpl.validateKeyEvent），纯靠 UP 触发时，
 * 一次按键在 DOWN/UP 之间发生窗口或 Owner 交接就会整体丢失，表现为「要点两次」。
 *
 * 为什么不能只认 repeatCount == 0 的 DOWN：真机取证中 DPAD_CENTER 注入后应用侧一条日志都没有、
 * 界面毫无变化，而同一元素上 ENTER 立即生效 —— 说明查表映射没有问题（两者都在 onKeyTap 里），
 * 差异只在**事件形态/投递路径**：首个 DOWN 可能被系统层消费、只剩重复 DOWN 到达，
 * 或 DOWN 落在上一个焦点元素、只有 UP 落在当前元素。这两种情况下旧实现对 23 键都是直接返回 NONE，
 * 于是「按了完全没反应」。这里对任意 DOWN 与孤立的 UP 都能补出一次动作。
 */
internal class LeanbackKeyPressTracker {
    /** 单次物理按下的状态（downTime 相同即视为同一次按下） */
    private class PressState(val downTime: Long) {
        /** 是否收到过 repeatCount == 0 的首次 DOWN（用于区分「真长按」与「只收到重复 DOWN」） */
        var sawInitialDown = false

        /** 本次按下是否已经触发过短按/确认动作 */
        var tapFired = false

        /** 本次按下是否已经触发过长按动作 */
        var longFired = false
    }

    /** keyCode → 当前按键状态（按键数量极少，普通 Map 即可） */
    private val pressStates = HashMap<Int, PressState>()

    fun onKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        downTime: Long,
        hasLongTap: Boolean,
    ): LeanbackKeyAction {
        val state = pressStates[keyCode]
        // downTime 变化代表新的一次物理按下；downTime 不可用（<= 0）时退化为「按住期间只触发一次」
        val startsNewPress = state == null || (downTime > 0L && state.downTime != downTime)
        val press = if (startsNewPress) {
            PressState(downTime).also { pressStates[keyCode] = it }
        } else {
            state!!
        }

        // 同一次按下已经触发过（同键同 downTime）：可能是重组后节点重建、新实例收到剩下的 UP，
        // 此时必须静默，否则「一次按键触发两次」（点播会重复起播、直播会播放/暂停各一次看着像没反应）
        if (downTime > 0L && sharedFiredDownTimes[keyCode] == downTime) {
            press.tapFired = true
            press.longFired = true
        }

        if (action == KeyEvent.ACTION_DOWN) {
            if (repeatCount == 0) press.sawInitialDown = true

            // 只有确认键做「任意 DOWN 都补一次」的兜底；方向键保持原语义（只认 repeatCount == 0），
            // 避免长按方向键时重复换台/重复移焦
            val confirmKey = isConfirmKey(keyCode)

            if (hasLongTap) {
                return when {
                    // 首次按下：只记录，等长按（系统重复下发）或抬起
                    repeatCount == 0 -> LeanbackKeyAction.NONE
                    press.longFired -> LeanbackKeyAction.NONE
                    press.tapFired -> LeanbackKeyAction.NONE
                    // 收到过首次 DOWN：是真长按
                    press.sawInitialDown -> {
                        press.longFired = true
                        fire(keyCode, downTime, LeanbackKeyAction.LONG_TAP)
                    }
                    // 只收到重复 DOWN（首个 DOWN 被吞掉）：按一次确认处理，避免完全无响应
                    confirmKey -> {
                        press.tapFired = true
                        fire(keyCode, downTime, LeanbackKeyAction.TAP)
                    }

                    else -> LeanbackKeyAction.NONE
                }
            }

            // 无长按语义：同一次按下只触发一次；确认键不再要求 repeatCount == 0
            return when {
                press.tapFired -> LeanbackKeyAction.NONE
                repeatCount == 0 || confirmKey -> {
                    press.tapFired = true
                    fire(keyCode, downTime, LeanbackKeyAction.TAP)
                }

                else -> LeanbackKeyAction.NONE
            }
        }

        // ACTION_UP（含其它未知 action）：兜底补一次动作，已经触发过则不重复
        val alreadyFired = press.tapFired || press.longFired
        press.tapFired = true
        // downTime 不可用时抬起即复位，保证下一次按下还能触发
        if (downTime <= 0L) pressStates.remove(keyCode)
        return when {
            alreadyFired -> LeanbackKeyAction.NONE
            // 长按键的短按在抬起时触发（原有语义）
            hasLongTap -> fire(keyCode, downTime, LeanbackKeyAction.TAP)
            // 确认键的 DOWN 若丢失（落在上一焦点元素或被杀掉），抬起时补一次
            isConfirmKey(keyCode) -> fire(keyCode, downTime, LeanbackKeyAction.TAP)
            else -> LeanbackKeyAction.NONE
        }
    }

    /** 是否为确认键（DPAD_CENTER / ENTER / NUMPAD_ENTER） */
    private fun isConfirmKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    /** 记录本次按下已触发，供跨实例（重组/节点重建）去重 */
    private fun fire(keyCode: Int, downTime: Long, action: LeanbackKeyAction): LeanbackKeyAction {
        if (downTime > 0L) sharedFiredDownTimes[keyCode] = downTime
        return action
    }

    companion object {
        /**
         * 进程内已触发记录：keyCode → 已触发动作的 downTime
         *
         * 只在主线程（按键回调）读写，因此用普通 Map；
         * 它的作用是让「DOWN 与 UP 之间发生重组/节点重建」时新实例也不会把同一次按键再触发一遍。
         */
        private val sharedFiredDownTimes = HashMap<Int, Long>()

        /** 仅供单元测试重置共享状态，避免用例之间互相影响 */
        internal fun clearSharedFiredHistory() = sharedFiredDownTimes.clear()
    }
}

/** 遥控器按键诊断日志 tag：真机排查「按了没反应」时只需要看这一条 */
internal const val LEANBACK_KEY_DIAG_TAG = "KeyDiag"

/** 数字键 0-9 的键码（下标即数字） */
private val LeanbackNumberKeyCodes = intArrayOf(
    KeyEvent.KEYCODE_0,
    KeyEvent.KEYCODE_1,
    KeyEvent.KEYCODE_2,
    KeyEvent.KEYCODE_3,
    KeyEvent.KEYCODE_4,
    KeyEvent.KEYCODE_5,
    KeyEvent.KEYCODE_6,
    KeyEvent.KEYCODE_7,
    KeyEvent.KEYCODE_8,
    KeyEvent.KEYCODE_9,
)

/**
 * 确认键诊断日志（只在调用方声明了 node 名时输出，且只针对确认键，避免刷屏）
 *
 * 用 **INFO 级**：这台 TCL 电视整机不采集 D 级日志（28406 行里 D 级 0 条），
 * 埋点用 Log.d 在真机上完全不可见，等于没有诊断能力。
 *
 * 一次确认键在详情页会留下两行，一眼就能判断按键停在哪：
 * 1. `node=vodDetailRoot key=KEYCODE_DPAD_CENTER ... ownsKey=false` —— 根容器收到但自身不处理（只是路过）；
 * 2. `node=vodLineChip key=KEYCODE_DPAD_CENTER ... ownsKey=true result=TAP` —— 真正持有该键的控件已触发动作。
 * 若第 2 行缺失，说明按键根本没到达该控件；若 `result=NONE`，说明被状态机判成了重复按键。
 */
private fun logLeanbackKeyDiag(
    node: String,
    nativeKeyEvent: KeyEvent,
    ownsKey: Boolean,
    result: LeanbackKeyAction,
) {
    if (node.isEmpty()) return
    if (!LeanbackConfirmKeyCodes.contains(nativeKeyEvent.keyCode)) return
    // 抬起事件只在确实触发动作时记录，一次按键最多两行
    if (nativeKeyEvent.action != KeyEvent.ACTION_DOWN && result == LeanbackKeyAction.NONE) return

    Log.i(
        LEANBACK_KEY_DIAG_TAG,
        "node=$node key=${KeyEvent.keyCodeToString(nativeKeyEvent.keyCode)}" +
                " action=${nativeKeyEvent.action} repeat=${nativeKeyEvent.repeatCount}" +
                " ownsKey=$ownsKey result=$result",
    )
}

/**
 * 遥控器按键处理：短按在 ACTION_DOWN 立即触发（不依赖 UP），长按语义保持不变
 *
 * 长按只在 [onKeyLongTap] 注册了对应键时才生效，其余键一律「按下即触发」。
 * 这里固定返回 false（不消费事件）：本工程的可点击元素都是「plain Box + focusable」，
 * 没有 tv-material Card/Button 的 clickable 二次处理，所以不存在「一次按键触发两次」；
 * 一旦提前消费，tv-material 组件内部 clickable 的按键处理会被整体吞掉。
 *
 * 【本节点没有该键的动作时直接跳过状态机】这是详情页确认键失效的根因修复：
 * `onPreviewKeyEvent` 是「根 → 焦点节点」方向派发，祖先容器一定先于真正持有该键的子控件收到按键。
 * 旧实现里祖先也会走 [LeanbackKeyPressTracker]，即使它没有该键的回调，也会把这次按下
 * 写进进程级去重表 `sharedFiredDownTimes`；子控件随后被判成「同一次按下的重复事件」而静默丢弃，
 * 表现就是「焦点明明停在格子上、按确定键却毫无反应」。
 * 因此这里先判断本节点是否真的注册了该键，没注册就完全不参与（不改状态、不写去重表）。
 */
@Composable
fun Modifier.handleLeanbackKeyEvents(
    onKeyTap: Map<Int, () -> Unit> = emptyMap(),
    onKeyLongTap: Map<Int, () -> Unit> = emptyMap(),
    /** 按键抬起/取消时触发，用于停止长按连续动作（如连续快进），不参与 TAP/LONG_TAP 去重 */
    onKeyRelease: Map<Int, () -> Unit> = emptyMap(),
    diagTag: String = "",
): Modifier {
    val keyPressTracker = remember { LeanbackKeyPressTracker() }

    return onPreviewKeyEvent {
        val nativeKeyEvent = it.nativeKeyEvent
        val keyCode = nativeKeyEvent.keyCode

        // 未注册该键 → 直接放行给后面的节点（含焦点子控件），不进入状态机
        if (!onKeyTap.containsKey(keyCode)
            && !onKeyLongTap.containsKey(keyCode)
            && !onKeyRelease.containsKey(keyCode)
        ) {
            logLeanbackKeyDiag(diagTag, nativeKeyEvent, ownsKey = false, result = LeanbackKeyAction.NONE)
            return@onPreviewKeyEvent false
        }

        val action = keyPressTracker.onKeyEvent(
            keyCode = keyCode,
            action = nativeKeyEvent.action,
            repeatCount = nativeKeyEvent.repeatCount,
            downTime = nativeKeyEvent.downTime,
            hasLongTap = onKeyLongTap.containsKey(keyCode),
        )
        logLeanbackKeyDiag(diagTag, nativeKeyEvent, ownsKey = true, result = action)

        // 松手即通知释放回调：无论本次是短按还是长按，都能可靠停止长按启动的连续任务
        if (nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
            onKeyRelease[keyCode]?.invoke()
        }

        when (action) {
            LeanbackKeyAction.TAP -> onKeyTap[keyCode]?.invoke()
            LeanbackKeyAction.LONG_TAP -> onKeyLongTap[keyCode]?.invoke()
            LeanbackKeyAction.NONE -> Unit
        }

        false
    }
}

fun Modifier.handleLeanbackDragGestures(
    onSwipeUp: () -> Unit = {},
    onSwipeDown: () -> Unit = {},
    onSwipeLeft: () -> Unit = {},
    onSwipeRight: () -> Unit = {},
): Modifier {
    val speedThreshold = 100.dp
    val distanceThreshold = 10.dp

    val verticalTracker = VelocityTracker()
    var verticalDragOffset = 0f
    val horizontalTracker = VelocityTracker()
    var horizontalDragOffset = 0f


    return this then pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = {
                if (verticalDragOffset.absoluteValue > distanceThreshold.toPx()) {
                    if (verticalTracker.calculateVelocity().y > speedThreshold.toPx()) {
                        onSwipeDown()
                    } else if (verticalTracker.calculateVelocity().y < -speedThreshold.toPx()) {
                        onSwipeUp()
                    }
                }
            },
        ) { change, dragAmount ->
            verticalDragOffset += dragAmount
            verticalTracker.addPosition(change.uptimeMillis, change.position)
        }
    }.pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragEnd = {
                if (horizontalDragOffset.absoluteValue > distanceThreshold.toPx()) {
                    if (horizontalTracker.calculateVelocity().x > speedThreshold.toPx()) {
                        onSwipeRight()
                    } else if (horizontalTracker.calculateVelocity().x < -speedThreshold.toPx()) {
                        onSwipeLeft()
                    }
                }
            },
        ) { change, dragAmount ->
            horizontalDragOffset += dragAmount
            horizontalTracker.addPosition(change.uptimeMillis, change.position)
        }
    }
}

/**
 * 遥控器按键处理（便捷重载）
 *
 * 长按回调默认为 null，表示该键没有长按语义 —— 此时短按在 ACTION_DOWN 立即触发；
 * 只有显式传入 onLongXxx 的键才保持「DOWN 记录 → repeat 触发长按 → UP 触发短按」。
 * 确认动作同时绑定 DPAD_CENTER / ENTER / NUMPAD_ENTER（见 [LeanbackConfirmKeyCodes]）。
 *
 * 所有回调都是「可空、默认 null」：**没传回调的键不会登记**，
 * 因而不会把这次按下写进进程级去重表、把真正持有该键的子控件确认动作吞掉
 * （祖先容器也会收到 onPreviewKeyEvent，详见三参数重载的说明）。
 */
@Composable
fun Modifier.handleLeanbackKeyEvents(
    key: Any = Unit,
    onLeft: (() -> Unit)? = null,
    onLongLeft: (() -> Unit)? = null,
    onRight: (() -> Unit)? = null,
    onLongRight: (() -> Unit)? = null,
    onUp: (() -> Unit)? = null,
    onLongUp: (() -> Unit)? = null,
    onDown: (() -> Unit)? = null,
    onLongDown: (() -> Unit)? = null,
    onSelect: (() -> Unit)? = null,
    onLongSelect: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    onNumber: ((Int) -> Unit)? = null,
    onFastForward: (() -> Unit)? = null,
    onRewind: (() -> Unit)? = null,
    /** 长按左右/上下键松开时触发，用于停止长按启动的连续动作 */
    onLongRelease: (() -> Unit)? = null,
    diagTag: String = "",
) = this then handleLeanbackKeyEvents(
    onKeyTap = buildMap {
        onLeft?.let { put(KeyEvent.KEYCODE_DPAD_LEFT, it) }
        onRight?.let { put(KeyEvent.KEYCODE_DPAD_RIGHT, it) }
        onUp?.let {
            put(KeyEvent.KEYCODE_DPAD_UP, it)
            put(KeyEvent.KEYCODE_CHANNEL_UP, it)
        }
        onDown?.let {
            put(KeyEvent.KEYCODE_DPAD_DOWN, it)
            put(KeyEvent.KEYCODE_CHANNEL_DOWN, it)
        }

        // 确认键统一按 [LeanbackConfirmKeyCodes] 绑定：DPAD_CENTER / ENTER / NUMPAD_ENTER
        onSelect?.let { select -> LeanbackConfirmKeyCodes.forEach { put(it, select) } }

        onSettings?.let { settings ->
            put(KeyEvent.KEYCODE_MENU, settings)
            put(KeyEvent.KEYCODE_SETTINGS, settings)
            put(KeyEvent.KEYCODE_HELP, settings)
            put(KeyEvent.KEYCODE_H, settings)
        }

        onNumber?.let { number ->
            LeanbackNumberKeyCodes.forEachIndexed { digit, keyCode ->
                put(keyCode) { number(digit) }
            }
        }

        // 实体快进/快退键（部分遥控器自带）：点播态用于大步长快进/快退
        onFastForward?.let { ff ->
            put(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, ff)
        }
        onRewind?.let { rw ->
            put(KeyEvent.KEYCODE_MEDIA_REWIND, rw)
        }

        // 只有显式传入长按回调时才提供这个快捷入口键
        onLongSelect?.let { put(KeyEvent.KEYCODE_L, it) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            onLeft?.let { put(KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT, it) }
            onRight?.let { put(KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT, it) }
            onUp?.let { put(KeyEvent.KEYCODE_SYSTEM_NAVIGATION_UP, it) }
            onDown?.let { put(KeyEvent.KEYCODE_SYSTEM_NAVIGATION_DOWN, it) }
        }
    },
    onKeyLongTap = buildMap {
        onLongLeft?.let { put(KeyEvent.KEYCODE_DPAD_LEFT, it) }
        onLongRight?.let { put(KeyEvent.KEYCODE_DPAD_RIGHT, it) }
        onLongUp?.let {
            put(KeyEvent.KEYCODE_DPAD_UP, it)
            put(KeyEvent.KEYCODE_CHANNEL_UP, it)
        }
        onLongDown?.let {
            put(KeyEvent.KEYCODE_DPAD_DOWN, it)
            put(KeyEvent.KEYCODE_CHANNEL_DOWN, it)
        }
        onLongSelect?.let { longTap ->
            LeanbackConfirmKeyCodes.forEach { put(it, longTap) }
        }
    },
    onKeyRelease = if (onLongRelease == null) emptyMap() else buildMap {
        onLongLeft?.let { put(KeyEvent.KEYCODE_DPAD_LEFT, onLongRelease) }
        onLongRight?.let { put(KeyEvent.KEYCODE_DPAD_RIGHT, onLongRelease) }
        onLongUp?.let {
            put(KeyEvent.KEYCODE_DPAD_UP, onLongRelease)
            put(KeyEvent.KEYCODE_CHANNEL_UP, onLongRelease)
        }
        onLongDown?.let {
            put(KeyEvent.KEYCODE_DPAD_DOWN, onLongRelease)
            put(KeyEvent.KEYCODE_CHANNEL_DOWN, onLongRelease)
        }
        onLongSelect?.let { LeanbackConfirmKeyCodes.forEach { code -> put(code, onLongRelease) } }
    },
    diagTag = diagTag,
).pointerInput(key) {
    detectTapGestures(
        onTap = { onSelect?.invoke() },
        onLongPress = { onLongSelect?.invoke() },
        onDoubleTap = { onSettings?.invoke() },
    )
}

fun Modifier.handleLeanbackUserAction(onHandle: () -> Unit) =
    onPreviewKeyEvent { onHandle(); false }
        .pointerInput(Unit) { detectDragGestures { _, _ -> onHandle() } }
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { onHandle() },
                onDoubleTap = { onHandle() },
                onLongPress = { onHandle() },
                onPress = { onHandle() },
            )
        }