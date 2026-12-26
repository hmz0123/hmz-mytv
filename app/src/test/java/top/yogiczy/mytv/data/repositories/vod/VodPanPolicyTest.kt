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
 * 网盘策略测试（站点级过滤 + 线路级可播判定 + 开关状态）
 *
 * 目标策略是「有资源优先、再看质量」：
 * 1. 网盘站点默认不占聚合搜索名额，但仍要能被统计与展示；
 * 2. 起播拦不拦看线路最终拿到的地址，直链照常播，分享链接/空地址才拦。
 */
class VodPanPolicyTest {

    private val baiduPan = VodPanInfo(provider = VodPanProvider.BAIDU, evidence = "站点类名「csp_Bdys」")
    private val normalSite = VodPanInfo.NONE

    /** ==================== 站点级：搜索接口表过滤 ==================== */

    @Test
    fun `默认关闭时网盘站点被剔除出搜索接口表并单独计数`() {
        val apiList = listOf(
            VodApi(name = "普通站点", url = "https://a.example.com/api.php/provide/vod/"),
            VodApi(name = "百度站点", url = "https://b.example.com/api.php/provide/vod/", pan = baiduPan),
            VodApi(name = "夸克站点", url = "https://c.example.com/api.php/provide/vod/",
                pan = VodPanInfo(VodPanProvider.QUARK)),
        )

        val split = VodPanPolicy.splitForSearch(apiList, includePanSites = false)

        assertEquals(1, split.searchable.size)
        assertEquals("普通站点", split.searchable.first().name)
        assertEquals(2, split.excludedPan.size)
        // 过滤只影响「是否参与搜索」，网盘信息本身不能丢（设置页还要显示网盘名）
        assertEquals(
            listOf("百度网盘", "夸克网盘"),
            VodSourceLoadResult(
                apiList = split.searchable,
                excludedPanApiList = split.excludedPan,
            ).panProviderList,
        )
    }

    @Test
    fun `开启后网盘站点进入搜索接口表`() {
        val apiList = listOf(
            VodApi(name = "普通站点", url = "https://a.example.com/api.php/provide/vod/"),
            VodApi(name = "百度站点", url = "https://b.example.com/api.php/provide/vod/", pan = baiduPan),
        )

        val split = VodPanPolicy.splitForSearch(apiList, includePanSites = true)

        assertEquals(2, split.searchable.size)
        assertTrue(split.excludedPan.isEmpty())
        assertEquals(apiList, VodPanPolicy.filterSearchApiList(apiList, includePanSites = true))
    }

    @Test
    fun `普通站点不受开关影响且顺序保持`() {
        val apiList = listOf(
            VodApi(name = "站点A", url = "https://a.example.com/provide/vod/"),
            VodApi(name = "站点B", url = "https://b.example.com/provide/vod/"),
        )

        assertEquals(apiList, VodPanPolicy.filterSearchApiList(apiList, includePanSites = false))
        assertTrue(VodPanPolicy.isSearchable(normalSite, includePanSites = false))
        assertFalse(VodPanPolicy.isSearchable(baiduPan, includePanSites = false))
        assertTrue(VodPanPolicy.isSearchable(baiduPan, includePanSites = true))
    }

    @Test
    fun `过滤说明点明网盘站点默认不参与搜索`() {
        val closedTip = VodPanPolicy.panSearchTip(3, includePanSites = false)
        assertTrue(closedTip.contains("3 个网盘站点"))
        assertTrue(closedTip.contains("默认不参与搜索"))
        assertTrue(closedTip.contains("可在设置中开启"))

        // 没有网盘站点时不拼任何尾巴
        assertEquals("", VodPanPolicy.panSearchTip(0, includePanSites = false))
    }

    /** ==================== 线路级：起播前是否拦截 ==================== */

    @Test
    fun `网盘站点的 http 直链照常播放`() {
        // 有资源优先：站点是网盘站，但线路给出的是可直接解码的媒体直链，就不该拦
        assertFalse(
            VodPanPolicy.needsPanAuthorization(baiduPan, "https://cdn.example.com/a/index.m3u8")
        )
        assertFalse(
            VodPanPolicy.needsPanAuthorization(baiduPan, "http://cdn.example.com/a/movie.mp4?token=1")
        )
        assertFalse(
            VodPanPolicy.needsPanAuthorization(baiduPan, "https://cdn.example.com/a/live.flv#t=10")
        )
        // 无后缀的 http 直链（常见于流媒体网关）也交给播放器尝试
        assertFalse(
            VodPanPolicy.needsPanAuthorization(baiduPan, "https://cdn.example.com/play/12345")
        )
        assertTrue(VodPanPolicy.isDirectMediaUrl("https://cdn.example.com/a/index.m3u8"))
    }

    @Test
    fun `网盘分享链接与空地址需要授权`() {
        listOf(
            "https://pan.baidu.com/s/1abcdef",
            "https://pan.quark.cn/s/abcdef",
            "https://www.aliyundrive.com/s/abcdef",
            "https://cloud.189.cn/t/abcdef",
            "https://pan.xunlei.com/s/abcdef",
            "https://115.com/s/abcdef",
        ).forEach { shareUrl ->
            assertTrue("分享链接应被拦截：$shareUrl", VodPanPolicy.needsPanAuthorization(baiduPan, shareUrl))
            assertTrue("应识别为网盘分享链接：$shareUrl", VodPanPolicy.isPanShareUrl(shareUrl))
        }

        // 空地址：没有可播的东西，走说明面板而不是报「播放失败」
        assertTrue(VodPanPolicy.needsPanAuthorization(baiduPan, ""))
        // 网盘私有协议 / 磁力：只能由网盘 App 处理
        assertTrue(VodPanPolicy.needsPanAuthorization(baiduPan, "pikpak://drive/123"))
        assertTrue(VodPanPolicy.needsPanAuthorization(baiduPan, "magnet:?xt=urn:btih:123"))
    }

    @Test
    fun `非网盘站点不做网盘拦截`() {
        // 普通采集站保持原行为：能不能播交给播放器的失败换线逻辑
        assertFalse(VodPanPolicy.needsPanAuthorization(normalSite, "https://pan.baidu.com/s/1abcdef"))
        assertFalse(VodPanPolicy.needsPanAuthorization(normalSite, ""))
        assertFalse(VodPanPolicy.needsPanAuthorization(normalSite, "https://cdn.example.com/a.m3u8"))
    }

    @Test
    fun `空白地址不算可播剧集`() {
        assertTrue(VodPanPolicy.isPlayableEpisode(normalSite, "https://cdn.example.com/a.m3u8"))
        assertFalse(VodPanPolicy.isPlayableEpisode(normalSite, "  "))
        assertFalse(VodPanPolicy.isPlayableEpisode(baiduPan, "https://pan.quark.cn/s/abcdef"))
    }

    /** ==================== 开关默认值与切换后状态 ==================== */

    @Test
    fun `开关默认关闭且切换后状态正确`() {
        assertFalse("网盘站点必须默认不参与搜索", VodPanSearchSwitch.DEFAULT_ENABLED)

        val closed = VodPanSearchSwitch()
        assertFalse(closed.enabled)

        val opened = closed.toggled()
        assertTrue(opened.enabled)

        assertFalse(opened.toggled().enabled)
        // 与 SP 读出的值保持一致（SP 里也是默认 false）
        assertEquals(opened, VodPanSearchSwitch(enabled = true))
    }
}
