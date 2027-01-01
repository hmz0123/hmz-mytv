package top.yogiczy.mytv.ui.screens.leanback.vod

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed as rowItemsIndexed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPlaybackProgress
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.repositories.vod.VodLocalRecordRepository
import top.yogiczy.mytv.data.repositories.vod.VodMerger
import top.yogiczy.mytv.data.repositories.vod.VodMovieLinePriority
import top.yogiczy.mytv.data.repositories.vod.VodRepository
import top.yogiczy.mytv.data.repositories.vod.VodSiteUnavailableSummary
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackActionButton
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackConfirmDialog
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterImage
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterRatingBadge
import top.yogiczy.mytv.ui.screens.leanback.main.components.formatDuration
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/** 详情页分集每行集数 */
private const val VOD_DETAIL_EPISODE_COLUMNS = 6

/**
 * KeyDiag 节点名：真机排查「按了没反应」时，确认键按下会打印
 * `node=vodDetailRoot ownsKey=false` + `node=<具体控件> ownsKey=true result=TAP` 两行，
 * 缺第二行说明按键没到控件，`result=NONE` 说明被判成重复按键。
 */
private const val KEY_DIAG_ROOT = "vodDetailRoot"
private const val KEY_DIAG_LINE_CHIP = "vodLineChip"
private const val KEY_DIAG_EPISODE = "vodEpisodeItem"
private const val KEY_DIAG_LOADING_CARD = "vodLoadingCard"
private const val KEY_DIAG_SITE_ISSUE = "vodSiteIssueRow"
private const val KEY_DIAG_ACTION_BUTTON = "vodActionButton"

/**
 * 点播详情页
 * 按规范只接收「片名、上映年份、海报URL、简介」四个标准字段（[VodPosterItem]），
 * 进入后自动聚合搜索并拉取分集（苹果CMS 的 ac=detail 与 spider 的 detailContent 两条路），
 * 支持按线路选集播放；同一集有历史进度时弹出「继续播放 / 从头播放」二选一。
 */
@Composable
fun LeanbackVodDetailScreen(
    item: VodPosterItem,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit = {},
    onSearchLines: () -> Unit = {},
    onPlayEpisode: (VodPlaybackRequest) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val childPadding = rememberLeanbackChildPadding()
    val favoriteFocusRequester = remember { FocusRequester() }

    /** 「站点不可用」明细行的焦点锚点：供分集第一行按上时显式跳转 */
    val siteIssueFocusRequester = remember { FocusRequester() }

    val vodRepository = remember { VodRepository() }
    val coroutineScope = rememberCoroutineScope()

    // 分集加载状态（按影片隔离，切到另一部影片时重置）
    var loading by remember(item.uniqueKey) { mutableStateOf(true) }
    var lineList by remember(item.uniqueKey) { mutableStateOf<List<VodPlayLine>>(emptyList()) }
    var lineIndex by remember(item.uniqueKey) { mutableIntStateOf(0) }
    var loadError by remember(item.uniqueKey) { mutableStateOf("") }

    // 豆瓣简介为空时的兜底简介：来自聚合搜索命中的目标卡片（零额外请求，见 getVodPlayLinesFlow）
    var fallbackDescription by remember(item.uniqueKey) { mutableStateOf("") }

    // 加载已等待秒数：让「正在获取线路与分集…」变成有进度的加载态，而不是看起来卡死的静止文案
    var loadElapsedSeconds by remember(item.uniqueKey) { mutableIntStateOf(0) }

    // 重新获取计数：自增即重跑加载协程（LaunchedEffect 的 key 变化会取消上一次加载）
    var reloadToken by remember(item.uniqueKey) { mutableIntStateOf(0) }

    // 下一次加载是否强制清缓存（「重新获取」置 true）：降级剧集不写缓存，正片缓存也要强制略过
    var forceRefreshNext by remember(item.uniqueKey) { mutableStateOf(false) }

    // 站点不可用汇总（按原因分类）：只做一行非侵入提示，明细交给「信息键」查看
    var siteSummary by remember(item.uniqueKey) {
        mutableStateOf<VodSiteUnavailableSummary?>(null)
    }

    // 「站点不可用」明细行是否存在：只在存在时才改动上下焦点邻接，不存在时保持原 3 个停靠点行为
    val hasSiteIssueRow = (siteSummary?.total ?: 0) > 0

    // 断点续播提示：同一集存在可用进度时，先弹窗让用户选择继续或从头
    var pendingResume by remember(item.uniqueKey) {
        mutableStateOf<Pair<VodPlaybackRequest, VodPlaybackProgress>?>(null)
    }

    // 正在打开播放的目标（线路 / 分集下标）：条目内展示持久提示 + 防重复确认键
    var openingInProgress by remember(item.uniqueKey) { mutableStateOf(false) }
    var openingLineIndex by remember(item.uniqueKey) { mutableIntStateOf(-1) }
    var openingEpisodeIndex by remember(item.uniqueKey) { mutableIntStateOf(-1) }

    // 电影目标：全部线路都是 >2 集的同名剧集时，必须明确告知「以下为同名剧集线路」，不能静默当成电影
    val movieTarget = remember(item.uniqueKey) {
        VodMovieLinePriority.isMovieTarget(item.contentType)
    }
    val onlySeriesLines = movieTarget && lineList.isNotEmpty() &&
            lineList.all { it.episodes.size > VodMovieLinePriority.MOVIE_EPISODE_MAX }

    // 上次观看记录（仅用于头部提示）：SP + JSON 读取放在 IO，避免主线程做解析
    var latestProgress by remember(item.uniqueKey) { mutableStateOf<VodPlaybackProgress?>(null) }
    LaunchedEffect(item.uniqueKey) {
        latestProgress = withContext(Dispatchers.IO) {
            runCatching { VodLocalRecordRepository.getLatestProgress(item.uniqueKey) }.getOrNull()
        }
    }

    // 该影片各集播放进度映射（分集网格进度高亮用）：按「集 key」归并
    var progressMap by remember(item.uniqueKey) {
        mutableStateOf<Map<String, VodPlaybackProgress>>(emptyMap())
    }
    LaunchedEffect(item.uniqueKey) {
        progressMap = withContext(Dispatchers.IO) {
            runCatching { VodLocalRecordRepository.getProgressMap(item.uniqueKey) }.getOrDefault(emptyMap())
        }
    }

    // 进入详情页焦点明确落在「收藏」按钮上（与原行为一致，不抢焦点）
    LaunchedEffect(item.uniqueKey) {
        runCatching { favoriteFocusRequester.requestFocus() }
    }

    // 进入即异步拉取分集：协程 + 后台线程 + 超时 + 兜底，失败只提示不崩溃
    // 主线程只负责状态回写与计时，网络请求与 JSON 解析全部在 Default/IO 上执行
    // 流式：第一条线路详情一返回就立即显示并解锁播放，其余线路边拉边补（先到先播）
    LaunchedEffect(item.uniqueKey, reloadToken) {
        loading = true
        loadError = ""
        loadElapsedSeconds = 0
        siteSummary = null
        fallbackDescription = ""
        // 每次重拉都先清空上一轮的旧线路（尤其是「重新获取」要清掉兜底的同名剧集，避免误点播）
        lineList = emptyList()
        lineIndex = 0
        openingInProgress = false
        openingLineIndex = -1
        openingEpisodeIndex = -1
        // 强制刷新只作用于本轮：读取后立即复位，避免下一次普通加载也被强制清缓存
        val forceRefresh = forceRefreshNext
        forceRefreshNext = false
        val startedAt = System.currentTimeMillis()

        // 计时协程：每秒刷新「已等待 N 秒」，随本次加载结束自动取消
        val ticker = launch {
            while (isActive) {
                delay(1000)
                loadElapsedSeconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            }
        }

        // 站点不可用提示是纯内存读，放在后台线程读取一次即可（避免与搜索结果抢主线程）
        val summary = withContext(Dispatchers.Default) {
            runCatching { vodRepository.consumeUnavailableSummary() }.getOrNull()
        }
        siteSummary = summary

        // 聚合搜索 + 逐线路拉详情都是阻塞式网络 IO，必须离开主线程；
        // 流式 collect 每个累计快照：只有「目标年份 + 正片形态」都匹配的线路出现才锁定默认线路，
        // 避免同名异年的 50 集电视剧线路先到就被当成默认起播线路（真机《美丽人生》回归）
        val targetYear = VodMerger.cleanYear(item.year)
        val movieTarget = VodMovieLinePriority.isMovieTarget(item.contentType)
        var firstArrived = false
        try {
            vodRepository.getVodPlayLinesFlow(
                keyword = item.name,
                contentType = item.contentType,
                targetYear = item.year,
                forceRefresh = forceRefresh,
                // 仅当豆瓣简介为空时才把聚合搜索目标卡简介回传做兜底
                onFallbackDescription = if (item.description.isBlank()) {
                    { description ->
                        coroutineScope.launch {
                            if (fallbackDescription.isBlank() && description.isNotBlank()) {
                                fallbackDescription = description.trim()
                            }
                        }
                    }
                } else {
                    null
                },
            ).collect { partial ->
                if (partial.isNotEmpty() && !firstArrived) {
                    val preferredIndex = partial.indexOfFirst { line ->
                        val yearMatched = targetYear.isEmpty() ||
                                VodMerger.cleanYear(line.year) == targetYear
                        val formMatched = !movieTarget ||
                                line.episodes.size <= VodMovieLinePriority.MOVIE_EPISODE_MAX
                        yearMatched && formMatched
                    }
                    if (preferredIndex >= 0) {
                        firstArrived = true
                        loading = false
                        lineIndex = preferredIndex
                    }
                }
                // 防御性再排一次：保证电影目标下 >2 集的同名剧集线路始终沉底（缓存路径也安全）
                lineList = VodMovieLinePriority.sort(partial, item.contentType, item.year)
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            // 流内部已逐线路兜底，这里只防极端情况
        }

        // 流式结束仍没有匹配线路：兜底解锁第一条，不能让页面一直停在加载态
        if (!firstArrived && lineList.isNotEmpty()) {
            firstArrived = true
            lineIndex = 0
        }

        ticker.cancel()
        loading = false
        if (lineList.isEmpty()) {
            lineIndex = 0
            loadError = "未在已有点播源中匹配到《${item.name}》的分集，可点「重新获取」或「搜索可播放线路」换关键词"
        }
    }

    /** 组装一条播放请求（携带有分集列表，播放中可上下键切集；同时带上全部线路用于失败换线） */
    fun buildRequest(
        line: VodPlayLine,
        episode: VodEpisode,
        episodeIndex: Int,
        startPositionMs: Long,
    ): VodPlaybackRequest = VodPlaybackRequest(
        vodKey = item.uniqueKey,
        title = item.name,
        lineName = line.name,
        playUrl = episode.url,
        episodes = line.episodes,
        episodeIndex = episodeIndex,
        startPositionMs = startPositionMs,
        // 全部线路按详情页顺序带给播放器：某条线路播放失败时可自动尝试下一条
        lines = lineList,
        // 网盘线路：带上识别结果，播放链路会在起播前拦下并给出授权说明
        pan = line.pan,
        // 播放器收藏入口需要完整影片条目（片名/年份/海报/简介/形态）
        favoriteItem = item,
    )

    /** 选中一集：有可用进度先询问，否则直接起播 */
    fun selectEpisode(line: VodPlayLine, episode: VodEpisode, episodeIndex: Int) {
        if (episode.url.isBlank()) {
            LeanbackToastState.I.showToast("「${episode.name}」暂无播放地址")
            return
        }
        // 打开中再次按确定键直接忽略，避免重复起播/状态错乱
        if (openingInProgress) return

        val request = buildRequest(line, episode, episodeIndex, startPositionMs = 0L)
        val targetLineIndex = lineIndex.coerceAtLeast(0)
        openingInProgress = true
        openingLineIndex = targetLineIndex
        openingEpisodeIndex = episodeIndex
        // 即时反馈 + 被点选条目内持久提示：用户能分辨「正在打开」与「点击无反应」
        LeanbackToastState.I.showToast(
            "正在打开：${line.name.ifBlank { "线路${targetLineIndex + 1}" }} " +
                    "${episode.name.ifBlank { "第${episodeIndex + 1}集" }}…"
        )

        // 进度读取（SP + JSON）放到 IO，主线程只负责弹窗与起播；读取强制 8 秒超时兜底
        coroutineScope.launch {
            try {
                val progressResult = withTimeoutOrNull(Constants.VOD_DETAIL_TIMEOUT) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            VodLocalRecordRepository.getProgress(
                                vodKey = item.uniqueKey,
                                episodeKey = VodPlaybackProgress.episodeKeyOf(episode.name, episodeIndex),
                            )
                        }
                    }
                }
                val progress = progressResult?.getOrNull()
                if (progressResult == null) {
                    LeanbackToastState.I.showToast(
                        "读取续播进度超时（${Constants.VOD_DETAIL_TIMEOUT / 1000} 秒），已从头播放"
                    )
                }

                val resumable = progress?.isResumable(
                    minPositionMs = Constants.VOD_RESUME_MIN_POSITION,
                    tailMarginMs = Constants.VOD_RESUME_TAIL_MARGIN,
                ) == true

                if (resumable && progress != null) {
                    pendingResume = request to progress
                } else {
                    onPlayEpisode(request)
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                LeanbackToastState.I.showToast("打开播放失败，请重试或换一条线路")
            } finally {
                // 任何路径（成功/超时/异常）都必须复位「打开中」状态，杜绝确认键静默失效
                openingInProgress = false
                openingLineIndex = -1
                openingEpisodeIndex = -1
            }
        }
    }

    /**
     * 选中线路：切换当前线路并【立即起播该线路的首集】
     *
     * 之前这里只改 lineIndex，只有一条线路时界面上看不到任何变化，
     * 表现为「线路能聚焦、但按确定键没反应」。按遥控器惯例，线路本身就是播放入口，
     * 因此确认键一次即起播；线路没有可用分集时给出明确失败提示。
     */
    fun selectLine(line: VodPlayLine, index: Int) {
        // 打开中再次点线路直接忽略，避免线路高亮被改掉但实际没有起播
        if (openingInProgress) return
        lineIndex = index

        val episodeIndex = line.episodes.indexOfFirst { it.url.isNotBlank() }
        val episode = line.episodes.getOrNull(episodeIndex)
        if (episode == null) {
            LeanbackToastState.I.showToast(
                "「${line.name.ifBlank { "线路${index + 1}" }}」暂无可用剧集/直链"
            )
            return
        }

        selectEpisode(line, episode, episodeIndex)
    }

    /**
     * 查看「站点不可用」分类明细
     *
     * 之前这里写成 `siteSummary?.let { 弹提示 }`：没有站点异常时按键完全没有反馈，
     * 用户无法区分「按键没送达」和「确实没有异常」。现在无论有没有异常都明确回一句。
     */
    fun showSiteIssueDetail() {
        val summary = siteSummary
        LeanbackToastState.I.showToast(
            summary?.detailText() ?: "当前没有不可用站点（全部线路来源均可用）"
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                start = childPadding.start,
                end = childPadding.end,
                top = childPadding.top + 20.dp,
                bottom = childPadding.bottom,
            )
            // 「站点不可用」明细入口：信息键 / 菜单键 / 设置键直接查看。
            // 注意：本节点只登记这三个键，确认键等其它键在这里不被登记、也不参与按键状态机，
            // 所以不会把线路 chip / 分集格子的确认键误判成重复按键（详见 handleLeanbackKeyEvents）
            .handleLeanbackKeyEvents(
                diagTag = KEY_DIAG_ROOT,
                onKeyTap = mapOf(
                    KeyEvent.KEYCODE_INFO to { showSiteIssueDetail() },
                    KeyEvent.KEYCODE_MENU to { showSiteIssueDetail() },
                    KeyEvent.KEYCODE_SETTINGS to { showSiteIssueDetail() },
                ),
            ),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            val displayDescription = item.description.ifBlank { fallbackDescription }
            BoxWithConstraints(
                modifier = Modifier
                    .width(300.dp)
                    .fillMaxHeight(),
            ) {
                // 左栏按实际可用高度动态分配：海报占约 62%（保持 2:3 左对齐、宽不超过 300dp），
                // 剩余高度全部留给简介，避免 1080p@2x 与 4K 不同 DPI 下底部被裁切
                val posterHeight = maxHeight * 0.62f
                val posterWidth = minOf(300.dp, posterHeight * 2f / 3f)
                val descGap = 10.dp
                val descLineHeight = with(LocalDensity.current) {
                    MaterialTheme.typography.bodySmall.lineHeight.toDp()
                }.coerceAtLeast(1.dp)
                val descMaxLines = ((maxHeight - posterHeight - descGap) / descLineHeight)
                    .toInt()
                    .coerceIn(1, 8)

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(descGap),
                ) {
                    Box(
                        modifier = Modifier
                            .width(posterWidth)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        LeanbackPosterImage(
                            url = item.poster,
                            contentDescription = item.name,
                            modifier = Modifier.fillMaxSize(),
                            requestWidth = 300.dp,
                        )
                        // 评分角标叠在海报左上角，不改动左栏布局
                        LeanbackPosterRatingBadge(
                            rating = item.rating,
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                        )
                    }

                    // 简介只做静态文本展示：不设 focusable、不引入滚动，遥控器方向键不会落入左栏
                    Text(
                        text = displayDescription.ifBlank { "暂无简介" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = descMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = item.name.ifBlank { "未知影片" },
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(
                        text = "上映年份：${item.year.ifBlank { "未知" }}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val progressText = latestProgress?.let { progress ->
                        "上次看到 ${progress.episodeName} ${formatDuration(progress.positionMs)}"
                    }.orEmpty()
                    if (progressText.isNotBlank()) {
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 线路选择：同一部影片的不同来源/播放组，切换后分集列表随之切换
                Row(
                    // 上下 4dp 留白：给线路标签焦点微缩放与发光描边预留空间
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "线路",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (loading) {
                        Text(
                            text = "正在获取线路与分集…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (loadError.isNotBlank()) {
                        Text(
                            text = loadError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (onlySeriesLines) {
                        // 电影目标但资源站只有同名剧集：非侵入提示 + 剧集线路沉底标注，不让用户误以为放的是电影
                        Text(
                            text = "未找到电影正片线路，以下为同名剧集线路",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    TvLazyRow(
                        // 上下 6dp 留白：避免聚焦微缩放后的标签被懒列表边界裁平
                        contentPadding = PaddingValues(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowItemsIndexed(lineList) { index, line ->
                            val isSeriesLine = movieTarget &&
                                    line.episodes.size > VodMovieLinePriority.MOVIE_EPISODE_MAX
                            LeanbackVodLineChip(
                                text = line.name.ifBlank { "线路${index + 1}" } +
                                        if (isSeriesLine) " · 剧集${line.episodes.size}集" else "",
                                selected = index == lineIndex,
                                isOpening = openingInProgress && openingLineIndex == index,
                                // 确认键一次即切到该线路并起播首集（无可用分集时明确提示）
                                onSelect = { selectLine(line, index) },
                            )
                        }
                    }
                }

                // 站点不可用：一行按原因统计 + 可聚焦入口，确认键/信息键/菜单键都能看分类明细。
                // 只有真的存在异常站点时才出现，正常情况不额外占用焦点停靠点。
                siteSummary?.takeIf { it.total > 0 }?.let { summary ->
                    LeanbackVodSiteIssueRow(
                        text = summary.summaryLine(),
                        onSelect = { showSiteIssueDetail() },
                        // 显式挂 FocusRequester：本行不属于任何懒列表焦点组，需要被下面的
                        // 分集第一行用 focusProperties 明确指过来（见 leanbackVodFocusNeighbors）
                        modifier = Modifier.focusRequester(siteIssueFocusRequester),
                    )
                }

                val currentLine = lineList.getOrNull(lineIndex)

                Text(
                    text = if (currentLine == null) "分集" else "分集（${currentLine.episodes.size} 集）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (currentLine == null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (loading) {
                            // 加载态：可聚焦的等待卡片 + 明确的耗时构成说明，确认键可直接重试
                            LeanbackVodLoadingCard(
                                elapsedSeconds = loadElapsedSeconds,
                                onRetry = {
                                    // 加载卡片上的「重新获取」同样强制清当前缓存重搜
                                    forceRefreshNext = true
                                    reloadToken++
                                },
                            )
                        } else {
                            Text(
                                text = loadError.ifBlank { "暂无分集信息" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    TvLazyVerticalGrid(
                        columns = TvGridCells.Fixed(VOD_DETAIL_EPISODE_COLUMNS),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(currentLine.episodes) { index, episode ->
                            // 该集是否有可续播进度（有则打进度标记，让用户一眼看到「上次看到哪」）
                            val episodeKey = VodPlaybackProgress.episodeKeyOf(episode.name, index)
                            val hasProgress = progressMap[episodeKey]?.isResumable(
                                minPositionMs = Constants.VOD_RESUME_MIN_POSITION,
                                tailMarginMs = Constants.VOD_RESUME_TAIL_MARGIN,
                            ) == true
                            LeanbackVodEpisodeItem(
                                text = episode.name.ifBlank { "第${index + 1}集" } +
                                        if (openingInProgress && openingEpisodeIndex == index) " · 正在打开…" else "",
                                hasProgress = hasProgress,
                                onSelect = { selectEpisode(currentLine, episode, index) },
                                // 分集第一行按上要落到「站点不可用」明细行：
                                // 该行不属于任何懒列表焦点组，默认空间搜索会整行跳过（真机已复现），
                                // 因此只在它存在时显式声明这一跳；不存在时保持原 3 个停靠点的行为
                                modifier = Modifier.leanbackVodFocusNeighbors(
                                    upRequester = siteIssueFocusRequester
                                        .takeIf { hasSiteIssueRow && index < VOD_DETAIL_EPISODE_COLUMNS },
                                ),
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LeanbackActionButton(
                        text = if (isFavorite) "取消收藏" else "收藏",
                        focusRequester = favoriteFocusRequester,
                        onSelect = onFavoriteToggle,
                        diagTag = KEY_DIAG_ACTION_BUTTON,
                    )
                    // 加载中、无结果与「电影目标只拿到同名剧集」三种状态都保留强制重拉出口：
                    // 降级结果不入缓存，点一次即清当前缓存并重新聚合搜索与拉取分集
                    if (loading || lineList.isEmpty() || onlySeriesLines) {
                        LeanbackActionButton(
                            text = if (loading || onlySeriesLines) "重新获取" else "重试",
                            onSelect = {
                                forceRefreshNext = true
                                reloadToken++
                            },
                            diagTag = KEY_DIAG_ACTION_BUTTON,
                        )
                    }
                    LeanbackActionButton(
                        // 兼作「查看全部同名结果」入口：详情页只展示聚合后的前几条线路，
                        // 同名电视剧 / 其它片源需要从这里进搜索页看全
                        text = "搜索可播放线路 · 查看全部同名结果",
                        onSelect = onSearchLines,
                        diagTag = KEY_DIAG_ACTION_BUTTON,
                    )
                    Text(
                        text = if (loading) "正在获取中，可按返回键退出"
                        else "方向键选集，确定键播放；同一集再次打开可选择继续上次位置",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterVertically),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    // 断点续播询问：确认=继续上次位置，取消=从头播放
    LeanbackConfirmDialog(
        showDialogProvider = { pendingResume != null },
        titleProvider = { "继续上次播放？" },
        textProvider = {
            val progress = pendingResume?.second
            if (progress == null) {
                ""
            } else {
                "《${item.name}》${progress.episodeName} 上次看到 ${formatDuration(progress.positionMs)}" +
                        if (progress.durationMs > 0) " / ${formatDuration(progress.durationMs)}" else ""
            }
        },
        confirmText = "继续播放",
        dismissText = "从头播放",
        onConfirm = {
            val pending = pendingResume
            pendingResume = null
            if (pending != null) {
                onPlayEpisode(pending.first.copy(startPositionMs = pending.second.positionMs))
            }
        },
        onDismiss = {
            val pending = pendingResume
            pendingResume = null
            if (pending != null) onPlayEpisode(pending.first)
        },
    )
}

/**
 * 详情页「跨容器」上下焦点邻接
 *
 * 为什么必须显式声明：`TvLazyRow` / `TvLazyVerticalGrid` 这些 tv-foundation 懒列表各自是焦点组，
 * 夹在两个列表之间、不属于任何列表的独立可聚焦行（本页的「站点不可用」明细行）不会被默认的
 * 2D 空间搜索选中 —— 真机表现就是「分集按上直接跳到线路，整行被跨过去」（像素比对已确认）。
 * 对照组也能印证差异变量在「目标是否为焦点组」：收藏（普通按钮）↑ 能进分集、分集 ↑ 能到线路（列表），
 * 唯独「分集 → 独立行」这一跳失败。
 *
 * 只声明**从列表向外**的方向（分集第一行 ↑ → 明细行）；从外面跳进列表（进入焦点组）默认搜索可靠，
 * 而且指向懒列表内部某项的 FocusRequester 在该项未组合时会抛异常，因此不做那种接线。
 *
 * 传 null 表示该方向保持系统默认空间搜索 —— 目标控件不存在时绝不能指向未附着的 FocusRequester。
 */
internal fun Modifier.leanbackVodFocusNeighbors(
    upRequester: FocusRequester? = null,
    downRequester: FocusRequester? = null,
): Modifier = focusProperties {
    upRequester?.let { this.up = it }
    downRequester?.let { this.down = it }
}

/**
 * 详情页加载态卡片：可聚焦 + 焦点高亮 + 确认键立即重试
 *
 * 之前这里只有一行静止的「正在获取线路与分集…」，用户既不知道还要等多久，
 * 也没有任何可操作对象（遥控器只能乱按）。现在：
 * 1. 每秒刷新「已等待 N 秒」，让等待有进度感；
 * 2. 明确说明耗时构成（聚合搜索 + 逐线路拉详情），把 20 秒讲清楚而不是假装很快；
 * 3. 卡片本身可聚焦，确认键＝重新获取，返回键仍由上层返回逻辑处理。
 *
 * Modifier 链与海报卡（LeanbackPosterCard）保持一致：onFocusChanged → 视觉 → focusable → 按键处理，
 * 确认键与触摸共用同一个 onSelect 回调。
 */
@Composable
internal fun LeanbackVodLoadingCard(
    elapsedSeconds: Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
            .onFocusChanged { isFocused = it.isFocused }
            .leanbackFocusHighlight(isFocused, RoundedCornerShape(10.dp))
            .focusable()
            .handleLeanbackKeyEvents(diagTag = KEY_DIAG_LOADING_CARD, onSelect = onRetry)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "正在获取线路与分集…已等待 ${elapsedSeconds} 秒",
            style = MaterialTheme.typography.titleSmall,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
            maxLines = 1,
        )

        Text(
            text = "耗时构成：① 在已有点播源中聚合搜索（单站点最多 " +
                    "${Constants.VOD_SEARCH_TIMEOUT / 1000} 秒，整体最多 " +
                    "${Constants.VOD_SEARCH_TOTAL_TIMEOUT / 1000} 秒；命中不足时自动补搜更多页最多再等 " +
                    "${Constants.VOD_SEARCH_EXTRA_BUDGET / 1000} 秒）；② 再并发拉取前 " +
                    "${Constants.VOD_DETAIL_MAX_LINE} 条线路的分集（每条最多 " +
                    "${Constants.VOD_DETAIL_TIMEOUT / 1000} 秒）。线路多或网络弱时接近 " +
                    "${(Constants.VOD_SEARCH_TOTAL_TIMEOUT + Constants.VOD_SEARCH_EXTRA_BUDGET + Constants.VOD_DETAIL_TOTAL_BUDGET) / 1000} 秒。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )

        Text(
            text = if (isFocused) "按「确定」立即重新获取；按「返回」回上一页"
            else "可继续等待；聚焦本提示后按确定键可立即重新获取",
            style = MaterialTheme.typography.bodySmall,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurfaceVariant),
            maxLines = 1,
        )
    }
}

/**
 * 线路选择条目：选中态主色描边、焦点态实心主色 + 微缩放，确认键一次即切换
 */
@Composable
internal fun LeanbackVodLineChip(
    text: String,
    selected: Boolean,
    isOpening: Boolean = false,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            // 最小高度而非固定高度：系统字体放大时标签可自然撑开，不再上下裁切
            .heightIn(min = 40.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceVariant
                else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(50),
            )
            .onFocusChanged { isFocused = it.isFocused }
            .leanbackFocusHighlight(isFocused, RoundedCornerShape(50))
            .focusable()
            .handleLeanbackKeyEvents(diagTag = KEY_DIAG_LINE_CHIP, onSelect = onSelect)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (isOpening) "$text · 正在打开…" else text,
            style = MaterialTheme.typography.bodyMedium,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 分集条目：可聚焦 + 焦点高亮（实心主色 + 描边 + 1.05 倍微缩放），确认键立即起播
 * hasProgress=true 时在集名后加「·已看」标记，让用户隔天再开也能一眼认出看到哪
 */
@Composable
internal fun LeanbackVodEpisodeItem(
    text: String,
    hasProgress: Boolean = false,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            // 最小高度而非固定高度：字体放大时自然撑开，避免集名被上下裁切
            .heightIn(min = 52.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .onFocusChanged { isFocused = it.isFocused }
            .leanbackFocusHighlight(isFocused, RoundedCornerShape(8.dp))
            .focusable()
            .handleLeanbackKeyEvents(diagTag = KEY_DIAG_EPISODE, onSelect = onSelect)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (hasProgress && !isFocused) {
            // 已看标记：聚焦时主色背景上不叠加，避免可读性下降
            Text(
                text = "·已看",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * 站点不可用明细入口（可聚焦）
 *
 * 这一行既要「不占屏」又要「能被遥控器找到」：
 * 1. 只有真的存在不可用站点时才渲染，正常情况下不新增焦点停靠点；
 * 2. 出现时可聚焦（焦点描边 + 背景微高亮），确认键与触摸都能看分类明细，不再依赖遥控器上是否有信息键；
 * 3. 信息键 / 菜单键仍保留为快捷入口（绑定在详情页根节点上），两条通路都指向同一份明细。
 */
@Composable
internal fun LeanbackVodSiteIssueRow(
    text: String,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(50))
            .onFocusChanged { isFocused = it.isFocused }
            .leanbackFocusHighlight(isFocused, RoundedCornerShape(50))
            .focusable()
            .handleLeanbackKeyEvents(diagTag = KEY_DIAG_SITE_ISSUE, onSelect = onSelect)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurfaceVariant),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
