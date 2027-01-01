package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodAggregatedItem

/**
 * 搜索结果的形态/类型分类（纯函数，无 Android 依赖，便于单测）
 *
 * 现有数据只有 contentType（"电影"/"剧集"/""），缺少权威的动漫/综艺字段；
 * 这里先按片名 + 备注关键词识别动漫/综艺，再回退 contentType 区分电影/电视剧，
 * 其余归入「其他」。只用于搜索结果页本地过滤，不改变归并 key 与既有排序逻辑。
 */
enum class VodGenre(val label: String) {
    ALL("全部"),
    MOVIE("电影"),
    TV("电视剧"),
    ANIME("动漫"),
    VARIETY("综艺"),
    OTHER("其他"),
}

/** 过滤胶囊展示项：类型 + 实时数量 */
data class VodGenreTab(
    val genre: VodGenre,
    val count: Int,
)

object VodGenreClassifier {
    /** 动漫信号：动画/番剧/国漫/日漫/OVA 等（命中片名或备注即归入动漫，优先于 contentType） */
    private val animeRegex =
        Regex("动漫|动画|番剧|国漫|日漫|动画片|OVA|OAD|TV动画|剧场版动画", RegexOption.IGNORE_CASE)

    /** 综艺信号：综艺/真人秀/脱口秀/晚会/选秀/访谈 */
    private val varietyRegex =
        Regex("综艺|真人秀|脱口秀|选秀|晚会|访谈", RegexOption.IGNORE_CASE)

    /** 分类判定顺序：动漫 → 综艺 → contentType（电影/剧集）→ 其他 */
    fun classify(item: VodAggregatedItem): VodGenre {
        val text = item.name + " " + item.remarks
        if (animeRegex.containsMatchIn(text)) return VodGenre.ANIME
        if (varietyRegex.containsMatchIn(text)) return VodGenre.VARIETY
        return when (item.contentType.trim()) {
            "电影" -> VodGenre.MOVIE
            "剧集" -> VodGenre.TV
            else -> VodGenre.OTHER
        }
    }

    /**
     * 生成过滤胶囊列表：首位固定「全部」(总数)，其余按固定顺序（电影/电视剧/动漫/综艺/其他）
     * 只保留数量 > 0 的类型，避免空胶囊占位
     */
    fun tabs(items: List<VodAggregatedItem>): List<VodGenreTab> {
        val counts = mutableMapOf<VodGenre, Int>()
        items.forEach { item ->
            val genre = classify(item)
            counts[genre] = (counts[genre] ?: 0) + 1
        }
        val result = mutableListOf(VodGenreTab(VodGenre.ALL, items.size))
        listOf(VodGenre.MOVIE, VodGenre.TV, VodGenre.ANIME, VodGenre.VARIETY, VodGenre.OTHER)
            .forEach { genre ->
                val count = counts[genre] ?: 0
                if (count > 0) result.add(VodGenreTab(genre, count))
            }
        return result
    }

    /** 是否显示整排胶囊：除「全部」外至少存在 2 个有结果的类型才值得筛选（单一类型整排隐藏） */
    fun hasFilterChoices(items: List<VodAggregatedItem>): Boolean =
        tabs(items).count { it.genre != VodGenre.ALL } >= 2

    /** 按类型过滤（零延迟本地过滤，保持原顺序；「全部」返回原列表） */
    fun filter(items: List<VodAggregatedItem>, genre: VodGenre): List<VodAggregatedItem> =
        if (genre == VodGenre.ALL) items else items.filter { classify(it) == genre }

    /**
     * 结果变化后的筛选回退：当前选中的类型仍有结果时保持选中，
     * 否则（例如流式结果重排后该类归零）自动回落到「全部」，保证列表不空
     */
    fun resolveSelection(current: VodGenre, items: List<VodAggregatedItem>): VodGenre {
        if (current == VodGenre.ALL) return VodGenre.ALL
        return if (items.any { classify(it) == current }) current else VodGenre.ALL
    }
}
