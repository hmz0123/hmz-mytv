package top.yogiczy.mytv.data.repositories.iptv.parser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveChannelNameNormalizerTest {

    @Test
    fun normalizeCctvVariantsToSameKey() {
        for (raw in listOf("CCTV1", "CCTV-1", "CCTV-1 综合", "CCTV1新闻综合", "CCTV-1高清")) {
            assertEquals("CCTV1", LiveChannelNameNormalizer.normalize(raw))
        }
        assertEquals("CCTV5+", LiveChannelNameNormalizer.normalize("CCTV-5+ 体育赛事"))
        assertEquals("CCTV16", LiveChannelNameNormalizer.normalize("CCTV16 奥林匹克"))
    }

    @Test
    fun preserveRegionalAndUhdChannels() {
        assertEquals("CCTV4美洲", LiveChannelNameNormalizer.normalize("CCTV-4 America"))
        assertEquals("CCTV4欧洲", LiveChannelNameNormalizer.normalize("CCTV-4 中文国际欧洲"))
        assertEquals("CCTV4", LiveChannelNameNormalizer.normalize("CCTV-4 中文国际"))
        assertEquals("CCTV+ 1", LiveChannelNameNormalizer.normalize("CCTV+ 1"))
        assertEquals("东方卫视4K", LiveChannelNameNormalizer.normalize("看东方4K"))
        assertEquals("东方卫视", LiveChannelNameNormalizer.normalize("东方卫视高清"))
    }

    @Test
    fun normalizeCgtnLanguageAliases() {
        assertEquals("CGTN法语", LiveChannelNameNormalizer.normalize("CGTNFRENCH"))
        assertEquals("CGTN纪录", LiveChannelNameNormalizer.normalize("CGTNDOCUMENTARY"))
        assertEquals("CGTN英语", LiveChannelNameNormalizer.normalize("CGTN-英语"))
    }

    @Test
    fun tvboxParserMergesSameChannelVariantsIntoMultipleLines() = runBlocking {
        val data = """
            更新时间: test,#genre#

            CCTV央视频道,#genre#
            CCTV1,https://a.test/1.m3u8
            CCTV-1 综合,https://b.test/1.m3u8
            CCTV1新闻综合,https://c.test/1.m3u8
            东方卫视4K,https://d.test/4k.m3u8
        """.trimIndent()
        val groups = TvboxIptvParser().parse(data)
        val cctv = groups.first().iptvList.first { it.name == "CCTV1" }
        assertEquals(listOf("https://a.test/1.m3u8", "https://b.test/1.m3u8", "https://c.test/1.m3u8"), cctv.urlList)
        assertEquals("CCTV1", cctv.channelName)
        assertEquals("东方卫视4K", groups.first().iptvList.first { it.name == "东方卫视4K" }.name)
    }
}
