package top.yogiczy.mytv.ui.screens.leanback.components

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.ui.utils.PosterImageLoader
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 海报卡片（海报墙 / 收藏 / 历史共用）
 * 遥控器焦点规范：可聚焦 + 获得焦点时 1.05 倍微缩放 + 主色亮描边 + 背景高亮；
 * 确认键（DPAD_CENTER / ENTER）进入详情页；首行按上可交还焦点给顶部工具栏。
 */
@Composable
fun LeanbackPosterCard(
    item: VodPosterItem,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onFocused: () -> Unit = {},
    onUpFromFirstRow: (() -> Unit)? = null,
    /** 辨识副标题（如「1997 · 电影」）：为空时退回只显示年份 */
    subtitle: String? = null,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        label = "posterCardScale",
    )

    Column(
        modifier = modifier
            .scale(scale)
            .focusRequester(focusRequester)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                // 第一行按上：焦点交还顶部工具栏，保证工具栏 ↔ 海报墙焦点链闭环
                if (onUpFromFirstRow != null
                    && event.type == KeyEventType.KeyUp
                    && event.key == Key.DirectionUp
                ) {
                    onUpFromFirstRow()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .handleLeanbackKeyEvents(onSelect = onSelect)
            .padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .then(
                    if (isFocused) {
                        Modifier.border(
                            width = 3.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(10.dp),
                        )
                    } else {
                        Modifier
                    }
                ),
        ) {
            LeanbackPosterImage(
                url = item.poster,
                contentDescription = item.name,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Text(
            text = item.name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isFocused) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Text(
            text = subtitle?.takeIf { it.isNotBlank() } ?: item.year.ifBlank { "年份未知" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * 海报图片：异步加载并降采样，加载中/失败时显示片名占位，避免出现纯黑块
 */
@Composable
fun LeanbackPosterImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    requestWidth: Dp = 140.dp,
) {
    val density = LocalDensity.current
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(url) {
        bitmap = runCatching {
            PosterImageLoader.load(
                url = url,
                reqWidthPx = with(density) { requestWidth.roundToPx() },
                reqHeightPx = with(density) { (requestWidth * 1.5f).roundToPx() },
            )
        }.getOrNull()
    }

    val currentBitmap = bitmap
    if (currentBitmap != null) {
        Image(
            bitmap = currentBitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = contentDescription.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(10.dp),
            )
        }
    }
}
