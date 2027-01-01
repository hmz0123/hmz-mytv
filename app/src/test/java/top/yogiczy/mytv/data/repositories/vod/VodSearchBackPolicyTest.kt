package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 搜索页返回分级与空结果焦点落点策略回归
 */
class VodSearchBackPolicyTest {

    @Test
    fun `四种搜索子状态返回动作分层正确`() {
        // ① 全宽线路视图：优先回海报结果
        assertEquals(
            VodSearchBackAction.BACK_TO_POSTERS,
            VodSearchBackPolicy.resolveBack(
                lineView = true, searchStarted = true, keyword = "西游记",
            ),
        )

        // ② 有搜索结果：清空回搜索初始态
        assertEquals(
            VodSearchBackAction.RESET_SEARCH,
            VodSearchBackPolicy.resolveBack(
                lineView = false, searchStarted = true, keyword = "西游记",
            ),
        )

        // ③ 已搜索空结果：同样清空回搜索初始态，绝不穿透退出应用
        assertEquals(
            VodSearchBackAction.RESET_SEARCH,
            VodSearchBackPolicy.resolveBack(
                lineView = false, searchStarted = true, keyword = "",
            ),
        )

        // 输入中但尚未触发搜索：先清空输入，不退出搜索页
        assertEquals(
            VodSearchBackAction.RESET_SEARCH,
            VodSearchBackPolicy.resolveBack(
                lineView = false, searchStarted = false, keyword = "西游",
            ),
        )

        // ④ 初始未搜索搜索页：交给宿主决定返回首页 / 详情 / 快捷面板
        assertEquals(
            VodSearchBackAction.DELEGATE_HOST,
            VodSearchBackPolicy.resolveBack(
                lineView = false, searchStarted = false, keyword = "",
            ),
        )
    }

    @Test
    fun `空结果态焦点优先落切换包含匹配否则落常驻清空重搜按钮`() {
        assertEquals(VodSearchEmptyFocus.CONTAINS_SWITCH, VodSearchBackPolicy.resolveEmptyFocus(true))
        assertEquals(VodSearchEmptyFocus.RESET_BUTTON, VodSearchBackPolicy.resolveEmptyFocus(false))
    }
}
