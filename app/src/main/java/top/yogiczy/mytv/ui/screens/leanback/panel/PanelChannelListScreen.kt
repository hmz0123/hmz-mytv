package top.yogiczy.mytv.ui.screens.leanback.panel

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.data.entities.EpgList
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvGroupIdx
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.classicpanel.components.LeanbackClassicPanelIptvList
import top.yogiczy.mytv.ui.theme.LeanbackTheme
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents
import kotlin.math.max

/**
 * 全部频道列表（屏幕左侧）
 *
 * 交互约定（全部 ACTION_DOWN 一次生效）：
 * - 上下：在当前分组内浏览频道（初始焦点落在正在播放的频道上）
 * - 左右：切换分组（焦点始终留在列表内，不会跑到播放页导致按键失效）
 * - 确认：切台；返回：关闭
 *
 * 复用说明：频道列直接复用经典选台面板的 [LeanbackClassicPanelIptvList]
 * （竖向列表 + 反色高亮焦点 + 初始焦点定位 + 节目单副标题），不重写列表与焦点逻辑。
 */
@Composable
fun LeanbackPanelChannelListScreen(
    modifier: Modifier = Modifier,
    iptvGroupListProvider: () -> IptvGroupList = { IptvGroupList() },
    epgListProvider: () -> EpgList = { EpgList() },
    currentIptvProvider: () -> Iptv = { Iptv() },
    showProgrammeProgressProvider: () -> Boolean = { false },
    onIptvSelected: (Iptv) -> Unit = {},
    onClose: () -> Unit = {},
    autoCloseState: PanelAutoCloseState = rememberPanelAutoCloseState(
        timeout = Constants.UI_SCREEN_AUTO_CLOSE_DELAY,
        onTimeout = onClose,
    ),
) {
    val childPadding = rememberLeanbackChildPadding()
    val iptvGroupList = iptvGroupListProvider()
    val currentIptv = currentIptvProvider()

    // 用户手动切换过的分组；null 表示跟随当前频道所在分组
    // （直播源是异步加载的，用「跟随」而不是一次性快照，源加载完成后会自动对齐到当前频道所在分组）
    var pickedGroupIdx by remember { mutableStateOf<Int?>(null) }
    val currentGroupIdx = max(0, iptvGroupList.iptvGroupIdx(currentIptv))
    val groupIdx = (pickedGroupIdx ?: currentGroupIdx)
        .coerceIn(0, max(0, iptvGroupList.size - 1))
    val focusedGroup = iptvGroupList.getOrNull(groupIdx) ?: IptvGroup()

    // 跟随当前频道时：焦点落在正在播放的频道；手动换分组后：焦点落在该分组第一个频道
    val initialIptv = if (pickedGroupIdx == null && focusedGroup.iptvList.contains(currentIptv)) {
        currentIptv
    } else {
        focusedGroup.iptvList.firstOrNull() ?: Iptv()
    }

    fun switchGroup(step: Int) {
        if (iptvGroupList.isEmpty()) return
        pickedGroupIdx = (groupIdx + step + iptvGroupList.size) % iptvGroupList.size
        autoCloseState.active()
    }

    LaunchedEffect(Unit) {
        autoCloseState.active()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 吞掉面板区域的点击（点击面板外 = 关闭），避免触摸落到播放页误触发选台面板
            .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) }
            .handleLeanbackKeyEvents(
                onKeyTap = mapOf(
                    // 面板内再次按「节目单/信息/红键」直接收起，避免「按了没反应」
                    KeyEvent.KEYCODE_GUIDE to onClose,
                    KeyEvent.KEYCODE_INFO to onClose,
                    KeyEvent.KEYCODE_PROG_RED to onClose,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .padding(
                    start = childPadding.start,
                    top = childPadding.top,
                    bottom = childPadding.bottom,
                )
                .width(300.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
                // 焦点闭环：焦点始终留在面板内，左右键只切分组，不会误跑到播放页
                .focusGroup()
                .handleLeanbackKeyEvents(
                    onLeft = { switchGroup(-1) },
                    onRight = { switchGroup(1) },
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
            ) {
                Text(
                    text = "全部频道",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )

                Text(
                    text = if (iptvGroupList.isEmpty()) {
                        "正在加载频道…"
                    } else {
                        "分组 ${groupIdx + 1}/${iptvGroupList.size} · ${focusedGroup.name}" +
                                "（${focusedGroup.iptvList.size}个频道）"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalContentColor.current.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = "↑↓ 浏览频道 · ←→ 换分组 · 确认切台 · 返回关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalContentColor.current.copy(alpha = 0.6f),
                    maxLines = 1,
                )
            }

            // 分组切换（或直播源异步加载完成）后整体重建列表，保证新频道重新参与焦点与滚动定位
            key(groupIdx, focusedGroup.iptvList.size) {
                LeanbackClassicPanelIptvList(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    iptvGroupProvider = { focusedGroup },
                    iptvListProvider = { focusedGroup.iptvList },
                    epgListProvider = epgListProvider,
                    initialIptvProvider = { initialIptv },
                    onIptvSelected = onIptvSelected,
                    showProgrammeProgressProvider = showProgrammeProgressProvider,
                    onUserAction = { autoCloseState.active() },
                )
            }
        }
    }
}

@Preview(device = "id:Android TV (720p)")
@Composable
private fun LeanbackPanelChannelListScreenPreview() {
    LeanbackTheme {
        LeanbackPanelChannelListScreen(
            iptvGroupListProvider = { IptvGroupList.EXAMPLE },
            currentIptvProvider = { IptvGroupList.EXAMPLE.iptvList[3] },
        )
    }
}
