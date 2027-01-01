package top.yogiczy.mytv.ui.screens.leanback.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.ui.theme.leanbackFocusOutline
import top.yogiczy.mytv.ui.utils.PosterImageLoader
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 海报卡片统一宽高比（宽 / 高）：0.78 较标准 2:3 略紧凑，单卡总高下降约 25dp，
 * 保证首页（含继续观看行）与搜索页向下翻看多行时底部片名/年份完整展示不被裁切
 */
const val POSTER_CARD_ASPECT_RATIO = 0.78f

/**
 * 海报卡片（海报墙 / 收藏 / 历史共用）
 * 焦点高亮统一由 leanbackFocusOutline 驱动（不遮挡海报）：发光描边 + 微缩放；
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

    Column(
        modifier = modifier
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
            .leanbackFocusOutline(isFocused)
            .focusable()
            .handleLeanbackKeyEvents(onSelect = onSelect)
            .padding(bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(POSTER_CARD_ASPECT_RATIO)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            LeanbackPosterImage(
                url = item.poster,
                contentDescription = item.name,
                modifier = Modifier.fillMaxSize(),
            )
            // 评分角标叠在海报左上角，不占布局空间、不挤压下方片名
            LeanbackPosterRatingBadge(
                rating = item.rating,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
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
 * 海报角落评分角标（★ 9.4）：微透明深色底 + 暖金色星标，不占布局空间；
 * 评分为空（无有效评分）时不渲染，调用方负责定位（统一放左上角避开右上角线路数角标）
 */
@Composable
fun LeanbackPosterRatingBadge(
    rating: String,
    modifier: Modifier = Modifier,
) {
    if (rating.isBlank()) return
    val starColor = Color(0xFFFFC53D)

    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = starColor)) { append("★ ") }
                withStyle(SpanStyle(color = Color.White)) { append(rating) }
            },
            style = MaterialTheme.typography.labelSmall,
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
