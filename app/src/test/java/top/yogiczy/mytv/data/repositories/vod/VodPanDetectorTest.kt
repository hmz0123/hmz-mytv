package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodPanInfo
import top.yogiczy.mytv.data.entities.VodPanProvider
import top.yogiczy.mytv.data.entities.VodSourceLoadResult

/**
 * 网盘站点识别测试
 *
 * 目的：保证「哪个站点是网盘站」与「是哪家网盘」的判定稳定。
 * 真机背景：用户点播「玩偶哥哥」这类网盘站时，Media3 只能在 16 个解复用器全部失败后抛
 * UnrecognizedInputFormatException，用户看到的是技术味很重的播放失败。
 * 这里判错的后果有两种，都必须避免：
 * 1. 漏判 → 仍然把网盘线路当普通线路起播并计入失败次数；
 * 2. 误判 → 把正常采集站标成网盘站，用户被劝退。
 */
class VodPanDetectorTest {

    @Test
    fun `spider 类名能识别出具体网盘`() {
        assertEquals(
            VodPanProvider.BAIDU,
            VodPanDetector.detect(spiderClass = "csp_Bdys").provider,
        )
        assertEquals(
            VodPanProvider.QUARK,
            VodPanDetector.detect(spiderClass = "csp_Quark").provider,
        )
        assertEquals(
            VodPanProvider.ALI,
            VodPanDetector.detect(spiderClass = "csp_Ali").provider,
        )
        assertEquals(
            VodPanProvider.UC,
            VodPanDetector.detect(spiderClass = "csp_Uc").provider,
        )
        assertEquals(
            VodPanProvider.TIANYI,
            VodPanDetector.detect(spiderClass = "csp_TianYi").provider,
        )
        assertEquals(
            VodPanProvider.PAN115,
            VodPanDetector.detect(spiderClass = "csp_115").provider,
        )
        assertEquals(
            VodPanProvider.XUNLEI,
            VodPanDetector.detect(spiderClass = "csp_XunLei").provider,
        )
    }

    @Test
    fun `识别不出具体网盘时标未知网盘`() {
        val info = VodPanDetector.detect(spiderClass = "csp_PanSearch")

        assertTrue("盘搜类站点必须判为网盘站", info.isPanSite)
        assertEquals(VodPanProvider.UNKNOWN, info.provider)
        assertEquals("未知网盘", info.providerTitle)
        assertTrue("识别依据要能说清命中的线索", info.evidence.contains("站点类名"))
    }

    @Test
    fun `AList 聚合不被误判成阿里云盘`() {
        // alist 里挂的可能是任意网盘，标成阿里云盘会给出错误的授权指引
        assertEquals(
            VodPanProvider.UNKNOWN,
            VodPanDetector.detect(spiderClass = "csp_AList").provider,
        )
        // 真正的阿里云盘类名仍要识别成阿里云盘
        assertEquals(
            VodPanProvider.ALI,
            VodPanDetector.detect(spiderClass = "csp_AliYunDrive").provider,
        )
    }

    @Test
    fun `ext 配置里的网盘类型能识别品牌`() {
        assertEquals(
            VodPanProvider.QUARK,
            VodPanDetector.detect(
                spiderClass = "csp_XBPQ",
                ext = """{"cookie":"__uid=1","pan":"夸克"}""",
            ).provider,
        )
        assertEquals(
            VodPanProvider.BAIDU,
            VodPanDetector.detect(
                spiderClass = "csp_XBPQ",
                ext = """{"type":"baidu","cookie":"BDUSS=1"}""",
            ).provider,
        )
    }

    @Test
    fun `站点名弱信号能判定为网盘站`() {
        // 「玩偶哥哥」是用户实测的网盘站，站点名里没有网盘字样也要能判出来
        val info = VodPanDetector.detect(siteName = "玩偶哥哥")
        assertTrue(info.isPanSite)
        assertEquals(VodPanProvider.UNKNOWN, info.provider)

        val panNamed = VodPanDetector.detect(siteName = "盘搜资源站")
        assertTrue(panNamed.isPanSite)
    }

    @Test
    fun `普通采集站不判定为网盘站`() {
        // 普通苹果CMS/spider 站点：不能因为名字里有英文字母就被判成网盘
        assertFalse(
            VodPanDetector.detect(
                siteName = "豆瓣影视",
                spiderClass = "csp_XBPQ",
                apiUrl = "https://api.example.com/provide/vod/",
            ).isPanSite
        )
        assertFalse(
            VodPanDetector.detect(
                siteName = "Pandora 影库",
                spiderClass = "csp_Panda",
                apiUrl = "https://panda.example.com/api.php/provide/vod/",
            ).isPanSite
        )
        // 空配置不能判成网盘站
        assertFalse(VodPanDetector.detect().isPanSite)
    }

    @Test
    fun `测速括号里的数字不会被当成网盘品牌`() {
        // 真实误判样本：站名里的测速结果 115ms 命中了 115 关键字
        assertFalse(
            "延迟括号里的数字不是品牌词",
            VodPanDetector.detect(siteName = "⚡金鹰资源站(115ms)").isPanSite,
        )
        // 纯数字品牌必须整词匹配：子串不算
        assertFalse("115 不能命中 5115 的子串", VodPanDetector.detect(siteName = "5115影视").isPanSite)
        assertFalse("115 不能命中 1150 的子串", VodPanDetector.detect(siteName = "1150资源站").isPanSite)
        // 剥掉测速括号后，真正的 115 网盘仍要识别出来
        assertEquals(
            VodPanProvider.PAN115,
            VodPanDetector.detect(siteName = "115网盘(115ms)").provider,
        )
        // 类名里的纯数字品牌同样整词匹配：csp_115 是，csp_1150 不是
        assertEquals(VodPanProvider.PAN115, VodPanDetector.detect(spiderClass = "csp_115").provider)
        assertFalse(VodPanDetector.detect(spiderClass = "csp_1150").isPanSite)
    }

    @Test
    fun `其他写法的测速括号也能剥掉`() {
        // 秒与毫秒都要能剥，否则「天翼影视(2.3s)」这类站名会因品牌词被误判
        assertFalse(VodPanDetector.detect(siteName = "天翼影视(2.3s)").isPanSite)
        assertFalse(VodPanDetector.detect(siteName = "金鹰资源（86毫秒）").isPanSite)
        assertEquals(
            VodPanProvider.QUARK,
            VodPanDetector.detect(siteName = "夸克网盘（86毫秒）").provider,
        )
        // 括号里没有时间单位时不能剥，否则会丢掉真实信息
        assertEquals(
            VodPanProvider.PAN115,
            VodPanDetector.detect(siteName = "金鹰资源(115网盘)").provider,
        )
    }

    @Test
    fun `站名里的品牌泛称组合不算网盘`() {
        // 真实误判样本：品牌词 + 泛称「采集」，实际是普通采集站
        assertFalse(VodPanDetector.detect(siteName = "⚡🎏百度┃采集").isPanSite)
        assertFalse(
            "采集/资源/影视/在线/分享/网盘 这些泛称不能单独作证据",
            VodPanDetector.detect(siteName = "百度资源影视在线分享采集").isPanSite,
        )
        assertFalse(VodPanDetector.detect(siteName = "网盘采集站").isPanSite)
        // 品牌词与「盘」语义词共现时，仍要判为网盘
        assertEquals(VodPanProvider.BAIDU, VodPanDetector.detect(siteName = "百度网盘分享").provider)
        assertEquals(VodPanProvider.BAIDU, VodPanDetector.detect(siteName = "百度盘采集").provider)
        // 地址是机器标识，里面的品牌词直接作为证据
        assertEquals(
            VodPanProvider.QUARK,
            VodPanDetector.detect(siteName = "追剧站", apiUrl = "https://pan.quark.cn/s/abc").provider,
        )
    }

    @Test
    fun `网盘分享类类名仍判为未知网盘`() {
        listOf("csp_PanSearch", "csp_PanWebShare", "csp_AList").forEach { spiderClass ->
            val info = VodPanDetector.detect(spiderClass = spiderClass)
            assertTrue("$spiderClass 必须判为网盘站", info.isPanSite)
            assertEquals("$spiderClass 不能瞎猜品牌", VodPanProvider.UNKNOWN, info.provider)
        }
    }

    @Test
    fun `点播源加载结果按网盘名去重汇总`() {
        val result = VodSourceLoadResult(
            apiList = listOf(
                VodApi(name = "百度站点A", pan = VodPanInfo(VodPanProvider.BAIDU)),
                VodApi(name = "百度站点B", pan = VodPanInfo(VodPanProvider.BAIDU, "站点类名「csp_Bdys」")),
                VodApi(name = "夸克站点", pan = VodPanInfo(VodPanProvider.QUARK)),
                VodApi(name = "普通站点"),
            )
        )

        assertEquals(3, result.panSiteCount)
        assertEquals(listOf("百度网盘", "夸克网盘"), result.panProviderList)
        assertTrue(result.panProviderList.contains("夸克网盘"))
    }

    @Test
    fun `默认不参与搜索的网盘站点仍计入网盘数量`() {
        // 网盘站点被剔除出搜索接口表后，「点播源管理」仍要能显示网盘标记与数量，
        // 否则用户只看到「接口数比站点数少」却找不到原因
        val result = VodSourceLoadResult(
            apiList = listOf(VodApi(name = "普通站点")),
            excludedPanApiList = listOf(
                VodApi(name = "百度站点", pan = VodPanInfo(VodPanProvider.BAIDU)),
                VodApi(name = "玩偶站", pan = VodPanInfo(VodPanProvider.UNKNOWN)),
            ),
        )

        assertEquals(2, result.panSiteCount)
        assertEquals(listOf("百度网盘", "未知网盘"), result.panProviderList)
        assertEquals(1, result.apiList.size)
    }
}
