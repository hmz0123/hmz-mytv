package top.yogiczy.mytv.ui.screens.leanback.home.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import kotlinx.coroutines.delay
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.repositories.douban.DoubanChartCategory
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackActionButton
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterCard
import top.yogiczy.mytv.ui.utils.PosterImageLoader
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/** 海报墙列数（4K 电视一屏 6 列，卡片宽度自适应） */
const val POSTER_WALL_COLUMNS = 6

/** 分类标签「焦点即切换」的防抖时长（毫秒）：快速横向扫过时只加载最终停留的分类 */
private const val CATEGORY_FOCUS_SWITCH_DELAY_MS = 300L

/** 海报预取窗口：当前海报之后的 N 张提前下载（一屏约 12 张），减少翻页白块 */
private const val POSTER_PRELOAD_AHEAD = 12

/**
 * 豆瓣海报墙
 * 顶部为豆瓣榜单分类（元数据驱动，屏蔽采集站原始分类），下方为可聚焦的海报网格；
 * 数据为空时给出明确的加载 / 失败 / 空态提示，绝不出现空白首屏。
 */
@Composable
fun LeanbackPosterWall(
    categories: List<DoubanChartCategory>,
    selectedCategory: DoubanChartCategory,
    items: List<VodPosterItem>,
    loading: Boolean,
    fromCache: Boolean,
    error: String?,
    onCategorySelect: (DoubanChartCategory) -> Unit,
    onRetry: () -> Unit,
    onItemSelect: (VodPosterItem) -> Unit,
    onUpToToolbar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 焦点所在的分类标签（用于「焦点即切换」）
    var focusedCategory by remember { mutableStateOf<DoubanChartCategory?>(null) }

    // 焦点即切换：标签停稳一小段时间后自动加载该分类；焦点继续移动会取消上一次待切换，
    // 因此快速扫过多个标签时只会真正请求最终停留的那个分类
    LaunchedEffect(focusedCategory, selectedCategory) {
        val target = focusedCategory ?: return@LaunchedEffect
        if (target == selectedCategory) return@LaunchedEffect
        delay(CATEGORY_FOCUS_SWITCH_DELAY_MS)
        onCategorySelect(target)
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            categories.forEach { category ->
                LeanbackCategoryChip(
                    text = category.title,
                    selected = category == selectedCategory,
                    onSelect = { onCategorySelect(category) },
                    onFocused = { focusedCategory = category },
                    onUp = onUpToToolbar,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // 状态提示：加载中 / 缓存降级 / 条数
            Text(
                text = when {
                    loading && items.isEmpty() -> "正在加载豆瓣榜单…"
                    loading -> "正在刷新豆瓣榜单…"
                    fromCache -> "当前为本地缓存（${items.size} 部）"
                    else -> "共 ${items.size} 部"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (items.isNotEmpty()) {
                TvLazyVerticalGrid(
                    columns = TvGridCells.Fixed(POSTER_WALL_COLUMNS),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(items) { index, item ->
                        // 预取后续一屏的海报（磁盘缓存，不解码不占内存），翻页时海报少白块
                        LaunchedEffect(index, items) {
                            val end = (index + POSTER_PRELOAD_AHEAD).coerceAtMost(items.size)
                            for (i in index + 1 until end) {
                                PosterImageLoader.preload(items[i].poster)
                            }
                        }
                        LeanbackPosterCard(
                            item = item,
                            // 首行按上把焦点交还工具栏，避免焦点被海报墙“困住”
                            onUpFromFirstRow = if (index < POSTER_WALL_COLUMNS) onUpToToolbar else null,
                            onSelect = { onItemSelect(item) },
                        )
                    }
                }
            } else {
                LeanbackPosterWallEmptyState(
                    message = when {
                        error != null -> error
                        else -> "正在加载豆瓣榜单…"
                    },
                    onRetry = onRetry,
                )
            }
        }
    }
}

/**
 * 豆瓣榜单分类标签：可聚焦，焦点时主色背景 + 描边 + 微缩放
 * 焦点到位即切换该分类内容（确认键同样生效）；按上回到顶部工具栏
 */
@Composable
private fun LeanbackCategoryChip(
    text: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onFocused: () -> Unit,
    onUp: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        label = "categoryChipScale",
    )

    Box(
        modifier = Modifier
            .scale(scale)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp && event.key == Key.DirectionUp) {
                    onUp()
                    true
                } else {
                    false
                }
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    isFocused -> MaterialTheme.colorScheme.primary
                    selected -> MaterialTheme.colorScheme.surfaceVariant
                    else -> Color.Transparent
                }
            )
            .border(
                width = 2.dp,
                color = when {
                    isFocused -> MaterialTheme.colorScheme.onPrimary
                    selected -> MaterialTheme.colorScheme.primary
                    else -> Color.Transparent
                },
                shape = RoundedCornerShape(8.dp),
            )
            .focusable()
            .handleLeanbackKeyEvents(onSelect = onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = when {
                isFocused -> MaterialTheme.colorScheme.onPrimary
                selected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
        )
    }
}

/**
 * 海报墙空态 / 失败态：明确文案 + 常驻可聚焦「重新加载」按钮
 * 按钮始终存在（加载中也保留），避免点击后控件消失导致遥控器焦点丢失
 */
@Composable
private fun LeanbackPosterWallEmptyState(
    message: String,
    onRetry: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LeanbackActionButton(
                text = "重新加载",
                focusRequester = remember { FocusRequester() },
                onSelect = onRetry,
            )
        }
    }
}
