package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 拼音首字母联想回归：真机反馈输入 SBDKS 搜不到《斯巴达克斯》
 *
 * 采集站只按中文片名检索，因此纯字母输入必须能精确命中中文片名并被引导到中文搜索。
 */
class VodSearchTitleIndexTest {

    @Test
    fun `经典剧名首字母精确命中并可引导到中文片名`() {
        assertEquals("sbdks", VodSearchTitleIndex.initialsOf("斯巴达克斯"))
        assertEquals("斯巴达克斯", VodSearchTitleIndex.bestMatch("SBDKS"))
        assertTrue(VodSearchTitleIndex.suggest("sbdks").contains("斯巴达克斯"))
        assertEquals("权力的游戏", VodSearchTitleIndex.bestMatch("qldyx"))
    }

    @Test
    fun `空输入给出热门片名，中文输入不做首字母联想`() {
        assertTrue(VodSearchTitleIndex.suggest("").isNotEmpty())
        assertEquals(emptyList<String>(), VodSearchTitleIndex.suggest("斯巴达克斯"))
        assertNull(VodSearchTitleIndex.bestMatch("斯巴达克斯"))
    }

    @Test
    fun `短输入与无匹配字母不会被误判成高匹配联想`() {
        assertNull(VodSearchTitleIndex.bestMatch("s"))
        assertNull(VodSearchTitleIndex.bestMatch("zzzz"))
        assertEquals("三体", VodSearchTitleIndex.bestMatch("st"))
    }

    @Test
    fun `额外片名词库与未初始化的学习词库不会让联想崩溃`() {
        // JVM 单测里 SP / ICU 均为桩实现：外部片名解析失败要静默跳过，内置词库仍可用
        val result = VodSearchTitleIndex.suggest("st", listOf("速度与激情", "三体"))
        assertTrue(result.contains("三体"))
        assertTrue(VodSearchTitleIndex.suggest("sbdks", listOf("斯巴达克斯"))
            .contains("斯巴达克斯"))
    }
}
