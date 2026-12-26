package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「站点不可用」原因归类测试
 *
 * 目的是保证用户侧看到的原因分类稳定：真机上出现的是
 * `SpiderUnavailableException: 未找到站点类 csp_AppYsV2`，
 * 这类原因必须被归到「站点类缺失」，而不是被吞进「其它原因」。
 */
class VodSiteIssueClassifierTest {

    @Test
    fun `站点类缺失归为一类`() {
        assertEquals(
            VodSiteIssueCategory.CLASS_MISSING,
            classifyVodSiteIssue(
                "spider 包内没有站点类 com.github.catvod.spider.AppYsV2（可能为加固/加密包，或配置类名与包不匹配）"
            ),
        )
        assertEquals(
            VodSiteIssueCategory.CLASS_MISSING,
            classifyVodSiteIssue("未找到站点类 csp_AppYsV2"),
        )
        assertEquals(
            VodSiteIssueCategory.CLASS_MISSING,
            classifyVodSiteIssue("类缺失 com.github.catvod.spider.X"),
        )
    }

    @Test
    fun `包下载失败归为一类`() {
        assertEquals(
            VodSiteIssueCategory.JAR_DOWNLOAD_FAILED,
            classifyVodSiteIssue("下载 spider 包失败：HTTP 502"),
        )
        assertEquals(
            VodSiteIssueCategory.JAR_DOWNLOAD_FAILED,
            classifyVodSiteIssue("spider 包加载失败：timeout"),
        )
    }

    @Test
    fun `md5 校验失败优先于包下载失败`() {
        assertEquals(
            VodSiteIssueCategory.MD5_MISMATCH,
            classifyVodSiteIssue("spider 包 md5 校验失败（包被替换或为加固壳，拒绝加载）"),
        )
    }

    @Test
    fun `python 与 quickjs 分别归类`() {
        assertEquals(
            VodSiteIssueCategory.PYTHON_UNSUPPORTED,
            classifyVodSiteIssue("python 站点暂不支持（本应用未内置 Python 运行时）"),
        )
        assertEquals(
            VodSiteIssueCategory.QUICKJS_MISSING,
            classifyVodSiteIssue("js 站点暂不可用：当前设备 ABI（arm64-v8a）没有 quickjs 原生库"),
        )
    }

    @Test
    fun `其它原因不误判`() {
        assertEquals(
            VodSiteIssueCategory.OTHER,
            classifyVodSiteIssue("站点 init 超时（8000ms）"),
        )
        assertEquals(
            VodSiteIssueCategory.OTHER,
            classifyVodSiteIssue("searchContent 超时（4000ms）"),
        )
    }

    @Test
    fun `汇总按原因统计并给出信息键提示`() {
        val summary = VodSiteUnavailableSummary(
            listOf(
                VodSiteIssue("站点A", VodSiteIssueCategory.CLASS_MISSING, "没有站点类 X"),
                VodSiteIssue("站点B", VodSiteIssueCategory.CLASS_MISSING, "没有站点类 Y"),
                VodSiteIssue("站点C", VodSiteIssueCategory.MD5_MISMATCH, "md5 校验失败"),
            )
        )

        assertEquals(3, summary.total)
        val line = summary.summaryLine()
        assertTrue("汇总行要给出总数", line.contains("3 个站点不可用"))
        assertTrue("汇总行要按原因统计", line.contains("站点类缺失 2"))
        assertTrue("汇总行要提示信息键入口", line.contains("信息键"))

        val detail = summary.detailText()
        assertTrue("明细要包含站点名", detail.contains("站点A"))
        assertTrue("明细要包含原因分类", detail.contains("md5 校验失败"))
    }

    @Test
    fun `md5 不符仍加载属于告警 不计入站点不可用数量`() {
        val summary = VodSiteUnavailableSummary(
            listOf(
                VodSiteIssue("站点A", VodSiteIssueCategory.CLASS_MISSING, "没有站点类 X"),
                VodSiteIssue(
                    "站点B",
                    VodSiteIssueCategory.MD5_MISMATCH_IGNORED,
                    "md5 不符（声明 ec8ab1… 实际 9f391d…），已忽略校验继续加载",
                ),
            )
        )

        val line = summary.summaryLine()
        assertTrue("不可用数量只统计真正的不可用", line.contains("1 个站点不可用"))
        assertTrue("md5 不符的站点单独作为告警统计", line.contains("1 个站点 md5 不符已忽略校验"))
        assertTrue("告警也要能进明细查看", summary.detailText().contains("md5 不符仍加载"))
    }
}
