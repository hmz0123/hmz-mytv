package top.yogiczy.mytv.ui.utils

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 首页工具栏「焦点到位后一次确认即生效」的 Compose UI 测试
 *
 * 复刻 LeanbackHomeScreen 工具栏的 Modifier 链（focusRequester / onFocusChanged /
 * focusable / handleLeanbackKeyEvents），断言：
 * 1. 焦点刚移到某一项、立刻按确认键，只触发一次；
 * 2. 只有 ACTION_DOWN 到达（UP 被 Compose FocusOwnerImpl 丢弃）时，同样触发一次。
 *
 * 需要设备/模拟器执行：./gradlew connectedDebugAndroidTest
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LeanbackToolbarKeyPressTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val toolbarCount = 3

    @Composable
    private fun Toolbar(tapCounts: List<MutableState<Int>>, onTap: (Int) -> Unit) {
        val focusRequesters = remember { List(toolbarCount) { FocusRequester() } }

        TvLazyRow {
            itemsIndexed(items = List(toolbarCount) { it }) { index, _ ->
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .focusRequester(focusRequesters[index])
                        .onFocusChanged { }
                        .background(Color.DarkGray)
                        .testTag("item$index")
                        .focusable()
                        .handleLeanbackKeyEvents(onSelect = { onTap(index) }),
                )
            }
        }
    }

    private fun setContent(): List<MutableState<Int>> {
        val counts = List(toolbarCount) { mutableStateOf(0) }
        composeRule.setContent {
            Toolbar(tapCounts = counts) { index -> counts[index].value++ }
        }
        return counts
    }

    @Test
    fun 焦点移动后立即按确认只触发一次() {
        val counts = setContent()

        composeRule.onNodeWithTag("item0").requestFocus()
        composeRule.waitForIdle()

        // 移焦点到下一项，紧接着按确认（不额外等待，模拟用户快速操作）
        composeRule.onNodeWithTag("item0").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithTag("item1").performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals("一次确认键只应触发一次", 1, counts[1].value)
        assertEquals("焦点起点项不应被触发", 0, counts[0].value)
    }

    @Test
    fun 只有按下事件时也触发一次() {
        val counts = setContent()

        val target = composeRule.onNodeWithTag("item0")
        target.requestFocus()
        composeRule.waitForIdle()

        // 只发送 DOWN（模拟 UP 被 Compose FocusOwnerImpl 丢弃）
        target.performKeyInput { keyDown(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals("ACTION_DOWN 就应该触发动作", 1, counts[0].value)
    }
}
