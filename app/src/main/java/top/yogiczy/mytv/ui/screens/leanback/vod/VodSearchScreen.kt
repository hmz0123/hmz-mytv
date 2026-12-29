package top.yogiczy.mytv.ui.screens.leanback.vod

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.items
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.material3.ButtonDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.repositories.vod.VodLineSpeed
import top.yogiczy.mytv.data.repositories.vod.VodLineStatus
import top.yogiczy.mytv.data.repositories.vod.VodMerger
import top.yogiczy.mytv.data.repositories.vod.VodRepository
import top.yogiczy.mytv.data.repositories.vod.VodSearchTitleIndex
import top.yogiczy.mytv.data.repositories.vod.VodSourceRepository
import top.yogiczy.mytv.data.repositories.vod.VodSpeedTester
import top.yogiczy.mytv.ui.rememberLeanbackChildPadding
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents

/** 遥控器软键盘按键：字母 + 数字，每行 9 个，上下左右即可移动焦点 */
private val VOD_SEARCH_KEY_LIST = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toList()

/** 线路去重 key：与 VodMerger 归并阶段的去重口径保持一致 */
private fun vodLineKey(item: VodItem): String =
    "${item.apiUrl}|${item.apiName}|${item.vodId}|${item.playUrl}"

/**
 * 增量合并线路列表（边搜边出时使用）
 * 已展示的线路原样保留（含测速结果与顺序），新到的线路追加在末尾：
 * 这样增量刷新不会让右侧列表重排，遥控器焦点也不会跳位。
 */
private fun mergeLineSpeedList(
    current: List<VodLineSpeed>,
    newLines: List<VodItem>,
): List<VodLineSpeed> {
    if (current.isEmpty()) return newLines.map { VodLineSpeed(item = it) }

    val newKeySet = newLines.map { vodLineKey(it) }.toSet()
    val kept = current.filter { vodLineKey(it.item) in newKeySet }
    val keptKeySet = kept.map { vodLineKey(it.item) }.toSet()
    val added = newLines.filterNot { vodLineKey(it) in keptKeySet }.map { VodLineSpeed(item = it) }

    // 没有变化时返回原列表，避免无谓的重建与由此带来的焦点抖动
    return if (kept.size == current.size && added.isEmpty()) current else kept + added
}

/**
 * 是否处于「拼音首字母」输入状态：只含软键盘能敲出的字母/数字
 * 中文片名（详情页带入或输入法输入）属于直接搜索，此时不再提示内置高频片名，
 * 避免那批固定片名被误认成本次搜索的结果
 */
private fun String.isPinyinInput(): Boolean =
    isNotBlank() && all { it.isDigit() || it in 'a'..'z' || it in 'A'..'Z' }

/**
 * 点播聚合搜索界面
 * 输入关键词后并发搜索全部点播源，结果经归并后每部影片只显示一张卡片，
 * 选中卡片可查看该影片聚合到的全部线路，并按测速速率降序重排线路。
 *
 * 从详情页带片名进入时：只用该片名搜索，并【按片名过滤】归并结果，
 * 避免采集站在关键词无命中时返回的默认片单被当成这部电影的结果。
 *
 * @param initialKeyword 进入界面时预填的关键词（从豆瓣详情页跳转时带上片名），非空时进入即自动搜索
 * @param extraTitles 本地已知的中文片名（豆瓣海报墙/收藏/历史），参与拼音首字母候选，方便遥控器输入
 * @param onPlayVod 线路播放回调（为空表示当前界面没有播放器，只给出提示）
 */
@Composable
fun LeanbackVodSearchScreen(
    modifier: Modifier = Modifier,
    initialKeyword: String = "",
    extraTitles: List<String> = emptyList(),
    onPlayVod: ((VodPlaybackRequest) -> Unit)? = null,
) {
    val childPadding = rememberLeanbackChildPadding()
    val coroutineScope = rememberCoroutineScope()
    val vodRepository = remember { VodRepository() }

    var keyword by remember { mutableStateOf(initialKeyword) }
    var searching by remember { mutableStateOf(false) }
    var resultList by remember { mutableStateOf<List<VodAggregatedItem>>(emptyList()) }
    var selectedItem by remember { mutableStateOf<VodAggregatedItem?>(null) }
    var lineList by remember { mutableStateOf<List<VodLineSpeed>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }
    var playingLine by remember { mutableStateOf(false) }

    // 当前搜索任务与它的关键词：同一关键词重复触发时直接忽略（防抖），换关键词时取消上一次
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchingKeyword by remember { mutableStateOf("") }
    // 首个结果到达时只自动聚焦一次，后续增量刷新不再抢焦点
    var hasAutoFocusedResult by remember { mutableStateOf(false) }

    // 初始焦点明确落在软键盘第一个按键上，避免出现「按了没反应、看不见光标」
    val firstKeyFocusRequester = remember { FocusRequester() }
    // 中文输入框：按「中文输入」或方向键上移到这里即可调起系统输入法
    val searchInputFocusRequester = remember { FocusRequester() }
    // 搜索结果 / 线路列表的焦点锚点：搜索完成、进入线路时各用一次
    val firstResultFocusRequester = remember { FocusRequester() }
    val firstLineFocusRequester = remember { FocusRequester() }
    var focusResultList by remember { mutableStateOf(false) }
    var focusLineList by remember { mutableStateOf(false) }

    // 拼音首字母候选：内置高频影视词库 + 本地已知中文片名（豆瓣海报墙/收藏/历史）
    // 只在「用软键盘敲字母」时才显示：关键词为空或已是中文片名（例如从详情页带片名进来）时
    // 不再显示内置的那批固定片名，避免被误认成本次搜索的结果
    val pinyinCandidates = remember(keyword, extraTitles) {
        if (!keyword.isPinyinInput()) {
            emptyList()
        } else {
            runCatching { VodSearchTitleIndex.suggest(keyword, extraTitles) }
                .getOrDefault(emptyList())
        }
    }

    LaunchedEffect(Unit) {
        runCatching { firstKeyFocusRequester.requestFocus() }
    }

    // 列表是懒加载的，节点要等布局后才存在：重试若干帧再交焦点，避免「请求早于节点挂载」而失效
    LaunchedEffect(focusResultList, resultList.size) {
        if (!focusResultList) return@LaunchedEffect
        for (i in 0 until 6) {
            if (runCatching { firstResultFocusRequester.requestFocus() }.isSuccess) break
            delay(40)
        }
        focusResultList = false
    }

    LaunchedEffect(focusLineList, lineList.size) {
        if (!focusLineList) return@LaunchedEffect
        for (i in 0 until 6) {
            if (runCatching { firstLineFocusRequester.requestFocus() }.isSuccess) break
            delay(40)
        }
        focusLineList = false
    }

    /** 选中一张影片卡片：展示该卡片聚合到的全部线路（未测速状态） */
    fun selectItem(item: VodAggregatedItem, focusLines: Boolean = false) {
        selectedItem = item
        lineList = item.lines.map { VodLineSpeed(item = it) }
        if (focusLines) focusLineList = true
    }

    /**
     * 触发一次聚合搜索（流式，边搜边出）：任一接口返回就先渲染可操作的结果，
     * 后续接口到达后再按「清洗后片名 + 年份」增量合并线路，全程后台线程，失败只提示不崩溃
     * @param keywordOverride 显式指定的关键词（自动搜索时直接用传入片名，不依赖尚未生效的状态）
     */
    fun search(keywordOverride: String? = null) {
        val searchKeyword = (keywordOverride ?: keyword).trim()
        if (searchKeyword.isEmpty()) {
            LeanbackToastState.I.showToast("请先输入搜索关键词")
            return
        }
        // 防抖：同一关键词正在搜索时直接忽略，不重复发请求；换关键词则取消上一次重新开始
        if (searching && searchKeyword == searchingKeyword) return

        searchJob?.cancel()
        searching = true
        searchingKeyword = searchKeyword
        resultList = emptyList()
        selectedItem = null
        lineList = emptyList()
        hasAutoFocusedResult = false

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
                vodRepository.searchVodListAggregatedFlow(searchKeyword).collect { partial ->
                    rawCount = partial.size

                    // 中文片名（海报墙/详情页带进来的）必须严格按片名过滤：
                    // 采集站在关键词无命中时常常返回「站内最新」的默认片单，不过滤就会出现
                    // 每次搜索都一模一样、且与目标影片无关的固定内容。
                    // 拼音/字母输入无法与中文片名比对，只做相关度排序，保留源返回结果。
                    val matched = if (searchKeyword.any { it.code > 127 }) {
                        partial.filter { VodMerger.isTitleMatch(it.name, searchKeyword) }
                    } else {
                        partial
                    }
                    resultList = VodMerger.sortByRelevance(matched, searchKeyword)

                    // 增量刷新不能打断用户：选中项按「清洗片名 + 年份」保留，
                    // 右侧线路只追加新到的、不重排已有线路，保证焦点与测速结果都不丢
                    val selectedKey = selectedItem?.let { VodMerger.buildKey(it.name, it.year) }
                    val refreshedSelected = selectedKey?.let { key ->
                        resultList.firstOrNull { VodMerger.buildKey(it.name, it.year) == key }
                    }
                    if (refreshedSelected != null) {
                        selectedItem = refreshedSelected
                        lineList = mergeLineSpeedList(lineList, refreshedSelected.lines)
                    } else if (selectedItem == null) {
                        // 还没有选中任何卡片：先选中第一张，右侧线路立即可操作
                        resultList.firstOrNull()?.let { selectItem(it) }
                    }

                    // 首个结果到达时才把焦点交给结果列表，只做一次；后续增量不再抢焦点
                    if (!hasAutoFocusedResult && resultList.isNotEmpty()) {
                        hasAutoFocusedResult = true
                        focusResultList = true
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
                    }

                    // spider 加载失败、XML 规则站点不支持等只做提示，不影响本次其它点播源的归并结果
                    val tip = vodRepository.consumeUnavailableTip()
                    val resultText = when {
                        resultList.isNotEmpty() -> "搜索完成：${resultList.size} 部影片"
                        rawCount > 0 -> "已过滤 $rawCount 条与《$searchKeyword》无关的结果"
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
        val itemKey = VodMerger.buildKey(item.name, item.year)
        fun isStillSelected(): Boolean =
            selectedItem?.let { VodMerger.buildKey(it.name, it.year) } == itemKey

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
                lineList = sorted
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
    fun playLine(line: VodLineSpeed) {
        val playVod = onPlayVod
        if (playVod == null) {
            LeanbackToastState.I.showToast("当前界面不支持直接播放，请进入详情页")
            return
        }
        if (playingLine) return

        val item = line.item
        playingLine = true
        coroutineScope.launch {
            // 拉齐该片全部线路（含分集），命中缓存时无网络请求；单条线路失败静默跳过
            val allLines = runCatching { vodRepository.getVodPlayLines(item.name) }.getOrNull().orEmpty()

            // 当前这条线路：优先用直链，否则在拉到的线路里按来源名匹配出对应分集
            val matchedLine = allLines.firstOrNull { playLine ->
                playLine.name.contains(item.apiName, ignoreCase = true) ||
                        playLine.name.contains(item.apiUrl, ignoreCase = true)
            }
            val episodes = matchedLine?.episodes.orEmpty()
            val playUrl = item.playUrl.ifBlank { episodes.firstOrNull { it.url.isNotBlank() }?.url.orEmpty() }

            playingLine = false
            if (playUrl.isBlank()) {
                LeanbackToastState.I.showToast(
                    "「${item.name}」${item.apiName.ifBlank { "该线路" }}暂无可用剧集/直链"
                )
                return@launch
            }

            playVod(
                VodPlaybackRequest(
                    // 断点续播按「清洗片名 + 年份」归并，不跟随播放地址变化
                    vodKey = VodPosterItem(name = item.name, year = item.year).uniqueKey,
                    title = item.name,
                    lineName = matchedLine?.name ?: item.apiName,
                    playUrl = playUrl,
                    episodes = episodes,
                    episodeIndex = 0,
                    // 带上全部线路：播放失败时自动换下一条（尝试过的线路会被移除）
                    lines = allLines,
                    // 网盘线路：带上识别结果，播放链路会在起播前拦下并给出授权说明
                    pan = matchedLine?.pan ?: item.pan,
                )
            )
        }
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(text = "点播聚合搜索", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = if (searching) "正在并发搜索（已到 ${resultList.size} 部，先到的可直接操作）…"
                    else "关键词：${keyword.ifBlank { "（可调起输入法输入中文，或敲字母匹配拼音首字母）" }}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 中文输入：走系统输入法（电视自带拼音键盘），解决软键盘只有 A-Z/0-9 打不出中文片名的问题
            LeanbackVodSearchInputRow(
                keyword = keyword,
                focusRequester = searchInputFocusRequester,
                onKeywordChange = { keyword = it },
                onSearch = { search() },
            )

            if (pinyinCandidates.isNotEmpty()) {
                LeanbackVodSearchCandidateRow(
                    title = if (keyword.isBlank()) "高频片名" else "拼音候选",
                    candidates = pinyinCandidates,
                    // 选中候选即把中文片名填入并立即搜索：一次确认即生效，不用再按「搜索」
                    onSelect = { title ->
                        keyword = title
                        search(title)
                    },
                )
            }

            LeanbackVodSearchKeyboard(
                firstKeyFocusRequester = firstKeyFocusRequester,
                onInput = { keyword += it },
                onDelete = { keyword = keyword.dropLast(1) },
                onClear = { keyword = "" },
                onRequestIme = { runCatching { searchInputFocusRequester.requestFocus() } },
                onSearch = { search() },
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "搜索结果（${resultList.size} 部）",
                        style = MaterialTheme.typography.titleSmall,
                    )

                    if (resultList.isEmpty()) {
                        Text(
                            text = when {
                                searching -> "搜索中…任一接口返回即先展示，可稍候或直接选片"
                                keyword.isNotBlank() ->
                                    "未搜到与《${keyword.trim()}》匹配的片名（无关结果已过滤），可改关键词再搜"

                                else -> "暂无结果，输入关键词后按「搜索」"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    TvLazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // 用「清洗片名 + 年份」作为稳定 key：增量插入新结果时焦点仍留在原来那张卡片上
                        itemsIndexed(
                            resultList,
                            key = { _, item -> VodMerger.buildKey(item.name, item.year) },
                        ) { index, item ->
                            LeanbackVodSearchResultItem(
                                item = item,
                                isSelected = item == selectedItem,
                                focusRequester = if (index == 0) firstResultFocusRequester else null,
                                onSelect = {
                                    // 确认键一次即进入下一步：有线路直接进线路列表，无线路明确提示
                                    if (item.lineCount == 0) {
                                        LeanbackToastState.I.showToast("《${item.name}》暂无可用线路")
                                    } else {
                                        selectItem(item, focusLines = true)
                                    }
                                },
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "线路列表（${lineList.size} 条，按速率降序）",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        LeanbackVodSearchActionButton(
                            text = if (testing) "测速中…" else "全部测速并排序",
                            onSelect = { testAllLines() },
                        )
                    }

                    if (selectedItem == null) {
                        Text(
                            text = "选择左侧影片后显示聚合线路",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    TvLazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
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
                                focusRequester = if (index == 0) firstLineFocusRequester else null,
                                // 确认键一次即播放：无直链时先补拉分集，仍无地址则明确提示原因
                                onSelect = { playLine(line) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 遥控器软键盘：字母数字 + 退格/清空/搜索
 * 全部按键可聚焦，焦点由 tv-material 按钮自带的高亮与缩放动画反馈
 */
@Composable
private fun LeanbackVodSearchKeyboard(
    firstKeyFocusRequester: FocusRequester,
    onInput: (String) -> Unit = {},
    onDelete: () -> Unit = {},
    onClear: () -> Unit = {},
    onRequestIme: () -> Unit = {},
    onSearch: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        VOD_SEARCH_KEY_LIST.chunked(9).forEachIndexed { rowIndex, rowKeys ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowKeys.forEachIndexed { keyIndex, key ->
                    LeanbackVodSearchKeyButton(
                        modifier = Modifier.weight(1f),
                        text = key.toString(),
                        focusRequester = if (rowIndex == 0 && keyIndex == 0) {
                            firstKeyFocusRequester
                        } else {
                            remember { FocusRequester() }
                        },
                        onSelect = { onInput(key.toString()) },
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LeanbackVodSearchKeyButton(
                modifier = Modifier.weight(1f),
                text = "退格",
                onSelect = onDelete,
            )
            LeanbackVodSearchKeyButton(
                modifier = Modifier.weight(1f),
                text = "清空",
                onSelect = onClear,
            )
            // 焦点移到输入框即调起系统输入法，用电视自带拼音键盘输入中文片名
            LeanbackVodSearchKeyButton(
                modifier = Modifier.weight(1.4f),
                text = "中文输入",
                onSelect = onRequestIme,
            )
            LeanbackVodSearchKeyButton(
                modifier = Modifier.weight(1.4f),
                text = "搜索",
                onSelect = onSearch,
            )
        }
    }
}

/**
 * 搜索输入框：焦点进入即调起系统输入法
 * 输入法上的「搜索」动作与遥控器软键盘的「搜索」按钮等价，一次确认即开始搜索
 */
@Composable
private fun LeanbackVodSearchInputRow(
    keyword: String,
    focusRequester: FocusRequester,
    onKeywordChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val view = LocalView.current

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
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                isFocused = state.isFocused
                // 焦点落到输入框就主动拉起系统输入法，避免「聚在框里但敲不出字」的死角
                if (state.isFocused) runCatching {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                            as? InputMethodManager
                    imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
                }
            }
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
                shape = MaterialTheme.shapes.small,
            )
            .padding(horizontal = 16.dp),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (keyword.isEmpty()) {
                    Text(
                        text = "按「确定」调起系统输入法，用拼音输入中文片名",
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
 * 拼音首字母候选行：选中即填入中文片名并搜索
 * 候选项与软键盘按键同一套焦点规范（可聚焦 + 描边高亮 + 按下即触发）
 */
@Composable
private fun LeanbackVodSearchCandidateRow(
    title: String,
    candidates: List<String>,
    onSelect: (String) -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "$title：",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )

        TvLazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(candidates) { candidate ->
                LeanbackVodSearchCandidateChip(
                    text = candidate,
                    onSelect = { onSelect(candidate) },
                )
            }
        }
    }
}

@Composable
private fun LeanbackVodSearchCandidateChip(
    text: String,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    androidx.tv.material3.Button(
        onClick = { },
        shape = ButtonDefaults.shape(shape = MaterialTheme.shapes.small),
        modifier = Modifier
            .height(40.dp)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .then(
                if (isFocused) {
                    Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        shape = MaterialTheme.shapes.small,
                    )
                } else {
                    Modifier
                }
            )
            .handleLeanbackKeyEvents(onSelect = onSelect),
    ) {
        androidx.tv.material3.Text(text = text, maxLines = 1)
    }
}

@Composable
private fun RowScope.LeanbackVodSearchKeyButton(
    modifier: Modifier = Modifier,
    text: String,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    androidx.tv.material3.Button(
        onClick = { },
        shape = ButtonDefaults.shape(shape = MaterialTheme.shapes.small),
        modifier = modifier
            .height(40.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .handleLeanbackKeyEvents(
                onSelect = {
                    if (isFocused) onSelect() else focusRequester.requestFocus()
                },
            ),
    ) {
        androidx.tv.material3.Text(text = text, maxLines = 1)
    }
}

@Composable
private fun LeanbackVodSearchActionButton(
    modifier: Modifier = Modifier,
    text: String,
    onSelect: () -> Unit = {},
) {
    androidx.tv.material3.Button(
        onClick = { },
        shape = ButtonDefaults.shape(shape = MaterialTheme.shapes.small),
        modifier = modifier
            .height(36.dp)
            .handleLeanbackKeyEvents(onSelect = onSelect),
    ) {
        androidx.tv.material3.Text(text = text, maxLines = 1)
    }
}

/**
 * 归并后的影片卡片：片名 + 年份 + 线路数量
 * 卡片里含网盘站线路时加「网盘」角标：只是在信息上提示「这条来源的播放可能需要网盘授权」，
 * 不改变交互——确认键照常进入线路列表，起播时由播放链路按「线路级判定」决定是否弹说明面板。
 */
@Composable
private fun LeanbackVodSearchResultItem(
    modifier: Modifier = Modifier,
    item: VodAggregatedItem,
    isSelected: Boolean,
    focusRequester: FocusRequester? = null,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    androidx.tv.material3.ListItem(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .then(
                if (isFocused) {
                    Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.small,
                    )
                } else {
                    Modifier
                }
            )
            .handleLeanbackKeyEvents(onSelect = onSelect),
        selected = isSelected,
        onClick = { },
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (item.lines.any { it.pan.isPanSite }) {
                    LeanbackVodPanTag()
                }
                androidx.tv.material3.Text(
                    text = item.name,
                    maxLines = if (isFocused) Int.MAX_VALUE else 1,
                )
            }
        },
        supportingContent = {
            androidx.tv.material3.Text(
                text = "${item.year.ifBlank { "年份未知" }} · ${item.lineCount} 条线路" +
                        if (item.remarks.isBlank()) "" else " · ${item.remarks}",
                maxLines = 1,
            )
        },
    )
}

/**
 * 「网盘」角标（搜索结果卡片用）
 * 纯信息标签，不可聚焦、不参与焦点链：只是让用户一眼看出这张卡片里有网盘站来源
 */
@Composable
private fun LeanbackVodPanTag(modifier: Modifier = Modifier) {
    androidx.tv.material3.Text(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 8.dp, vertical = 2.dp),
        text = "网盘",
        color = MaterialTheme.colorScheme.onPrimary,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
    )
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
    focusRequester: FocusRequester? = null,
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    val speedText = when {
        line.speedKb != null -> "${line.speedKb} KB/s"
        // 批量测速进行中：排队中的线路显示为测速中，避免停在「未测速」看不出进度
        line.status == VodLineStatus.UNTESTED && isTesting -> VodLineStatus.TESTING.title
        else -> line.status.title
    }

    androidx.tv.material3.ListItem(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .then(
                if (isFocused) {
                    Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.small,
                    )
                } else {
                    Modifier
                }
            )
            .handleLeanbackKeyEvents(onSelect = onSelect),
        selected = false,
        onClick = { },
        headlineContent = {
            androidx.tv.material3.Text(
                text = "线路${index + 1} · ${line.item.apiName.ifBlank { line.item.apiUrl }}" +
                        " · $speedText",
                maxLines = 1,
            )
        },
        supportingContent = {
            androidx.tv.material3.Text(
                text = line.item.playUrl.ifBlank { "该线路暂无直链，暂不支持测速" },
                maxLines = 1,
            )
        },
    )
}
