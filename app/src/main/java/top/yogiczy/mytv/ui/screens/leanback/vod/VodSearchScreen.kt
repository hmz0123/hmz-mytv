package top.yogiczy.mytv.ui.screens.leanback.vod

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import androidx.tv.foundation.lazy.grid.rememberTvLazyGridState
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyListState
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.repositories.vod.VodGenre
import top.yogiczy.mytv.data.repositories.vod.VodGenreBarLatch
import top.yogiczy.mytv.data.repositories.vod.VodGenreClassifier
import top.yogiczy.mytv.data.repositories.vod.VodLineSpeed
import top.yogiczy.mytv.data.repositories.vod.VodLineStatus
import top.yogiczy.mytv.data.repositories.vod.VodLocalRecordRepository
import top.yogiczy.mytv.data.repositories.vod.VodMerger
import top.yogiczy.mytv.data.repositories.vod.VodRepository
import top.yogiczy.mytv.data.repositories.vod.VodSearchBackAction
import top.yogiczy.mytv.data.repositories.vod.VodSearchBackPolicy
import top.yogiczy.mytv.data.repositories.vod.VodSearchEmptyFocus
import top.yogiczy.mytv.data.repositories.vod.VodSearchPaging
import top.yogiczy.mytv.data.repositories.vod.VodSearchHistory
import top.yogiczy.mytv.data.repositories.vod.VodSearchTitleIndex
import top.yogiczy.mytv.data.repositories.vod.VodSourceRepository
import top.yogiczy.mytv.data.repositories.vod.parser.sanitizePlayUrl
import top.yogiczy.mytv.data.repositories.vod.VodSpeedTester
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusOutline
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterCard
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterImage
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackPosterRatingBadge
import top.yogiczy.mytv.ui.screens.leanback.home.LeanbackVodSearchLineSession
import top.yogiczy.mytv.ui.screens.leanback.home.components.POSTER_WALL_COLUMNS
import top.yogiczy.mytv.ui.screens.leanback.main.components.LeanbackBackInterceptor
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastProperty
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/** 线路去重 key：与 VodMerger 归并阶段的去重口径保持一致 */
private fun vodLineKey(item: VodItem): String =
    "${item.apiUrl}|${item.apiName}|${item.vodId}|${item.playUrl}"

/** 聚合卡片转收藏载体：保留片名/年份/海报/简介/形态，供搜索页与播放器共用 */
private fun VodAggregatedItem.toFavoriteItem(): VodPosterItem = VodPosterItem(
    name = name,
    year = year,
    poster = poster,
    description = description,
    contentType = contentType,
    rating = rating,
)

/** 搜索匹配模式：默认仅同名严格匹配，可手动切换为包含词模糊匹配 */
private enum class VodSearchMatchMode(val label: String) {
    STRICT("仅同名"),
    CONTAINS("包含词"),
}

/** 纯字母/数字关键词：采集站只按中文片名检索，这类输入需要联想引导 */
private fun String.isLatinInput(): Boolean =
    isNotBlank() && all { it.isDigit() || it in 'a'..'z' || it in 'A'..'Z' }

/** 纯字母输入且全网无结果时的固定引导文案 */
private const val LATIN_EMPTY_HINT = "采集站仅支持中文片名搜索，请使用输入法输入中文或点选上方中文联想词"

/** 海报辨识副标题：年份 · 电影 / 全N集 / 更新至N集，避免同名影片看不出形态差异 */
private fun VodAggregatedItem.identityLabel(): String {
    val typeLabel = when {
        episodeHint.isNotBlank() && maxEpisodeCount > 2 -> episodeHint
        contentType == "电影" -> "电影"
        contentType == "剧集" -> episodeHint.ifBlank { "剧集" }
        else -> "类型未知"
    }
    return "${year.ifBlank { "年份未知" }} · $typeLabel"
}

/** 线路辨识信息：年份 · 形态/备注（如「1997 · 正片」「2010 · 全50集」） */
private fun VodItem.lineIdentityLabel(): String {
    val yearText = VodMerger.cleanYear(year).ifBlank { "年份未知" }
    val formText = when (VodMerger.formOf(this)) {
        VodMerger.VodForm.MOVIE -> remarks.ifBlank { "正片" }
        VodMerger.VodForm.SERIES -> remarks.ifBlank { "剧集" }
        VodMerger.VodForm.UNKNOWN -> remarks.ifBlank { "形态未知" }
    }
    return "$yearText · $formText"
}

/**
 * 增量合并线路列表（边搜边出时使用）
 * 已展示的线路原样保留（含测速结果），新到的线路追加后按「年份/正片形态」四档稳定重排：
 * 同一档内保持原顺序，遥控器焦点与测速结果都不跳位。
 */
private fun mergeLineSpeedList(
    current: List<VodLineSpeed>,
    newLines: List<VodItem>,
    targetYear: String,
): List<VodLineSpeed> {
    if (current.isEmpty()) {
        return VodMerger.sortLinesForDisplay(newLines, targetYear).map { VodLineSpeed(item = it) }
    }

    val newKeySet = newLines.map { vodLineKey(it) }.toSet()
    val kept = current.filter { vodLineKey(it.item) in newKeySet }
    val keptKeySet = kept.map { vodLineKey(it.item) }.toSet()
    val added = newLines.filterNot { vodLineKey(it) in keptKeySet }.map { VodLineSpeed(item = it) }

    // 没有变化时返回原列表，避免无谓的重建与由此带来的焦点抖动
    return if (kept.size == current.size && added.isEmpty()) current
    else (kept + added).sortedBy { VodMerger.lineDisplayRank(it.item, targetYear) }
}

/**
 * 点播聚合搜索界面（现代 TV 极简搜索布局）
 *
 * 顶部只有「输入框 + 清空 + 搜索」一栏，输入统一交给系统输入法（搜狗 TV 输入法等），
 * 页面内不再内置 A-Z/0-9 字母键盘；释放出的主区域在未搜索时展示搜索历史与推荐/联想词，
 * 搜索时以海报网格流式展示归并结果，选中卡片后右侧展开线路面板。
 *
 * 从详情页带片名进入时：只用该片名搜索，并【按片名过滤】归并结果，
 * 避免采集站在关键词无命中时返回的默认片单被当成这部电影的结果。
 *
 * @param initialKeyword 进入界面时预填的关键词（从豆瓣详情页跳转时带上片名），非空时进入即自动搜索
 * @param extraTitles 本地已知的中文片名（豆瓣海报墙/收藏/历史），参与拼音首字母联想
 * @param onPlayVod 线路播放回调（为空表示当前界面没有播放器，只给出提示）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LeanbackVodSearchScreen(
    modifier: Modifier = Modifier,
    initialKeyword: String = "",
    extraTitles: List<String> = emptyList(),
    onPlayVod: ((VodPlaybackRequest) -> Unit)? = null,
    lineSession: LeanbackVodSearchLineSession? = null,
    targetContentType: String? = null,
    targetYear: String? = null,
) {
    val childPadding = rememberLeanbackChildPadding()
    val coroutineScope = rememberCoroutineScope()
    val vodRepository = remember { VodRepository() }
    val context = LocalContext.current
    val view = LocalView.current

    var keyword by remember { mutableStateOf(initialKeyword) }
    var searching by remember { mutableStateOf(false) }
    // 是否正在按需补搜更多页（严格同名/目标年份命中不足时触发）
    var supplementingSearch by remember { mutableStateOf(false) }
    var resultList by remember { mutableStateOf<List<VodAggregatedItem>>(emptyList()) }
    // 最近一次未过滤的全量聚合结果：切换匹配模式时本地零延迟重算，不发额外网络请求
    var allAggregated by remember { mutableStateOf<List<VodAggregatedItem>>(emptyList()) }
    // 匹配模式过滤后的完整结果（未应用类型过滤）：类型胶囊的数量统计与本地切换都基于它
    var matchFilteredList by remember { mutableStateOf<List<VodAggregatedItem>>(emptyList()) }
    // 当前选中的类型过滤：默认「全部」，新搜索/清空/切换匹配模式时重置
    var genreFilter by remember { mutableStateOf(VodGenre.ALL) }
    // 每次新进入搜索页默认仅同名严格匹配；用户可手动切换包含词
    var matchMode by remember { mutableStateOf(VodSearchMatchMode.STRICT) }
    // 类型过滤胶囊与可见性：只显示有结果的类型；一旦出现可选分类即锁存整排显示，避免流式批次闪烁
    val genreBarLatch = remember { VodGenreBarLatch() }
    val genreTabs = VodGenreClassifier.tabs(matchFilteredList)
    val showGenreBar = genreBarLatch.update(matchFilteredList)
    var selectedItem by remember { mutableStateOf<VodAggregatedItem?>(null) }
    // 收藏版本号：任意页面切换收藏后实时重算当前线路视图按钮文案
    val favoriteVersion by VodLocalRecordRepository.favoriteVersion.collectAsState()
    var isLineViewFavorite by remember { mutableStateOf(false) }
    val lineViewFavoriteItem = selectedItem?.toFavoriteItem()
    LaunchedEffect(favoriteVersion, lineViewFavoriteItem?.uniqueKey) {
        val item = lineViewFavoriteItem
        isLineViewFavorite = if (item == null) {
            false
        } else {
            withContext(Dispatchers.IO) {
                runCatching { VodLocalRecordRepository.isFavorite(item) }.getOrDefault(false)
            }
        }
    }
    var lineList by remember { mutableStateOf<List<VodLineSpeed>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }
    var playingLine by remember { mutableStateOf(false) }
    // 当前正在解析的线路 key：被点选的线路条目据此显示「正在解析线路…」持久提示
    var loadingLineKey by remember { mutableStateOf<String?>(null) }
    // 是否已进入搜索态（决定主区域展示海报网格还是历史/推荐词）
    var searchStarted by remember { mutableStateOf(initialKeyword.isNotBlank()) }
    // 非空表示处于「全宽线路视图」；值即来源海报的稳定 key，返回时据此精确还原焦点
    var lineViewKey by remember { mutableStateOf<String?>(null) }
    var restorePosterKey by remember { mutableStateOf<String?>(null) }
    // 播放返回后要还原的线路焦点 key（由导航层会话下发，只在本次还原时用一次）
    var restoreLineFocusKey by remember { mutableStateOf<String?>(null) }
    // 会话还原标记：为 true 时跳过「带片名自动重搜」
    var sessionRestored by remember { mutableStateOf(false) }
    // 线路条目焦点锚点（按线路 key 建立，用于返回后把焦点精确还给刚才点击的那条线路）
    val lineFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    // 搜索历史与「收藏 + 观看历史」片名：SP/JSON 读取统一在 IO 线程，避免主线程解析
    var historyList by remember { mutableStateOf(emptyList<String>()) }
    var localRecordTitles by remember { mutableStateOf(emptyList<String>()) }

    // 当前搜索任务与它的关键词：同一关键词重复触发时直接忽略（防抖），换关键词时取消上一次
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchingKeyword by remember { mutableStateOf("") }
    // 首个结果到达时只自动聚焦一次，后续增量刷新不再抢焦点
    var hasAutoFocusedResult by remember { mutableStateOf(false) }

    // 焦点锚点：输入框 / 顶部搜索按钮（兜底）/ 内容区首个可点标签 / 首张海报 / 首条线路
    val inputFocusRequester = remember { FocusRequester() }
    val searchButtonFocusRequester = remember { FocusRequester() }
    val matchModeFocusRequester = remember { FocusRequester() }
    val emptySwitchFocusRequester = remember { FocusRequester() }
    val emptyResetFocusRequester = remember { FocusRequester() }
    val favoriteFocusRequester = remember { FocusRequester() }
    val firstChipFocusRequester = remember { FocusRequester() }
    val firstResultFocusRequester = remember { FocusRequester() }
    val restorePosterFocusRequester = remember { FocusRequester() }
    val lineViewBackFocusRequester = remember { FocusRequester() }
    val lineViewTestAllFocusRequester = remember { FocusRequester() }
    // 类型过滤胶囊焦点锚点（按类型缓存，返回/交焦时精确定位到当前选中胶囊）
    val genreFocusRequesters = remember { mutableMapOf<VodGenre, FocusRequester>() }
    // 海报网格状态提到视图切换之外：海报墙 ↔ 线路视图来回切换时滚动位置不丢
    val gridState = rememberTvLazyGridState()
    // 线路列表状态：播放返回还原后按 key 滚动到目标行再回焦
    val lineListState = rememberTvLazyListState()
    var focusResultList by remember { mutableStateOf(false) }
    var focusLineList by remember { mutableStateOf(false) }

    // 输入法状态机：焦点落到输入框即拉起系统输入法；输入法收起后焦点平滑回落到内容区
    val imeManager = remember {
        runCatching {
            context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        }.getOrNull()
    }
    var imeMode by remember { mutableStateOf(false) }
    var pendingFocusRestore by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible

    /** 等一帧再拉起输入法：输入会话在文本框成为可编辑态之后才建立（真机验证过 80ms 有效） */
    fun showIme() {
        imeMode = true
        coroutineScope.launch {
            delay(80)
            runCatching { imeManager?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    fun hideIme() {
        imeMode = false
        runCatching { imeManager?.hideSoftInputFromWindow(view.windowToken, 0) }
    }

    /**
     * 显式焦点跳转统一重试：懒列表节点/视图切换后要等若干帧才挂载，
     * 直接 requestFocus 会因 FocusRequester 未初始化而静默失败（遥控器「按了没反应」）
     */
    fun requestFocusWithRetry(target: FocusRequester) {
        coroutineScope.launch {
            for (i in 0 until 6) {
                if (runCatching { target.requestFocus() }.isSuccess) break
                delay(40)
            }
        }
    }

    /**
     * 滚动到指定线路并按「线路稳定 key」交焦：
     * 线路列表排序后节点会换位，不再把 requester 绑在 index 0；先 scrollToItem 保证懒列表
     * 把目标节点挂载出来，再按 key 缓存 requester 重试交焦，避免重排期间偶尔落不下去。
     */
    fun focusLineAt(index: Int = 0) {
        if (lineList.isEmpty()) return
        val targetIndex = index.coerceIn(0, lineList.lastIndex)
        val key = vodLineKey(lineList[targetIndex].item)
        coroutineScope.launch {
            runCatching { lineListState.scrollToItem(targetIndex) }
            delay(16)
            val requester = lineFocusRequesters.getOrPut(key) { FocusRequester() }
            for (i in 0 until 10) {
                if (runCatching { requester.requestFocus() }.isSuccess) break
                delay(40)
            }
        }
    }

    /** 每个类型胶囊独立 FocusRequester：按类型缓存，返回/交焦时精确定位 */
    fun genreFocusRequesterOf(genre: VodGenre): FocusRequester =
        genreFocusRequesters.getOrPut(genre) { FocusRequester() }

    // 本机片名（收藏 + 观看历史）与调用方传入的海报墙片名合并为联想候选池
    val suggestionTitles = remember(extraTitles, localRecordTitles) {
        (extraTitles + localRecordTitles).map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }
    val hotWords = remember { runCatching { VodSearchTitleIndex.suggest("") }.getOrDefault(emptyList()) }
    val pinyinCandidates = remember(keyword, suggestionTitles) {
        runCatching { VodSearchTitleIndex.suggest(keyword, suggestionTitles) }.getOrDefault(emptyList())
    }
    // 中文关键词没有首字母候选时回落热门推荐，保证「上方中文联想词」始终可点选
    val suggestionList = pinyinCandidates.ifEmpty { hotWords }

    /** 从全宽线路视图退回海报墙：视图先切回，再把焦点精确还给刚点开的那张海报 */
    fun backToPosters() {
        val key = lineViewKey ?: return
        // 线路视图期间若类型筛选把原卡片隐藏了，先回「全部」保证能按 stableKey 还原焦点
        val origin = selectedItem
        if (genreFilter != VodGenre.ALL && origin != null &&
            VodGenreClassifier.classify(origin) != genreFilter
        ) {
            genreFilter = VodGenre.ALL
            resultList = matchFilteredList
        }
        lineViewKey = null
        restorePosterKey = key
    }

    /** 清空搜索状态回到搜索初始态（历史/热搜页），返回键与「清空」按钮共用 */
    fun resetSearchState(showToast: Boolean) {
        keyword = ""
        searchStarted = false
        lineViewKey = null
        restorePosterKey = null
        resultList = emptyList()
        allAggregated = emptyList()
        matchFilteredList = emptyList()
        genreFilter = VodGenre.ALL
        genreBarLatch.reset()
        searchingKeyword = ""
        hasAutoFocusedResult = false
        supplementingSearch = false
        selectedItem = null
        lineList = emptyList()
        searchJob?.cancel()
        searching = false
        hideIme()
        // 初始页焦点落在历史/热门首项，无标签时由恢复逻辑兜底到搜索按钮/输入框
        pendingFocusRestore = true
        if (showToast) LeanbackToastState.I.showToast("已清空搜索内容")
    }

    /** 搜索页返回处理：线路视图回海报、已搜索清空回初始态、初始态交给宿主决定 */
    fun handleSearchBack(): Boolean =
        when (VodSearchBackPolicy.resolveBack(
            lineView = lineViewKey != null,
            searchStarted = searchStarted,
            keyword = keyword,
        )) {
            VodSearchBackAction.BACK_TO_POSTERS -> {
                backToPosters()
                true
            }

            VodSearchBackAction.RESET_SEARCH -> {
                resetSearchState(showToast = true)
                true
            }

            VodSearchBackAction.DELEGATE_HOST -> false
        }

    // 进入线路视图的首次自动聚焦：只在视图切换时触发一次，不与后续显式导航抢焦点；
    // 会话还原时不抢首条焦点，由下方 restoreLineFocusKey 效果负责精确回焦
    LaunchedEffect(lineViewKey) {
        if (lineViewKey != null && restoreLineFocusKey == null) {
            focusLineAt(0)
        }
    }

    // 播放返回还原：导航层标记 restoreRequested 时，用持久化会话直接重建线路视图并跳过自动重搜
    LaunchedEffect(Unit) {
        val session = lineSession ?: return@LaunchedEffect
        if (!session.restoreRequested) return@LaunchedEffect
        val restored = session.selectedItem
        session.restoreRequested = false
        if (restored != null && session.lineViewKey != null) {
            sessionRestored = true
            searchStarted = true
            keyword = session.keyword.ifBlank { keyword }
            selectedItem = restored
            lineList = session.lineList
            lineViewKey = session.lineViewKey
            restoreLineFocusKey = session.focusedLineKey
        }
    }

    // 把线路视图会话同步回导航层：起播切到播放器、首页销毁后据此还原
    LaunchedEffect(lineViewKey, selectedItem, lineList) {
        val session = lineSession ?: return@LaunchedEffect
        if (lineViewKey != null) {
            session.keyword = keyword
            session.lineViewKey = lineViewKey
            session.selectedItem = selectedItem
            session.lineList = lineList
        } else {
            // 正常退出线路视图（返回海报墙 / 清空 / 重新搜索）时清除还原标记，避免下次误还原
            session.restoreRequested = false
        }
    }

    // 播放返回：把焦点精确还给「刚才点击播放的那条线路」，方便直接按向下键选下一条
    LaunchedEffect(restoreLineFocusKey, lineList) {
        val key = restoreLineFocusKey ?: return@LaunchedEffect
        if (lineList.isEmpty()) return@LaunchedEffect
        val index = lineList.indexOfFirst { vodLineKey(it.item) == key }.let { if (it >= 0) it else 0 }
        // 先滚到目标行，确保懒列表把该行挂载出来，再按稳定 key 回焦
        focusLineAt(index)
        restoreLineFocusKey = null
    }

    // 搜索页返回统一入口：覆盖线路视图 / 有结果 / 空结果 / 输入中，初始搜索页才交还宿主
    DisposableEffect(Unit) {
        LeanbackBackInterceptor.handler = { handleSearchBack() }
        onDispose { LeanbackBackInterceptor.handler = null }
    }
    BackHandler(enabled = lineViewKey != null || searchStarted || keyword.isNotBlank()) {
        handleSearchBack()
    }

    /** 严格模式下原始聚合结果里按包含词可命中的数量（用于空态快捷切换入口） */
    fun containsCandidateCount(): Int {
        if (matchMode != VodSearchMatchMode.STRICT) return 0
        val kw = searchingKeyword
        if (kw.isBlank() || kw.any { it.code > 127 }.not()) return 0
        return allAggregated.count { VodMerger.isTitleMatch(it.name, kw) }
    }

    /** 顶部控制栏按 ↓：优先落到类型过滤胶囊行，其次首张结果 / 空态按钮 / 联想词 / 搜索按钮 */
    fun focusContentBelowTopBar() {
        when {
            // 线路视图下海报墙与类型胶囊行都不渲染，滚动后按稳定 key 进入线路列表 / 返回按钮
            lineViewKey != null && lineList.isNotEmpty() -> focusLineAt(0)
            lineViewKey != null -> requestFocusWithRetry(lineViewBackFocusRequester)
            searchStarted && showGenreBar -> requestFocusWithRetry(genreFocusRequesterOf(genreFilter))
            searchStarted && resultList.isNotEmpty() -> requestFocusWithRetry(firstResultFocusRequester)
            searchStarted && !searching && resultList.isEmpty() -> {
                val target = when (VodSearchBackPolicy.resolveEmptyFocus(containsCandidateCount() > 0)) {
                    VodSearchEmptyFocus.CONTAINS_SWITCH -> emptySwitchFocusRequester
                    VodSearchEmptyFocus.RESET_BUTTON -> emptyResetFocusRequester
                }
                requestFocusWithRetry(target)
            }
            searchStarted && suggestionList.isNotEmpty() -> requestFocusWithRetry(firstChipFocusRequester)
            !searchStarted && (historyList.isNotEmpty() || suggestionList.isNotEmpty()) ->
                requestFocusWithRetry(firstChipFocusRequester)
            else -> requestFocusWithRetry(searchButtonFocusRequester)
        }
    }

    /** 类型胶囊按 ↑：回顶部匹配模式开关（线路视图/隐藏时回搜索按钮） */
    fun focusTopBarFromGenre(): FocusRequester =
        if (lineViewKey == null && searchStarted) matchModeFocusRequester else searchButtonFocusRequester

    /** 输入法收起后的焦点落点：内容区无任何可用项时兜底回顶部「搜索」按钮 */
    fun focusRestoreTarget(): FocusRequester = when {
        lineViewKey != null -> lineViewBackFocusRequester
        searchStarted && resultList.isNotEmpty() -> firstResultFocusRequester
        // 空结果态：有包含匹配候选优先落快捷切换按钮，否则落常驻「清空重搜」按钮
        searchStarted && !searching && resultList.isEmpty() -> {
            when (VodSearchBackPolicy.resolveEmptyFocus(containsCandidateCount() > 0)) {
                VodSearchEmptyFocus.CONTAINS_SWITCH -> emptySwitchFocusRequester
                VodSearchEmptyFocus.RESET_BUTTON -> emptyResetFocusRequester
            }
        }
        // 搜索态只渲染联想词行，未搜索态才渲染历史行：按当前实际挂载的节点选锚点
        searchStarted && suggestionList.isNotEmpty() -> firstChipFocusRequester
        !searchStarted && (historyList.isNotEmpty() || suggestionList.isNotEmpty()) ->
            firstChipFocusRequester

        // 下方内容区暂时没有任何历史/联想词/结果卡片时兜底回顶部「搜索」按钮
        else -> searchButtonFocusRequester
    }

    LaunchedEffect(Unit) {
        val (history, titles) = withContext(Dispatchers.IO) {
            val loadedHistory = runCatching { VodSearchHistory.load() }.getOrDefault(emptyList())
            val loadedTitles = runCatching {
                (VodLocalRecordRepository.getFavoriteList() +
                        VodLocalRecordRepository.getHistoryList()).map { it.name }
            }.getOrDefault(emptyList())
            loadedHistory to loadedTitles
        }
        historyList = history
        localRecordTitles = titles.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        // 无预填片名时进入页面即聚焦输入框并调起系统输入法；带片名进入只自动搜索，不弹输入法遮挡结果
        if (initialKeyword.isBlank()) {
            requestFocusWithRetry(inputFocusRequester)
            showIme()
        }
    }

    // 输入法窗口自身收起（返回键被输入法消费）时也把焦点交还内容区
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeMode = true
        } else if (imeMode) {
            imeMode = false
            pendingFocusRestore = true
        }
    }

    // 懒列表节点要等布局后才存在：重试若干帧再交焦点，避免「请求早于节点挂载」而失效
    // 返回海报墙后按稳定 key 精确还原焦点（懒列表节点要等布局后才存在）
    LaunchedEffect(restorePosterKey, resultList, lineViewKey) {
        if (restorePosterKey == null || lineViewKey != null) return@LaunchedEffect
        for (i in 0 until 6) {
            if (runCatching { restorePosterFocusRequester.requestFocus() }.isSuccess) {
                restorePosterKey = null
                break
            }
            delay(40)
        }
        // 原海报节点迟迟没挂载时不能丢焦点：兜底回顶部「搜索」按钮
        if (restorePosterKey != null) {
            runCatching { searchButtonFocusRequester.requestFocus() }
            restorePosterKey = null
        }
    }

    LaunchedEffect(pendingFocusRestore, imeVisible, lineViewKey) {
        if (!pendingFocusRestore) return@LaunchedEffect
        // 输入法窗口尚未真正收起时先等待：imeVisible 变化会重启本效果，绝不留下永久脏标记
        if (imeVisible) return@LaunchedEffect
        if (lineViewKey != null) {
            pendingFocusRestore = false
            focusLineAt(0)
            return@LaunchedEffect
        }
        val target = focusRestoreTarget()
        for (i in 0 until 6) {
            if (runCatching { target.requestFocus() }.isSuccess) {
                pendingFocusRestore = false
                break
            }
            delay(40)
        }
        // 内容节点迟迟没挂载时也不能丢焦点：最终兜底回顶部「搜索」按钮
        if (pendingFocusRestore) {
            runCatching { searchButtonFocusRequester.requestFocus() }
            pendingFocusRestore = false
        }
    }

    LaunchedEffect(focusResultList, resultList) {
        if (focusResultList && resultList.isNotEmpty()) {
            for (i in 0 until 6) {
                if (runCatching { firstResultFocusRequester.requestFocus() }.isSuccess) break
                delay(40)
            }
            focusResultList = false
        }
    }

    LaunchedEffect(focusLineList, lineList, lineViewKey) {
        if (focusLineList && lineList.isNotEmpty()) {
            focusLineAt(0)
            focusLineList = false
        }
    }

    // 离开搜索页时收起系统输入法，避免输入法窗口残留在下一个界面抢走遥控器按键
    DisposableEffect(Unit) {
        onDispose { hideIme() }
    }

    /** 搜索历史写入（JSON 序列化在 IO，状态回写主线程） */
    fun recordHistory(word: String) {
        coroutineScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { VodSearchHistory.record(word) }.getOrDefault(emptyList())
            }
            historyList = updated
        }
    }

    fun clearHistory() {
        coroutineScope.launch {
            withContext(Dispatchers.IO) { runCatching { VodSearchHistory.clear() } }
            historyList = emptyList()
            // 清空历史后若内容区没有任何标签，焦点兜底回顶部搜索按钮
            if (suggestionList.isEmpty()) requestFocusWithRetry(searchButtonFocusRequester)
        }
    }

    /** 选中一张影片卡片：展示该卡片聚合到的全部线路（未测速状态） */
    fun selectItem(item: VodAggregatedItem, focusLines: Boolean = false) {
        selectedItem = item
        // 默认按「目标年份 → 正片 → 未知 → 多集剧」四档排序，让正片线路天然排在最前面
        lineList = VodMerger.sortLinesForDisplay(item.lines, item.year).map { VodLineSpeed(item = it) }
        if (focusLines) focusLineList = true
    }

    /** 切换当前线路视图卡片的收藏状态：只写收藏并提示，不关闭线路视图、不改变焦点 */
    fun toggleLineViewFavorite() {
        val item = selectedItem?.toFavoriteItem() ?: return
        coroutineScope.launch {
            val added = withContext(Dispatchers.IO) {
                runCatching { VodLocalRecordRepository.toggleFavorite(item) }.getOrDefault(false)
            }
            LeanbackToastState.I.showToast(
                if (added) "已收藏：${item.name}" else "已取消收藏：${item.name}"
            )
        }
    }

    /**
     * 触发一次聚合搜索（流式，边搜边出）：任一接口返回就先渲染可操作的结果，
     * 后续接口到达后再按「清洗后片名 + 年份」增量合并线路，全程后台线程，失败只提示不崩溃
     * @param keywordOverride 显式指定的关键词（自动搜索/点选词时直接用传入片名，不依赖尚未生效的状态）
     */
    /**
     * 是否把「目标年份 + 形态」提示用于本次搜索排序：
     * 只有详情页带过来的目标（且仍在搜同一个片名）才生效，避免手动搜其它关键词时被误置顶
     */
    fun targetHintApplicable(keywordNow: String): Boolean {
        val hasHint = !targetYear.isNullOrBlank() || !targetContentType.isNullOrBlank()
        return hasHint && keywordNow == initialKeyword.trim()
    }

    /** 按当前匹配模式过滤并排序原始聚合结果：纯字母输入沿用既不过滤、只排序的行为 */
    fun buildFilteredList(
        rawList: List<VodAggregatedItem>,
        keywordNow: String,
        mode: VodSearchMatchMode,
    ): List<VodAggregatedItem> {
        val matched = if (keywordNow.any { it.code > 127 }) {
            when (mode) {
                VodSearchMatchMode.STRICT ->
                    rawList.filter { VodMerger.isStrictTitleMatch(it.name, keywordNow) }
                VodSearchMatchMode.CONTAINS ->
                    rawList.filter { VodMerger.isTitleMatch(it.name, keywordNow) }
            }
        } else {
            rawList
        }
        return VodMerger.sortByRelevance(matched, keywordNow).let { sorted ->
            // 从详情页带目标年份/形态进来时：保留全部卡片，只把双重匹配的卡片置顶
            if (targetHintApplicable(keywordNow)) {
                VodMerger.sortByTargetMatch(sorted, targetYear, targetContentType)
            } else {
                sorted
            }
        }
    }

    /** 切换匹配模式：用保存的原始聚合快照本地零延迟重算结果，不发网络请求 */
    fun applyMatchMode(newMode: VodSearchMatchMode, focusFirstResult: Boolean = false) {
        if (newMode == matchMode) return
        matchMode = newMode
        val kw = searchingKeyword
        if (kw.isBlank()) {
            LeanbackToastState.I.showToast("已切换为「${newMode.label}」匹配")
            return
        }
        val recomputed = buildFilteredList(allAggregated, kw, newMode)
        matchFilteredList = recomputed
        // 切换匹配模式后类型筛选重置为「全部」，避免沿用旧类型导致结果空缺
        genreFilter = VodGenre.ALL
        genreBarLatch.reset()
        resultList = recomputed

        val selectedKey = selectedItem?.stableKey
        val refreshedSelected = selectedKey?.let { key -> recomputed.firstOrNull { it.stableKey == key } }
        if (refreshedSelected != null) {
            selectedItem = refreshedSelected
            lineList = mergeLineSpeedList(lineList, refreshedSelected.lines, refreshedSelected.year)
        } else {
            selectedItem = null
            lineList = emptyList()
            recomputed.firstOrNull()?.let { selectItem(it) }
        }

        if (focusFirstResult && recomputed.isNotEmpty()) {
            hasAutoFocusedResult = true
            focusResultList = true
        }
        val message = if (recomputed.isEmpty()) {
            "已切换为「${newMode.label}」匹配：暂无结果"
        } else {
            "已切换为「${newMode.label}」匹配：找到 ${recomputed.size} 条结果"
        }
        LeanbackToastState.I.showToast(message)
    }

    /** 切换类型过滤：本地零延迟重算展示列表，不改动 selectedItem/线路状态，焦点留在胶囊上 */
    fun selectGenre(genre: VodGenre) {
        if (genre == genreFilter) return
        // 胶囊已隐藏 0 条类型，这里再兜底一次，避免空列表
        if (genre != VodGenre.ALL &&
            matchFilteredList.none { VodGenreClassifier.classify(it) == genre }
        ) return
        genreFilter = genre
        resultList = VodGenreClassifier.filter(matchFilteredList, genre)
        coroutineScope.launch { runCatching { gridState.scrollToItem(0) } }
    }

    fun search(keywordOverride: String? = null) {
        val typedKeyword = (keywordOverride ?: keyword).trim()
        if (typedKeyword.isEmpty()) {
            LeanbackToastState.I.showToast("请先输入搜索关键词")
            requestFocusWithRetry(inputFocusRequester)
            return
        }

        // 纯字母输入：采集站只认中文片名，精确命中拼音首字母时优先引导到中文片名
        val guided = if (typedKeyword.isLatinInput()) {
            runCatching { VodSearchTitleIndex.bestMatch(typedKeyword, suggestionTitles) }.getOrNull()
        } else {
            null
        }
        val searchKeyword = guided ?: typedKeyword
        if (guided != null) {
            keyword = guided
            LeanbackToastState.I.showToast("已按拼音首字母联想《$guided》搜索")
        }

        // 防抖：同一关键词正在搜索时直接忽略，不重复发请求；换关键词则取消上一次重新开始
        if (searching && searchKeyword == searchingKeyword) return

        searchJob?.cancel()
        searching = true
        supplementingSearch = false
        searchingKeyword = searchKeyword
        searchStarted = true
        lineViewKey = null
        restorePosterKey = null
        resultList = emptyList()
        allAggregated = emptyList()
        matchFilteredList = emptyList()
        genreFilter = VodGenre.ALL
        genreBarLatch.reset()
        selectedItem = null
        lineList = emptyList()
        hasAutoFocusedResult = false
        hideIme()
        recordHistory(searchKeyword)

        searchJob = coroutineScope.launch {
            // 本次搜索收到的原始条目数（过滤前），用于「已过滤多少条无关结果」的提示
            var rawCount = 0
            // 离开界面/换关键词导致的取消：不需要再弹收尾提示
            var cancelled = false

            // 源列表读取含 JSON 反序列化，切到 IO 线程；无点播源时退出并提示
            val hasSource = withContext(Dispatchers.IO) {
                runCatching { VodSourceRepository.getSourceList().isNotEmpty() }.getOrDefault(false)
            }
            if (!hasSource) {
                cancelled = true
                searching = false
                LeanbackToastState.I.showToast("请先在设置-点播源中添加点播源")
                return@launch
            }

            try {
                val searchPaging = if (matchMode == VodSearchMatchMode.STRICT &&
                    searchKeyword.any { it.code > 127 }
                ) {
                    VodSearchPaging(
                        strictKeyword = searchKeyword,
                        maxPage = Constants.VOD_SEARCH_PAGING_MAX_PAGE,
                    )
                } else {
                    null
                }
                vodRepository.searchVodListAggregatedFlow(
                    keyword = searchKeyword,
                    paging = searchPaging,
                    onSupplementalSearchState = { active ->
                        coroutineScope.launch {
                            if (searchingKeyword == searchKeyword) supplementingSearch = active
                        }
                    },
                ).collect { partial ->
                    rawCount = partial.size
                    // 保存未过滤全量快照，供模式切换本地零延迟重算；结果按当前匹配模式过滤
                    allAggregated = partial
                    val filtered = buildFilteredList(partial, searchKeyword, matchMode)
                    matchFilteredList = filtered
                    // 流式增量到达时保持当前类型筛选；该类型数量归零则自动回落「全部」
                    val resolvedGenre = VodGenreClassifier.resolveSelection(genreFilter, filtered)
                    if (resolvedGenre != genreFilter) genreFilter = resolvedGenre
                    resultList = VodGenreClassifier.filter(filtered, resolvedGenre)

                    // 增量刷新不能打断用户：选中项按「清洗片名 + 年份」保留，
                    // 右侧线路只追加新到的、不重排已有线路，保证焦点与测速结果都不丢
                    val selectedKey = selectedItem?.stableKey
                    val refreshedSelected = selectedKey?.let { key ->
                        resultList.firstOrNull { it.stableKey == key }
                    }
                    if (refreshedSelected != null) {
                        selectedItem = refreshedSelected
                        lineList = mergeLineSpeedList(lineList, refreshedSelected.lines, refreshedSelected.year)
                    } else if (selectedItem == null) {
                        // 还没有选中任何卡片：先选中第一张，右侧线路立即可操作
                        resultList.firstOrNull()?.let { selectItem(it) }
                    }

                    // 首个结果到达时才把焦点交给结果网格，只做一次；后续增量不再抢焦点
                    if (!hasAutoFocusedResult && resultList.isNotEmpty()) {
                        hasAutoFocusedResult = true
                        if (!imeVisible) focusResultList = true
                    }
                }
            } catch (ex: CancellationException) {
                cancelled = true
                throw ex
            } catch (_: Exception) {
                // 流内部已逐接口兜底，这里只防极端情况：不能让搜索任务异常导致界面卡在「搜索中」
            } finally {
                // 只有仍是本次搜索、且不是被取消时才收尾，避免旧任务把新搜索的状态清掉
                if (!cancelled && searchingKeyword == searchKeyword) {
                    searching = false
                    if (resultList.isEmpty()) {
                        selectedItem = null
                        lineList = emptyList()
                        // 空态必须保证遥控器有落点：即使此刻输入法窗口尚未收起也记录待恢复标记，
                        // 由 imeVisible 变化触发恢复效果执行（切换包含匹配 / 清空重搜 / 联想词 / 搜索按钮）
                        pendingFocusRestore = true
                    }

                    // spider 加载失败、XML 规则站点不支持等只做提示，不影响本次其它点播源的归并结果
                    val tip = vodRepository.consumeUnavailableTip()
                    val resultText = when {
                        resultList.isNotEmpty() -> "搜索完成：${resultList.size} 部影片"
                        rawCount > 0 -> "已过滤 $rawCount 条与《$searchKeyword》无关的结果"
                        searchKeyword.isLatinInput() -> LATIN_EMPTY_HINT
                        else -> "未搜索到结果，可换一个关键词"
                    }
                    LeanbackToastState.I.showToast(
                        if (tip.isNullOrBlank()) resultText else "$resultText；$tip"
                    )
                }
            }
        }
    }

    // 从豆瓣详情页跳转进来时带着片名：进入即用该片名自动搜索，不再要求用户再按一次「搜索」
    var autoSearchedKeyword by remember { mutableStateOf("") }
    LaunchedEffect(initialKeyword) {
        // 会话还原线路视图时跳过自动重搜，避免把已还原的测速结果重新拉一遍
        if (sessionRestored) return@LaunchedEffect
        val preset = initialKeyword.trim()
        if (preset.isEmpty() || preset == autoSearchedKeyword) return@LaunchedEffect
        autoSearchedKeyword = preset
        keyword = preset
        search(preset)
    }

    /** 全部线路测速并按速率降序重排 */
    fun testAllLines() {
        val item = selectedItem ?: return
        if (testing || item.lines.isEmpty()) return

        testing = true
        // 增量刷新会重建卡片实例，这里按「清洗片名 + 年份」判断是否仍停留在原卡片
        val itemKey = item.stableKey
        fun isStillSelected(): Boolean = selectedItem?.stableKey == itemKey

        coroutineScope.launch {
            val sorted = runCatching {
                VodSpeedTester.testAndSort(item.lines) { tested ->
                    // 每测完一条就刷新该线路（只改状态不排序，避免测速过程中焦点在列表里乱跳）
                    if (isStillSelected()) {
                        lineList = lineList.map { if (it.item === tested.item) tested else it }
                    }
                }
            }.getOrNull()

            testing = false
            // 测速期间用户可能已切到别的卡片，只有仍停留在原卡片时才回写
            if (isStillSelected() && sorted != null) {
                // 速率降序基础上以形态档作次级排序 key，防止测速把多集剧重新顶回前面
                lineList = sorted.sortedWith(
                    compareBy<VodLineSpeed> { VodMerger.lineDisplayRank(it.item, item.year) }
                        .thenByDescending { it.speedKb ?: -1L }
                )
                val failed = sorted.count { it.speedKb == null }
                LeanbackToastState.I.showToast(
                    if (failed == 0) "测速完成，已按速率降序排列"
                    else "测速完成：${sorted.size - failed} 条可用，${failed} 条失败（已标注原因）"
                )
            }
        }
    }

    /**
     * 播放一条线路
     *
     * 搜索接口返回的条目常常不带直链（苹果CMS 的 ac=videolist 多数站点不给 vod_play_url），
     * 直接拿 playUrl 去起播就会表现成「搜得到、但每条线路都不可播放」。
     * 因此这里复用 [VodRepository.getVodPlayLines] 拉齐该片全部线路（含分集），
     * 用当前线路对应的分集起播，并把全部线路一起带给播放器：
     * - 可上下键切集；
     * - 播放失败时自动换下一条线路（与详情页起播的体验一致）。
     *
     * 该拉取命中详情页的 30 分钟进程内缓存，同一部片重复播放不会重复请求；
     * 流式实现「首条线路到达即返回」，不会让用户干等全部线路拉完。
     */
    /**
     * 播放一条线路
     *
     * 搜索接口返回的条目常常不带直链（苹果CMS 的 ac=videolist 多数站点不给 vod_play_url），
     * 直接拿 playUrl 去起播就会表现成「搜得到、但每条线路都不可播放」。
     * 因此这里改用流式 [VodRepository.getVodPlayLinesFlow]，一旦匹配到当前点击线路的播放组
     * 就立即起播（不再等其余慢线路）；当前线路自带直链时直接起播；预算内未匹配到则明确超时，
     * 不擅自用其它线路顶替，让用户留在测速列表里手动换下一条。
     */
    fun playLine(line: VodLineSpeed) {
        val playVod = onPlayVod
        if (playVod == null) {
            LeanbackToastState.I.showToast("当前界面不支持直接播放，请进入详情页")
            return
        }
        if (playingLine) return

        val item = line.item
        val lineLabel = item.apiName.ifBlank { "该线路" }
        val directUrl = sanitizePlayUrl(item.playUrl)
        // 收藏优先取当前聚合卡片（字段完整）；极端情况下回退到线路条目自身字段
        val favoriteItem = selectedItem?.toFavoriteItem() ?: VodPosterItem(
            name = item.name,
            year = item.year,
            poster = item.poster,
            description = item.description,
            rating = item.rating,
        )
        // 仅明确电影/单集才允许直链秒开；剧集或未知形态一律走流式解析补全分集与候选线路
        val canFastDirectPlay = directUrl.isNotBlank() && VodMerger.isExplicitMovieOrSingle(item)
        // 完整链路预算：聚合搜索（15s）+ 详情解析（20s）+ 余量；避免刚搜完就被 15s 外层预算掐断
        val overallBudgetMs = Constants.VOD_SEARCH_TOTAL_TIMEOUT +
                Constants.VOD_SEARCH_EXTRA_BUDGET +
                Constants.VOD_DETAIL_TOTAL_BUDGET + 2000L
        fun playDirect() {
            lineSession?.restoreRequested = true
            playVod(
                VodPlaybackRequest(
                    vodKey = VodPosterItem(name = item.name, year = item.year).uniqueKey,
                    title = item.name,
                    lineName = item.apiName,
                    playUrl = directUrl,
                    episodes = emptyList(),
                    episodeIndex = 0,
                    lines = emptyList(),
                    pan = item.pan,
                    favoriteItem = favoriteItem,
                )
            )
        }

        playingLine = true
        loadingLineKey = vodLineKey(item)

        // 播放返回后要还原到「刚才点击播放的这条线路」：点下即快照当前会话
        lineSession?.let {
            it.keyword = keyword
            it.lineViewKey = lineViewKey
            it.selectedItem = selectedItem
            it.lineList = lineList
            it.focusedLineKey = vodLineKey(item)
        }

        // 持久解析提示：固定 id 每秒原地刷新，贯穿整个解析直到起播/失败/超时才被结果 Toast 替换
        val loadingToastId = "vod-line-loading"
        val loadingDuration = LeanbackToastProperty.Duration.Custom((overallBudgetMs + 1500L).toInt())
        LeanbackToastState.I.showToast("正在解析线路：$lineLabel · 已等待 0 秒", loadingDuration, loadingToastId)

        coroutineScope.launch {
            val startedAt = System.currentTimeMillis()
            val ticker = launch {
                while (true) {
                    delay(1000)
                    val sec = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                    LeanbackToastState.I.showToast(
                        "正在解析线路：$lineLabel · 已等待 $sec 秒", loadingDuration, loadingToastId
                    )
                }
            }
            try {
                // 自带有效直链且明确为电影/单集：跳过网络解析，直接起播
                if (canFastDirectPlay) {
                    playDirect()
                    return@launch
                }

                // 流式解析：匹配到当前点击线路即返回，不傻等其它慢线路
                // 形态优先取用户实际点选卡片的 contentType，其次详情页带过来的目标形态，最后按 remarks 推导：
                // 避免同名剧集卡在二次查找里把电影线路顶掉
                val contentTypeHint = selectedItem?.contentType?.takeIf { it.isNotBlank() }
                    ?: targetContentType?.takeIf { it.isNotBlank() }
                    ?: when (VodMerger.formOf(item)) {
                        VodMerger.VodForm.MOVIE -> "电影"
                        VodMerger.VodForm.SERIES -> "剧集"
                        VodMerger.VodForm.UNKNOWN -> null
                    }
                val matchedSnapshot = withTimeoutOrNull(overallBudgetMs) {
                    vodRepository.getVodPlayLinesFlow(
                        item.name,
                        contentType = contentTypeHint,
                        targetYear = item.year,
                    ).firstOrNull { snapshot -> VodMerger.pickMatchedPlayLine(snapshot, item) != null }
                }
                if (matchedSnapshot == null) {
                    // 剧集/未知形态不再静默降级直链单集：明确提示超时并停留在测速线路列表可重试
                    LeanbackToastState.I.showToast(
                        "分集解析超时（${overallBudgetMs / 1000} 秒），请重试或选择其它线路"
                    )
                    return@launch
                }

                val matchedLine = VodMerger.pickMatchedPlayLine(matchedSnapshot, item)
                if (matchedLine == null) {
                    LeanbackToastState.I.showToast("分集解析失败，请重试或选择其它线路")
                    return@launch
                }
                val episodes = matchedLine.episodes
                val playUrl = sanitizePlayUrl(episodes.firstOrNull { it.url.isNotBlank() }?.url.orEmpty())
                if (playUrl.isBlank()) {
                    LeanbackToastState.I.showToast("「${item.name}」$lineLabel 暂无可用剧集/直链")
                    return@launch
                }

                lineSession?.restoreRequested = true
                playVod(
                    VodPlaybackRequest(
                        // 断点续播按「清洗片名 + 年份」归并，不跟随播放地址变化
                        vodKey = VodPosterItem(name = item.name, year = item.year).uniqueKey,
                        title = item.name,
                        lineName = matchedLine.name,
                        playUrl = playUrl,
                        episodes = episodes,
                        episodeIndex = 0,
                        // 带上已到达的线路快照：播放失败时自动换下一条（尝试过的线路会被移除）
                        lines = matchedSnapshot,
                        // 网盘线路：带上识别结果，播放链路会在起播前拦下并给出授权说明
                        pan = matchedLine.pan,
                        favoriteItem = favoriteItem,
                    )
                )
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // 解析异常同样不静默降级为单集播放，明确提示并保留测速线路列表供重试
                LeanbackToastState.I.showToast("分集解析失败，请重试或选择其它线路")
            } finally {
                // 无论成功、超时还是异常都复位：避免 playingLine 卡死导致后续确认键静默无效
                ticker.cancel()
                playingLine = false
                loadingLineKey = null
            }
        }
    }

    /** 点选历史词 / 推荐词 / 联想词：填入中文片名并立即搜索 */
    fun selectSuggestion(title: String) {
        keyword = title
        hideIme()
        search(title)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                start = childPadding.start,
                end = childPadding.end,
                top = childPadding.top + 12.dp,
                bottom = childPadding.bottom,
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶部简洁栏：输入框 + 清空 + 搜索；输入框聚焦即调起系统输入法
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LeanbackVodSearchInputRow(
                    modifier = Modifier.weight(1f),
                    keyword = keyword,
                    focusRequester = inputFocusRequester,
                    onKeywordChange = { keyword = it },
                    onFocusChange = { focused ->
                        if (focused) {
                            if (!imeMode) showIme()
                        } else if (imeMode) {
                            hideIme()
                            pendingFocusRestore = true
                        }
                    },
                    // 输入法已收起但焦点仍在输入框时，按「确定」可再次顺畅调起
                    onImeRequest = { showIme() },
                    onSearch = { search() },
                )
                LeanbackVodSearchChip(
                    text = "清空",
                    modifier = Modifier.width(100.dp).height(52.dp),
                    onSelect = { resetSearchState(showToast = true) },
                )
                LeanbackVodSearchChip(
                    text = if (searching) "搜索中…" else "搜索",
                    modifier = Modifier.width(110.dp).height(52.dp),
                    focusRequester = searchButtonFocusRequester,
                    onDownNavigate = { focusContentBelowTopBar() },
                    onSelect = { search() },
                )
                // 匹配模式两态开关：线路视图下隐藏，避免切换后选中卡片消失破坏当前视图
                if (lineViewKey == null) {
                    LeanbackVodSearchChip(
                        text = matchMode.label,
                        modifier = Modifier.width(150.dp).height(52.dp),
                        focusRequester = matchModeFocusRequester,
                        left = searchButtonFocusRequester,
                        onDownNavigate = { focusContentBelowTopBar() },
                        onSelect = {
                            val nextMode = if (matchMode == VodSearchMatchMode.STRICT) {
                                VodSearchMatchMode.CONTAINS
                            } else {
                                VodSearchMatchMode.STRICT
                            }
                            applyMatchMode(nextMode)
                        },
                    )
                }
            }

            val lineViewItem = selectedItem?.takeIf { lineViewKey != null }
            if (lineViewItem != null) {
                // 全宽线路视图：左侧高清海报 + 片名/年份/线路总数，右侧完整铺开全部线路
                LeanbackVodSearchLineView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    item = lineViewItem,
                    lineList = lineList,
                    testing = testing,
                    loadingLineKey = loadingLineKey,
                    listState = lineListState,
                    backFocusRequester = lineViewBackFocusRequester,
                    testAllFocusRequester = lineViewTestAllFocusRequester,
                    favoriteFocusRequester = favoriteFocusRequester,
                    onFocusFirstLine = { focusLineAt(0) },
                    focusRequesterFor = { key -> lineFocusRequesters.getOrPut(key) { FocusRequester() } },
                    requestFocus = { target -> requestFocusWithRetry(target) },
                    onBack = { backToPosters() },
                    onTestAll = { testAllLines() },
                    isFavorite = isLineViewFavorite,
                    onFavoriteToggle = { toggleLineViewFavorite() },
                    onSelectLine = { playLine(it) },
                )
            } else if (searchStarted) {
                // 搜索态：上方保留一行中文联想词（纯字母空态时可直接点选改搜中文片名）
                if (suggestionList.isNotEmpty()) {
                    LeanbackVodSearchChipRow(
                        title = if (keyword.isLatinInput()) "中文联想词（点选直接搜索）" else "热门推荐",
                        candidates = suggestionList,
                        firstChipFocusRequester = firstChipFocusRequester,
                        onSelect = { selectSuggestion(it) },
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Text(
                            text = "搜索结果（${resultList.size} 部 · ${matchMode.label}" +
                                    when {
                                        supplementingSearch -> "，正在补搜更多结果…"
                                        searching -> "，持续到达中…"
                                        else -> ""
                                    } + "）",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        // 类型过滤胶囊行：实时数量 + 本地零延迟筛选；单一类型时整排隐藏
                        if (showGenreBar) {
                            TvLazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                itemsIndexed(genreTabs) { index, tab ->
                                    LeanbackVodSearchChip(
                                        text = "${tab.genre.label} (${tab.count})",
                                        selected = tab.genre == genreFilter,
                                        focusRequester = genreFocusRequesterOf(tab.genre),
                                        up = focusTopBarFromGenre(),
                                        down = firstResultFocusRequester,
                                        // 首尾胶囊也消费左右键，避免焦点漂出胶囊行
                                        onUpNavigate = {
                                            requestFocusWithRetry(focusTopBarFromGenre())
                                        },
                                        onDownNavigate = {
                                            requestFocusWithRetry(firstResultFocusRequester)
                                        },
                                        onLeftNavigate = {
                                            if (index > 0) {
                                                requestFocusWithRetry(
                                                    genreFocusRequesterOf(genreTabs[index - 1].genre)
                                                )
                                            }
                                        },
                                        onRightNavigate = {
                                            if (index < genreTabs.lastIndex) {
                                                requestFocusWithRetry(
                                                    genreFocusRequesterOf(genreTabs[index + 1].genre)
                                                )
                                            }
                                        },
                                        onSelect = { selectGenre(tab.genre) },
                                    )
                                }
                            }
                        }
                        TvLazyVerticalGrid(
                            columns = TvGridCells.Fixed(POSTER_WALL_COLUMNS),
                            modifier = Modifier.fillMaxSize(),
                            // 状态提到视图外：海报墙 ↔ 线路视图切换后滚动位置与焦点都不丢
                            state = gridState,
                            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // 归并稳定 key：流式回填年份时也不会重建卡片、不会抢走焦点
                            itemsIndexed(
                                resultList,
                                key = { _, item -> item.stableKey },
                            ) { index, item ->
                                Box {
                                    LeanbackPosterCard(
                                        item = VodPosterItem(
                                            name = item.name, year = item.year, poster = item.poster,
                                            rating = item.rating,
                                        ),
                                        focusRequester = when {
                                            // 从线路视图返回时精确还原到刚才点开的那张海报
                                            item.stableKey == restorePosterKey -> restorePosterFocusRequester
                                            index == 0 -> firstResultFocusRequester
                                            else -> remember { FocusRequester() }
                                        },
                                        // 「年份 · 电影 / N集」辨识副标题，配合线路数角标
                                        subtitle = item.identityLabel(),
                                        // 首行按上优先回当前选中的类型胶囊，没有胶囊行时回到顶部「搜索」按钮
                                        onUpFromFirstRow = if (index < POSTER_WALL_COLUMNS) {
                                            {
                                                if (showGenreBar) {
                                                    requestFocusWithRetry(
                                                        genreFocusRequesterOf(genreFilter)
                                                    )
                                                } else {
                                                    requestFocusWithRetry(searchButtonFocusRequester)
                                                }
                                            }
                                        } else {
                                            null
                                        },
                                        onSelect = {
                                            if (item.lineCount == 0) {
                                                LeanbackToastState.I.showToast("《${item.name}》暂无可用线路")
                                            } else {
                                                selectItem(item)
                                                lineViewKey = item.stableKey
                                            }
                                        },
                                    )
                                    // 线路数量徽章：不点进详情就能一眼看出哪张海报线路最充足
                                    Text(
                                        text = "${item.lineCount} 条线路",
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                            .background(
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                                                shape = RoundedCornerShape(6.dp),
                                            )
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    if (resultList.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .background(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = when {
                                        searching -> "搜索中…任一接口返回即先展示，可稍候或直接选片"
                                        searchingKeyword.isLatinInput() -> LATIN_EMPTY_HINT
                                        keyword.isNotBlank() && matchMode == VodSearchMatchMode.STRICT ->
                                            "仅同名未找到《${keyword.trim()}》，可切换包含匹配或换关键词"

                                        keyword.isNotBlank() ->
                                            "未搜到与《${keyword.trim()}》匹配的片名（无关结果已过滤），可改关键词再搜"

                                        else -> "暂无结果，输入关键词后按「搜索」"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val containsCount = containsCandidateCount()
                                if (searchStarted && !searching && resultList.isEmpty() &&
                                    matchMode == VodSearchMatchMode.STRICT && containsCount > 0
                                ) {
                                    LeanbackVodSearchChip(
                                        text = "切换为包含匹配查看相关结果（$containsCount 条）",
                                        focusRequester = emptySwitchFocusRequester,
                                        onSelect = { applyMatchMode(VodSearchMatchMode.CONTAINS, focusFirstResult = true) },
                                    )
                                }
                                // 空结果常驻可聚焦出口：确认直接清空回搜索初始态，遥控器永不丢焦点
                                LeanbackVodSearchChip(
                                    text = "清空重搜",
                                    focusRequester = emptyResetFocusRequester,
                                    onSelect = { resetSearchState(showToast = true) },
                                )
                            }
                        }
                    }
                }
            } else {
                // 未搜索态：最近搜索历史（支持清空） + 热门/拼音联想推荐词标签
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    if (historyList.isNotEmpty()) {
                        LeanbackVodSearchChipRow(
                            title = "最近搜索（${historyList.size}）",
                            candidates = historyList,
                            firstChipFocusRequester = firstChipFocusRequester,
                            onSelect = { selectSuggestion(it) },
                            trailing = {
                                LeanbackVodSearchChip(text = "清空", onSelect = { clearHistory() })
                            },
                        )
                    }
                    LeanbackVodSearchChipRow(
                        title = if (keyword.isLatinInput()) "中文联想词（点选直接搜索）" else "热门推荐",
                        candidates = suggestionList,
                        firstChipFocusRequester = if (historyList.isEmpty()) firstChipFocusRequester else null,
                        onSelect = { selectSuggestion(it) },
                    )
                    if (historyList.isEmpty() && suggestionList.isEmpty()) {
                        Text(
                            text = "暂无搜索历史与推荐词，按「搜索」或点输入框用中文片名搜索",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 搜索输入框：紧凑单行栏，焦点进入即调起系统输入法；输入法「搜索」动作与顶部按钮等价
 */
@Composable
private fun LeanbackVodSearchInputRow(
    modifier: Modifier = Modifier,
    keyword: String,
    focusRequester: FocusRequester,
    onFocusChange: (Boolean) -> Unit = {},
    onImeRequest: () -> Unit = {},
    onKeywordChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    BasicTextField(
        value = keyword,
        onValueChange = onKeywordChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier
            .height(52.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                isFocused = state.isFocused
                onFocusChange(state.isFocused)
            }
            .handleLeanbackKeyEvents(onSelect = onImeRequest)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
            )
            // 不遮挡输入内容：仅发光描边 + 微缩放，由全局焦点底座驱动
            .leanbackFocusOutline(isFocused, MaterialTheme.shapes.small)
            .focusable()
            .padding(horizontal = 16.dp),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (keyword.isEmpty()) {
                    Text(
                        text = "按「确定」调起输入法，输入中文片名或拼音首字母",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                innerTextField()
            }
        },
    )
}

/**
 * 可点选的词标签行（最近搜索 / 热门推荐 / 拼音联想共用）
 * 标签统一走遥控器焦点规范：显式可聚焦 + 亮色描边高亮 + 确认键统一入口
 */
@Composable
private fun LeanbackVodSearchChipRow(
    title: String,
    candidates: List<String>,
    modifier: Modifier = Modifier,
    firstChipFocusRequester: FocusRequester? = null,
    onSelect: (String) -> Unit = {},
    trailing: @Composable (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "$title：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            trailing?.invoke()
        }

        TvLazyRow(
            // 上下 6dp 留白：给焦点 1.05× 微缩放的发光描边留出不被懒列表边界裁切的空间
            contentPadding = PaddingValues(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(candidates) { index, candidate ->
                LeanbackVodSearchChip(
                    text = candidate,
                    focusRequester = if (index == 0) firstChipFocusRequester else null,
                    onSelect = { onSelect(candidate) },
                )
            }
        }
    }
}

/** 遥控器可直接点选的词标签 / 操作按钮；可选的方向键导航用于显式闭合焦点链 */
@Composable
private fun LeanbackVodSearchChip(
    text: String,
    modifier: Modifier = Modifier.heightIn(min = 40.dp),
    selected: Boolean = false,
    focusRequester: FocusRequester? = null,
    up: FocusRequester? = null,
    down: FocusRequester? = null,
    left: FocusRequester? = null,
    right: FocusRequester? = null,
    onLeftNavigate: (() -> Unit)? = null,
    onRightNavigate: (() -> Unit)? = null,
    onUpNavigate: (() -> Unit)? = null,
    onDownNavigate: (() -> Unit)? = null,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.small

    Box(
        modifier = modifier
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                else MaterialTheme.colorScheme.surfaceVariant,
                shape,
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties {
                up?.let { this.up = it }
                down?.let { this.down = it }
                left?.let { this.left = it }
                right?.let { this.right = it }
            }
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .onPreviewKeyEvent { event ->
                // 与线路项一致：KeyDown 消费并显式交焦，KeyUp 只消费，避免原生搜索抢先
                val isLeft = event.key == Key.DirectionLeft && onLeftNavigate != null
                val isRight = event.key == Key.DirectionRight && onRightNavigate != null
                val isUp = event.key == Key.DirectionUp && onUpNavigate != null
                val isDown = event.key == Key.DirectionDown && onDownNavigate != null
                when {
                    !isLeft && !isRight && !isUp && !isDown -> false
                    event.type == KeyEventType.KeyDown -> {
                        when {
                            isLeft -> onLeftNavigate?.invoke()
                            isRight -> onRightNavigate?.invoke()
                            isUp -> onUpNavigate?.invoke()
                            else -> onDownNavigate?.invoke()
                        }
                        true
                    }

                    event.type == KeyEventType.KeyUp -> true
                    else -> false
                }
            }
            // 唯一视觉高亮源：主色填充 + 发光描边 + 微缩放
            .leanbackFocusHighlight(isFocused, shape)
            .focusable()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .handleLeanbackKeyEvents(onSelect = onSelect),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            color = leanbackFocusedContentColor(
                isFocused,
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            ),
        )
    }
}

/**
 * 全宽影片线路选择视图：左侧高清海报 + 片名/年份/线路总数，右侧完整铺开全部线路
 * 顶部「← 返回搜索结果」按钮可聚焦；在线路列表按左方向键也退回海报墙
 */
@Composable
private fun LeanbackVodSearchLineView(
    modifier: Modifier = Modifier,
    item: VodAggregatedItem,
    lineList: List<VodLineSpeed>,
    testing: Boolean,
    loadingLineKey: String? = null,
    listState: TvLazyListState,
    backFocusRequester: FocusRequester,
    testAllFocusRequester: FocusRequester,
    favoriteFocusRequester: FocusRequester,
    onFocusFirstLine: () -> Unit = {},
    focusRequesterFor: (String) -> FocusRequester = { FocusRequester() },
    requestFocus: (FocusRequester) -> Unit = {},
    onBack: () -> Unit = {},
    onTestAll: () -> Unit = {},
    isFavorite: Boolean = false,
    onFavoriteToggle: () -> Unit = {},
    onSelectLine: (VodLineSpeed) -> Unit = {},
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LeanbackVodSearchChip(
                text = "← 返回搜索结果",
                focusRequester = backFocusRequester,
                right = testAllFocusRequester,
                onSelect = onBack,
            )
            LeanbackVodSearchChip(
                text = if (testing) "测速中…" else "全部测速并排序",
                focusRequester = testAllFocusRequester,
                right = favoriteFocusRequester,
                left = backFocusRequester,
                // 返回按钮 ↔ 测速按钮 ↔ 收藏按钮 ↔ 线路列表：焦点落点完全可预测
                onLeftNavigate = { requestFocus(backFocusRequester) },
                onDownNavigate = { onFocusFirstLine() },
                onSelect = onTestAll,
            )
            LeanbackVodSearchChip(
                text = if (isFavorite) "已收藏" else "收藏",
                focusRequester = favoriteFocusRequester,
                left = testAllFocusRequester,
                onLeftNavigate = { requestFocus(testAllFocusRequester) },
                onDownNavigate = { onFocusFirstLine() },
                onSelect = onFavoriteToggle,
            )
            Text(
                text = "《${item.name}》 · ${item.year.ifBlank { "年份未知" }} · 共 ${lineList.size} 条线路",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(
                // 海报列顶部对齐 + 高度受限于行高，超出时轻微纵向滚动兜底，绝不把底部文字挤出屏幕
                modifier = Modifier
                    .width(260.dp)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        // 限制海报最大高度，把充足垂直空间留给下方片名/副标题信息区
                        .height(190.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    LeanbackPosterImage(
                        url = item.poster,
                        contentDescription = item.name,
                        modifier = Modifier.fillMaxSize(),
                        requestWidth = 128.dp,
                    )
                    // 评分角标叠在海报左上角（与右上角「线路数」角标错开）
                    LeanbackPosterRatingBadge(
                        rating = item.rating,
                        modifier = Modifier.align(Alignment.TopStart).padding(5.dp),
                    )
                }
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${item.identityLabel()} · 共 ${lineList.size} 条线路",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.description.isNotBlank()) {
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                    )
                }
            }

            TvLazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                state = listState,
                // 顶部 6dp 给焦点描边留白，底部 24dp 保证最后一行及聚焦缩放不贴底被裁切
                contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 线路同样用稳定 key：新线路只在末尾追加，已有线路的焦点与测速状态不受影响
                itemsIndexed(
                    lineList,
                    key = { _, line -> vodLineKey(line.item) },
                ) { index, line ->
                    LeanbackVodSearchLineItem(
                        index = index,
                        line = line,
                        isTesting = testing,
                        isLoading = loadingLineKey == vodLineKey(line.item),
                        focusRequester = focusRequesterFor(vodLineKey(line.item)),
                        // 首条线路按上显式交焦给测速按钮；任意线路按右键也可直达测速按钮
                        up = if (index == 0) testAllFocusRequester else null,
                        onUpNavigate = if (index == 0) {
                            { requestFocus(testAllFocusRequester) }
                        } else {
                            null
                        },
                        onRightNavigate = { requestFocus(testAllFocusRequester) },
                        // 确认键一次即播放：无直链时先补拉分集，仍无地址则明确提示原因
                        onSelect = { onSelectLine(line) },
                    )
                }
            }
        }
    }
}

/**
 * 线路条目：来源名称 + 播放地址 + 当前测速速率/失败原因
 * 确认键在 ACTION_DOWN 立即播放该线路（不注册长按，保证一次按键即生效）
 */
@Composable
private fun LeanbackVodSearchLineItem(
    modifier: Modifier = Modifier,
    index: Int,
    line: VodLineSpeed,
    isTesting: Boolean,
    isLoading: Boolean = false,
    focusRequester: FocusRequester? = null,
    up: FocusRequester? = null,
    onUpNavigate: (() -> Unit)? = null,
    onRightNavigate: (() -> Unit)? = null,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    val speedText = when {
        // 已点选正在解析该线路：优先展示解析态，直到起播或超时复位
        isLoading -> "正在解析线路…"
        line.speedKb != null -> "${line.speedKb} KB/s"
        // 批量测速进行中：排队中的线路显示为测速中，避免停在「未测速」看不出进度
        line.status == VodLineStatus.UNTESTED && isTesting -> VodLineStatus.TESTING.title
        else -> line.status.title
    }

    val shape = MaterialTheme.shapes.small
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties { up?.let { this.up = it } }
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .onPreviewKeyEvent { event ->
                // KeyDown 即消费并显式交焦，避免原生焦点搜索在 KeyDown 抢先把焦点带走；
                // KeyUp 只消费不再动作，形成 100% 可预测的双向强制路由
                val isUp = event.key == Key.DirectionUp && onUpNavigate != null
                val isRight = event.key == Key.DirectionRight && onRightNavigate != null
                when {
                    !isUp && !isRight -> false
                    event.type == KeyEventType.KeyDown -> {
                        if (isUp) onUpNavigate?.invoke() else onRightNavigate?.invoke()
                        true
                    }

                    event.type == KeyEventType.KeyUp -> true
                    else -> false
                }
            }
            // 唯一视觉高亮源，不再叠加手写描边
            .leanbackFocusHighlight(isFocused, shape)
            .focusable()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .handleLeanbackKeyEvents(onSelect = onSelect),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "线路${index + 1} · ${line.item.apiName.ifBlank { line.item.apiUrl }}" +
                        " · ${line.item.lineIdentityLabel()} · $speedText",
                maxLines = 1,
                color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
            )
            Text(
                text = line.item.playUrl.ifBlank { "该线路暂无直链，暂不支持测速" },
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
                color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
    }
}
