package top.yogiczy.mytv.ui.screens.leanback.vod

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackActionButton
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterCard
import top.yogiczy.mytv.ui.screens.leanback.home.components.POSTER_WALL_COLUMNS

/**
 * 本机点播记录页（收藏 / 历史共用）
 * 数据来自本机 SP 记录，卡片焦点规范与海报墙一致；为空时给出明确空态与操作指引。
 */
@Composable
fun LeanbackVodRecordScreen(
    title: String,
    items: List<VodPosterItem>,
    emptyText: String,
    onItemSelect: (VodPosterItem) -> Unit,
    onUpToToolbar: () -> Unit,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "共 ${items.size} 部",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.weight(1f))
            if (onClear != null && items.isNotEmpty()) {
                LeanbackActionButton(text = "清空全部", onSelect = onClear)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TvLazyVerticalGrid(
                columns = TvGridCells.Fixed(POSTER_WALL_COLUMNS),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(items) { index, item ->
                    LeanbackPosterCard(
                        item = item,
                        onUpFromFirstRow = if (index < POSTER_WALL_COLUMNS) onUpToToolbar else null,
                        onSelect = { onItemSelect(item) },
                    )
                }
            }
        }
    }
}
