package top.yogiczy.mytv.data.repositories.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvList
import top.yogiczy.mytv.data.utils.Constants

/**
 * 直播源主动巡检的纯策略测试（线路收集 + 节流判定）
 *
 * 只测不依赖 Android / 网络的纯函数部分：collectPatrolUrls 与 shouldPatrol，
 * 保证「优先覆盖各频道首选线路、上限生效、去重、节流」这些规则不回归。
 */
class IptvSourcePatrolTest {

    @Test
    fun `优先收集每个频道的首条线路`() {
        val groupList = IptvGroupList(
            listOf(
                IptvGroup(
                    name = "g",
                    iptvList = IptvList(
                        listOf(
                            Iptv(name = "A", urlList = listOf("a1", "a2")),
                            Iptv(name = "B", urlList = listOf("b1", "b2")),
                        ),
                    ),
                ),
            ),
        )

        // max=3：先取两个频道的首条 a1、b1，再取 A 的第二条 a2
        assertEquals(listOf("a1", "b1", "a2"), IptvSourcePatrol.collectPatrolUrls(groupList, max = 3))
    }

    @Test
    fun `收集上限生效`() {
        val groupList = IptvGroupList(
            listOf(
                IptvGroup(
                    name = "g",
                    iptvList = IptvList((1..10).map { Iptv(name = "c$it", urlList = listOf("u$it")) }),
                ),
            ),
        )

        assertEquals(5, IptvSourcePatrol.collectPatrolUrls(groupList, max = 5).size)
    }

    @Test
    fun `空白与重复线路被去重跳过`() {
        val groupList = IptvGroupList(
            listOf(
                IptvGroup(
                    name = "g",
                    iptvList = IptvList(
                        listOf(
                            Iptv(name = "A", urlList = listOf("dup", "")),
                            Iptv(name = "B", urlList = listOf("dup", "b2")),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(listOf("dup", "b2"), IptvSourcePatrol.collectPatrolUrls(groupList, max = 10))
    }

    @Test
    fun `空分组返回空列表`() {
        assertEquals(emptyList<String>(), IptvSourcePatrol.collectPatrolUrls(IptvGroupList()))
    }

    @Test
    fun `节流判定以 6 小时为界`() {
        // 以两倍巡检间隔作为「当前时间」，保证三种边界都能落在 6 小时之外/之内，数据自洽
        val now = 2L * Constants.IPTV_PATROL_INTERVAL_MS

        // 距上次不足 6 小时：不巡检
        assertFalse(
            IptvSourcePatrol.shouldPatrol(
                lastPatrolAt = now - Constants.IPTV_PATROL_INTERVAL_MS + 1,
                now = now,
            ),
        )

        // 恰好满 6 小时：可以巡检
        assertTrue(
            IptvSourcePatrol.shouldPatrol(
                lastPatrolAt = now - Constants.IPTV_PATROL_INTERVAL_MS,
                now = now,
            ),
        )

        // 从未巡检过（0）：可以巡检
        assertTrue(IptvSourcePatrol.shouldPatrol(lastPatrolAt = 0L, now = now))
    }
}
