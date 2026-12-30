package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 影视解说/速看短视频过滤的正反面用例：
 * 只认片名首尾或括号内的精确特征词，不能误伤「解说员」等正片。
 */
class VodMergerExplanationTest {

    @Test
    fun `明显的解说速看条目被识别`() {
        listOf(
            "三体解说",
            "三体 解说版",
            "三体(电影解说)",
            "三体【剧情解说】",
            "三体速看版",
            "三体[速看]",
            "一口气看完三体",
            "几分钟看完三体",
            "速看：三体",
            "解说：三体电视剧",
        ).forEach { name -> assertTrue("应过滤：$name", VodMerger.isExplanationEntry(name)) }
    }

    @Test
    fun `片名中间的正常词汇不被误伤`() {
        listOf(
            "解说员",
            "解说员的女儿",
            "三体之解说员手记",
            "速看星球",
            "体育解说现场",
            "三体 正片",
            "三体（国语版）4K",
            "三体 第二季",
        ).forEach { name -> assertFalse("不应过滤：$name", VodMerger.isExplanationEntry(name)) }
    }

    @Test
    fun `关键词本身带解说意图时不启用过滤`() {
        assertTrue(VodMerger.hasExplanationIntent("三体解说"))
        assertTrue(VodMerger.hasExplanationIntent("速看"))
        assertFalse(VodMerger.hasExplanationIntent("三体"))
        assertFalse(VodMerger.shouldFilterExplanation("三体解说", "三体解说"))
        assertTrue(VodMerger.shouldFilterExplanation("三体解说", "三体"))
    }
}
