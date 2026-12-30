package top.yogiczy.mytv.ui.screens.leanback.vod

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.ui.screens.leanback.main.components.VodSeekBarState
import top.yogiczy.mytv.ui.screens.leanback.main.components.formatDuration
import top.yogiczy.mytv.ui.theme.LeanbackTheme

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
