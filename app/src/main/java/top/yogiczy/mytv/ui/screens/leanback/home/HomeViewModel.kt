package top.yogiczy.mytv.ui.screens.leanback.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.repositories.douban.DoubanChartCategory
import top.yogiczy.mytv.data.repositories.douban.DoubanRepository
import top.yogiczy.mytv.ui.screens.leanback.toast.LeanbackToastState

/**
 * 首页（豆瓣海报墙）状态
 */
data class LeanbackHomeUiState(
    /** 当前选中的豆瓣榜单分类 */
    val category: DoubanChartCategory = DoubanChartCategory.MOVIE_SHOWING,

    /** 当前分类的影片列表 */
    val items: List<VodPosterItem> = emptyList(),

    /** 是否正在请求豆瓣接口 */
    val loading: Boolean = false,

    /** 当前展示的是否为本地缓存内容 */
    val fromCache: Boolean = false,

    /** 加载失败提示（有缓存时不覆盖缓存内容，仅作提示） */
    val error: String? = null,
)

/**
 * 首页 ViewModel
 * 负责豆瓣榜单的按分类加载：先上本地缓存保证首屏不空白，再请求网络刷新；
 * 请求与解析全在协程 + IO 线程，失败只做提示与降级，绝不抛出导致闪退。
 */
class LeanbackHomeViewModel : ViewModel() {
    private val doubanRepository = DoubanRepository()

    private val _uiState = MutableStateFlow(LeanbackHomeUiState())
    val uiState: StateFlow<LeanbackHomeUiState> = _uiState.asStateFlow()

    /** 已成功加载过的分类结果，切回分类时无需重复请求 */
    private val chartCache = mutableMapOf<DoubanChartCategory, List<VodPosterItem>>()

    private var loadJob: Job? = null
    private var loadingCategory: DoubanChartCategory? = null

    /** 切换分类：先展示该分类的内存缓存，再按需请求网络 */
    fun selectCategory(category: DoubanChartCategory) {
        if (category == _uiState.value.category) return

        _uiState.update {
            it.copy(
                category = category,
                items = chartCache[category].orEmpty(),
                loading = false,
                fromCache = false,
                error = null,
            )
        }
        load(category)
    }

    /**
     * 加载指定分类（幂等：已缓存且非强制刷新时直接返回）
     * @param force 是否强制重新请求（重试按钮使用）
     */
    fun load(category: DoubanChartCategory = _uiState.value.category, force: Boolean = false) {
        if (category != _uiState.value.category) return
        if (loadJob?.isActive == true && loadingCategory == category) return
        if (!force && chartCache.containsKey(category)) return

        loadJob?.cancel()
        loadingCategory = category

        loadJob = viewModelScope.launch {
            // 1) 本地缓存先行上屏（纯文件读取，毫秒级），保证首屏不出现空白
            if (_uiState.value.items.isEmpty()) {
                val cached = runCatching {
                    doubanRepository.getCachedChartList(category)
                }.getOrNull()

                if (!cached.isNullOrEmpty() && category == _uiState.value.category) {
                    chartCache[category] = cached
                    _uiState.update { it.copy(items = cached, fromCache = true) }
                }
            }

            _uiState.update {
                if (category == it.category) it.copy(loading = true, error = null) else it
            }

            // 2) 请求豆瓣接口；失败返回 null，回退到缓存或空态
            val result = runCatching { doubanRepository.getChartList(category) }.getOrNull()

            // 请求期间用户可能已切到别的分类，只有仍停留在原分类时才回写
            if (category != _uiState.value.category) return@launch

            if (result.isNullOrEmpty()) {
                val hasItems = _uiState.value.items.isNotEmpty()
                _uiState.update {
                    it.copy(
                        loading = false,
                        fromCache = hasItems,
                        error = if (hasItems) null else "豆瓣榜单加载失败，请检查网络后重试",
                    )
                }
                LeanbackToastState.I.showToast(
                    if (hasItems) "豆瓣榜单刷新失败，已显示本地缓存" else "豆瓣榜单加载失败，请检查网络"
                )
                return@launch
            }

            chartCache[category] = result
            _uiState.update {
                it.copy(items = result, loading = false, fromCache = false, error = null)
            }
        }
    }
}
