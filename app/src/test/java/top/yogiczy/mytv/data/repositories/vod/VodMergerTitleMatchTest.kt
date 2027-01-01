package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodItem

/**
 * 聚合搜索的片名匹配 / 归并键测试
 *
 * 样本全部取自实测（2026-12，全量 tvbox.json 的 83 个 JSON 接口真实返回）：
 * 用来锁住「搜到了却被过滤成空」这条回归线——只要这些真实片名还能通过，
 * 全量配置的结果就不会因为片名过滤而消失。
 */
class VodMergerTitleMatchTest {

    @Test
    fun `实测返回的带季数 特别篇 括号副标题片名都能通过匹配`() {
        // 庆余年：83 个 JSON 接口里 32 个返回了下列片名，全部应通过过滤
        listOf(
            "庆余年 第二季",
            "庆余年第二季",
            "庆余年之风起沧州",
            "庆余年第二季粤语",
            "庆余年第一季特别篇",
            "庆余年第一季 特别版",
        ).forEach { name ->
            assertTrue("应通过：$name", VodMerger.isTitleMatch(name, "庆余年"))
        }

        // 流浪地球：预告片/副标题/续集写法同样应通过
        listOf(
            "流浪地球",
            "流浪地球2",
            "流浪地球3(上)（预告片）",
            "流浪地球2：再次冒险",
            "流浪地球之大夏战狼",
        ).forEach { name ->
            assertTrue("应通过：$name", VodMerger.isTitleMatch(name, "流浪地球"))
        }
    }

    @Test
    fun `采集站默认片单与无关结果仍被过滤`() {
        // 关键词无命中时采集站会返回「站内最新」的默认片单（两个不同站点返回同一批片名）
        listOf("万古神帝", "第三调解室", "创业面对面", "金牌调解", "听，谁在唱歌2").forEach { name ->
            assertFalse("应过滤：$name", VodMerger.isTitleMatch(name, "庆余年"))
        }

        // 只是字面沾边、实际无关的内容不能被当成目标影片
        listOf("「西门庆」抖音网红不雅视频流出~", "流浪的星球", "流浪汉-rws_abby_ss062014")
            .forEach { name -> assertFalse("应过滤：$name", VodMerger.isTitleMatch(name, "流浪地球")) }
    }

    @Test
    fun `归并键隔离季数身份，只剥离画质语言与分集噪声`() {
        // 季数属于作品身份：第一季/第二季/Season 2/S2 绝不能合并到一起
        assertNotEquals(
            VodMerger.buildKey("庆余年", ""),
            VodMerger.buildKey("庆余年 第二季", ""),
        )
        assertNotEquals(
            VodMerger.buildKey("庆余年 第1季", ""),
            VodMerger.buildKey("庆余年 第2季", ""),
        )
        // 季数的不同写法归到同一身份
        assertEquals(
            VodMerger.buildKey("庆余年 第二季", ""),
            VodMerger.buildKey("庆余年 Season 2", ""),
        )
        assertEquals(
            VodMerger.buildKey("庆余年 第二季", ""),
            VodMerger.buildKey("庆余年 S2", ""),
        )
        // 纯噪声后缀/括号仍被剥离
        assertEquals(
            VodMerger.buildKey("流浪地球", ""),
            VodMerger.buildKey("流浪地球（国语版）4K", ""),
        )
        assertEquals(
            VodMerger.buildKey("名侦探柯南", ""),
            VodMerger.buildKey("名侦探柯南 第12集", ""),
        )
    }

    @Test
    fun `书名号内的尾年被剥离后与干净片名同键`() {
        assertEquals(VodMerger.cleanName("美丽人生"), VodMerger.cleanName("《美丽人生1997》"))
        assertEquals(
            VodMerger.buildKey("美丽人生", "1997"),
            VodMerger.buildKey("《美丽人生1997》", "1997"),
        )
        assertEquals(VodMerger.cleanName("2012"), VodMerger.cleanName("《2012》"))
        assertNotEquals(VodMerger.cleanName("2026央视春晚"), VodMerger.cleanName("央视春晚"))
    }

    @Test
    fun `前传 番外 特别篇 电影版与身份括号不会被剥离`() {
        val base = VodMerger.buildKey("流浪地球", "")
        listOf("流浪地球前传", "流浪地球番外篇", "流浪地球特别篇", "流浪地球电影版")
            .forEach { name -> assertNotEquals("应隔离：$name", base, VodMerger.buildKey(name, "")) }
        assertNotEquals(base, VodMerger.buildKey("流浪地球（番外篇）", ""))
        // 括号内是纯画质噪声时才删除
        assertEquals(base, VodMerger.buildKey("流浪地球(HD)", ""))
    }

    @Test
    fun `严格同名匹配保留括号年份与画质后缀 剔除杂片与衍生身份词`() {
        listOf(
            "狂飙",
            "《狂飙》",
            "狂飙(2023)",
            "狂飙（2023年）",
            "狂飙(2023) 4K",
            "狂飙（2023）国语",
        ).forEach { name ->
            assertTrue("严格模式应命中：$name", VodMerger.isStrictTitleMatch(name, "狂飙"))
            assertTrue("严格模式应命中：$name", VodMerger.isStrictTitleMatch(name, "狂飙(2023)"))
        }

        listOf("狂飙支队", "狂飙飞车", "狂飙 第一季", "狂飙 番外", "狂飙 特别篇").forEach { name ->
            assertFalse("严格模式应排除：$name", VodMerger.isStrictTitleMatch(name, "狂飙"))
            // 包含词模式仍保留原有模糊召回
            assertTrue("包含词模式应召回：$name", VodMerger.isTitleMatch(name, "狂飙"))
        }
    }

    @Test
    fun `严格同名条目豁免启发式过滤并优先处理`() {
        // 严格同名命中时不再套用解说/预告/花絮等启发式过滤
        assertFalse(VodMerger.shouldApplyHeuristicFilters("狂飙", "狂飙"))
        assertFalse(VodMerger.shouldApplyHeuristicFilters("《狂飙》(2023)", "狂飙"))
        // 非严格同名仍按既有启发式过滤
        assertTrue(VodMerger.shouldApplyHeuristicFilters("狂飙支队", "狂飙"))
        assertTrue(VodMerger.shouldApplyHeuristicFilters("狂飙", null))

        val strict = VodItem(name = "狂飙", year = "2023", apiUrl = "a", apiName = "a", vodId = "1")
        val fuzzy = VodItem(name = "狂飙支队", year = "2024", apiUrl = "b", apiName = "b", vodId = "2")
        val prioritized = VodMerger.prioritizeStrictItems(listOf(fuzzy, strict), "狂飙")
        assertEquals(listOf("狂飙", "狂飙支队"), prioritized.map { it.name })
        // 年份与形态安全闸门仍不豁免：严格保护只绕过启发式过滤
        assertFalse(
            VodMerger.isCompatibleSubLine(
                entry = strict.copy(year = "2024"),
                groupTitle = "狂飙",
                groupYear = "2023",
                groupForm = VodMerger.VodForm.UNKNOWN,
                strictKeyword = "狂飙",
            )
        )
    }
}
