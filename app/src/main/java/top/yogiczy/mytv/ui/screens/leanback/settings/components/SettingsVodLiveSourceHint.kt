package top.yogiczy.mytv.ui.screens.leanback.settings.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yogiczy.mytv.data.repositories.iptv.IptvRepository
import top.yogiczy.mytv.data.repositories.vod.VodLiveSourceLinker
import top.yogiczy.mytv.ui.screens.leanback.settings.LeanbackSettingsViewModel
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.utils.SP
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 「点播源内含直播源」确认弹窗
 *
 * 用户在源库里加一份 TVBox 点播配置后，配置里的 lives 字段往往已经把直播源配好了，
 * 这里只问一次「要不要顺手把它设为当前直播源」，避免用户还要去自定义直播源里再填一遍地址。
 *
 * 焦点规范：初始焦点落在「取消」（安全项），两个按钮都可聚焦且获得焦点时描边高亮，
 * 弹窗只有这两个焦点节点，不存在遥控器到不了的控件。
 */
@Composable
fun LeanbackSettingsVodLiveSourceHintDialog(
    modifier: Modifier = Modifier,
    settingsViewModel: LeanbackSettingsViewModel = viewModel(),
) {
    // 队列为空时不渲染任何内容；队列变化（新增/应答）会自动触发重组
    val hint = VodLiveSourceLinker.currentHint ?: return

    val coroutineScope = rememberCoroutineScope()
    val cancelFocusRequester = remember { FocusRequester() }

    // 初始焦点固定在「取消」：误触确认会直接换掉当前直播源，属于破坏性操作
    LaunchedEffect(hint.handledKey) {
        runCatching { cancelFocusRequester.requestFocus() }
    }

    /** 拒绝：记住已忽略，同一个源不再弹 */
    fun reject() = VodLiveSourceLinker.reject(hint)

    /** 确认：加入直播源历史并切换为当前直播源，同时同步设置页的内存状态 */
    fun accept() {
        VodLiveSourceLinker.accept(hint)
        // 设置页的直播源状态是内存副本，直接改 SP 后必须同步一次，否则界面仍显示旧源
        settingsViewModel.iptvSourceUrl = SP.iptvSourceUrl
        settingsViewModel.iptvSourceUrlHistoryList = SP.iptvSourceUrlHistoryList
        // 切换直播源后必须清掉旧源的频道缓存，否则首页仍会展示上一个源的频道
        coroutineScope.launch {
            withContext(Dispatchers.IO) { runCatching { IptvRepository().clearCache() } }
        }
        LeanbackToastState.I.showToast("已添加为当前直播源")
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier,
        onDismissRequest = { reject() },
        confirmButton = { Text("遥控器左右移动，短按确认") },
        title = { Text("该配置内含直播源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("该配置内含直播源：${hint.liveUrl}")
                if (hint.liveCount > 1) {
                    Text("（该配置共声明 ${hint.liveCount} 个直播源，确认后全部加入历史直播源，可手动切换）")
                }
                Text("是否添加为当前直播源？添加后会加入「历史直播源」并可随时切换回来。")

                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    LeanbackVodLiveHintButton(
                        text = "取消",
                        focusRequester = cancelFocusRequester,
                        onSelect = { reject() },
                    )
                    LeanbackVodLiveHintButton(
                        text = "添加为当前直播源",
                        onSelect = { accept() },
                    )
                }
            }
        },
    )
}

/**
 * 提示弹窗按钮：可聚焦，获得焦点时描边高亮，短按确认
 */
@Composable
private fun LeanbackVodLiveHintButton(
    modifier: Modifier = Modifier,
    text: String,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .leanbackFocusHighlight(isFocused, MaterialTheme.shapes.small)
            .focusable()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .handleLeanbackKeyEvents(
                onSelect = {
                    if (isFocused) onSelect() else focusRequester.requestFocus()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            maxLines = 1,
            modifier = Modifier.padding(2.dp),
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
        )
    }
}
