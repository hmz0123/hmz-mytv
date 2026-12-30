package top.yogiczy.mytv.ui.screens.leanback.panel

import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import kotlinx.coroutines.delay
import top.yogiczy.mytv.data.entities.EpgList
import top.yogiczy.mytv.data.entities.EpgList.Companion.currentProgrammes
import top.yogiczy.mytv.data.entities.EpgProgramme.Companion.progress
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvGroupIdx
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.main.components.LiveChannelLocator
import top.yogiczy.mytv.ui.theme.LeanbackTheme
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents
import kotlin.math.max

/**
 * 全部频道列表（屏幕左侧，同列树形展开）
 *
 * 交互约定（单轴上下键，全部 ACTION_DOWN 一次生效）：
 * - 直播态首次返回/节目单键：展开当前播放频道所属分组，焦点与高亮直接落在组内「正在播放的频道」；
 * - 频道级：上下只在当前展开组内移动（首/尾停住，不跨组）；OK 立即换台并收起；返回收起到分组级；
 * - 分组级：上下切分组；OK 展开该组并定位组内正在播放频道（无则首个）；返回收起列表退回点播首页；
 * - 左右键不参与此面板，直播态仍用于切换线路
 *
 * 焦点与高亮统一由 [focusedRowKeyProvider] 单一状态驱动：
 * - 上下键在面板根容器显式消费并推进该状态，避免 Compose/TV 原生焦点搜索把焦点移出懒列表导致「高亮消失」；
 * - 每行只在自己是目标行时绑定自身 FocusRequester 并重试若干帧请求焦点（runCatching 兜底），
 *   杜绝父级集中持有 FocusRequester 造成的 FocusRequester is not initialized 闪退；
 * - onFocusChanged 反向同步状态，保证任何来源的真实焦点变化都能让高亮跟随
 */
@Composable
fun LeanbackPanelChannelListScreen(
    modifier: Modifier = Modifier,
    iptvGroupListProvider: () -> IptvGroupList = { IptvGroupList() },
    epgListProvider: () -> EpgList = { EpgList() },
    currentIptvProvider: () -> Iptv = { Iptv() },
    showProgrammeProgressProvider: () -> Boolean = { false },
    expandedGroupIdxProvider: () -> Int? = { null },
    onExpandedGroupIdxChange: (Int?) -> Unit = {},
    focusedRowKeyProvider: () -> String? = { null },
    onFocusedRowKeyChange: (String?) -> Unit = {},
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
    val expandedGroupIdx = expandedGroupIdxProvider()
        ?.takeIf { it in iptvGroupList.indices }

    // 扁平行：分组行 + （仅展开组的）频道子行，同列竖排
    val rows = remember(iptvGroupList, expandedGroupIdx, currentIptv) {
        buildList {
            iptvGroupList.forEachIndexed { idx, group ->
                add(
                    ChannelListRow(
                        key = "g_$idx",
                        isGroup = true,
                        groupIdx = idx,
                        groupName = group.name,
                        channelCount = group.iptvList.size,
                        isCurrentPlaying = group.iptvList.contains(currentIptv),
                    )
                )
                if (idx == expandedGroupIdx) {
                    group.iptvList.forEachIndexed { cIdx, iptv ->
                        add(
                            ChannelListRow(
                                key = "c_${idx}_$cIdx",
                                isGroup = false,
                                groupIdx = idx,
                                iptv = iptv,
                                isCurrentPlaying = iptv == currentIptv,
                                isFirstChannel = cIdx == 0,
                                isLastChannel = cIdx == group.iptvList.lastIndex,
                            )
                        )
                    }
                }
            }
        }
    }

    val listState = rememberTvLazyListState(0)
    // 按频道名定位播放中的分组：后台刷新后线路池会变，data class 全等匹配会失效并回落到首个分组
    val playingGroupIdx = max(0, LiveChannelLocator.groupIndexOfChannel(iptvGroupList, currentIptv))
    val initialGroupRowIdx = rows.indexOfFirst { it.isGroup && it.groupIdx == playingGroupIdx }
        .coerceAtLeast(0)

    // 唯一焦点真源：外部指定优先，失效时按当前展开态/播放频道兜底
    val focusedRowKey = focusedRowKeyProvider()
        ?.takeIf { key -> rows.any { it.key == key } }
        ?: when {
            expandedGroupIdx != null ->
                rows.firstOrNull {
                    !it.isGroup && it.groupIdx == expandedGroupIdx && it.isCurrentPlaying
                }?.key
                    ?: rows.firstOrNull { !it.isGroup && it.groupIdx == expandedGroupIdx }?.key
                    ?: rows.firstOrNull { it.isGroup && it.groupIdx == expandedGroupIdx }?.key
            else ->
                rows.firstOrNull { it.isGroup && it.groupIdx == playingGroupIdx }?.key
        } ?: rows.firstOrNull()?.key

    LaunchedEffect(focusedRowKey) {
        if (focusedRowKeyProvider() != focusedRowKey) {
            onFocusedRowKeyChange(focusedRowKey)
        }
    }

    // 仅在目标行移出舒适视口时滚动，避免每按一次上下键都整屏滚动
    LaunchedEffect(focusedRowKey, rows) {
        val idx = rows.indexOfFirst { it.key == focusedRowKey }
        if (idx < 0) return@LaunchedEffect
        val first = listState.firstVisibleItemIndex
        if (idx <= first + 1 || idx >= first + 9) {
            runCatching { listState.animateScrollToItem(max(0, idx - 3)) }
        }
    }

    LaunchedEffect(Unit) {
        autoCloseState.active()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) }
            // 显式接管上下键：消费事件以阻止原生焦点搜索把焦点移出列表行，
            // 高亮由 focusedRowKey 状态统一推进，保证「按上下键高亮始终跟随」
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val step = when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> -1
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> 1
                    else -> 0
                }
                if (native.action == KeyEvent.ACTION_DOWN && step != 0) {
                    autoCloseState.active()
                    val nextKey = nextFocusRowKey(rows, focusedRowKey, step)
                    if (nextKey != focusedRowKey) {
                        Log.i("ChannelListFocus", "上下移动($step): $focusedRowKey -> $nextKey")
                        onFocusedRowKeyChange(nextKey)
                    }
                    true
                } else {
                    false
                }
            }
            .handleLeanbackKeyEvents(
                onKeyTap = mapOf(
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
                .width(340.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
            ) {
                Text(
                    text = "全部频道",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Text(
                    text = if (iptvGroupList.isEmpty()) {
                        "正在加载频道…"
                    } else if (expandedGroupIdx == null) {
                        "分组 ${initialGroupRowIdx + 1}/${iptvGroupList.size} · 上下选分组 · OK 展开"
                    } else {
                        val name = iptvGroupList.getOrNull(expandedGroupIdx)?.name.orEmpty()
                        "$name · 上下选频道 · OK 换台 · 返回回分组"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalContentColor.current.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "上下：浏览 · 确认：展开 / 换台 · 返回：回分组 / 关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalContentColor.current.copy(alpha = 0.6f),
                    maxLines = 1,
                )
            }

            TvLazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                itemsIndexed(rows, key = { _, row -> row.key }) { _, row ->
                    val isFocused = row.key == focusedRowKey
                    if (row.isGroup) {
                        ChannelListGroupRow(
                            row = row,
                            expanded = expandedGroupIdx == row.groupIdx,
                            isFocused = isFocused,
                            onSelect = {
                                if (expandedGroupIdx == row.groupIdx) {
                                    onExpandedGroupIdxChange(null)
                                    onFocusedRowKeyChange(row.key)
                                } else {
                                    onExpandedGroupIdxChange(row.groupIdx)
                                    // 展开时焦点直接落在组内正在播放频道（无则首个）
                                    val target = channelRowKeyForGroup(
                                        iptvGroupList, row.groupIdx, currentIptv
                                    )
                                    onFocusedRowKeyChange(target ?: row.key)
                                }
                            },
                            onFocusedRow = onFocusedRowKeyChange,
                        )
                    } else {
                        ChannelListChannelRow(
                            row = row,
                            isFocused = isFocused,
                            currentProgrammeTitle = epgListProvider()
                                .currentProgrammes(row.iptv)?.now?.title,
                            programmeProgress = epgListProvider()
                                .currentProgrammes(row.iptv)?.now?.progress(),
                            showProgrammeProgress = showProgrammeProgressProvider(),
                            onSelect = { onIptvSelected(row.iptv) },
                            onFocusedRow = onFocusedRowKeyChange,
                        )
                    }
                }
            }
        }
    }
}

private data class ChannelListRow(
    val key: String,
    val isGroup: Boolean,
    val groupIdx: Int = -1,
    val groupName: String = "",
    val channelCount: Int = 0,
    val iptv: Iptv = Iptv(),
    val isCurrentPlaying: Boolean = false,
    val isFirstChannel: Boolean = false,
    val isLastChannel: Boolean = false,
)

/**
 * 上下键焦点移动规则：
 * 1. 分组级在相邻分组行之间移动，首尾停住；
 * 2. 频道级只在当前展开组内移动，首/尾频道上下停住，不跨到相邻分组；
 * 3. 从分组行向下可进入其展开的第一个频道
 */
private fun nextFocusRowKey(
    rows: List<ChannelListRow>,
    currentKey: String?,
    step: Int,
): String? {
    if (rows.isEmpty()) return null
    val idx = rows.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 } ?: 0
    val current = rows[idx]
    val targetIdx = idx + step
    if (targetIdx !in rows.indices) return current.key
    val target = rows[targetIdx]
    if (!current.isGroup && current.groupIdx != target.groupIdx) return current.key
    return target.key
}

/** 指定分组内正在播放频道的行 key（无匹配时取该组首个频道） */
private fun channelRowKeyForGroup(
    iptvGroupList: IptvGroupList,
    groupIdx: Int,
    currentIptv: Iptv,
): String? {
    val channels = iptvGroupList.getOrNull(groupIdx)?.iptvList ?: return null
    if (channels.isEmpty()) return null
    val cIdx = channels.indexOfFirst { it == currentIptv }.takeIf { it >= 0 } ?: 0
    return "c_${groupIdx}_$cIdx"
}

/**
 * 行自身在 Modifier.focusRequester 绑定完成后才请求焦点，并重试若干帧覆盖懒列表延迟组合；
 * 所有 requestFocus 均以 runCatching 包裹，避免 FocusRequester is not initialized 闪退
 */
@Composable
private fun rememberRowFocusRequester(isTarget: Boolean): FocusRequester {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isTarget) {
        if (!isTarget) return@LaunchedEffect
        repeat(8) {
            if (runCatching { focusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(40)
        }
    }
    return focusRequester
}

@Composable
private fun ChannelListGroupRow(
    row: ChannelListRow,
    expanded: Boolean,
    isFocused: Boolean,
    onSelect: () -> Unit,
    onFocusedRow: (String) -> Unit,
) {
    val focusRequester = rememberRowFocusRequester(isFocused)
    val background = if (isFocused) MaterialTheme.colorScheme.onBackground
    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val contentColor = if (isFocused) MaterialTheme.colorScheme.background
    else MaterialTheme.colorScheme.onBackground

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .scale(if (isFocused) 1.03f else 1f)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .focusable()
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocusedRow(row.key) }
            .handleLeanbackKeyEvents(onSelect = { onSelect() })
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column {
            Text(
                text = "${if (expanded) "▾" else "▸"} ${row.groupIdx + 1}. ${row.groupName}",
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${row.channelCount} 个频道" +
                        if (row.isCurrentPlaying) "  ·  ▶ 正在播放" else "",
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.75f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ChannelListChannelRow(
    row: ChannelListRow,
    isFocused: Boolean,
    currentProgrammeTitle: String?,
    programmeProgress: Float?,
    showProgrammeProgress: Boolean,
    onSelect: () -> Unit,
    onFocusedRow: (String) -> Unit,
) {
    val focusRequester = rememberRowFocusRequester(isFocused)
    val background = if (isFocused) MaterialTheme.colorScheme.onBackground
    else MaterialTheme.colorScheme.background.copy(alpha = 0.5f)
    val contentColor = if (isFocused) MaterialTheme.colorScheme.background
    else MaterialTheme.colorScheme.onBackground

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .scale(if (isFocused) 1.03f else 1f)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .focusable()
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocusedRow(row.key) }
            .handleLeanbackKeyEvents(onSelect = { onSelect() })
            .padding(start = 30.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Column {
            Text(
                text = (if (row.isCurrentPlaying) "▶ " else "") + row.iptv.name,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = currentProgrammeTitle ?: "无节目",
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showProgrammeProgress && programmeProgress != null) {
                LinearProgressIndicator(
                    progress = { programmeProgress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = contentColor,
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
            currentIptvProvider = { Iptv() },
        )
    }
}
