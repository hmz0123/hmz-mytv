package top.yogiczy.mytv.data.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 片名末尾粘连年份剥离的正反面边界用例，以及收藏/历史统一键回归
 */
class VodTitleYearNormalizerTest {

    @Test
    fun `片名末尾粘连年份被剥离并回填`() {
        assertEquals("美丽人生" to "1997", VodTitleYearNormalizer.splitTitleYear("美丽人生1997"))
        assertEquals("美丽人生" to "1997", VodTitleYearNormalizer.splitTitleYear("美丽人生 1997"))
        assertEquals("美丽人生" to "1997", VodTitleYearNormalizer.splitTitleYear("美丽人生(1997)"))
        assertEquals("美丽人生" to "2026", VodTitleYearNormalizer.splitTitleYear("美丽人生 2026 "))
    }

    @Test
    fun `纯年份片名 年份在开头 或非年份结尾数字不被误剥离`() {
        listOf("2012", "1917", "2026央视春晚", "1997美丽人生", "流浪地球2", "美丽人生1899", "美丽人生2100")
            .forEach { name ->
                assertEquals("不应剥离：$name", name to "", VodTitleYearNormalizer.splitTitleYear(name))
            }
        // 年份前不足 2 个非数字字符也不剥离
        assertEquals("A1997" to "", VodTitleYearNormalizer.splitTitleYear("A1997"))
    }

    @Test
    fun `已有年份字段时年份不被覆盖但尾年仍从片名剥离`() {
        assertEquals(
            "美丽人生" to "2010",
            VodTitleYearNormalizer.splitTitleYear("美丽人生1997", "2010"),
        )
        assertEquals("美丽人生" to "1997", VodTitleYearNormalizer.splitTitleYear("美丽人生", "1997"))
    }

    @Test
    fun `年份归一化只认1900到2099`() {
        assertEquals("2026", VodTitleYearNormalizer.cleanYear("2026-01-01"))
        assertEquals("2023", VodTitleYearNormalizer.cleanYear("2023年"))
        assertEquals("", VodTitleYearNormalizer.cleanYear("1234"))
        assertEquals("", VodTitleYearNormalizer.cleanYear(""))
    }

    @Test
    fun `书名号包裹的尾年在已有年份时也无条件剥离`() {
        assertEquals("美丽人生" to "1997", VodTitleYearNormalizer.splitTitleYear("《美丽人生1997》"))
        assertEquals(
            "美丽人生" to "1997",
            VodTitleYearNormalizer.splitTitleYear("《美丽人生1997》", "1997"),
        )
        assertEquals("美丽人生" to "2010", VodTitleYearNormalizer.splitTitleYear("《美丽人生1997》", "2010"))
        assertEquals("美丽人生" to "1997", VodTitleYearNormalizer.splitTitleYear("「美丽人生 1997」", "1997"))
    }

    @Test
    fun `书名号内的纯年份片名与非末尾年份不被误剥离`() {
        assertEquals("2012" to "", VodTitleYearNormalizer.splitTitleYear("《2012》"))
        assertEquals("1917" to "1917", VodTitleYearNormalizer.splitTitleYear("《1917》", "1917"))
        assertEquals("2026央视春晚" to "", VodTitleYearNormalizer.splitTitleYear("《2026央视春晚》"))
    }

    @Test
    fun `收藏历史与续播的统一键不再因粘连年份分裂`() {
        assertEquals(
            VodPosterItem(name = "美丽人生", year = "1997").uniqueKey,
            VodPosterItem(name = "美丽人生1997").uniqueKey,
        )
        assertEquals(
            VodPosterItem(name = "美丽人生", year = "1997").uniqueKey,
            VodPosterItem(name = "美丽人生 1997").uniqueKey,
        )
        // 书名号 + 尾年（无论 year 是否已有）都与主片名同键
        assertEquals(
            VodPosterItem(name = "美丽人生", year = "1997").uniqueKey,
            VodPosterItem(name = "《美丽人生1997》", year = "1997").uniqueKey,
        )
        assertEquals(
            VodPosterItem(name = "美丽人生", year = "1997").uniqueKey,
            VodPosterItem(name = "《美丽人生1997》").uniqueKey,
        )
        // 纯年份片名仍保持原键
        assertEquals("2012|", VodPosterItem(name = "2012").uniqueKey)
    }
}
