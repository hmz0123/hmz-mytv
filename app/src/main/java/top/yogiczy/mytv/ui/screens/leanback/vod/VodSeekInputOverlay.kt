package top.yogiczy.mytv.ui.screens.leanback.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.ui.theme.LeanbackTheme

/**
 * 点播数字跳转输入浮层
 *
 * 点播态按数字键输入分钟数时显示在屏幕角落，提示用户「正在输入跳转分钟数」，
 * 停手或按确认键后跳转、按返回键取消；无输入时不显示（空串即隐藏）。
 */
@Composable
fun LeanbackVodSeekInputOverlay(
    modifier: Modifier = Modifier,
    seekInputProvider: () -> String = { "" },
) {
    val input = seekInputProvider()
    if (input.isEmpty()) return

    Column(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = input,
            style = MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "跳转到第 $input 分钟",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        )
    }
}

@Preview(device = "id:Android TV (720p)")
@Composable
private fun LeanbackVodSeekInputOverlayPreview() {
    LeanbackTheme {
        LeanbackVodSeekInputOverlay(
            seekInputProvider = { "12" }
        )
    }
}
