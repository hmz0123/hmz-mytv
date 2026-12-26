package top.yogiczy.mytv.ui.vod

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodEpisodeItem
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodLineChip
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodLoadingCard
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodSiteIssueRow
import top.yogiczy.mytv.ui.screens.leanback.vod.leanbackVodFocusNeighbors
import top.yogiczy.mytv.ui.utils.LeanbackKeyPressTracker
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 点播详情页「线路 chip / 分集格子 / 加载卡片」确认键响应的 Compose UI 测试
 *
 * 真机问题：焦点确实停在格子上，但 DPAD_CENTER / ENTER 完全没反应（触摸点按正常）。
 * 根因是详情页根节点上挂了一个只绑定「信息键 / 菜单键」的预览按键处理器：
 * onPreviewKeyEvent 是「根 → 焦点节点」派发，祖先先收到按键并把它登记进进程级去重表，
 * 真正持有确认键的子控件随后被判成「同一次按下的重复事件」而静默丢弃。
 *
 * 因此这里刻意复刻详情页的真实结构：根节点带信息键/菜单键预览处理器 + 真实控件，
 * 断言一次确认键只触发一次动作（不多也不少），两个键码（DPAD_CENTER / ENTER）都要覆盖。
 *
 * 需要设备/模拟器执行：./gradlew connectedDebugAndroidTest
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class VodDetailKeyPressTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 线路 chip 被触发的次数（一次按键只能是 1） */
    private var lineTaps = 0

    /** 分集格子被触发的次数 */
    private var episodeTaps = 0

    /** 加载卡片「立即重试」被触发的次数 */
    private var retryTaps = 0

    /** 去重记录是进程级的，每个用例开始前清空，避免用例之间互相影响 */
    @Before
    fun reset() {
        lineTaps = 0
        episodeTaps = 0
        retryTaps = 0
        LeanbackKeyPressTracker.clearSharedFiredHistory()
    }

    /** 复刻详情页结构：根节点只绑定信息键/菜单键，内部是真实使用的三个控件 */
    @Composable
    private fun DetailLikeContent() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .handleLeanbackKeyEvents(
                    onKeyTap = mapOf(
                        KeyEvent.KEYCODE_INFO to { },
                        KeyEvent.KEYCODE_MENU to { },
                    ),
                ),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                TvLazyRow {
                    itemsIndexed(items = listOf("线路1")) { _, line ->
                        LeanbackVodLineChip(
                            text = line,
                            selected = true,
                            onSelect = { lineTaps++ },
                            modifier = Modifier.testTag("lineChip"),
                        )
                    }
                }

                TvLazyVerticalGrid(columns = TvGridCells.Fixed(6)) {
                    itemsIndexed(items = listOf("第1集")) { _, episode ->
                        LeanbackVodEpisodeItem(
                            text = episode,
                            onSelect = { episodeTaps++ },
                            modifier = Modifier.testTag("episodeItem"),
                        )
                    }
                }

                LeanbackVodLoadingCard(
                    elapsedSeconds = 3,
                    onRetry = { retryTaps++ },
                    modifier = Modifier.testTag("loadingCard"),
                )
            }
        }
    }

    /** 焦点落到目标控件后按一次确认键 */
    private fun pressCenterOn(tag: String, key: Key = Key.DirectionCenter) {
        composeRule.onNodeWithTag(tag).requestFocus()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(tag).performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    /**
     * 复刻详情页的「线路列表 → 站点明细行 → 分集列表」垂直结构，
     * 并复用详情页真实的邻接接线 [leanbackVodFocusNeighbors]。
     */
    @Composable
    private fun FocusNeighborsContent(showSiteIssueRow: Boolean) {
        val siteIssueFocusRequester = remember { FocusRequester() }

        Column(modifier = Modifier.fillMaxSize()) {
            TvLazyRow {
                itemsIndexed(items = listOf("线路1")) { _, line ->
                    LeanbackVodLineChip(
                        text = line,
                        selected = true,
                        onSelect = { },
                        modifier = Modifier.testTag("lineChip"),
                    )
                }
            }

            if (showSiteIssueRow) {
                LeanbackVodSiteIssueRow(
                    text = "1 个站点不可用（站点类缺失 1）· 按确定键查看明细",
                    onSelect = { },
                    modifier = Modifier
                        .focusRequester(siteIssueFocusRequester)
                        .testTag("siteIssueRow"),
                )
            }

            TvLazyVerticalGrid(columns = TvGridCells.Fixed(6)) {
                itemsIndexed(items = List(12) { "第${it + 1}集" }) { index, episode ->
                    LeanbackVodEpisodeItem(
                        text = episode,
                        onSelect = { },
                        modifier = Modifier
                            .leanbackVodFocusNeighbors(
                                upRequester = siteIssueFocusRequester
                                    .takeIf { showSiteIssueRow && index < 6 },
                            )
                            .testTag("episode$index"),
                    )
                }
            }
        }
    }

    private fun pressUpOn(tag: String) = pressCenterOn(tag, Key.DirectionUp)

    @Test
    fun 站点行存在时分集第一行按上落到站点行() {
        composeRule.setContent { FocusNeighborsContent(showSiteIssueRow = true) }

        pressUpOn("episode0")

        composeRule.onNodeWithTag("siteIssueRow").assertIsFocused()
    }

    @Test
    fun 站点行存在时非第一行的分集按上不跳站点行() {
        composeRule.setContent { FocusNeighborsContent(showSiteIssueRow = true) }

        // index 6 已是第二行：按上应该仍在分集内部换行，不能跳到站点行
        pressUpOn("episode6")

        composeRule.onNodeWithTag("siteIssueRow").assertIsNotFocused()
    }

    @Test
    fun 站点行不存在时分集按上不会新增停靠点() {
        composeRule.setContent { FocusNeighborsContent(showSiteIssueRow = false) }

        // 站点行不存在时保持原行为：分集按上直接回到上方列表，且不抛异常
        pressUpOn("episode0")

        composeRule.onNodeWithTag("lineChip").assertIsFocused()
    }

    @Test
    fun 线路chip响应DPAD_CENTER且只触发一次() {
        composeRule.setContent { DetailLikeContent() }

        pressCenterOn("lineChip", Key.DirectionCenter)

        assertEquals("线路 chip 一次确认键只能触发一次", 1, lineTaps)
        assertEquals("不该误触发分集", 0, episodeTaps)
    }

    @Test
    fun 分集格子响应DPAD_CENTER且只触发一次() {
        composeRule.setContent { DetailLikeContent() }

        pressCenterOn("episodeItem", Key.DirectionCenter)

        assertEquals("分集格子一次确认键只能触发一次", 1, episodeTaps)
        assertEquals("不该误触发线路", 0, lineTaps)
    }

    @Test
    fun 分集格子响应ENTER且只触发一次() {
        composeRule.setContent { DetailLikeContent() }

        pressCenterOn("episodeItem", Key.Enter)

        assertEquals("ENTER 必须与 DPAD_CENTER 一致", 1, episodeTaps)
    }

    @Test
    fun 加载卡片确认键即重试且只触发一次() {
        composeRule.setContent { DetailLikeContent() }

        pressCenterOn("loadingCard", Key.DirectionCenter)

        assertEquals("加载卡片的确认键＝立即重试，且只触发一次", 1, retryTaps)
    }
}
