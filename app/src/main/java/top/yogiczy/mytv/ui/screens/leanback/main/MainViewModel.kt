package top.yogiczy.mytv.ui.screens.leanback.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import top.yogiczy.mytv.data.entities.EpgList
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList
import top.yogiczy.mytv.data.repositories.epg.EpgRepository
import top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository
import top.yogiczy.mytv.data.repositories.iptv.IptvRepository
import top.yogiczy.mytv.data.repositories.iptv.IptvSourcePatrol
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger

class LeanbackMainViewModel : ViewModel() {
    private val log = Logger.create(javaClass.simpleName)
    private val iptvRepository = IptvRepository()
    private val epgRepository = EpgRepository()

    /** 界面状态：启动即处于 Ready（空列表也能正常显示界面、打开选台与设置） */
    private val _uiState = MutableStateFlow<LeanbackMainUiState>(LeanbackMainUiState())
    val uiState: StateFlow<LeanbackMainUiState> = _uiState.asStateFlow()

    private var iptvLoadJob: Job? = null
    private var epgLoadJob: Job? = null

    /** 外网直播源最近一次全部候选失败时间：30 秒冷却，避免面板开关反复触发弱网请求 */
    private var lastIptvLoadFailAt = 0L

    /** 最近一次「后台强制刷新」时间：60 秒最小间隔，避免频繁换台时反复拉取订阅源 */
    private var lastIptvForceRefreshAt = 0L

    /** 最近一次单源加载的失败是否属于「内容类失败」（源地址本身不可用） */
    private var lastLoadFailureIsContent = false

    /** 最初主源本次失败是否属于「内容类失败」：只有内容类失败才允许把它移出历史清单 */
    private var initialSourceContentFailure = false

    init {
        // 启动阶段绝不发起网络请求：仅尝试解析本地缓存（纯文件读取，毫秒级），
        // 无缓存/解析失败则改用内置兜底直播源，界面立刻可用
        viewModelScope.launch {
            val cachedGroupList = runCatching {
                iptvRepository.getIptvGroupListFromCache(
                    sourceUrl = SP.iptvSourceUrl,
                    simplify = SP.iptvSourceSimplify,
                )
            }.getOrNull()?.takeIf { it.iptvList.isNotEmpty() }

            if (cachedGroupList != null) {
                _uiState.update { it.copy(iptvGroupList = cachedGroupList) }
                loadEpg()
                return@launch
            }

            // 首次安装（无任何缓存）：直接铺内置兜底频道，纯本地读取不联网，
            // 首屏就能换台；之后外网源加载成功会自动覆盖，节目单也留到那时再拉
            loadBuiltinIptvSource()
        }
    }

    /**
     * 加载内置兜底直播源（res/raw/live_builtin.m3u）
     * 纯本地读取 + 协程解析，不联网、不阻塞主线程；失败静默跳过，界面保持可用
     * @return 是否成功铺上内置频道
     */
    private suspend fun loadBuiltinIptvSource(): Boolean {
        val builtinGroupList = iptvRepository.getBuiltinIptvGroupList(SP.iptvSourceSimplify)
            ?.takeIf { it.iptvList.isNotEmpty() }
            ?: return false

        _uiState.update { it.copy(iptvGroupList = builtinGroupList) }
        return true
    }

    /**
     * 按需加载直播源（进入直播页面 / 打开选台面板时触发）
     * - 全程在协程中异步执行，绝不阻塞主线程与界面
     * - 每次尝试带超时，失败按 Constants.HTTP_RETRY_COUNT 重试，最终失败只用 toast 提示，不阻断界面
     * - 单飞控制：已有任务进行中时不重复发起，避免弱网下请求堆积导致 OOM 被杀
     */
    fun loadIptvSource() = loadIptvSourceInternal(forceRefresh = false)

    /**
     * 后台强制刷新（stale-while-revalidate）
     *
     * 无论本地缓存是否过期都拉一次新订阅源，成功后由界面层热更新当前频道的备用线路池；
     * 刷新失败保留旧缓存（不会清空正在观看的线路池），60 秒内最多触发一次。
     * 启动阶段不调用本方法，严格保持「启动零联网」。
     */
    fun refreshIptvSource() {
        val now = System.currentTimeMillis()
        if (now - lastIptvForceRefreshAt < Constants.IPTV_SOURCE_REFRESH_MIN_INTERVAL_MS) return
        lastIptvForceRefreshAt = now

        loadIptvSourceInternal(forceRefresh = true)
    }

    private fun loadIptvSourceInternal(forceRefresh: Boolean) {
        if (iptvLoadJob?.isActive == true) return
        // 全部候选刚失败过，30 秒内不再重复请求（面板开关会再次触发本方法）
        if (lastIptvLoadFailAt > 0 && System.currentTimeMillis() - lastIptvLoadFailAt < 30_000L) return

        iptvLoadJob = viewModelScope.launch {
            // 本次加载已尝试过的源：跨源灾备时据此跳过已失败过的源，避免 A→B→A 死循环
            val triedSources = mutableSetOf<String>()
            val initialSource = SP.iptvSourceUrl
            var currentSource = initialSource

            while (true) {
                triedSources.add(currentSource)
                val groupList = tryLoadSource(currentSource, forceRefresh)

                if (groupList == null && currentSource == initialSource) {
                    // 记录主源本次失败的类型：网络抖动不剔除，内容类失败才剔除
                    initialSourceContentFailure = lastLoadFailureIsContent
                }

                if (groupList != null) {
                    lastIptvLoadFailAt = 0L
                    // 加载成功：铺列表、记录历史、拉节目单，并触发一次主动巡检
                    _uiState.update {
                        it.copy(
                            iptvGroupList = groupList,
                            iptvLoading = false,
                            iptvError = null,
                        )
                    }
                    // 仅在候选源验证成功后才持久化切源，避免把未验证的灾备源写进主源
                    if (currentSource != initialSource) SP.iptvSourceUrl = currentSource
                    // 历史源清单的读改写走 SP 内部锁，避免与批量导入/HTTP 推送并发时丢源
                    SP.updateIptvSourceUrlHistoryList { it + currentSource }
                    loadEpg()
                    triggerPatrol(groupList)
                    pruneStaleLineRecords(groupList)
                    return@launch
                }

                // 当前源失败：从历史清单找下一个还没试过的候选源做灾备切换
                val nextSource = SP.iptvSourceUrlHistoryList
                    .firstOrNull { it.isNotBlank() && it !in triedSources }

                if (nextSource == null) {
                    lastIptvLoadFailAt = System.currentTimeMillis()
                    // 全部候选源都失败：降级到内置兜底直播源，外网不可用时用户依然有台可看
                    val switchedToBuiltin = _uiState.value.iptvGroupList.iptvList.isEmpty() &&
                            loadBuiltinIptvSource()

                    _uiState.update {
                        it.copy(
                            iptvLoading = false,
                            iptvError = "获取远程直播源失败",
                        )
                    }
                    // 只在「内容类失败」时才把最初主源移出历史清单：
                    // 网络类失败（超时 / 5xx / 连接失败）可能只是一次抖动，剔除会让好源永久消失；
                    // 其余历史源只是本次网络不可用、未必真失效，避免整体断网时把历史清单一锅端
                    if (initialSourceContentFailure) {
                        SP.updateIptvSourceUrlHistoryList { it - initialSource }
                    }

                    if (switchedToBuiltin) {
                        loadEpg()
                        LeanbackToastState.I.showToast("外网直播源不可用，已切换到内置频道")
                    } else {
                        LeanbackToastState.I.showToast("直播源加载失败，请检查直播源地址")
                    }
                    return@launch
                }

                // 切到下一个候选源：先清缓存再切，否则 24 小时内 getOrRefresh 仍返回旧源缓存，
                // 导致「切了源却还在播旧源内容」；这里只切换本次内存中的目标，
                // 待加载成功后才写回 SP.iptvSourceUrl，避免失败后下次开机从坏源起步
                log.i("当前直播源不可用，切换灾备源：$nextSource")
                runCatching { IptvRepository().clearCache() }
                currentSource = nextSource
            }
        }
    }

    /**
     * 加载单个直播源（每个候选只尝试一次）：超时或格式错误只记日志并静默跳过，
     * 由上层立即切下一个灾备候选，避免断网时「单源重试次数 × 候选源数」叠加导致几分钟无响应
     *
     * @param forceRefresh 强制刷新（失败时由仓库层回落旧缓存）
     */
    private suspend fun tryLoadSource(sourceUrl: String, forceRefresh: Boolean = false): IptvGroupList? {
        _uiState.update { it.copy(iptvLoading = true, iptvError = null) }

        val result = runCatching {
            withTimeout(Constants.IPTV_SOURCE_LOAD_TIMEOUT) {
                iptvRepository.getIptvGroupList(
                    sourceUrl = sourceUrl,
                    cacheTime = SP.iptvSourceCacheTime,
                    simplify = SP.iptvSourceSimplify,
                    forceRefresh = forceRefresh,
                )
            }
        }

        val ex = result.exceptionOrNull()
        lastLoadFailureIsContent = ex != null && isContentFailure(ex)
        ex?.let { log.w("直播源加载失败：$sourceUrl", it) }
        return result.getOrNull()
    }

    /**
     * 是否属于「内容类失败」：源地址本身不可用（HTTP 4xx，408/429 除外）
     * 网络类失败（超时 / 5xx / 连接失败）只是本次抖动，不应把主源从历史清单剔除
     */
    private fun isContentFailure(ex: Throwable): Boolean {
        val message = generateSequence(ex) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
        val code = Regex("获取远程直播源失败: (\\d{3})")
            .find(message)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
        return code != null && code in 400..499 && code != 408 && code != 429
    }

    /**
     * 订阅源更新后清理过期线路记录
     * 解除「已不在源里」的地址失效标记并删除它们的健康分，避免旧记录污染新线路池
     */
    private fun pruneStaleLineRecords(groupList: IptvGroupList) {
        viewModelScope.launch {
            runCatching {
                val validUrls = groupList.iptvList.flatMap { it.urlList }.toSet()
                IptvHealthRepository.pruneToUrls(validUrls)
            }.onFailure { log.e("清理过期线路记录失败", it) }
        }
    }

    /**
     * 直播源加载成功后，延迟触发一次主动巡检
     * 延迟避开启动/加载高峰，失败静默（巡检是维护性任务，不影响主流程）
     */
    private fun triggerPatrol(groupList: IptvGroupList) {
        viewModelScope.launch {
            try {
                delay(Constants.IPTV_PATROL_DELAY_MS)
                IptvSourcePatrol.patrol(groupList)
            } catch (ex: kotlinx.coroutines.CancellationException) {
                // 页面销毁导致的取消原样上抛，不能当成巡检失败吞掉
                throw ex
            } catch (ex: Exception) {
                log.e("直播源巡检失败", ex)
            }
        }
    }

    /**
     * 加载节目单：直播源就绪后后台异步执行，失败静默跳过（节目单缺失不影响播放）
     */
    private fun loadEpg() {
        if (epgLoadJob?.isActive == true) return

        val iptvGroupList = _uiState.value.iptvGroupList
        if (iptvGroupList.iptvList.isEmpty()) return

        epgLoadJob = viewModelScope.launch {
            runCatching {
                withTimeout(Constants.EPG_LOAD_TIMEOUT) {
                    epgRepository.getEpgList(
                        xmlUrl = SP.epgXmlUrl,
                        filteredChannels = iptvGroupList.iptvList.map { it.channelName },
                        refreshTimeThreshold = SP.epgRefreshTimeThreshold,
                    )
                }
            }.onSuccess { epgList ->
                _uiState.update { it.copy(epgList = epgList) }
                SP.epgXmlUrlHistoryList += SP.epgXmlUrl
            }.onFailure {
                SP.epgXmlUrlHistoryList -= SP.epgXmlUrl
            }
        }
    }
}

/**
 * 直播源界面状态
 * 启动后立即处于可用状态，直播源加载过程只通过字段体现，不再阻塞界面显示
 */
data class LeanbackMainUiState(
    val iptvGroupList: IptvGroupList = IptvGroupList(),
    val epgList: EpgList = EpgList(),
    /** 直播源是否正在加载（非阻塞，不在界面上叠加任何文案） */
    val iptvLoading: Boolean = false,
    /** 直播源加载失败原因（非阻塞，仅用于诊断/后续扩展） */
    val iptvError: String? = null,
)
