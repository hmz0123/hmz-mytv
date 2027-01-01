package top.yogiczy.mytv.data.repositories.vod

/** 搜索页返回动作：线路视图回海报 / 已搜索回初始态 / 初始页交给宿主返回 */
enum class VodSearchBackAction {
    BACK_TO_POSTERS,
    RESET_SEARCH,
    DELEGATE_HOST,
}

/** 空结果态焦点落点：优先「切换包含匹配」按钮，其次常驻「清空重搜」按钮 */
enum class VodSearchEmptyFocus {
    CONTAINS_SWITCH,
    RESET_BUTTON,
}

/**
 * 搜索页返回与空结果焦点策略（纯函数，可单测）
 *
 * 返回分层：
 * 1. 全宽线路视图 → 回海报结果；
 * 2. 已搜索（搜索中/有结果/空结果）或已输入关键词 → 清空回搜索初始态，不退出搜索页；
 * 3. 初始搜索页 → 返回 false 交给宿主决定（首页 VOD / 详情 / 直播快捷面板）。
 */
object VodSearchBackPolicy {
    fun resolveBack(
        lineView: Boolean,
        searchStarted: Boolean,
        keyword: String,
    ): VodSearchBackAction = when {
        lineView -> VodSearchBackAction.BACK_TO_POSTERS
        searchStarted || keyword.isNotBlank() -> VodSearchBackAction.RESET_SEARCH
        else -> VodSearchBackAction.DELEGATE_HOST
    }

    /** 空结果态确定焦点落点：有包含匹配候选优先切换按钮，否则常驻清空重搜按钮 */
    fun resolveEmptyFocus(containsCandidates: Boolean): VodSearchEmptyFocus =
        if (containsCandidates) VodSearchEmptyFocus.CONTAINS_SWITCH
        else VodSearchEmptyFocus.RESET_BUTTON
}
