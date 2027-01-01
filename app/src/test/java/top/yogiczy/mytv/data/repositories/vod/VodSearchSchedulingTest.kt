package top.yogiczy.mytv.data.repositories.vod

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodSourceType

/**
 * 聚合搜索调度与名额分配测试
 *
 * 覆盖真机反馈的「全量 TVBox 配置搜不到片子、精简配置正常」这个回归：
 * 325 站的全量配置里有 225 个 spider 站点（去重后 134 个），按配置顺序截断 40 个名额时
 * JSON 接口只挤进 9 个；而 37 站的精简配置接口总数 27 个，全部都能进名单，所以能搜到。
 *
 * 这里锁住两条规则：
 * 1. HTTP 接口（苹果CMS JSON/XML、m3u）优先占满名额，spider 只能拿少量尾巴名额；
 * 2. 调度必须流式领取接口，慢接口只占用自己那一个 worker，不能把后面的接口挡在批次栅栏后面。
 */
class VodSearchSchedulingTest {

    private fun httpApi(index: Int) = VodApi(
        name = "json$index",
        url = "https://json$index.example.com/api.php/provide/vod",
        type = VodSourceType.MACCMS,
    )

    private fun spiderApi(index: Int) = VodApi(
        name = "spider$index",
        url = "https://example.com/custom_spider.jar",
        type = VodSourceType.TVBOX_SPIDER,
        spiderClass = "csp_Site$index",
    )

    @Test
    fun `全量配置下 spider 不能占满名额，JSON 接口优先进入搜索`() {
        // 复刻实测的配置顺序：spider 排在前部，JSON 分散在后面（全量配置里 134 个 spider 先出现）
        val orderedList = buildList {
            repeat(134) { add(spiderApi(it)) }
            repeat(83) { add(httpApi(it)) }
        }

        val selected = VodSearchApiRanking.selectForSearch(
            sortedApiList = orderedList,
            maxApi = 40,
            spiderMaxApi = 6,
        )

        assertEquals(40, selected.size)
        assertEquals(34, selected.count { it.type != VodSourceType.TVBOX_SPIDER })
        assertEquals(6, selected.count { it.type == VodSourceType.TVBOX_SPIDER })
        // HTTP 接口必须排在最前面：首发批次就要打到可用接口，而不是被 spider 占掉
        assertTrue(selected.take(34).all { it.type != VodSourceType.TVBOX_SPIDER })
        assertTrue(selected.drop(34).all { it.type == VodSourceType.TVBOX_SPIDER })
    }

    @Test
    fun `接口总数不超过名额时保持原顺序不裁剪`() {
        // 精简配置：27 个接口（12 JSON + 15 spider），全部都能得到执行机会
        val orderedList = buildList {
            repeat(15) { add(spiderApi(it)) }
            repeat(12) { add(httpApi(it)) }
        }

        val selected = VodSearchApiRanking.selectForSearch(
            sortedApiList = orderedList,
            maxApi = 40,
            spiderMaxApi = 6,
        )

        assertEquals(orderedList, selected)
    }

    @Test
    fun `HTTP 接口不足时把空出来的名额补给 spider`() {
        val orderedList = buildList {
            repeat(6) { add(spiderApi(it)) }
            repeat(2) { add(httpApi(it)) }
            repeat(40) { add(spiderApi(100 + it)) }
        }

        val selected = VodSearchApiRanking.selectForSearch(
            sortedApiList = orderedList,
            maxApi = 10,
            spiderMaxApi = 4,
        )

        assertEquals(10, selected.size)
        assertEquals(2, selected.count { it.type != VodSourceType.TVBOX_SPIDER })
        // 4 个 spider 名额 + HTTP 空缺的 2 个名额
        assertEquals(8, selected.count { it.type == VodSourceType.TVBOX_SPIDER })
    }

    @Test
    fun `首轮名额固定预留探索位 未测试站点不会被历史命中站挤掉`() {
        val orderedList = buildList {
            repeat(30) { add(httpApi(it).copy(name = "hit$it")) }
            repeat(30) { add(httpApi(100 + it).copy(name = "new$it")) }
            repeat(10) { add(spiderApi(it)) }
        }

        val selected = VodSearchApiRanking.selectForSearch(
            sortedApiList = orderedList,
            maxApi = 40,
            spiderMaxApi = 6,
            exploreSlots = 8,
            isExploration = { it.name.startsWith("new") },
        )

        assertEquals(40, selected.size)
        assertEquals(34, selected.count { it.type != VodSourceType.TVBOX_SPIDER })
        assertEquals(8, selected.count { it.name.startsWith("new") })
        assertEquals(6, selected.count { it.type == VodSourceType.TVBOX_SPIDER })
    }

    @Test
    fun `慢接口只占用自己那一个 worker，不会挡住后面的接口`() = runBlocking {
        val executed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val apiList = (1..12).map { httpApi(it) }
        val deadline = System.currentTimeMillis() + 600

        runVodSearchPool(
            apiList = apiList,
            concurrency = 3,
            deadline = deadline,
            perApiTimeout = 200,
        ) { api, budgetMs ->
            executed.add(api.name)
            // 每个接口都用掉一半预算：旧的分批实现里这会叠成「一批 5 秒」，
            // 流式 worker 则各自独立推进，3 个 worker 在 600ms 内能吃完全部 12 个接口
            delay(budgetMs / 2)
        }

        assertEquals(apiList.map { it.name }.toSet(), executed)
    }

    @Test
    fun `总预算耗尽后不再发起新接口`() = runBlocking {
        val executed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val apiList = (1..40).map { httpApi(it) }
        val deadline = System.currentTimeMillis() + 200

        runVodSearchPool(
            apiList = apiList,
            concurrency = 1,
            deadline = deadline,
            perApiTimeout = 100,
        ) { api, budgetMs ->
            executed.add(api.name)
            // 每个接口都吃满预算，模拟全是超时接口的最坏情况
            delay(budgetMs)
        }

        // 单 worker、总预算 200ms、单接口 100ms：最多发起 3 个（第三个可能刚开始就到了截止时间）
        assertTrue("实际发起 ${executed.size} 个", executed.size in 1..3)
        assertTrue(executed.size < apiList.size)
    }
}
