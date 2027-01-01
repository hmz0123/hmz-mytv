package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodPlayLine

/**
 * 聚合海报集约提示优先级与同源多播放组匹配回归
 */
class VodEpisodeHintAndLineMatchTest {

    private fun item(
        remarks: String,
        apiName: String = "源A",
        apiUrl: String = "apiA",
        vodId: String = remarks,
    ) = VodItem(
        name = "第二信号",
        year = "2026",
        apiUrl = apiUrl,
        apiName = apiName,
        vodId = vodId,
        playUrl = "$apiUrl/$vodId",
        remarks = remarks,
    )

    private fun playLine(name: String, episodeCount: Int) = VodPlayLine(
        name = name,
        episodes = List(episodeCount) { index ->
            VodEpisode(name = "第${index + 1}集", url = "https://example.com/$index.m3u8")
        },
    )

    @Test
    fun `完整集数优先于更新进度与第N集 同级取最大集数`() {
        val merged = VodMerger.merge(
            listOf(
                item("第8集", apiUrl = "a"),
                item("更新至8集", apiUrl = "b"),
                item("全8集", apiUrl = "c"),
                item("共12集", apiUrl = "d"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("全12集", merged.first().episodeHint)
        assertEquals("全12集", VodMerger.episodeHintOf(listOf(item("全8集"), item("共12集"))))
    }

    @Test
    fun `更新进度优先于第N集 同级取最大集数`() {
        val hint = VodMerger.episodeHintOf(
            listOf(item("第3集"), item("更新至8集"), item("更新至第10集"))
        )
        assertEquals("更新至10集", hint)
    }

    @Test
    fun `仅有第N集时 N大于1格式化为更新至第N集 N等于1保持第1集`() {
        assertEquals("更新至第8集", VodMerger.episodeHintOf(listOf(item("第8集"))))
        assertEquals("第1集", VodMerger.episodeHintOf(listOf(item("第1集"))))
    }

    @Test
    fun `无集数信号时电影正片保持正片`() {
        assertEquals("正片", VodMerger.episodeHintOf(listOf(item("正片"))))
        assertEquals("", VodMerger.episodeHintOf(listOf(item("HD"))))
    }

    @Test
    fun `同源多播放组优先分集最多的一组`() {
        val clicked = item("HD")
        val trailer = playLine("源A · 预告组", 1)
        val main = playLine("源A · 播放组1", 8)

        val picked = VodMerger.pickMatchedPlayLine(listOf(trailer, main), clicked)
        assertSame(main, picked)
    }

    @Test
    fun `备注集数可精确匹配时优先精确组`() {
        val clicked = item("全8集")
        val longer = playLine("源A · 播放组1", 12)
        val exact = playLine("源A · 播放组2", 8)

        val picked = VodMerger.pickMatchedPlayLine(listOf(longer, exact), clicked)
        assertSame(exact, picked)
    }

    @Test
    fun `同源同集数平手时保持原顺序 不匹配来源返回null`() {
        val first = playLine("源A · 组1", 8)
        val second = playLine("源A · 组2", 8)

        assertSame(first, VodMerger.pickMatchedPlayLine(listOf(first, second), item("HD")))
        assertNull(VodMerger.pickMatchedPlayLine(listOf(first, second), item("HD", apiName = "源B", apiUrl = "apiB")))
        assertTrue(VodMerger.pickMatchedPlayLine(listOf(playLine("apiA · 组1", 8)), item("HD")) != null)
    }
}
