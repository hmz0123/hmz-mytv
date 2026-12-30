package top.yogiczy.mytv.ui.screens.leanback.quickpanel

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import top.yogiczy.mytv.data.entities.EpgProgrammeCurrent
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.panel.LeanbackPanelScreenTopRight
import top.yogiczy.mytv.ui.screens.leanback.panel.PanelAutoCloseState
import top.yogiczy.mytv.ui.screens.leanback.panel.components.LeanbackPanelIptvInfo
import top.yogiczy.mytv.ui.screens.leanback.panel.components.LeanbackPanelPlayerInfo
import top.yogiczy.mytv.ui.screens.leanback.panel.rememberPanelAutoCloseState
import top.yogiczy.mytv.ui.screens.leanback.quickpanel.components.LeanbackQuickPanelIptvChannelsDialog
import top.yogiczy.mytv.ui.screens.leanback.video.player.LeanbackVideoPlayer
import top.yogiczy.mytv.ui.theme.LeanbackTheme
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents
import top.yogiczy.mytv.ui.utils.handleLeanbackUserAction

@Composable
fun LeanbackQuickPanelScreen(
    modifier: Modifier = Modifier,
    currentIptvProvider: () -> Iptv = { Iptv() },
    currentIptvUrlIdxProvider: () -> Int = { 0 },
    /** 当前频道线路按健康分排序后的下标列表（高分在前，低分沉底） */
    currentIptvUrlOrderProvider: () -> List<Int> = { emptyList() },
    currentProgrammesProvider: () -> EpgProgrammeCurrent? = { null },
    currentIptvChannelNoProvider: () -> String = { "" },
    videoPlayerMetadataProvider: () -> LeanbackVideoPlayer.Metadata = { LeanbackVideoPlayer.Metadata() },
    videoPlayerAspectRatioProvider: () -> Float = { 16f / 9f },
    onChangeVideoPlayerAspectRatio: (Float) -> Unit = {},
    isSoftwareDecodeProvider: () -> Boolean = { false },
    onToggleDecoder: () -> Unit = {},
    onBlacklistCurrentLine: () -> Unit = {},
    onIptvUrlIdxChange: (Int) -> Unit = {},
    onClearCache: () -> Unit = {},
    onMoreSettings: () -> Unit = {},
    onVodSearch: () -> Unit = {},
    onClose: () -> Unit = {},
    autoCloseState: PanelAutoCloseState = rememberPanelAutoCloseState(
        timeout = Constants.UI_SCREEN_AUTO_CLOSE_DELAY,
        onTimeout = onClose,
    ),
) {
    val childPadding = rememberLeanbackChildPadding()

    // 面板根容器本身不可聚焦，把焦点请求打到根容器会导致落点不确定，
    // 面板打开后遥控器焦点可能仍停在播放页（表现为按键没反应、看不见光标）。
    // 这里把初始焦点明确锚定到第一个操作按钮上。
    val firstActionFocusRequester = remember { FocusRequester() }
    // 只有存在多条线路时才会渲染“多线路”按钮，只有这种情况它才是第一个按钮
    val hasMultipleChannels = currentIptvProvider().urlList.size > 1

    LaunchedEffect(Unit) {
        firstActionFocusRequester.requestFocus()
        autoCloseState.active()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f))
            // 菜单键在面板内再次按下时直接收起面板，避免“按了没反应”
            .handleLeanbackKeyEvents(
                onKeyTap = mapOf(
                    KeyEvent.KEYCODE_MENU to onClose,
                    KeyEvent.KEYCODE_SETTINGS to onClose,
                ),
            )
            .handleLeanbackUserAction { autoCloseState.active() }
            .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) },
    ) {
        LeanbackPanelScreenTopRight(
            channelNoProvider = currentIptvChannelNoProvider
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(
                    start = childPadding.start,
                    bottom = childPadding.bottom,
                    top = 20.dp,
                ),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                LeanbackPanelIptvInfo(
                    iptvProvider = currentIptvProvider,
                    iptvUrlIdxProvider = currentIptvUrlIdxProvider,
                    currentProgrammesProvider = currentProgrammesProvider,
                )

                LeanbackPanelPlayerInfo(
                    metadataProvider = videoPlayerMetadataProvider,
                )

                Row(
                    // 焦点闭环：遥控器在按钮行内左右移动，不会误跑到播放页
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    LeanbackQuickPanelActionMultipleChannels(
                        explicitFocusRequester = if (hasMultipleChannels) firstActionFocusRequester else null,
                        currentIptvProvider = currentIptvProvider,
                        currentIptvUrlIdxProvider = currentIptvUrlIdxProvider,
                        currentIptvUrlOrderProvider = currentIptvUrlOrderProvider,
                        onIptvUrlIdxChange = onIptvUrlIdxChange,
                        onUserAction = { autoCloseState.active() },
                    )

                    LeanbackQuickPanelButton(
                        explicitFocusRequester = if (hasMultipleChannels) null else firstActionFocusRequester,
                        titleProvider = { "清除缓存" },
                        onSelect = onClearCache,
                    )

                    LeanbackQuickPanelActionVideoAspectRatio(
                        videoPlayerAspectRatioProvider = videoPlayerAspectRatioProvider,
                        onChangeVideoPlayerAspectRatio = onChangeVideoPlayerAspectRatio,
                    )

                    // 解码器切换（直播/点播通用逻辑）：绿屏流不触发无画看门狗，只能由用户一键切软解
                    LeanbackQuickPanelButton(
                        titleProvider = {
                            "解码器：${if (isSoftwareDecodeProvider()) "软解" else "硬解"}（绿屏修复）"
                        },
                        onSelect = onToggleDecoder,
                    )

                    // 马赛克/串台线路：按当前频道名 + URL 精准拉黑 24 小时后自动切备用线
                    LeanbackQuickPanelButton(
                        titleProvider = { "拉黑当前线路" },
                        onSelect = onBlacklistCurrentLine,
                    )

                    LeanbackQuickPanelButton(
                        titleProvider = { "点播搜索" },
                        onSelect = onVodSearch,
                    )

                    LeanbackQuickPanelButton(
                        titleProvider = { "更多设置" },
                        onSelect = onMoreSettings,
                    )
                }
            }
        }
    }
}

@Composable
private fun LeanbackQuickPanelButton(
    modifier: Modifier = Modifier,
    explicitFocusRequester: FocusRequester? = null,
    titleProvider: () -> String,
    onSelect: () -> Unit = {},
) {
    // 未指定外部焦点锚点时使用自身内部的 FocusRequester
    val innerFocusRequester = remember { FocusRequester() }
    val effectiveFocusRequester = explicitFocusRequester ?: innerFocusRequester
    var isFocused by remember { mutableStateOf(false) }

    androidx.tv.material3.Button(
        onClick = { },
        shape = ButtonDefaults.shape(
            shape = MaterialTheme.shapes.small,
        ),
        modifier = modifier
            .focusRequester(effectiveFocusRequester)
            .onFocusChanged {
                isFocused = it.isFocused || it.hasFocus
            }
            .handleLeanbackKeyEvents(
                onSelect = {
                    if (isFocused) onSelect()
                    else effectiveFocusRequester.requestFocus()
                },
            ),
    ) {
        androidx.tv.material3.Text(text = titleProvider())
    }
}

@Composable
private fun LeanbackQuickPanelActionMultipleChannels(
    explicitFocusRequester: FocusRequester? = null,
    currentIptvProvider: () -> Iptv = { Iptv() },
    currentIptvUrlIdxProvider: () -> Int = { 0 },
    currentIptvUrlOrderProvider: () -> List<Int> = { emptyList() },
    onIptvUrlIdxChange: (Int) -> Unit = {},
    onUserAction: () -> Unit = {},
) {
    if (currentIptvProvider().urlList.size > 1) {
        var showChannelsDialog by remember { mutableStateOf(false) }
        LeanbackQuickPanelButton(
            explicitFocusRequester = explicitFocusRequester,
            titleProvider = { "多线路" },
            onSelect = { showChannelsDialog = true },
        )
        LeanbackQuickPanelIptvChannelsDialog(
            showDialogProvider = { showChannelsDialog },
            onDismissRequest = { showChannelsDialog = false },
            iptvProvider = currentIptvProvider,
            iptvUrlIdxProvider = currentIptvUrlIdxProvider,
            urlOrderProvider = currentIptvUrlOrderProvider,
            onIptvUrlIdxChange = onIptvUrlIdxChange,
            onUserAction = onUserAction,
        )
    }
}

@Composable
private fun LeanbackQuickPanelActionVideoAspectRatio(
    videoPlayerAspectRatioProvider: () -> Float = { 16f / 9f },
    onChangeVideoPlayerAspectRatio: (Float) -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val screenAspectRatio =
        configuration.screenWidthDp.toFloat() / configuration.screenHeightDp.toFloat()
    LeanbackQuickPanelButton(
        titleProvider = {
            "画面比例 " + when (videoPlayerAspectRatioProvider()) {
                16f / 9f -> "16:9"
                4f / 3f -> "4:3"
                screenAspectRatio -> "自动拉伸"
                else -> "原始"
            }
        },
        onSelect = {
            onChangeVideoPlayerAspectRatio(
                when (videoPlayerAspectRatioProvider()) {
                    16f / 9f -> 4f / 3f
                    4f / 3f -> screenAspectRatio
                    screenAspectRatio -> 16f / 9f
                    else -> 16f / 9f
                }
            )
        },
    )
}

@Preview(device = "id:Android TV (720p)")
@Composable
private fun LeanbackQuickPanelScreenPreview() {
    LeanbackTheme {
        LeanbackQuickPanelScreen(currentIptvProvider = { Iptv.EXAMPLE },
            currentProgrammesProvider = { EpgProgrammeCurrent.EXAMPLE },
            videoPlayerMetadataProvider = {
                LeanbackVideoPlayer.Metadata(
                    videoWidth = 1920,
                    videoHeight = 1080,
                )
            })
    }
}