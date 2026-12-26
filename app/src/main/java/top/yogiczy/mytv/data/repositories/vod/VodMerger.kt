package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem

/**
 * 聚合搜索归并算法
 * 多个点播源返回的同一部影片会被归并成一张卡片，卡片下聚合所有可用线路。
 * 归并唯一键 = 清洗后片名 + 年份，清洗规则见 [cleanName]。
 */
object VodMerger {
    /** 括号内容：如「（国语版）」「[HD]」「【高清】」，属于副标题噪声 */
    private val bracketRegex = Regex("[（(\\[【][^）)\\]】]*[）)\\]】]")

    /** 片名末尾的常见后缀噪声（可叠加，循环剥离） */
    private val noiseSuffixRegex = Regex(
        "(第[0-9一二三四五六七八九十百]+[季部期集]|国语版|粤语版|英语版|国语|粤语|中字版|中文字幕|" +
                "未删减版|无删减版|完整版|电影版|正片|高清版|超清|高清|蓝光|4K|1080P|1080p|720P|720p|HD|TC|TS|DVD)$",
        RegexOption.IGNORE_CASE
    )

    /** 空白、标点与符号：归并比对时全部剔除，避免「名侦探柯南」与「名侦探柯南！？」被拆成两张卡片 */
    private val punctuationRegex = Regex("[\\s\\p{P}\\p{S}]+")

    /** 年份提取：源接口返回的年份字段常混入「2023-01-01」「2023年」等写法 */
    private val yearRegex = Regex("\\d{4}")

    /**
     * 清洗片名（仅用于归并比对，不改变界面展示的原始片名）
     * 顺序：去括号内容 → 循环剥离「第X季/国语版/高清」等后缀 → 去掉空白与标点 → 转小写
     */
    fun cleanName(name: String): String {
        var result = name.trim().replace(bracketRegex, "")

        // 后缀可能叠加（如「名侦探柯南 国语版 第1季」），反复剥离直到不再变化
        while (true) {
            val removed = result.replace(noiseSuffixRegex, "").trim()
            if (removed == result || removed.isEmpty()) break
            result = removed
        }

        return result.replace(punctuationRegex, "").lowercase()
    }

    /**
     * 归一化年份：只保留 4 位数字，取不到时返回空串
     */
    fun cleanYear(year: String): String = yearRegex.find(year)?.value.orEmpty()

    /**
     * 归并唯一键：清洗后片名 + 年份
     */
    fun buildKey(name: String, year: String): String = "${cleanName(name)}|${cleanYear(year)}"

    /**
     * 判断一条搜索结果的片名是否真的与关键词相符
     *
     * 为什么需要它：不少采集站的搜索接口在「关键词没有命中」时会返回站内最新的默认片单，
     * 归并后就会呈现出一批与目标影片无关、且每次搜索都完全相同的条目。
     * 这里用清洗后的片名做包含比对，把这类默认片单挡在结果之外。
     */
    fun isTitleMatch(name: String, keyword: String): Boolean {
        val cleanKeyword = cleanName(keyword)
        val cleanItem = cleanName(name)
        if (cleanKeyword.isEmpty() || cleanItem.isEmpty()) return false
        return cleanItem == cleanKeyword ||
                cleanItem.contains(cleanKeyword) ||
                cleanKeyword.contains(cleanItem)
    }

    /**
     * 按相关度排序：完全同名 > 以关键词开头 > 包含关键词，同级保持源返回顺序
     * （稳定排序，保证每次搜索结果顺序一致，不会因为网络返回顺序抖动而跳变）
     */
    fun sortByRelevance(
        itemList: List<VodAggregatedItem>,
        keyword: String,
    ): List<VodAggregatedItem> {
        val cleanKeyword = cleanName(keyword)
        fun rank(item: VodAggregatedItem): Int {
            val cleanItem = cleanName(item.name)
            return when {
                cleanItem == cleanKeyword -> 0
                cleanItem.startsWith(cleanKeyword) -> 1
                cleanItem.contains(cleanKeyword) -> 2
                else -> 3
            }
        }
        return itemList.sortedBy { rank(it) }
    }

    /**
     * 归并点播条目：同一部影片合并为一张卡片，卡片内按接口地址/片单 id 去重线路
     * 输入顺序即卡片顺序，保证结果稳定可复现
     */
    fun merge(itemList: List<VodItem>): List<VodAggregatedItem> {
        val groupMap = LinkedHashMap<String, MutableList<VodItem>>()

        itemList.forEach { item ->
            if (item.name.isBlank()) return@forEach
            groupMap.getOrPut(buildKey(item.name, item.year)) { mutableListOf() }.add(item)
        }

        return groupMap.map { (_, items) ->
            // 同一接口的同一条目只保留一次，避免多个关键词命中时线路重复；
            // spider 站点共用同一个包地址，接口名也要参与去重，否则同一包内不同站点会被合并
            val lines = items.distinctBy { "${it.apiUrl}|${it.apiName}|${it.vodId}|${it.playUrl}" }

            VodAggregatedItem(
                name = items.first().name.trim(),
                year = items.firstOrNull { it.year.isNotBlank() }?.year.orEmpty(),
                poster = items.firstOrNull { it.poster.isNotBlank() }?.poster.orEmpty(),
                remarks = items.firstOrNull { it.remarks.isNotBlank() }?.remarks.orEmpty(),
                description = items.firstOrNull { it.description.isNotBlank() }?.description.orEmpty(),
                lines = lines,
            )
        }
    }
}
