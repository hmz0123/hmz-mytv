package top.yogiczy.mytv.ui.screens.leanback.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.items
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.repositories.vod.VodLineResolutionMemory
import top.yogiczy.mytv.data.repositories.vod.VodLineSwitchPlanner
import top.yogiczy.mytv.data.repositories.vod.VodSkipConfig
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackActionButton
import top.yogiczy.mytv.ui.screens.leanback.main.components.formatDuration
import top.yogiczy.mytv.ui.screens.leanback.main.components.formatSpeed
import top.yogiczy.mytv.ui.screens.leanback.video.VideoAspectRatioPolicy
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/** 选集面板每行集数 */
private const val VOD_PANEL_EPISODE_COLUMNS = 6

/**
 * 点播选集面板（点播态下按菜单键/长按确认键呼出）
 *
 * 按键：方向键移动焦点、确认键立即起播该集、返回键关闭面板（由上层统一处理返回层级）。
 * 焦点默认落在当前正在播放的集上，避免「打开面板不知道光标在哪」。
 */
@Composable
fun LeanbackVodEpisodePanel(
    request: VodPlaybackRequest,
    isFavorite: Boolean = false,
    onFavoriteToggle: () -> Unit = {},
    onEpisodeSelect: (Int) -> Unit = {},
    onRestart: () -> Unit = {},
    onExitVod: () -> Unit = {},
    onCycleSpeed: () -> Unit = {},
    aspectRatioMode: SP.VideoPlayerAspectRatio = SP.VideoPlayerAspectRatio.ORIGINAL,
    onCycleAspectRatio: () -> Unit = {},
    skipConfig: VodSkipConfig = VodSkipConfig(),
    onSetIntro: () -> Unit = {},
    onClearIntro: () -> Unit = {},
    onSetOutro: () -> Unit = {},
    onClearOutro: () -> Unit = {},
    onLineSelect: (VodPlayLine) -> Unit = {},
    isSoftwareDecode: Boolean = false,
    onToggleDecoder: () -> Unit = {},
    speed: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val childPadding = rememberLeanbackChildPadding()
    val currentFocusRequester = remember { FocusRequester() }

    // 焦点锚点：面板一出现就落在当前集上；懒加载节点需要等布局完成，重试若干帧
    LaunchedEffect(request.episodeIndex, request.playUrl) {
        for (i in 0 until 8) {
            if (runCatching { currentFocusRequester.requestFocus() }.isSuccess) break
            kotlinx.coroutines.delay(40)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xE6000000)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = childPadding.start,
                    end = childPadding.end,
                    top = childPadding.top + 24.dp,
                    bottom = childPadding.bottom + 12.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = request.title.ifBlank { "点播" },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "正在播放：${request.currentEpisode.name}" +
                            " · 确定键播放/暂停，左右键快进快退",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LeanbackActionButton(text = "从头播放本集", onSelect = onRestart)
                LeanbackActionButton(text = "倍速 ${formatSpeed(speed)}", onSelect = onCycleSpeed)
                LeanbackActionButton(
                    text = "画面比例：${VideoAspectRatioPolicy.label(aspectRatioMode)}",
                    onSelect = onCycleAspectRatio,
                )
                LeanbackActionButton(
                    text = if (isFavorite) "已收藏" else "收藏",
                    onSelect = onFavoriteToggle,
                )
                LeanbackActionButton(text = "退出点播", onSelect = onExitVod)
                // 与直播快捷面板共用解码器切换逻辑：绿屏修复，切软解即写持久名单并重建当前地址
                LeanbackActionButton(
                    text = "解码器：${if (isSoftwareDecode) "软解" else "硬解"}（绿屏修复）",
                    onSelect = onToggleDecoder,
                )
            }
            // 片头/片尾跳过设置：仅多集剧集显示，独立第二行避免把第一行按钮挤出屏幕
            if (request.hasMultipleEpisode) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LeanbackActionButton(
                        text = if (skipConfig.introMs > 0L) {
                            "片头：${formatDuration(skipConfig.introMs)}"
                        } else {
                            "片头：未设"
                        },
                        onSelect = {
                            if (skipConfig.introMs > 0L) onClearIntro() else onSetIntro()
                        },
                    )
                    LeanbackActionButton(
                        text = if (skipConfig.outroMs > 0L) {
                            "片尾：${formatDuration(skipConfig.outroMs)}"
                        } else {
                            "片尾：未设"
                        },
                        onSelect = {
                            if (skipConfig.outroMs > 0L) onClearOutro() else onSetOutro()
                        },
                    )
                }
            }
            // 说明文本独立一行，避免与快捷按钮争抢宽度导致按钮被挤出屏幕
            Text(
                text = if (request.hasMultipleEpisode) {
                    "上下键可切换上一集/下一集，返回键关闭面板"
                } else {
                    "当前线路只有一集，返回键关闭面板"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )

            // 线路切换：当前线路 + 其它候选线路（自动换线时已失败被移出候选的线路不再出现）。
            // 确认键立即换源，换源后继承当前播放进度（由上层统一处理），面板随之关闭。
            val candidateLines = request.lines.filterNot { it.name == request.lineName }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "线路",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                TvLazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        LeanbackVodLineChip(
                            text = lineChipText(request.lineName.ifBlank { "当前线路" }, request.episodes, request.currentEpisode.name, request.episodeIndex),
                            selected = true,
                            // 选中当前线路时由上层提示「已经是当前线路」，避免按了没反应
                            onSelect = {
                                onLineSelect(
                                    VodPlayLine(
                                        name = request.lineName,
                                        episodes = request.episodes,
                                        pan = request.pan,
                                    )
                                )
                            },
                        )
                    }
                    items(candidateLines) { line ->
                        LeanbackVodLineChip(
                            text = lineChipText(line.name.ifBlank { "线路" }, line.episodes, request.currentEpisode.name, request.episodeIndex),
                            selected = false,
                            onSelect = { onLineSelect(line) },
                        )
                    }
                }
            }

            val episodes = request.episodes

            if (episodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "当前线路没有分集信息（单集播放）",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                TvLazyVerticalGrid(
                    columns = TvGridCells.Fixed(VOD_PANEL_EPISODE_COLUMNS),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(episodes) { index, episode ->
                        LeanbackVodPanelEpisodeItem(
                            text = episode.name.ifBlank { "第${index + 1}集" },
                            isPlaying = index == request.episodeIndex,
                            focusRequester = if (index == request.episodeIndex) {
                                currentFocusRequester
                            } else {
                                null
                            },
                            onSelect = { onEpisodeSelect(index) },
                        )
                    }
                }
            }

            // 播放进度提示：让用户知道当前看到哪里（断点续播的入口在详情页）
            Text(
                text = "提示：换线路会自动继承当前播放进度；退出后可继续上次播放位置；" +
                        "如需从头播放，按「从头播放本集」",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 点播线路全部失败面板
 *
 * 只有「当前线路失败 → 自动换其它线路也全部失败」后才出现，
 * 提供三个可操作入口：换线路（下一路线路）、选集（换集再试）、返回详情（回到首页详情页换片源）。
 * 焦点一出现即落在「换线路」上，遥控器一次确认就能继续操作，不会停在不可交互的「播放失败」画面。
 */
@Composable
fun LeanbackVodPlaybackFailedPanel(
    request: VodPlaybackRequest,
    onSwitchLine: () -> Unit = {},
    onOpenEpisodePanel: () -> Unit = {},
    onBackToDetail: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val childPadding = rememberLeanbackChildPadding()
    val switchLineFocusRequester = remember { FocusRequester() }

    LaunchedEffect(request.title, request.playUrl) {
        for (i in 0 until 8) {
            if (runCatching { switchLineFocusRequester.requestFocus() }.isSuccess) break
            kotlinx.coroutines.delay(40)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xE6000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(
                start = childPadding.start,
                end = childPadding.end,
                top = childPadding.top,
                bottom = childPadding.bottom,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "播放失败",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = "《${request.title.ifBlank { "该影片" }}》当前线路与其它备用线路都未能起播",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "线路：${request.lineName.ifBlank { "未知" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LeanbackActionButton(
                    text = "换线路",
                    focusRequester = switchLineFocusRequester,
                    onSelect = onSwitchLine,
                )
                LeanbackActionButton(text = "选集", onSelect = onOpenEpisodePanel)
                LeanbackActionButton(text = "返回详情", onSelect = onBackToDetail)
            }

            Text(
                text = "提示：确定键=换线路，菜单键/长按确定=选集，返回键=回详情页",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 线路条目文案：线路名 + 已探测到的分辨率标注
 *
 * 分辨率来自宽屏优选探测（m3u8 主列表 RESOLUTION 或试播首帧）写进 [VodLineResolutionMemory] 的内存缓存，
 * 未探测过的线路不额外标注，避免出现「没测过的线路显示成未知分辨率」这种误导。
 */
private fun lineChipText(
    lineName: String,
    episodes: List<VodEpisode>,
    currentEpisodeName: String,
    currentEpisodeIndex: Int,
): String {
    // 按「集名数字优先、下标兜底」对齐到这条线路上与当前集相同的那一集
    val alignedIndex = VodLineSwitchPlanner.resolveEpisodeIndex(
        currentEpisodeName,
        currentEpisodeIndex,
        episodes,
    )
    val url = episodes.getOrNull(alignedIndex)?.url.orEmpty()
    val label = VodLineResolutionMemory.labelOf(url) ?: return lineName
    val aspect = if (VodLineResolutionMemory.isNarrowKnown(url)) "4:3" else "宽屏"
    return "$lineName · $label · $aspect"
}

/**
 * 选集条目：可聚焦 + 焦点高亮（主色背景 + 描边 + 1.05 倍微缩放）
 */
@Composable
private fun LeanbackVodPanelEpisodeItem(
    text: String,
    isPlaying: Boolean,
    focusRequester: FocusRequester?,
    onSelect: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)

    Box(
        modifier = Modifier
            .height(52.dp)
            // 常规/播放态底色（非焦点样式），聚焦由统一修饰器覆盖
            .background(
                if (isPlaying) MaterialTheme.colorScheme.surfaceVariant
                else MaterialTheme.colorScheme.surface,
                shape,
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { isFocused = it.isFocused }
            .leanbackFocusHighlight(isFocused, shape)
            .focusable()
            .handleLeanbackKeyEvents(onSelect = onSelect)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = if (isPlaying) "▍$text" else text,
            style = MaterialTheme.typography.bodyMedium,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
