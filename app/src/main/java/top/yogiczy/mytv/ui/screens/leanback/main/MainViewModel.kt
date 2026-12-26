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
import top.yogiczy.mytv.data.repositories.iptv.IptvRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState
import top.yogiczy.mytv.ui.utils.SP

class LeanbackMainViewModel : ViewModel() {
    private val iptvRepository = IptvRepository()
    private val epgRepository = EpgRepository()

    /** 界面状态：启动即处于 Ready（空列表也能正常显示界面、打开选台与设置） */
    private val _uiState = MutableStateFlow<LeanbackMainUiState>(LeanbackMainUiState())
    val uiState: StateFlow<LeanbackMainUiState> = _uiState.asStateFlow()

    private var iptvLoadJob: Job? = null
    private var epgLoadJob: Job? = null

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
    fun loadIptvSource() {
        if (iptvLoadJob?.isActive == true) return

        iptvLoadJob = viewModelScope.launch {
            var lastError: String? = null

            for (attempt in 1..Constants.HTTP_RETRY_COUNT) {
                _uiState.update {
                    it.copy(
                        iptvLoading = true,
                        iptvError = null,
                    )
                }

                // 单个源超时或格式错误时静默跳过，不能导致闪退
                val result = runCatching {
                    withTimeout(Constants.IPTV_SOURCE_LOAD_TIMEOUT) {
                        iptvRepository.getIptvGroupList(
                            sourceUrl = SP.iptvSourceUrl,
                            cacheTime = SP.iptvSourceCacheTime,
                            simplify = SP.iptvSourceSimplify,
                        )
                    }
                }

                val groupList = result.getOrNull()
                if (groupList != null) {
                    _uiState.update {
                        it.copy(
                            iptvGroupList = groupList,
                            iptvLoading = false,
                            iptvError = null,
                        )
                    }
                    // 历史源清单的读改写走 SP 内部锁，避免与批量导入/HTTP 推送并发时丢源
                    SP.updateIptvSourceUrlHistoryList { it + SP.iptvSourceUrl }
                    loadEpg()
                    return@launch
                }

                lastError = result.exceptionOrNull()?.message
                if (attempt < Constants.HTTP_RETRY_COUNT) delay(Constants.HTTP_RETRY_INTERVAL)
            }

            // 全部尝试失败（含 15s 超时）：降级到内置兜底直播源，
            // 外网不可用时用户依然有台可看，界面与设置保持可用
            val switchedToBuiltin = _uiState.value.iptvGroupList.iptvList.isEmpty() &&
                    loadBuiltinIptvSource()

            _uiState.update {
                it.copy(
                    iptvLoading = false,
                    iptvError = lastError ?: "获取远程直播源失败",
                )
            }
            SP.updateIptvSourceUrlHistoryList { it - SP.iptvSourceUrl }

            if (switchedToBuiltin) {
                loadEpg()
                LeanbackToastState.I.showToast("外网直播源不可用，已切换到内置频道")
            } else {
                LeanbackToastState.I.showToast("直播源加载失败，请检查直播源地址")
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
