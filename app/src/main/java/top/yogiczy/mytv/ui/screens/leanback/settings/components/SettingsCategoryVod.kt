package top.yogiczy.mytv.ui.screens.leanback.settings.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyListState
import androidx.tv.foundation.lazy.list.items
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import top.yogiczy.mytv.data.entities.VodSource
import top.yogiczy.mytv.data.entities.VodSourceLoadResult
import top.yogiczy.mytv.data.entities.VodSourceType
import top.yogiczy.mytv.data.repositories.vod.VodPanSearchSwitch
import top.yogiczy.mytv.data.repositories.vod.VodRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.screens.leanback.components.LeanbackQrcodeDialog
import top.yogiczy.mytv.ui.screens.leanback.settings.LeanbackSettingsViewModel
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.utils.HttpServer
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.ui.theme.leanbackFocusHighlight
import top.yogiczy.mytv.ui.theme.leanbackFocusedContentColor
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents
import kotlin.math.max

/**
 * 点播源设置分类
 * 提供点播源的添加、删除、切换与加载入口，交互方式与自定义直播源保持一致
 */
@Composable
fun LeanbackSettingsCategoryVod(
    modifier: Modifier = Modifier,
    settingsViewModel: LeanbackSettingsViewModel = viewModel(),
) {
    val coroutineScope = rememberCoroutineScope()

    // 每次进入分类都从 SP 同步一次，扫码端推送的点播源能立即显示
    LaunchedEffect(Unit) {
        settingsViewModel.reloadVodSourceList()
    }

    val vodSourceList = settingsViewModel.vodSourceList
    val currentSource = vodSourceList.firstOrNull { it.url == settingsViewModel.vodSourceUrl }

    var showDialog by remember { mutableStateOf(false) }
    // 点播源识别结果：url -> 说明文本（成功说明格式与接口数，失败说明原因），失败的源同样记录，避免反复重试
    var detectInfoMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var detectingUrls by remember { mutableStateOf<Set<String>>(emptySet()) }

    // 实验性 spider 开关：默认关闭，只有显式开启后才会尝试加载 csp_ 开头的 jar/dex 站点
    var spiderExperimental by remember { mutableStateOf(SP.vodSpiderExperimentalEnable) }
    // 上次识别时使用的开关状态：变化后需要对所有源重新识别，刷新接口数量与跳过说明
    var detectedSpiderExperimental by remember { mutableStateOf(SP.vodSpiderExperimentalEnable) }

    // 网盘站点参与搜索开关：默认关闭，开启后网盘站点才进入搜索接口表（播放仍需网盘 App 授权）
    var panSearchSwitch by remember { mutableStateOf(VodPanSearchSwitch(SP.vodPanSearchEnable)) }
    // 上次识别时使用的网盘开关状态：变化后需要重新识别，让「接口数 / 网盘站点数」立即反映新口径
    var detectedPanSearchEnabled by remember { mutableStateOf(SP.vodPanSearchEnable) }

    // 打开点播源管理弹窗后，自动识别尚未识别过的点播源，
    // 让「单仓/多仓 + 展开的接口数量」或「失败原因」直接显示在源列表里
    LaunchedEffect(showDialog, vodSourceList, spiderExperimental, panSearchSwitch.enabled) {
        if (!showDialog) return@LaunchedEffect

        val spiderFlagChanged = detectedSpiderExperimental != spiderExperimental
        val panFlagChanged = detectedPanSearchEnabled != panSearchSwitch.enabled
        val pendingList = vodSourceList.filter {
            // 「未识别过格式」「还没做过网盘站识别」「两个开关有变化」的源都要识别一次：
            // 网盘标记依赖解析结果，老数据升级后靠 panDetected=false 补做一次，之后不再重复联网
            (it.type == VodSourceType.UNKNOWN || spiderFlagChanged || panFlagChanged || !it.panDetected) &&
                    !detectInfoMap.containsKey(it.url) &&
                    !detectingUrls.contains(it.url)
        }
        if (pendingList.isEmpty()) {
            detectedSpiderExperimental = spiderExperimental
            detectedPanSearchEnabled = panSearchSwitch.enabled
            return@LaunchedEffect
        }

        detectingUrls = detectingUrls + pendingList.map { it.url }
        val repository = VodRepository()

        // 并发识别各源，实际并发数由全局 Semaphore(6) 限制；单源失败只影响自己的说明文字
        val resultList = coroutineScope {
            pendingList.map { source ->
                async { source to detectVodSource(repository, source) }
            }.awaitAll()
        }

        val infoMap = detectInfoMap.toMutableMap()
        var successCount = 0
        resultList.forEach { (source, detection) ->
            val loadResult = detection.loadResult
            if (loadResult == null) {
                infoMap[source.url] = "识别失败：${detection.error ?: "请检查地址与网络"}"
            } else {
                successCount++
                // 说明文案只用中性的「已识别 N 个可用接口，另有 K 个站点类型暂不支持」
                infoMap[source.url] = "${loadResult.type.title} · ${loadResult.detailText()}" +
                        loadResult.panTipText()
                settingsViewModel.updateVodSource(
                    source.copy(
                        type = loadResult.type,
                        name = source.name.ifBlank { loadResult.type.title },
                        // 回写网盘标记：列表直接显示「网盘」，播放链路也能据此拦截
                        panProviderList = loadResult.panProviderList,
                        panDetected = true,
                    )
                )
            }
        }
        detectInfoMap = infoMap
        detectingUrls = detectingUrls - pendingList.map { it.url }.toSet()
        detectedSpiderExperimental = spiderExperimental
        detectedPanSearchEnabled = panSearchSwitch.enabled

        if (successCount > 0) {
            LeanbackToastState.I.showToast("已识别 $successCount 个点播源")
        }
    }

    TvLazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 10.dp),
    ) {
        item {
            LeanbackSettingsCategoryListItem(
                headlineContent = "点播源管理",
                supportingContent = currentSource?.let {
                    if (it.type == VodSourceType.UNKNOWN) it.url else "${it.type.title} · ${it.url}"
                } ?: "未配置点播源，短按进入管理扫码添加",
                trailingContent = if (currentSource == null) "未配置" else "${vodSourceList.size} 个源",
                onSelected = { showDialog = true },
                remoteConfig = true,
            )

            LeanbackSettingsVodSourceDialog(
                showDialogProvider = { showDialog },
                onDismissRequest = { showDialog = false },
                vodSourceListProvider = { settingsViewModel.vodSourceList },
                currentVodSourceProvider = { settingsViewModel.vodSourceUrl },
                detectInfoProvider = { detectInfoMap[it] },
                detectingProvider = { detectingUrls.contains(it) },
                onReload = { settingsViewModel.reloadVodSourceList() },
                onSelected = {
                    showDialog = false
                    if (settingsViewModel.vodSourceUrl != it.url) {
                        settingsViewModel.vodSourceUrl = it.url
                        LeanbackToastState.I.showToast("已切换点播源")
                    }
                },
                onDeleted = {
                    showDialog = false
                    settingsViewModel.removeVodSource(it)
                    LeanbackToastState.I.showToast("已删除点播源")
                },
            )
        }

        item {
            var showSpiderRiskDialog by remember { mutableStateOf(false) }

            // 实验性 spider 开关：默认关闭，开启前必须经过风险确认弹窗
            LeanbackSettingsCategoryListItem(
                headlineContent = "TVBox Spider 兼容（实验性）",
                supportingContent = if (spiderExperimental) {
                    "已开启：会按站点声明的 jar（缺省用配置顶层 spider 包）加载 type=3 的 csp_ 站点，" +
                            "第三方代码在本机执行，风险自担"
                } else {
                    "已关闭：默认不加载任何 jar/dex；开启后才会按站点 jar 尝试加载 csp_ 站点"
                },
                trailingContent = if (spiderExperimental) "已开启" else "已关闭",
                onSelected = { showSpiderRiskDialog = true },
            )

            LeanbackVodSpiderRiskDialog(
                showDialogProvider = { showSpiderRiskDialog },
                enableSpiderProvider = { !spiderExperimental },
                onDismissRequest = { showSpiderRiskDialog = false },
                onConfirm = {
                    spiderExperimental = !spiderExperimental
                    SP.vodSpiderExperimentalEnable = spiderExperimental
                    // 开关变化后清空识别结果，让点播源列表按新能力重新识别
                    detectInfoMap = emptyMap()
                    showSpiderRiskDialog = false
                    LeanbackToastState.I.showToast(
                        if (spiderExperimental) "已开启实验性 Spider 支持，正在重新识别点播源"
                        else "已关闭实验性 Spider 支持"
                    )
                },
            )
        }

        item {
            // 网盘站点参与搜索：默认关闭。网盘站点占搜索名额但分享链接在本应用里必然播不了，
            // 因此默认只在「确实想检索 4K 网盘资源」时由用户手动开启。
            LeanbackSettingsCategoryListItem(
                headlineContent = "网盘站点参与搜索",
                supportingContent = if (panSearchSwitch.enabled) {
                    "已开启：网盘站点会参与搜索，可检索到片名与 4K 网盘资源，但播放仍需对应网盘 App 授权，" +
                            "本应用不支持直接播放；搜索卡片会带「网盘」角标"
                } else {
                    "已关闭：网盘站点默认不参与聚合搜索（接口数会比站点数少）；开启后可检索到片名与 " +
                            "4K 网盘资源，但播放仍需对应网盘 App 授权，本应用不支持直接播放"
                },
                trailingContent = if (panSearchSwitch.enabled) "已开启" else "已关闭",
                onSelected = {
                    val next = panSearchSwitch.toggled()
                    panSearchSwitch = next
                    SP.vodPanSearchEnable = next.enabled
                    // 开关变化后清空识别结果：点播源管理会按新口径重新识别，
                    // 让「已识别 N 个可用接口」与「M 个网盘站点默认不参与搜索」立即一致
                    detectInfoMap = emptyMap()
                    LeanbackToastState.I.showToast(
                        if (next.enabled) {
                            "已开启：网盘站点将参与搜索，播放仍需网盘 App 授权"
                        } else {
                            "已关闭：网盘站点不再参与搜索，可减少无用请求"
                        }
                    )
                },
            )
        }

        item {
            var loading by remember { mutableStateOf(false) }

            LeanbackSettingsCategoryListItem(
                headlineContent = "加载当前点播源",
                supportingContent = if (loading) "正在加载，请稍候..." else "短按检测当前点播源可用性并刷新接口列表",
                trailingContent = when {
                    currentSource == null -> "未配置"
                    currentSource.type == VodSourceType.UNKNOWN -> "待加载"
                    else -> currentSource.type.title
                },
                onSelected = {
                    if (!loading) {
                        if (currentSource == null) {
                            LeanbackToastState.I.showToast("请先添加并切换点播源")
                        } else {
                            loading = true
                            coroutineScope.launch {
                                // 单次加载带超时，失败只做提示，绝不崩溃
                                val result = runCatching {
                                    withTimeout(Constants.VOD_SOURCE_LOAD_TIMEOUT) {
                                        VodRepository().getVodSource(currentSource)
                                    }
                                }
                                loading = false

                                result.onSuccess { loadResult ->
                                    settingsViewModel.updateVodSource(
                                        currentSource.copy(
                                            type = loadResult.type,
                                            name = currentSource.name.ifBlank { loadResult.type.title },
                                            // 与自动识别保持一致：回写网盘标记
                                            panProviderList = loadResult.panProviderList,
                                            panDetected = true,
                                        )
                                    )
                                    // 手动加载同样回写识别说明，与管理弹窗里的展示保持一致
                                    detectInfoMap = detectInfoMap + (
                                            currentSource.url to
                                                    "${loadResult.type.title} · ${loadResult.detailText()}" +
                                                    loadResult.panTipText()
                                            )
                                    LeanbackToastState.I.showToast(
                                        "${loadResult.type.title}：${loadResult.detailText()}" +
                                                loadResult.panTipText()
                                    )
                                }.onFailure {
                                    LeanbackToastState.I.showToast(
                                        "点播源加载失败：${it.message ?: "请检查地址与网络"}"
                                    )
                                }
                            }
                        }
                    }
                },
            )
        }

        item {
            LeanbackSettingsCategoryListItem(
                headlineContent = "清除缓存",
                supportingContent = "短按清除全部点播源缓存文件",
                onSelected = {
                    coroutineScope.launch {
                        withContext(Dispatchers.IO) {
                            val repository = VodRepository()
                            settingsViewModel.vodSourceList.forEach { repository.clearCache(it) }
                        }
                        LeanbackToastState.I.showToast("清除点播源缓存成功")
                    }
                },
            )
        }

        item {
            var showHealthDialog by remember { mutableStateOf(false) }

            // 源健康度：只读诊断面板，复用本地已积累的直播线路健康分 + 点播接口命中率，
            // 把「为什么搜不到 / 为什么老切源」变成一眼可见的信息
            LeanbackSettingsCategoryListItem(
                headlineContent = "源健康度",
                supportingContent = "查看直播线路健康分与点播接口命中率，诊断「搜不到 / 老切源」",
                trailingContent = "查看",
                onSelected = { showHealthDialog = true },
            )

            LeanbackSettingsSourceHealthDialog(
                showDialogProvider = { showHealthDialog },
                onDismissRequest = { showHealthDialog = false },
            )
        }
    }
}

/**
 * 点播源管理弹窗：短按切换当前源，长按删除，最后一项扫码添加
 */
@Composable
private fun LeanbackSettingsVodSourceDialog(
    modifier: Modifier = Modifier,
    showDialogProvider: () -> Boolean = { false },
    onDismissRequest: () -> Unit = {},
    vodSourceListProvider: () -> List<VodSource> = { emptyList() },
    currentVodSourceProvider: () -> String = { "" },
    detectInfoProvider: (String) -> String? = { null },
    detectingProvider: (String) -> Boolean = { false },
    onReload: () -> Unit = {},
    onSelected: (VodSource) -> Unit = {},
    onDeleted: (VodSource) -> Unit = {},
) {
    if (!showDialogProvider()) return

    val vodSourceList = vodSourceListProvider()
    val currentVodSource = currentVodSourceProvider()

    // 初始焦点：优先当前点播源，其次第一个点播源，都没有时落在「添加」项上
    val focusTargetUrl = vodSourceList.firstOrNull { it.url == currentVodSource }?.url
        ?: vodSourceList.firstOrNull()?.url.orEmpty()

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        confirmButton = { Text(text = "短按切换；长按删除") },
        title = { Text("点播源管理") },
        text = {
            var hasFocused by remember { mutableStateOf(false) }
            var showAddDialog by remember { mutableStateOf(false) }

            TvLazyColumn(
                state = TvLazyListState(
                    max(0, vodSourceList.indexOfFirst { it.url == currentVodSource } - 2),
                ),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(vodSourceList) { source ->
                    val focusRequester = remember { FocusRequester() }
                    var isFocused by remember { mutableStateOf(false) }
                    val isCurrent = source.url == currentVodSource

                    LaunchedEffect(Unit) {
                        if (!hasFocused && source.url == focusTargetUrl) {
                            hasFocused = true
                            focusRequester.requestFocus()
                        }
                    }

                    androidx.tv.material3.ListItem(
                        modifier = Modifier
                            .focusRequester(focusRequester)
                            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
                            .handleLeanbackKeyEvents(
                                onSelect = {
                                    if (isFocused) onSelected(source)
                                    else focusRequester.requestFocus()
                                },
                                onLongSelect = {
                                    if (isFocused) onDeleted(source)
                                    else focusRequester.requestFocus()
                                },
                            ),
                        selected = isCurrent,
                        onClick = { },
                        headlineContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // 「网盘」标记：这类站点播放需在网盘 App 内登录授权，本应用暂不支持
                                if (source.hasPanSite) {
                                    LeanbackVodPanBadge(text = "网盘")
                                }
                                androidx.tv.material3.Text(
                                    text = if (source.type == VodSourceType.UNKNOWN) source.url
                                    else "${source.type.title} · ${source.url}",
                                    modifier = Modifier.weight(1f),
                                    maxLines = if (isFocused) Int.MAX_VALUE else 2,
                                )
                            }
                        },
                        supportingContent = {
                            // 识别中/识别结果/失败原因，让「单仓还是多仓、展开多少接口」一眼可见
                            val info = when {
                                detectingProvider(source.url) -> "识别中…"
                                else -> detectInfoProvider(source.url)
                            }
                            if (info != null) {
                                androidx.tv.material3.Text(info, maxLines = if (isFocused) 4 else 2)
                            }
                            if (source.hasPanSite) {
                                androidx.tv.material3.Text(
                                    text = "网盘站点：" + source.panProviderList.joinToString("、") +
                                            if (SP.vodPanSearchEnable) {
                                                "（已参与搜索；分享链接需网盘 App 授权，直链可直接播放）"
                                            } else {
                                                "（默认不参与搜索，可在设置中开启；分享链接需网盘 App 授权）"
                                            },
                                    maxLines = if (isFocused) 2 else 1,
                                )
                            }
                        },
                        trailingContent = {
                            if (isCurrent) {
                                androidx.tv.material3.Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "checked",
                                )
                            }
                        },
                    )
                }

                item {
                    val focusRequester = remember { FocusRequester() }
                    var isFocused by remember { mutableStateOf(false) }

                    LaunchedEffect(Unit) {
                        if (!hasFocused && focusTargetUrl.isEmpty()) {
                            hasFocused = true
                            focusRequester.requestFocus()
                        }
                    }

                    androidx.tv.material3.ListItem(
                        modifier = Modifier
                            .focusRequester(focusRequester)
                            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
                            .handleLeanbackKeyEvents(
                                onSelect = {
                                    if (isFocused) showAddDialog = true
                                    else focusRequester.requestFocus()
                                },
                            ),
                        selected = false,
                        onClick = { },
                        headlineContent = {
                            androidx.tv.material3.Text("添加点播源（扫码）")
                        },
                        supportingContent = {
                            androidx.tv.material3.Text(
                                "支持苹果CMS JSON/XML 接口、TVBox 单仓/多仓配置（type=3 spider 需开启实验性支持）、m3u 列表，推送后自动识别"
                            )
                        },
                    )

                    LeanbackQrcodeDialog(
                        text = HttpServer.serverUrl,
                        description = "扫码前往设置页面，粘贴点播源地址后点「推送链接」",
                        showDialogProvider = { showAddDialog },
                        onDismissRequest = {
                            showAddDialog = false
                            onReload()
                        },
                    )
                }

                item {
                    val focusRequester = remember { FocusRequester() }
                    var isFocused by remember { mutableStateOf(false) }
                    var showBatchDialog by remember { mutableStateOf(false) }

                    // 批量添加：多行地址或 TXT 清单，逐条识别后分别入库
                    androidx.tv.material3.ListItem(
                        modifier = Modifier
                            .focusRequester(focusRequester)
                            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
                            .handleLeanbackKeyEvents(
                                onSelect = {
                                    if (isFocused) showBatchDialog = true
                                    else focusRequester.requestFocus()
                                },
                            ),
                        selected = false,
                        onClick = { },
                        headlineContent = {
                            androidx.tv.material3.Text("批量添加源（多行 / TXT）")
                        },
                        supportingContent = {
                            androidx.tv.material3.Text(
                                "一次粘贴多行地址，或给出 TXT 清单地址（每行一条），逐条识别直播/点播格式后分别入库"
                            )
                        },
                    )

                    LeanbackSettingsBatchSourceDialog(
                        showDialogProvider = { showBatchDialog },
                        onDismissRequest = {
                            showBatchDialog = false
                            onReload()
                        },
                        onImported = { onReload() },
                    )
                }
            }
        },
    )
}

/**
 * 实验性 Spider 开关的风险确认弹窗
 * 开启前把「第三方代码在本机执行」的风险说清楚，默认焦点落在「取消」上，避免误触
 */
@Composable
private fun LeanbackVodSpiderRiskDialog(
    modifier: Modifier = Modifier,
    showDialogProvider: () -> Boolean = { false },
    enableSpiderProvider: () -> Boolean = { true },
    onDismissRequest: () -> Unit = {},
    onConfirm: () -> Unit = {},
) {
    if (!showDialogProvider()) return

    val enableSpider = enableSpiderProvider()
    val cancelFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { cancelFocusRequester.requestFocus() }
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        confirmButton = { Text("遥控器左右移动，短按确认") },
        title = {
            Text(if (enableSpider) "开启 TVBox Spider 兼容（实验性）" else "关闭 TVBox Spider 兼容")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("· 仅对 TVBox 配置中 type=3 且 api 以 csp_ 开头的站点生效；")
                Text("· spider 是第三方 jar/dex，会在本应用进程内直接执行，存在崩溃、卡顿、数据外发风险，无法完全隔离；")
                Text("· 依赖未内置 TVBox 运行库（Gson、jsoup、com.github.catvod.utils 等）或需要代理/播放解析器的包会加载失败，只会把该站点标记为不可用，不影响其它点播源；")
                Text("· 默认关闭，建议仅对来源可信的配置开启。")

                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    LeanbackVodSpiderRiskButton(
                        text = "取消",
                        focusRequester = cancelFocusRequester,
                        onSelect = onDismissRequest,
                    )
                    LeanbackVodSpiderRiskButton(
                        text = if (enableSpider) "确认开启（风险自担）" else "确认关闭",
                        onSelect = onConfirm,
                    )
                }
            }
        },
    )
}

/**
 * 风险弹窗按钮：可聚焦，获得焦点时描边高亮，短按确认
 */
@Composable
private fun LeanbackVodSpiderRiskButton(
    modifier: Modifier = Modifier,
    text: String,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onSelect: () -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .leanbackFocusHighlight(isFocused, MaterialTheme.shapes.small)
            .focusable()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .handleLeanbackKeyEvents(
                onSelect = {
                    if (isFocused) onSelect() else focusRequester.requestFocus()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            maxLines = 1,
            color = leanbackFocusedContentColor(isFocused, MaterialTheme.colorScheme.onSurface),
        )
    }
}

/**
 * 「网盘」标记（点播源管理列表用）
 * 只是一个信息标签、不参与焦点链：站点是网盘站时贴在源名称前面，
 * 让用户一眼看出「这类源点了播不出来是因为网盘授权，不是源坏了」
 */
@Composable
private fun LeanbackVodPanBadge(
    modifier: Modifier = Modifier,
    text: String = "网盘",
) {
    androidx.tv.material3.Text(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 8.dp, vertical = 2.dp),
        text = text,
        color = MaterialTheme.colorScheme.onPrimary,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
    )
}

/**
 * 识别说明的兜底文案：解析器没给出说明时退回接口数量
 */
private fun VodSourceLoadResult.detailText(): String =
    detail.ifBlank { "已识别 ${apiList.size} 个可用接口" }

/**
 * 网盘站点的补充说明：只补「哪几家网盘 + 播放前提」，
 * 「N 个网盘站点默认不参与搜索（可在设置中开启）」由解析器写进识别说明里，避免同一句话重复两遍
 */
private fun VodSourceLoadResult.panTipText(): String {
    if (panSiteCount <= 0) return ""
    val providers = panProviderList.joinToString("、").ifBlank { "未知网盘" }
    return " · 网盘站点：$providers（分享链接需网盘 App 授权，http 直链可直接播放）"
}

/**
 * 单个点播源的识别结果：成功时给出加载结果，失败时给出可读原因
 */
private data class VodDetectionResult(
    val loadResult: VodSourceLoadResult? = null,
    val error: String? = null,
)

/**
 * 识别单个点播源
 * 全链路 runCatching 兜底：超时、格式不支持、网络异常都转成可读的失败原因，绝不抛出异常导致闪退
 */
private suspend fun detectVodSource(
    repository: VodRepository,
    source: VodSource,
): VodDetectionResult = runCatching {
    withTimeoutOrNull(Constants.VOD_SOURCE_LOAD_TIMEOUT) { repository.getVodSource(source) }
}.fold(
    onSuccess = { loadResult ->
        if (loadResult == null) {
            VodDetectionResult(
                error = "请求超时（${Constants.VOD_SOURCE_LOAD_TIMEOUT / 1000} 秒），请检查网络或地址"
            )
        } else {
            VodDetectionResult(loadResult = loadResult)
        }
    },
    onFailure = { ex ->
        // 页面退出导致的协程取消需要原样抛出，不能当成识别失败
        if (ex is CancellationException) throw ex
        VodDetectionResult(error = ex.message ?: "请检查地址与网络")
    },
)
