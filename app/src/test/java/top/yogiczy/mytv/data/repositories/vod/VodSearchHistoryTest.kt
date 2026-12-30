package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 最近搜索历史：新词置顶、同词去重、条数上限与损坏数据兜底 */
class VodSearchHistoryTest {

    @Test
    fun `新搜索词置顶且同词去重`() {
        val history = listOf("庆余年", "三体", "流浪地球")
        assertEquals(
            listOf("三体", "庆余年", "流浪地球"),
            VodSearchHistory.append(history, "三体"),
        )
        assertEquals(
            listOf("斯巴达克斯", "庆余年", "三体", "流浪地球"),
            VodSearchHistory.append(history, " 斯巴达克斯 "),
        )
    }

    @Test
    fun `空关键词不写入并裁剪到上限`() {
        val history = (1..20).map { "片名$it" }
        assertEquals(12, VodSearchHistory.append(history, "").size)
        assertEquals(history.take(12), VodSearchHistory.append(history, ""))
        val appended = VodSearchHistory.append(history.take(12), "新片名")
        assertEquals(12, appended.size)
        assertEquals("新片名", appended.first())
    }

    @Test
    fun `JSON 往返与损坏数据兜底`() {
        val history = listOf("斯巴达克斯", "三体")
        assertEquals(history, VodSearchHistory.decode(VodSearchHistory.encode(history)))
        assertEquals(emptyList<String>(), VodSearchHistory.decode(""))
        assertEquals(emptyList<String>(), VodSearchHistory.decode("{坏数据"))
        assertTrue(VodSearchHistory.decode("[\"三体\", \"\", \"三体\"]") == listOf("三体"))
    }
}
