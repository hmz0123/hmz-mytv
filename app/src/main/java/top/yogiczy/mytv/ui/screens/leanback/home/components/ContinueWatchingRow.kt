package top.yogiczy.mytv.ui.screens.leanback.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.repositories.vod.VodContinueWatchingEntry
import top.yogiczy.mytv.ui.screens.leanback.components.POSTER_CARD_ASPECT_RATIO
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterImage
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterRatingBadge
import top.yogiczy.mytv.ui.theme.leanbackFocusOutline
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 首页「继续观看」横向快捷海报行
 * 位于顶部主导航与豆瓣分类栏之间，仅当本地存在可续播历史时显示。
 *
 * 焦点路由：栏内 ←→ 横向移动并滚动（首尾停住不跳出）；↑ 回顶部工具栏；↓ 进豆瓣分类栏。
 */
@Composable
fun LeanbackContinueWatchingRow(
    entries: List<VodContinueWatchingEntry>,
    focusRequesterFor: (String) -> FocusRequester,
    modifier: Modifier = Modifier,
    onFocused: (String) -> Unit = {},
    onSelect: (VodContinueWatchingEntry) -> Unit = {},
    onUp: () -> Unit = {},
    onDown: () -> Unit = {},
) {
    if (entries.isEmpty()) return

    val listState = rememberTvLazyListState()
    val coroutineScope = rememberCoroutineScope()

    /** 懒列表节点可能尚未挂载：重试若干帧请求焦点 */
    fun requestFocusWithRetry(target: FocusRequester) {
        coroutineScope.launch {
            for (i in 0 until 6) {
                if (runCatching { target.requestFocus() }.isSuccess) break
                delay(40)
            }
        }
    }

    /** 横向移动：先滚动到目标项保证节点挂载，再交焦 */
    fun moveTo(index: Int) {
        if (index !in entries.indices) return
        coroutineScope.launch {
            runCatching { listState.scrollToItem(index) }
            requestFocusWithRetry(focusRequesterFor(entries[index].key))
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "继续观看",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        TvLazyRow(
            modifier = Modifier.fillMaxWidth(),
            state = listState,
            // 上下留白给聚焦缩放与发光描边留出空间，避免被懒列表边界裁切
            contentPadding = PaddingValues(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
                LeanbackContinueWatchingCard(
                    entry = entry,
                    focusRequester = focusRequesterFor(entry.key),
                    onFocused = { onFocused(entry.key) },
                    onLeft = { moveTo(index - 1) },
                    onRight = { moveTo(index + 1) },
                    onUp = onUp,
                    onDown = onDown,
                    onSelect = { onSelect(entry) },
                )
            }
        }
    }
}

/**
 * 紧凑继续观看卡片：左侧 2:3 小海报（高约 120dp）+ 右侧片名与进度文案/细进度条
 */
@Composable
private fun LeanbackContinueWatchingCard(
    entry: VodContinueWatchingEntry,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onSelect: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val progress = entry.progress

    Row(
        modifier = Modifier
            .width(236.dp)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = shape,
            )
            .focusRequester(focusRequester)
            .onFocusChanged {
                isFocused = it.isFocused || it.hasFocus
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                val key = event.key
                val handled = key == Key.DirectionLeft || key == Key.DirectionRight ||
                        key == Key.DirectionUp || key == Key.DirectionDown
                if (!handled) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    when (key) {
                        Key.DirectionLeft -> onLeft()
                        Key.DirectionRight -> onRight()
                        Key.DirectionUp -> onUp()
                        Key.DirectionDown -> onDown()
                    }
                }
                // KeyUp 一并消费，避免原生焦点搜索在换焦后抢先处理导致焦点漂移
                true
            }
            // 唯一视觉高亮源：发光描边 + 微缩放，不额外手写焦点样式
            .leanbackFocusOutline(isFocused, shape)
            .focusable()
            .handleLeanbackKeyEvents(onSelect = onSelect)
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .height(108.dp)
                .aspectRatio(POSTER_CARD_ASPECT_RATIO)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            LeanbackPosterImage(
                url = entry.item.poster,
                contentDescription = entry.item.name,
                modifier = Modifier.fillMaxSize(),
                requestWidth = 96.dp,
            )
            // 沿用全局评分角标（左上角，无评分不渲染）
            LeanbackPosterRatingBadge(
                rating = entry.item.rating,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = entry.item.name.ifBlank { "未知影片" },
                style = MaterialTheme.typography.titleSmall,
                color = leanbackFocusedContentColor(
                    isFocused,
                    MaterialTheme.colorScheme.onSurface,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = entry.progressLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (progress.durationMs > 0) {
                LinearProgressIndicator(
                    progress = {
                        (progress.positionMs.toFloat() / progress.durationMs).coerceIn(0f, 1f)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f),
                )
            }
        }
    }
}
