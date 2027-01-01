package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.utils.Constants

/**
 * 片头/片尾跳过策略回归：设置校验、与断点续播合并、片尾防抖触发、配置序列化与上限
 */
class VodSkipTest {

    @Test
    fun `片头设置校验限制范围与接近结尾的位置`() {
        val ok = VodSkipPolicy.validateIntro(positionMs = 90_000L, durationMs = 2_400_000L)
        assertTrue(ok.ok)
        assertEquals(90_000L, ok.valueMs)

        assertFalse(VodSkipPolicy.validateIntro(0L, 2_400_000L).ok)
        assertFalse(
            VodSkipPolicy.validateIntro(
                Constants.VOD_SKIP_INTRO_MAX_MS + 1L, 2_400_000L
            ).ok
        )
        // 片头终点距结尾不足安全余量：拒绝，避免短片被跳过整集
        assertFalse(VodSkipPolicy.validateIntro(80_000L, 100_000L).ok)
    }

    @Test
    fun `片尾设置校验要求时长已知剩余不超十分钟且已过半`() {
        val ok = VodSkipPolicy.validateOutro(positionMs = 55 * 60_000L, durationMs = 60 * 60_000L)
        assertTrue(ok.ok)
        assertEquals(5 * 60_000L, ok.valueMs)

        // 时长未知
        assertFalse(VodSkipPolicy.validateOutro(1_000L, 0L).ok)
        // 开场设置（未过半）即使剩余不超 10 分钟也拒绝
        assertFalse(VodSkipPolicy.validateOutro(0L, 9 * 60_000L).ok)
        // 距片尾超过 10 分钟拒绝
        assertFalse(VodSkipPolicy.validateOutro(30 * 60_000L, 60 * 60_000L).ok)
        // 已到结尾拒绝
        assertFalse(VodSkipPolicy.validateOutro(60 * 60_000L, 60 * 60_000L).ok)
    }

    @Test
    fun `片头跳过与断点续播优先级合并`() {
        val duration = 2_400_000L
        val intro = 90_000L

        // 从头播放：跳到片头终点
        val fromStart = VodSkipPolicy.resolveIntroStart(0L, intro, duration)
        assertTrue(fromStart.skip)
        assertEquals(intro, fromStart.targetPositionMs)
        assertEquals(intro, fromStart.skippedIntroMs)

        // 进度小于片头终点：跳到片头终点
        val insideIntro = VodSkipPolicy.resolveIntroStart(30_000L, intro, duration)
        assertTrue(insideIntro.skip)
        assertEquals(intro, insideIntro.targetPositionMs)

        // 有效续播进度已过片头：保留原进度不倒退
        val resumed = VodSkipPolicy.resolveIntroStart(120_000L, intro, duration)
        assertFalse(resumed.skip)
        assertEquals(120_000L, resumed.targetPositionMs)

        // 恰好等于片头终点：无需再跳
        val atIntroEnd = VodSkipPolicy.resolveIntroStart(intro, intro, duration)
        assertFalse(atIntroEnd.skip)
        assertEquals(intro, atIntroEnd.targetPositionMs)

        // 未设置片头：保持原逻辑
        val noConfig = VodSkipPolicy.resolveIntroStart(120_000L, 0L, duration)
        assertFalse(noConfig.skip)
        assertEquals(120_000L, noConfig.targetPositionMs)

        // 片头配置贴近结尾（无效）：不跳过
        val invalidNearEnd = VodSkipPolicy.resolveIntroStart(0L, 80_000L, 100_000L)
        assertFalse(invalidNearEnd.skip)
        assertEquals(0L, invalidNearEnd.targetPositionMs)

        // 时长未知时仍按片头终点跳过
        val unknownDuration = VodSkipPolicy.resolveIntroStart(0L, intro, 0L)
        assertTrue(unknownDuration.skip)
        assertEquals(intro, unknownDuration.targetPositionMs)
    }

    @Test
    fun `片尾自动切集防抖每集只触发一次且最后一集与暂停不触发`() {
        val guard = VodOutroTriggerGuard()
        val duration = 2_400_000L
        val outro = 120_000L
        val nearEnd = duration - 60_000L

        // 首次进入片尾区间：触发一次
        assertTrue(guard.tryTrigger("k#0", nearEnd, duration, outro, true, false))
        // 同一集重复心跳：防抖不再触发
        assertFalse(guard.tryTrigger("k#0", nearEnd, duration, outro, true, false))

        // 最后一集：永不触发
        guard.reset()
        assertFalse(guard.tryTrigger("k#0", nearEnd, duration, outro, hasNextEpisode = false, isPaused = false))

        // 暂停态：不触发；恢复播放后可正常触发
        guard.reset()
        assertFalse(guard.tryTrigger("k#0", nearEnd, duration, outro, true, isPaused = true))
        assertTrue(guard.tryTrigger("k#0", nearEnd, duration, outro, true, isPaused = false))

        // 换集后换新 episodeKey：可再次触发
        assertTrue(guard.tryTrigger("k#1", nearEnd, duration, outro, true, false))

        // 尚未进入片尾区间：不触发
        guard.reset()
        assertFalse(guard.tryTrigger("k#0", duration - outro - 1L, duration, outro, true, false))
        // 无片尾设置：不触发
        assertFalse(guard.tryTrigger("k#0", nearEnd, duration, 0L, true, false))
    }

    @Test
    fun `跳过配置序列化兼容缺失字段并容忍坏数据`() {
        // 坏数据/空串回落空列表
        assertTrue(decodeVodSkipConfigs("not-json").isEmpty())
        assertTrue(decodeVodSkipConfigs("").isEmpty())

        // 缺失字段用默认值，未知字段忽略，超限时长被夹到上限
        val oldJson = """
            [
              {"vodKey":"西游记|1986","introMs":90000,"unknownField":true},
              {"vodKey":"狂飙|2023","introMs":999999999,"outroMs":-5,"updatedAt":100}
            ]
        """.trimIndent()
        val decoded = decodeVodSkipConfigs(oldJson)
        assertEquals(2, decoded.size)
        val xiyouji = decoded.first { it.vodKey == "西游记|1986" }
        assertEquals(90_000L, xiyouji.introMs)
        assertEquals(0L, xiyouji.outroMs)
        val kuangbiao = decoded.first { it.vodKey == "狂飙|2023" }
        assertEquals(Constants.VOD_SKIP_INTRO_MAX_MS, kuangbiao.introMs)
        assertEquals(0L, kuangbiao.outroMs)

        // 编码后再解码保持一致
        val roundTrip = decodeVodSkipConfigs(encodeVodSkipConfigs(decoded))
        assertEquals(decoded, roundTrip)
    }

    @Test
    fun `跳过配置更新覆盖同片清除归零并限制上限条数`() {
        // 新增
        val added = upsertVodSkipConfig(emptyList(), "西游记|1986", introMs = 90_000L, now = 100L)
        assertEquals(1, added.size)
        assertEquals(90_000L, added[0].introMs)
        assertEquals(0L, added[0].outroMs)

        // 同片更新片尾：保留片头且不重复新增
        val updated = upsertVodSkipConfig(added, "西游记|1986", outroMs = 120_000L, now = 200L)
        assertEquals(1, updated.size)
        assertEquals(90_000L, updated[0].introMs)
        assertEquals(120_000L, updated[0].outroMs)
        assertEquals(200L, updated[0].updatedAt)

        // 清除片头：保留片尾
        val clearedIntro = upsertVodSkipConfig(updated, "西游记|1986", introMs = 0L, now = 300L)
        assertEquals(0L, clearedIntro[0].introMs)
        assertEquals(120_000L, clearedIntro[0].outroMs)

        // 全部清除：从列表移除
        val clearedAll = upsertVodSkipConfig(clearedIntro, "西游记|1986", outroMs = 0L, now = 400L)
        assertTrue(clearedAll.isEmpty())

        // 超过上限：只保留最近 100 条
        var list = emptyList<VodSkipConfig>()
        for (i in 1..105) {
            list = upsertVodSkipConfig(list, "剧集$i", introMs = 60_000L, now = i.toLong())
        }
        assertEquals(Constants.VOD_SKIP_CONFIG_MAX_COUNT, list.size)
        // 最新（剧集105）保留，最旧（剧集1）被淘汰
        assertTrue(list.any { it.vodKey == "剧集105" })
        assertFalse(list.any { it.vodKey == "剧集1" })
    }
}
