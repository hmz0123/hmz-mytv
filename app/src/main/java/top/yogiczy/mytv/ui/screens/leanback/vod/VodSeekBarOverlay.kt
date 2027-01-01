package top.yogiczy.mytv.ui.screens.leanback.vod

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.repositories.vod.VodSkipConfig
import top.yogiczy.mytv.ui.screens.leanback.main.components.VodSeekBarState
import top.yogiczy.mytv.ui.screens.leanback.main.components.formatDuration
import top.yogiczy.mytv.ui.screens.leanback.main.components.formatSpeed
import top.yogiczy.mytv.ui.screens.leanback.video.VideoAspectRatioPolicy
import top.yogiczy.mytv.ui.theme.LeanbackTheme
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 点播快进/快退进度条浮层
 *
 * 快进/快退时实时显示目标位置与总时长，长按连续快进过程中随每次跳转刷新，
 * 停手后由状态层延迟隐藏；纯展示组件，不获取焦点，不影响遥控器焦点链。
 */
@Composable
fun LeanbackVodSeekBarOverlay(
    state: VodSeekBarState,
    modifier: Modifier = Modifier,
) {
    val progress = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .width(520.dp)
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                // 暂停时传 title=「已暂停」；快进/快退沿用方向文案
                text = state.title ?: if (state.forward) "▶▶ 快进" else "◀◀ 快退",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "${formatDuration(state.positionMs)} / ${formatDuration(state.durationMs)}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
        )
    }
}

/**
 * 点播暂停时的分辨率角标（左上角）
 *
 * 文案由 [VodResolutionBadge] 按视频高度归一为 720P / 1080P / 2K / 4K；
 * 纯展示组件，不获取焦点，不影响遥控器焦点链。高度未知时不渲染。
 */
@Composable
fun LeanbackVodResolutionBadge(
    badge: String?,
    modifier: Modifier = Modifier,
) {
    if (badge.isNullOrBlank()) return

    Box(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = badge,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private data class VodShortcutItem(
    val key: String,
    val text: String,
    val enabled: Boolean,
    val action: () -> Unit,
)

/**
 * 暂停进度条下方的遥控器快捷操作按钮
 * 可聚焦但视觉置灰时仍可聚焦：确认键交给上层复用既有边界提示；焦点高亮统一走 leanbackFocusHighlight
 */
@Composable
private fun LeanbackVodShortcutButton(
    text: String,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onSelect: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val normalColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, shape)
            .focusRequester(focusRequester)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .leanbackFocusHighlight(isFocused, shape)
            .focusable()
            .padding(horizontal = 8.dp, vertical = 7.dp)
            .handleLeanbackKeyEvents(onSelect = onSelect),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = leanbackFocusedContentColor(isFocused, normalColor),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 点播暂停进度条 + 可聚焦快捷操作栏
 *
 * 焦点路由：
 * - 暂停后焦点默认留在视频根节点，←→ 快进退、OK 继续播放、数字键跳分钟不变；
 * - 根节点按 ↓ 进入按钮栏；栏内 ←→ 在按钮间移动（消费按键不触发快进退），OK 触发；
 * - ↑ 或返回键先退回视频根节点；切集/换线/继续播放导致暂停条消失时由上层回焦视频根节点；
 * - 菜单键打开选集面板、数字键输入分钟跳转在按钮栏聚焦时依然可用。
 *
 * 布局安全：卡片宽度由调用方 fillMaxWidth + widthIn(max) + 水平安全边距约束；
 * 高度自适应内容，按钮行上下留白 ≥6dp，保证聚焦缩放/发光描边不被裁切，窄屏时说明文案省略。
 */
@Composable
fun LeanbackVodPauseBarOverlay(
    state: VodSeekBarState,
    request: VodPlaybackRequest,
    speed: Float,
    aspectRatioMode: SP.VideoPlayerAspectRatio = SP.VideoPlayerAspectRatio.ORIGINAL,
    entryFocusRequester: FocusRequester,
    isFavorite: Boolean = false,
    onFavoriteToggle: () -> Unit = {},
    onResume: () -> Unit,
    onOpenEpisodePanel: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSwitchLine: () -> Unit,
    onCycleSpeed: () -> Unit,
    onCycleAspectRatio: () -> Unit = {},
    skipConfig: VodSkipConfig = VodSkipConfig(),
    onSetIntro: () -> Unit = {},
    onClearIntro: () -> Unit = {},
    onSetOutro: () -> Unit = {},
    onClearOutro: () -> Unit = {},
    onSeekDigit: (Int) -> Unit,
    onExitBar: () -> Unit,
    onBarFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val isMultiEpisode = request.hasMultipleEpisode
    val canPrev = isMultiEpisode && request.episodeIndex > 0
    val canNext = isMultiEpisode && request.episodeIndex < request.episodes.lastIndex
    val hasAlternativeLine = request.lines.any { it.name != request.lineName }

    val shortcuts = if (isMultiEpisode) {
        listOf(
            VodShortcutItem("resume", "继续播放", true, onResume),
            VodShortcutItem("episodes", "选集", true, onOpenEpisodePanel),
            VodShortcutItem("prev", "上一集", canPrev, onPrevEpisode),
            VodShortcutItem("next", "下一集", canNext, onNextEpisode),
            VodShortcutItem("speed", "倍速 ${formatSpeed(speed)}", true, onCycleSpeed),
            // 片头/片尾跳过设置：仅多集剧集显示，短按切换设置/清除，暂停条保持显示
            VodShortcutItem(
                "intro",
                if (skipConfig.introMs > 0L) "片头：${formatDuration(skipConfig.introMs)}"
                else "片头：未设",
                true,
                if (skipConfig.introMs > 0L) onClearIntro else onSetIntro,
            ),
            VodShortcutItem(
                "outro",
                if (skipConfig.outroMs > 0L) "片尾：${formatDuration(skipConfig.outroMs)}"
                else "片尾：未设",
                true,
                if (skipConfig.outroMs > 0L) onClearOutro else onSetOutro,
            ),
            VodShortcutItem(
                "aspect",
                "比例：${VideoAspectRatioPolicy.label(aspectRatioMode)}",
                true,
                onCycleAspectRatio,
            ),
            VodShortcutItem("favorite", if (isFavorite) "已收藏" else "收藏", true, onFavoriteToggle),
        )
    } else {
        listOf(
            VodShortcutItem("resume", "继续播放", true, onResume),
            VodShortcutItem("line", "切换线路", hasAlternativeLine, onSwitchLine),
            VodShortcutItem("speed", "倍速 ${formatSpeed(speed)}", true, onCycleSpeed),
            VodShortcutItem(
                "aspect",
                "比例：${VideoAspectRatioPolicy.label(aspectRatioMode)}",
                true,
                onCycleAspectRatio,
            ),
            VodShortcutItem("favorite", if (isFavorite) "已收藏" else "收藏", true, onFavoriteToggle),
        )
    }

    val entryKey = if (isMultiEpisode) "episodes" else "line"
    val requesterCache = remember { mutableMapOf<String, FocusRequester>() }
    val requesters = shortcuts.map { item ->
        if (item.key == entryKey) entryFocusRequester
        else requesterCache.getOrPut(item.key) { FocusRequester() }
    }
    var focusedIndex by remember { mutableStateOf(-1) }
    val hintText = if (focusedIndex >= 0) {
        "←→ 切换按钮 · ↑/返回 回到画面"
    } else {
        "↓ 操作栏 · ←→ 快进退 10秒 · 数字键跳分钟"
    }
    val navKeys = remember {
        setOf(
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
        )
    }

    Box(
        modifier = modifier
            .onFocusChanged {
                if (!it.hasFocus) {
                    focusedIndex = -1
                    onBarFocusChanged(false)
                }
            }
            .onPreviewKeyEvent { event ->
                val nativeKey = event.nativeKeyEvent
                if (focusedIndex < 0 || nativeKey.keyCode !in navKeys) {
                    return@onPreviewKeyEvent false
                }
                if (nativeKey.action == KeyEvent.ACTION_DOWN) {
                    when (nativeKey.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (focusedIndex > 0) {
                                runCatching { requesters[focusedIndex - 1].requestFocus() }
                            }
                        }

                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (focusedIndex < requesters.lastIndex) {
                                runCatching { requesters[focusedIndex + 1].requestFocus() }
                            }
                        }

                        KeyEvent.KEYCODE_DPAD_UP -> {
                            focusedIndex = -1
                            onExitBar()
                        }
                    }
                }
                true
            }
            .handleLeanbackKeyEvents(
                onSettings = { onOpenEpisodePanel() },
                onNumber = { onSeekDigit(it) },
                diagTag = "vodPauseShortcutBar",
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.title ?: if (state.forward) "▶▶ 快进" else "◀◀ 快退",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${formatDuration(state.positionMs)} / ${formatDuration(state.durationMs)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                shortcuts.forEachIndexed { index, item ->
                    LeanbackVodShortcutButton(
                        text = item.text,
                        enabled = item.enabled,
                        focusRequester = requesters[index],
                        onSelect = item.action,
                        onFocused = {
                            focusedIndex = index
                            onBarFocusChanged(true)
                        },
                    )
                }
            }
            // 动态操作提示独立一行置于按钮下方，不与按钮争抢宽度
            Text(
                text = hintText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Preview(device = "id:Android TV (720p)")
@Composable
private fun LeanbackVodSeekBarOverlayPreview() {
    LeanbackTheme {
        LeanbackVodSeekBarOverlay(
            state = VodSeekBarState(
                positionMs = 1_230_000,
                durationMs = 2_700_000,
                forward = true,
            ),
        )
    }
}
