package top.yogiczy.mytv.ui.screens.leanback.home

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.repositories.douban.DoubanChartCategory
import top.yogiczy.mytv.data.repositories.vod.VodContinueWatchingEntry
import top.yogiczy.mytv.data.repositories.vod.VodHistoryResumePlanner
import top.yogiczy.mytv.data.repositories.vod.VodLineSpeed
import top.yogiczy.mytv.data.repositories.vod.VodLocalRecordRepository
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.home.components.LeanbackContinueWatchingRow
import top.yogiczy.mytv.ui.screens.leanback.home.components.LeanbackPosterWall
import top.yogiczy.mytv.ui.screens.leanback.main.components.LeanbackBackPressHandledArea
import top.yogiczy.mytv.ui.screens.leanback.settings.LeanbackSettingsScreen
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodDetailScreen
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodRecordScreen
import top.yogiczy.mytv.ui.screens.leanback.vod.LeanbackVodSearchScreen
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/** 首页一级路由（直播由 LeanbackApp 切换到现有播放器界面，不在此枚举内） */
enum class LeanbackHomeRoute {
    VOD, SEARCH, FAVORITE, HISTORY, SETTINGS
}

/**
 * 首页导航状态（一级路由 + 详情页 + 搜索页来源）
 *
 * 提升为独立状态并由 LeanbackApp 持有：点播播放完/失败退出后返回首页时，
 * 首页仍停留在原来的详情页或搜索页，而不是被重置回海报墙、更不能直接落到直播画面。
 */
@Stable
class LeanbackHomeNavState {
    /** 一级路由 */
    var route by mutableStateOf(LeanbackHomeRoute.VOD)

    /** 当前打开的详情页影片（null 表示不在详情页） */
    var detailItem by mutableStateOf<VodPosterItem?>(null)

    /** 进入搜索页时预填的关键词（从详情页跳转时为该片片名） */
    var searchKeyword by mutableStateOf("")

    /** 搜索页的来源详情页：返回键回到该详情页，而不是海报墙 */
    var searchFromDetail by mutableStateOf<VodPosterItem?>(null)

    /** 从详情页带进搜索页的目标形态（"电影" / "剧集"）：搜索排序与二次解析据此优先命中正片 */
    var searchTargetContentType by mutableStateOf<String?>(null)

    /** 从详情页带进搜索页的目标年份：与形态一起构成「年份 + 形态」双重优先 */
    var searchTargetYear by mutableStateOf<String?>(null)

    /** 搜索线路视图会话：播放返回时据此还原测速线路列表与焦点 */
    val searchLineSession = LeanbackVodSearchLineSession()
}

/**
 * 搜索线路视图会话（进程内内存态）
 *
 * 点线路起播切到播放器时，首页整棵组件树会被移除，搜索页里的 remember 状态随之销毁；
 * 这里把「选中影片 + 含测速结果的线路列表 + 最后点击的线路 key」提升到导航层，
 * 播放返回（含失败返回）后据此直接还原线路视图并精确回焦，不再触发自动重搜。
 */
class LeanbackVodSearchLineSession {
    /** 还原线路视图时使用的关键词（与本次搜索一致，用于跳过一次自动重搜） */
    var keyword by mutableStateOf("")

    /** 线路视图 key（稳定海报 key） */
    var lineViewKey by mutableStateOf<String?>(null)

    /** 选中的影片（含全部线路） */
    var selectedItem by mutableStateOf<VodAggregatedItem?>(null)

    /** 含测速结果的线路列表（按速率降序，进程内直接引用） */
    var lineList by mutableStateOf<List<VodLineSpeed>>(emptyList())

    /** 最后点击播放的线路 key：返回后焦点精确落回这条线路 */
    var focusedLineKey by mutableStateOf<String?>(null)

    /** 是否需要在下次进入搜索页时还原线路视图 */
    var restoreRequested by mutableStateOf(false)
}

/**
 * 首页工具栏条目
 * route 为 null 表示跳转到现有直播播放器界面（复用 MainContent 播放链路）
 */
private enum class LeanbackHomeToolbarItem(
    val title: String,
    val icon: ImageVector,
    val route: LeanbackHomeRoute?,
) {
    LIVE("直播", Icons.Default.LiveTv, null),
    VOD("点播", Icons.Default.Movie, LeanbackHomeRoute.VOD),
    SEARCH("搜索", Icons.Default.Search, LeanbackHomeRoute.SEARCH),
    FAVORITE("收藏", Icons.Default.Star, LeanbackHomeRoute.FAVORITE),
    HISTORY("历史", Icons.Default.History, LeanbackHomeRoute.HISTORY),
    SETTINGS("设置", Icons.Default.Settings, LeanbackHomeRoute.SETTINGS),
}

/**
 * 首屏首页：顶部工具栏（直播/点播/搜索/收藏/历史/设置）+ 豆瓣海报墙
 * 返回键层级：详情页 → 海报墙（一级页）→ 交给上层做退出二次确认，绝不直接退出应用。
 */
@Composable
fun LeanbackHomeScreen(
    modifier: Modifier = Modifier,
    onOpenLive: () -> Unit = {},
    onBackPressed: () -> Unit = {},
    onPlayVod: (VodPlaybackRequest) -> Unit = {},
    navState: LeanbackHomeNavState = remember { LeanbackHomeNavState() },
    homeViewModel: LeanbackHomeViewModel = viewModel(),
) {
    val childPadding = rememberLeanbackChildPadding()
    val uiState by homeViewModel.uiState.collectAsState()

    // 路由/详情/搜索关键词统一放在 navState：点播播放结束回到首页时仍能还原到原来那一页
    val route = navState.route
    val detailItem = navState.detailItem
    val searchKeyword = navState.searchKeyword
    fun setRoute(value: LeanbackHomeRoute) {
        navState.route = value
        // 离开搜索页后不再保留「搜索来源详情」，避免下一次进入搜索页返回键错层
        if (value != LeanbackHomeRoute.SEARCH) navState.searchFromDetail = null
    }

    fun setDetailItem(value: VodPosterItem?) {
        navState.detailItem = value
    }

    val ioScope = rememberCoroutineScope()

    /** 显式焦点跳转统一重试：懒列表节点/视图切换后要等若干帧才挂载 */
    fun requestFocusWithRetry(target: FocusRequester) {
        ioScope.launch {
            for (i in 0 until 6) {
                if (runCatching { target.requestFocus() }.isSuccess) break
                kotlinx.coroutines.delay(40)
            }
        }
    }

    // 收藏/历史记录变更后自增，驱动列表在 IO 线程从 SP 重新读取（不在组合期做 JSON 解析）
    var recordVersion by remember { mutableIntStateOf(0) }
    // 收藏版本号：播放器/搜索页切换收藏后，首页收藏列表与详情按钮也立即同步
    val favoriteVersion by VodLocalRecordRepository.favoriteVersion.collectAsState()
    var favoriteList by remember { mutableStateOf(emptyList<VodPosterItem>()) }
    var historyList by remember { mutableStateOf(emptyList<VodPosterItem>()) }
    // 首页「继续观看」：历史条目关联最近播放进度，过滤无进度条目并按最近观看时间倒序
    var continueWatchingEntries by remember {
        mutableStateOf(emptyList<VodContinueWatchingEntry>())
    }
    var isDetailFavorite by remember { mutableStateOf(false) }

    LaunchedEffect(recordVersion, favoriteVersion) {
        val (favorites, histories, continueList) = withContext(Dispatchers.IO) {
            Triple(
                VodLocalRecordRepository.getFavoriteList(),
                VodLocalRecordRepository.getHistoryList(),
                runCatching { VodLocalRecordRepository.getContinueWatchingList() }
                    .getOrDefault(emptyList()),
            )
        }
        favoriteList = favorites
        historyList = histories
        continueWatchingEntries = continueList
    }

    // 继续观看卡片焦点锚点（按影片 key 缓存）与上次停留卡片
    val continueWatchingFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastContinueWatchingKey by remember { mutableStateOf<String?>(null) }
    val selectedCategoryFocusRequester = remember { FocusRequester() }

    fun continueWatchingRequesterFor(key: String): FocusRequester =
        continueWatchingFocusRequesters.getOrPut(key) { FocusRequester() }

    /** 聚焦「继续观看」上次停留卡片（无则首张） */
    fun focusContinueWatchingCard() {
        val entry = continueWatchingEntries.firstOrNull { it.key == lastContinueWatchingKey }
            ?: continueWatchingEntries.firstOrNull()
            ?: return
        requestFocusWithRetry(continueWatchingRequesterFor(entry.key))
    }

    /** 历史/继续观看点击：直达续播，原线路失效或没有有效直链时回退详情页 */
    fun playHistoryFromItem(item: VodPosterItem) {
        // 先把详情页设为回退落点，再在 IO 线程读进度；有有效直链就直接起播
        setDetailItem(item)
        ioScope.launch(Dispatchers.IO) {
            val progress = runCatching {
                VodLocalRecordRepository.getLatestProgress(item.uniqueKey)
            }.getOrNull()
            val request = VodHistoryResumePlanner.buildRequest(item, progress)
            if (request != null) {
                withContext(Dispatchers.Main) {
                    onPlayVod(request.copy(fromHistoryDirect = true))
                }
            }
        }
    }

    LaunchedEffect(detailItem, recordVersion, favoriteVersion) {
        val item = detailItem
        isDetailFavorite = if (item == null) false else withContext(Dispatchers.IO) {
            runCatching { VodLocalRecordRepository.isFavorite(item) }.getOrDefault(false)
        }
    }

    // 供搜索页做拼音首字母匹配的本地中文片名（海报墙 + 收藏 + 历史）
    val localTitleList = remember(uiState.items, favoriteList, historyList) {
        (uiState.items.map { it.name } + favoriteList.map { it.name } + historyList.map { it.name })
            .filter { it.isNotBlank() }
            .distinct()
    }

    val toolbarFocusRequesters = remember {
        LeanbackHomeToolbarItem.entries.map { FocusRequester() }
    }
    var lastToolbarIndex by remember { mutableIntStateOf(LeanbackHomeToolbarItem.VOD.ordinal) }

    /** 把焦点交还工具栏（回到上次停留的工具栏条目） */
    fun requestToolbarFocus() {
        runCatching { toolbarFocusRequesters[lastToolbarIndex].requestFocus() }
    }

    // 首次进入焦点明确落在工具栏「点播」上
    LaunchedEffect(Unit) {
        homeViewModel.load(homeViewModel.uiState.value.category)
        requestToolbarFocus()
    }

    // 回到点播页时确保豆瓣榜单已加载（已缓存则直接返回，不重复请求）
    LaunchedEffect(route, uiState.category) {
        if (route == LeanbackHomeRoute.VOD) homeViewModel.load(uiState.category)
    }

    // 从详情页/设置页返回后恢复工具栏焦点，避免遥控器「按了没反应」
    LaunchedEffect(detailItem, route) {
        if (detailItem == null && route != LeanbackHomeRoute.SETTINGS
            && route != LeanbackHomeRoute.SEARCH
        ) {
            requestToolbarFocus()
        }
    }

    LeanbackBackPressHandledArea(
        modifier = modifier,
        onBackPressed = {
            // 返回层级：详情页 → 来源搜索页 → 来源详情页 → 海报墙 → 上层（退出二次确认）
            // 这里任何一级都不会把用户带进直播播放界面
            val fromDetail = navState.searchFromDetail
            when {
                detailItem != null -> {
                    setDetailItem(null)
                }

                route == LeanbackHomeRoute.SEARCH && fromDetail != null -> {
                    // 从详情页点「搜索可播放线路」进来的：返回到那个详情页
                    navState.searchFromDetail = null
                    setDetailItem(fromDetail)
                }

                route != LeanbackHomeRoute.VOD -> setRoute(LeanbackHomeRoute.VOD)
                else -> onBackPressed()
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val currentDetailItem = detailItem

            when {
                currentDetailItem != null -> LeanbackVodDetailScreen(
                    item = currentDetailItem,
                    isFavorite = isDetailFavorite,
                    onFavoriteToggle = {
                        ioScope.launch(Dispatchers.IO) {
                            val added = runCatching {
                                VodLocalRecordRepository.toggleFavorite(currentDetailItem)
                            }.getOrDefault(false)
                            withContext(Dispatchers.Main) {
                                recordVersion++
                                LeanbackToastState.I.showToast(
                                    if (added) "已收藏：${currentDetailItem.name}"
                                    else "已取消收藏：${currentDetailItem.name}"
                                )
                            }
                        }
                    },
                    onSearchLines = {
                        // 带上片名进入搜索页，并记录来源详情页（返回键要回到这里）
                        navState.searchKeyword = currentDetailItem.name
                        navState.searchFromDetail = currentDetailItem
                        // 目标形态 + 年份一并透传：搜索排序与二次解析都据此优先命中正片，
                        // 避免同名多集剧卡在搜索页把电影顶到后面（真机《末代皇帝》）
                        navState.searchTargetContentType = currentDetailItem.contentType
                        navState.searchTargetYear = currentDetailItem.year
                        setDetailItem(null)
                        setRoute(LeanbackHomeRoute.SEARCH)
                    },
                    // 选集播放：详情页已拉好线路与分集，直接交给播放器起播（含续播位置）
                    onPlayEpisode = { request -> onPlayVod(request) },
                )

                route == LeanbackHomeRoute.SETTINGS -> LeanbackSettingsScreen()

                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = childPadding.start,
                            end = childPadding.end,
                            top = childPadding.top,
                            bottom = childPadding.bottom,
                        ),
                ) {
                    LeanbackHomeToolbar(
                        currentRoute = route,
                        focusRequesters = toolbarFocusRequesters,
                        onFocused = { index -> lastToolbarIndex = index },
                        // 点播主视图且有继续观看时：工具栏 ↓ 直达继续观看首张/上次停留卡片
                        onDownNavigate = if (route == LeanbackHomeRoute.VOD &&
                            continueWatchingEntries.isNotEmpty()
                        ) {
                            { focusContinueWatchingCard() }
                        } else {
                            null
                        },
                        onSelect = { item ->
                            if (item.route == null) {
                                onOpenLive()
                            } else {
                                // 手动从工具栏进搜索页：清掉详情页带过来的目标形态/年份，避免误置顶
                                if (item.route == LeanbackHomeRoute.SEARCH) {
                                    navState.searchTargetContentType = null
                                    navState.searchTargetYear = null
                                }
                                setRoute(item.route)
                            }
                        },
                    )

                    Spacer(
                        modifier = Modifier.height(
                            if (route == LeanbackHomeRoute.VOD &&
                                continueWatchingEntries.isNotEmpty()
                            ) {
                                10.dp
                            } else {
                                18.dp
                            }
                        )
                    )

                    // 「继续观看」横向快捷海报行：主导航与豆瓣分类栏之间独立一行，仅点播主视图且有续播历史时显示
                    if (route == LeanbackHomeRoute.VOD &&
                        continueWatchingEntries.isNotEmpty()
                    ) {
                        LeanbackContinueWatchingRow(
                            entries = continueWatchingEntries,
                            focusRequesterFor = { key -> continueWatchingRequesterFor(key) },
                            onFocused = { key -> lastContinueWatchingKey = key },
                            onSelect = { entry -> playHistoryFromItem(entry.item) },
                            onUp = { requestToolbarFocus() },
                            onDown = { requestFocusWithRetry(selectedCategoryFocusRequester) },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (route) {
                            LeanbackHomeRoute.VOD -> LeanbackPosterWall(
                                categories = DoubanChartCategory.entries,
                                selectedCategory = uiState.category,
                                items = uiState.items,
                                loading = uiState.loading,
                                fromCache = uiState.fromCache,
                                error = uiState.error,
                                onCategorySelect = homeViewModel::selectCategory,
                                onRetry = {
                                    homeViewModel.load(uiState.category, force = true)
                                },
                                onItemSelect = { item ->
                                    // 打开详情即记入观看历史（同片去重后置顶）
                                    VodLocalRecordRepository.recordHistory(item)
                                    recordVersion++
                                    setDetailItem(item)
                                },
                                // 分类栏按 ↑：有「继续观看」行时回到当前/首张卡片，否则回工具栏
                                onUpToToolbar = {
                                    if (continueWatchingEntries.isNotEmpty()) {
                                        focusContinueWatchingCard()
                                    } else {
                                        requestToolbarFocus()
                                    }
                                },
                                // 海报首行按 ↑：回到豆瓣分类栏，形成逐级焦点链
                                onGridUpToCategories = {
                                    requestFocusWithRetry(selectedCategoryFocusRequester)
                                },
                                selectedCategoryFocusRequester = selectedCategoryFocusRequester,
                            )

                            LeanbackHomeRoute.SEARCH -> LeanbackVodSearchScreen(
                                initialKeyword = searchKeyword,
                                // 本地已知中文片名参与拼音首字母候选（海报墙/收藏/历史），遥控器也能搜中文
                                extraTitles = localTitleList,
                                // 线路确认键直接播放：搜索页已按片名（含无直链时补拉的详情）组装好播放请求
                                onPlayVod = { request -> onPlayVod(request) },
                                // 播放返回（含失败返回）后据此还原线路视图与焦点
                                lineSession = navState.searchLineSession,
                                // 详情页带过来的目标形态/年份：只影响排序与二次解析，不删卡片
                                targetContentType = navState.searchTargetContentType,
                                targetYear = navState.searchTargetYear,
                            )

                            LeanbackHomeRoute.FAVORITE -> LeanbackVodRecordScreen(
                                title = "我的收藏",
                                items = favoriteList,
                                emptyText = "还没有收藏影片，进入任意影片详情页按「收藏」即可",
                                onItemSelect = { item ->
                                    // 立即跳转保证遥控器响应，历史落库在 IO 线程执行
                                    setDetailItem(item)
                                    ioScope.launch(Dispatchers.IO) {
                                        runCatching { VodLocalRecordRepository.recordHistory(item) }
                                        withContext(Dispatchers.Main) { recordVersion++ }
                                    }
                                },
                                onUpToToolbar = { requestToolbarFocus() },
                                onClear = {
                                    ioScope.launch(Dispatchers.IO) {
                                        runCatching { VodLocalRecordRepository.clearFavorite() }
                                        withContext(Dispatchers.Main) {
                                            recordVersion++
                                            // 清空后「清空全部」按钮会消失，焦点交还工具栏避免丢失
                                            requestToolbarFocus()
                                            LeanbackToastState.I.showToast("已清空收藏")
                                        }
                                    }
                                },
                            )

                            LeanbackHomeRoute.HISTORY -> LeanbackVodRecordScreen(
                                title = "观看历史",
                                items = historyList,
                                emptyText = "暂无观看历史，打开任意影片详情页后会自动记录",
                                onItemSelect = { item -> playHistoryFromItem(item) },
                                onUpToToolbar = { requestToolbarFocus() },
                                onClear = {
                                    ioScope.launch(Dispatchers.IO) {
                                        runCatching { VodLocalRecordRepository.clearHistory() }
                                        withContext(Dispatchers.Main) {
                                            recordVersion++
                                            // 清空后「清空全部」按钮会消失，焦点交还工具栏避免丢失
                                            requestToolbarFocus()
                                            LeanbackToastState.I.showToast("已清空观看历史")
                                        }
                                    }
                                },
                            )

                            LeanbackHomeRoute.SETTINGS -> Unit
                        }
                    }
                }
            }
        }
    }
}

/**
 * 顶部工具栏：TvLazyRow 横向排布，全部条目可聚焦；
 * 端部不循环（最左再无左、最右再无右时焦点保持不动），焦点时 1.08 倍微缩放 + 主色高亮 + 亮色描边。
 */
@Composable
private fun LeanbackHomeToolbar(
    currentRoute: LeanbackHomeRoute,
    focusRequesters: List<FocusRequester>,
    onFocused: (Int) -> Unit,
    onSelect: (LeanbackHomeToolbarItem) -> Unit,
    modifier: Modifier = Modifier,
    onDownNavigate: (() -> Unit)? = null,
) {
    val items = LeanbackHomeToolbarItem.entries

    TvLazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(items) { index, item ->
            LeanbackHomeToolbarItemView(
                item = item,
                selected = item.route != null && item.route == currentRoute,
                focusRequester = focusRequesters.getOrElse(index) { FocusRequester() },
                onFocused = { onFocused(index) },
                onDownNavigate = onDownNavigate,
                onSelect = { onSelect(item) },
            )
        }
    }
}

@Composable
private fun LeanbackHomeToolbarItemView(
    item: LeanbackHomeToolbarItem,
    selected: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onSelect: () -> Unit,
    onDownNavigate: (() -> Unit)? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)

    val contentColor = leanbackFocusedContentColor(
        isFocused,
        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
    )

    Row(
        modifier = Modifier
            .padding(vertical = 6.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                shape,
            )
            .focusRequester(focusRequester)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                // 工具栏按 ↓ 直达下方「继续观看」行，避免依赖原生焦点搜索落点漂移
                if (onDownNavigate != null && event.key == Key.DirectionDown) {
                    if (event.type == KeyEventType.KeyDown) onDownNavigate()
                    true
                } else {
                    false
                }
            }
            .leanbackFocusHighlight(isFocused, shape)
            .focusable()
            .handleLeanbackKeyEvents(onSelect = onSelect)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = item.title,
            tint = contentColor,
        )
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = contentColor,
            maxLines = 1,
        )
    }
}
