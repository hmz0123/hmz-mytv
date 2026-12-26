package top.yogiczy.mytv.ui.screens.leanback.settings.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.items
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository
import top.yogiczy.mytv.data.repositories.vod.VodSearchApiRanking
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/**
 * 「源健康度」只读面板
 *
 * 复用已积累的本地健康数据，把「为什么搜不到 / 为什么老切源」变成一眼可见的诊断信息：
 * - 直播线路：健康分（初始 100，超时扣 30，低于 40 沉底），来自 [IptvHealthRepository]（Room 落库）
 * - 点播接口：命中率（有结果次数占比），来自 [VodSearchApiRanking]（SP 落库）
 *
 * 纯只读展示，不发起任何网络请求，不修改任何状态。
 */
@Composable
fun LeanbackSettingsSourceHealthDialog(
    modifier: Modifier = Modifier,
    showDialogProvider: () -> Boolean = { false },
    onDismissRequest: () -> Unit = {},
) {
    if (!showDialogProvider()) return

    // 数据快照：进入面板时各读取一次（直播分数为纯内存，点播命中率从 SP 反序列化）
    var iptvScores by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var vodHits by remember { mutableStateOf<List<VodSearchApiRanking.ApiHitSummary>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            iptvScores = IptvHealthRepository.snapshot()
            vodHits = VodSearchApiRanking.summary()
        }
        loaded = true
    }

    val cancelFocusRequester = remember { FocusRequester() }
    LaunchedEffect(loaded) {
        runCatching { cancelFocusRequester.requestFocus() }
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        confirmButton = { Text("遥控器上下浏览，短按关闭") },
        title = { Text("源健康度") },
        text = {
            if (!loaded) {
                Text("读取中…")
            } else {
                TvLazyColumn(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "直播线路（${iptvScores.size} 条已记录）",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (iptvScores.isEmpty()) {
                                Text("暂无直播线路健康记录；播放过直播后会生成。", maxLines = 2)
                            }
                        }
                    }
                    items(
                        iptvScores.entries
                            .sortedByDescending { it.value }
                            .take(Constants.LIVE_HEALTH_SOURCE_HEALTH_MAX_LINES),
                    ) { (url, score) ->
                        val state = when {
                            score >= Constants.LIVE_HEALTH_SINK_THRESHOLD -> "正常"
                            else -> "已沉底"
                        }
                        SourceHealthRow(
                            label = url,
                            value = "$score 分 · $state",
                            healthy = score >= Constants.LIVE_HEALTH_SINK_THRESHOLD,
                        )
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "点播接口命中率（${vodHits.size} 个已记录）",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (vodHits.isEmpty()) {
                                Text("暂无点播接口命中记录；搜索过后会生成。", maxLines = 2)
                            }
                        }
                    }
                    items(
                        vodHits.take(Constants.VOD_SEARCH_HEALTH_MAX_APIS),
                    ) { summary ->
                        val percent = (summary.hitRate * 100).toInt()
                        SourceHealthRow(
                            label = summary.url,
                            value = "命中率 $percent%（${summary.hit} 次有结果 / ${summary.miss} 次无结果）",
                            healthy = summary.hitRate >= Constants.VOD_SEARCH_HEALTH_OK_RATE,
                        )
                    }
                }
            }
        },
    )
}

/**
 * 单条健康信息：只读文本行，不可聚焦（避免破坏弹窗焦点链）
 */
@Composable
private fun SourceHealthRow(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    healthy: Boolean,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            maxLines = 1,
            color = if (healthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}
