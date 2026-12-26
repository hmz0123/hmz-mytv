package top.yogiczy.mytv.data.repositories.vod.parser

import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodSourceType

/**
 * m3u/m3u8 播放列表解析器
 * 该类源没有搜索接口，直接解析出固定片单，关键词过滤由仓库层在本地完成
 */
class M3uVodParser : VodParser {
    override val sourceType = VodSourceType.M3U

    override fun isSupport(url: String, data: String): Boolean =
        data.trimStart().startsWith("#EXTM3U")

    override suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult {
        if (sourceUrl.isBlank()) return VodParseResult(detail = "点播源地址为空")

        return VodParseResult(
            apiList = listOf(
                VodApi(
                    sourceUrl = sourceUrl,
                    name = "M3U列表",
                    url = sourceUrl,
                    type = VodSourceType.M3U,
                )
            ),
            detail = "M3U 播放列表（本地按片名过滤）",
        )
    }

    override fun buildListUrl(api: VodApi, keyword: String, page: Int): String = api.url

    override fun parseVodList(api: VodApi, data: String): List<VodItem> {
        val lines = data.split("\r\n", "\n")
        val itemList = mutableListOf<VodItem>()

        lines.forEachIndexed { index, line ->
            if (!line.startsWith("#EXTINF")) return@forEachIndexed

            val name = line.substringAfter(",", "").trim()
            val url = lines.getOrNull(index + 1)?.trim().orEmpty()
            if (url.isBlank() || url.startsWith("#")) return@forEachIndexed

            itemList.add(
                VodItem(
                    name = name.ifBlank { url },
                    remarks = Regex("group-title=\"(.+?)\"").find(line)?.groupValues?.get(1)
                        ?.trim().orEmpty(),
                    apiUrl = api.url,
                    apiName = api.name,
                    playUrl = url,
                    sourceType = api.type,
                )
            )
        }

        return itemList
    }
}
