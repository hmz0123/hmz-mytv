package top.yogiczy.mytv.data.repositories.vod

import top.yogiczy.mytv.data.entities.VodAggregatedItem
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.utils.VodTitleYearNormalizer

/**
 * 聚合搜索归并算法
 *
 * 分级清洗：只剥离画质/语言/字幕/片源与「第X集/第X期」分集噪声，
 * 「第X季 / Season N / S2 / 前传 / 番外 / 特别篇 / 电影版」属于作品身份，必须进入 [buildKey]；
 * 两阶段归并：明确年份直接成组，空年份暂挂并回填到同身份的明确年份组，
 * 年份冲突或电影/多集剧形态冲突时禁止合并，回填不更换卡片稳定 key。
 */
object VodMerger {
    /** 括号内容：只有内部全是噪声时才删除（含身份词的括号必须保留） */
    private val bracketRegex = Regex("[（(\\[【][^）)\\]】]*[）)\\]】]")

    /** 画质/语言/字幕/片源噪声词 */
    private const val QUALITY_NOISE =
        "国语版|粤语版|英语版|国语|粤语|中字版|中文字幕|未删减版|无删减版|完整版|正片|" +
                "高清版|超清|高清|蓝光|4K|1080P|720P|HD|TC|TS|DVD"

    /** 第X集/第X期属于分集噪声；第X季是身份，不在此列 */
    private const val EPISODE_NOISE = "第[0-9一二三四五六七八九十百]+[集期]"

    /** 片名末尾可叠加剥离的噪声后缀 */
    private val noiseSuffixRegex = Regex(
        "(?:$QUALITY_NOISE|$EPISODE_NOISE)$",
        RegexOption.IGNORE_CASE,
    )

    /** 括号内是纯噪声（可含空白与标点）才允许整体删除 */
    private val pureNoiseBracketRegex = Regex(
        "^(?:$QUALITY_NOISE|$EPISODE_NOISE|[\\s\\p{P}\\p{S}])+$",
        RegexOption.IGNORE_CASE,
    )

    /** 空白、标点与符号：归并比对时全部剔除 */
    private val punctuationRegex = Regex("[\\s\\p{P}\\p{S}]+")

    /** 括号内纯年份（含可选「年」）：严格同名匹配前先剥离，避免 (2023) 阻塞后续后缀清洗 */
    private val bracketYearRegex = Regex("[（(\\[【]\\s*(?:19\\d{2}|20\\d{2})\\s*年?\\s*[）)\\]】]")

    private fun stripBracketYear(name: String): String = bracketYearRegex.replace(name, "")

    /** 季数身份归一：第2季 / 第二季 / Season 2 / S2 统一成「季2」，避免同季拆卡 */
    private val digitSeasonRegex = Regex("第(\\d+)季")
    private val chineseSeasonRegex = Regex("第([一二三四五六七八九十百]+)季")
    private val englishSeasonRegex = Regex("season(\\d+)", RegexOption.IGNORE_CASE)
    private val shortSeasonRegex = Regex("s(\\d+)$", RegexOption.IGNORE_CASE)

    /** 多集剧信号：remarks 里出现集数/连载信息（含「已完结/完结」这类无前缀的连载收尾标记） */
    private val seriesSignalRegex =
        Regex("更新至|全\\d+集|共\\d+集|第\\d+集|连载|电视剧|剧集|已完结|完结", RegexOption.IGNORE_CASE)

    /** 电影信号：remarks 里出现单集/电影介质信息 */
    private val movieSignalRegex = Regex("正片|电影版|剧场版|蓝光|BD|完整版", RegexOption.IGNORE_CASE)

    /** 海报低清/占位特征：只用于质量分，不发网络请求 */
    private val lowQualityPosterRegex =
        Regex("placeholder|noimage|defaultpic|default|blank|small|thumb|\\d{2,3}x\\d{2,4}", RegexOption.IGNORE_CASE)

    /** 解说/速看短视频特征词（精确词，不含「解说员」这类正常词汇） */
    private const val EXPLANATION_TOKENS =
        "(?:电影|剧情|影视)?解说(?:版)?|速看(?:版)?|几分钟看完|一口气看完"

    /** 片名末尾的解说后缀（允许尾部标点/空白） */
    private val explanationSuffixRegex = Regex("(?:$EXPLANATION_TOKENS)[\\s\\p{P}\\p{S}]*$")

    /**
     * 片名开头的解说前缀：
     * 「一口气看完XXX / 几分钟看完XXX」是长特征词可直接命中；
     「速看 :」「解说 :」这类短词必须跟分隔符，避免误伤「速看星球」「解说员」等正片
     */
    private val explanationPrefixRegex = Regex(
        "^(?:一口气看完|几分钟看完)|^(?:(?:电影|剧情|影视)?解说|速看(?:版)?)[：:《》\\s\\-]+"
    )

    /** 括号内精确的解说特征词，如「(电影解说)」 */
    private val explanationTokenRegex = Regex("^(?:$EXPLANATION_TOKENS)$")

    /** 关键词本身带解说意图时不启用过滤 */
    private val explanationIntentRegex = Regex("解说|速看|几分钟看完|一口气看完")

    /**
     * 清洗片名（仅用于归并比对，不改变界面展示的原始片名）
     * 顺序：删除纯噪声括号 → 循环剥离画质/语言/集数后缀 → 去标点空白 → 季数身份归一 → 小写
     */
    fun cleanName(name: String): String {
        // 先按统一口径剥书名号与末尾粘连年份，保证「《美丽人生1997》」与「美丽人生」同键
        var result = bracketRegex.replace(VodTitleYearNormalizer.splitTitleYear(name).first.trim()) { match ->
            val inner = match.value.substring(1, match.value.length - 1).trim()
            // 含「番外」「前传」「特别篇」等身份词的括号原样保留
            if (inner.isEmpty() || pureNoiseBracketRegex.matchEntire(inner) != null) "" else match.value
        }

        // 后缀可能叠加（如「名侦探柯南 国语版 第1集」），反复剥离直到不再变化
        while (true) {
            val removed = result.replace(noiseSuffixRegex, "").trim()
            if (removed == result || removed.isEmpty()) break
            result = removed
        }

        return normalizeSeason(result.replace(punctuationRegex, "").lowercase())
    }

    /** 把第X季 / Season N / S2 归一成「季N」，作为身份标识留在清洗结果里 */
    private fun normalizeSeason(text: String): String {
        var result = digitSeasonRegex.replace(text) { "季${it.groupValues[1]}" }
        result = chineseSeasonRegex.replace(result) { "季${chineseNumber(it.groupValues[1])}" }
        result = englishSeasonRegex.replace(result) { "季${it.groupValues[1]}" }
        return shortSeasonRegex.replace(result) { "季${it.groupValues[1]}" }
    }

    /** 中文季数转阿拉伯数字，覆盖常见一~二十写法 */
    private fun chineseNumber(text: String): String {
        val single = mapOf(
            '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5,
            '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        single[text.singleOrNull()]?.let { return it.toString() }
        val tenIndex = text.indexOf('十')
        if (tenIndex >= 0) {
            val head = if (tenIndex == 0) 1 else single[text[0]] ?: 1
            val tail = text.getOrNull(tenIndex + 1)?.let { single[it] ?: 0 } ?: 0
            return (head * 10 + tail).toString()
        }
        return text
    }

    /**
     * 归一化年份：只认 1900~2099 的 4 位数字，取不到时返回空串
     * 纯函数下沉到 [VodTitleYearNormalizer]，供 entities 的收藏/历史键复用同一口径
     */
    fun cleanYear(year: String): String = VodTitleYearNormalizer.cleanYear(year)

    /**
     * 归并唯一键：清洗后片名（含季数/番外等身份） + 年份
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
     * 严格同名保护：命中严格同名时豁免解说/预告/花絮等易误杀启发式过滤
     * 年份锚点与电影/剧集形态安全闸门不受影响，仍由 [isCompatibleSubLine] 严格校验
     */
    fun shouldApplyHeuristicFilters(name: String, keyword: String?): Boolean {
        val strictKeyword = keyword?.trim().orEmpty()
        if (strictKeyword.isEmpty()) return true
        return !isStrictTitleMatch(name, strictKeyword)
    }

    /**
     * 单站内部严格同名优先（稳定排序）：严格同名条目排到最前，其余保持源站返回顺序
     */
    fun prioritizeStrictItems(items: List<VodItem>, keyword: String?): List<VodItem> {
        val strictKeyword = keyword?.trim().orEmpty()
        if (strictKeyword.isEmpty()) return items
        return items.sortedBy { if (isStrictTitleMatch(it.name, strictKeyword)) 0 else 1 }
    }

    /**
     * 严格同名匹配（纯函数，可单测）
     *
     * 清洗书名号 / 括号年份 / 画质语言后缀后与关键词完全一致才算匹配：
     * 搜「狂飙」保留《狂飙》《狂飙(2023)》《狂飙(2023) 4K》，剔除《狂飙支队》《狂飙 第一季》等衍生/异身份片名。
     * 额外剥离括号年份只在匹配时生效，不改变归并使用的 [cleanName] 语义。
     */
    fun isStrictTitleMatch(name: String, keyword: String): Boolean {
        val cleanKeyword = cleanName(stripBracketYear(keyword))
        val cleanItem = cleanName(stripBracketYear(name))
        if (cleanKeyword.isEmpty() || cleanItem.isEmpty()) return false
        return cleanItem == cleanKeyword
    }

    /**
     * 同清洗片名卡片的稳定次序：
     * 年份新→旧（空年份置后）→ 线路总数降序 → 剧集完整性（全集 > 更新中 > 其他 > 未知）
     * → 最大集数降序 → 稳定 key 兜底，保证同片名异年作品各自成卡且顺序不随源到达顺序抖动。
     */
    private val sameIdentityOrder = compareBy<VodAggregatedItem> { item ->
        -(cleanYear(item.year).toIntOrNull() ?: -1)
    }.thenByDescending { it.lineCount }
        .thenByDescending { completenessRank(it) }
        .thenByDescending { it.maxEpisodeCount }
        .thenBy { it.stableKey }

    /** 剧集完整性档位：全N集/共N集 > 更新至N集/第N集 > 正片/电影/其他 > 未知 */
    private fun completenessRank(item: VodAggregatedItem): Int {
        val hint = item.episodeHint.trim()
        return when {
            hint.startsWith("全") || hint.startsWith("共") ||
                    completeEpisodeRegex.containsMatchIn(hint) -> 3
            hint.startsWith("更新至") || hint.startsWith("第") ||
                    updatingEpisodeRegex.containsMatchIn(hint) -> 2
            hint.isNotBlank() || item.contentType.isNotBlank() -> 1
            else -> 0
        }
    }

    /** 仅在同清洗片名内部按 [sameIdentityOrder] 排序，不同片名保持原相对顺序 */
    private fun sortWithinIdentity(items: List<VodAggregatedItem>): List<VodAggregatedItem> =
        items.groupBy { cleanName(it.name) }.values.flatMap { group ->
            if (group.size <= 1) group else group.sortedWith(sameIdentityOrder)
        }

    /**
     * 按相关度排序：完全同名 > 以关键词开头 > 包含关键词；
     * 同匹配度下同清洗片名卡片按年份新→旧、线路总数降序、剧集完整性稳定排序，
     * 不同片名保持源返回顺序（稳定排序，避免结果顺序抖动）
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
        val ranked = itemList.sortedWith(compareBy<VodAggregatedItem> { rank(it) })
        return sortWithinIdentity(ranked)
    }

    /** 作品形态：只有明确的电影/多集剧信号才参与冲突判定 */
    enum class VodForm { UNKNOWN, MOVIE, SERIES }

    /** 集数提示：从 remarks 提取「全50集 / 共30集 / 更新至12集 / 第12集」 */
    private val episodeCountRegex = Regex("(?:全|共|更新至|第)?(\\d+)[集期]")

    /** 完整集数信号：全N集 / 共N集 */
    private val completeEpisodeRegex = Regex("(?:全|共)(\\d+)[集期]")

    /** 更新进度信号：更新至N集 / 更新至第N集 */
    private val updatingEpisodeRegex = Regex("更新至(?:第)?(\\d+)[集期]")

    private fun episodeCountOf(remarks: String): Int =
        episodeCountRegex.findAll(remarks).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 0

    /** 形态信号：集数/连载信息优先，其次单集/电影介质信息 */
    fun formOf(item: VodItem): VodForm = when {
        seriesSignalRegex.containsMatchIn(item.remarks) || episodeCountOf(item.remarks) > 2 -> VodForm.SERIES
        movieSignalRegex.containsMatchIn(item.remarks) -> VodForm.MOVIE
        else -> VodForm.UNKNOWN
    }

    /**
     * 是否明确为电影或单集条目（纯函数，可单测）
     *
     * 搜索页线路直链秒开的判定：集数 1~2，或命中电影信号且不含多集/剧集信号才算明确；
     * 含剧集信号或未知形态一律返回 false，交给详情解析补全分集，避免多集剧集走直链秒开丢分集
     */
    fun isExplicitMovieOrSingle(item: VodItem): Boolean {
        val epCount = episodeCountOf(item.remarks)
        if (epCount in 1..2) return true
        if (epCount > 2 || seriesSignalRegex.containsMatchIn(item.remarks)) return false
        return movieSignalRegex.containsMatchIn(item.remarks)
    }

    /**
     * 同源多播放组匹配（纯函数，可单测）
     *
     * 一条来源线路的详情接口可能解析出多个播放组（如 1 集预告组 + 8 集主组），
     * 播放组名称都包含同一来源名，不能直接取首条；优先备注集数精确匹配，其次分集数最多，平手保持原顺序
     */
    fun pickMatchedPlayLine(playLines: List<VodPlayLine>, item: VodItem): VodPlayLine? {
        val matched = playLines.filter { playLine ->
            (item.apiName.isNotBlank() && playLine.name.contains(item.apiName, ignoreCase = true)) ||
                    (item.apiUrl.isNotBlank() && playLine.name.contains(item.apiUrl, ignoreCase = true))
        }
        if (matched.isEmpty()) return null

        val expectedEpisodeCount = episodeCountOf(item.remarks)
        return matched.sortedWith(
            compareBy<VodPlayLine> { line ->
                if (expectedEpisodeCount > 0 && line.episodes.size == expectedEpisodeCount) 0 else 1
            }.thenByDescending { it.episodes.size }
        ).first()
    }

    /**
     * 聚合卡片集约提示（纯函数，可单测）
     *
     * 从全部合法线路备注提取，优先级：完整集数（全N集/共N集，取最大N）→ 更新进度（更新至N集，取最大N）
     * → 其余集数（第N集，仅当 N>1 时格式化为「更新至第N集」避免误以为单集）；均无集数时回落「正片」
     */
    fun episodeHintOf(lines: List<VodItem>): String {
        if (lines.isEmpty()) return ""

        val completeMax = lines.mapNotNull { item ->
            completeEpisodeRegex.find(item.remarks)?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull()
        if (completeMax != null) return "全${completeMax}集"

        val updatingMax = lines.mapNotNull { item ->
            updatingEpisodeRegex.find(item.remarks)?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull()
        if (updatingMax != null) return "更新至${updatingMax}集"

        val numberedMax = lines.mapNotNull { item ->
            episodeCountRegex.findAll(item.remarks)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .maxOrNull()
        }.maxOrNull()
        if (numberedMax != null) {
            return if (numberedMax <= 1) "第${numberedMax}集" else "更新至第${numberedMax}集"
        }

        return if (lines.any { movieSignalRegex.containsMatchIn(it.remarks) }) "正片" else ""
    }

    /** 形态冲突：电影与多集剧不能合并；未知形态视为可合并 */
    private fun isFormConflict(a: VodForm, b: VodForm): Boolean =
        a != VodForm.UNKNOWN && b != VodForm.UNKNOWN && a != b

    /** 详情页按内容类型筛选候选卡片：电影目标排除剧集卡，剧集目标排除电影卡 */
    fun isFormCompatible(item: VodAggregatedItem, contentType: String?): Boolean =
        when (contentType?.trim()) {
            "电影" -> item.contentType != "剧集"
            "剧集" -> item.contentType != "电影"
            else -> true
        }

    /**
     * 目标卡片选择（纯函数，可单测）
     *
     * 背景：同名作品常同时存在「1987 电影」与「1987 电视剧」两张卡片，并发搜索下谁先返回谁排前面；
     * 只按年份挑选会让先到的同名剧集卡抢走目标（真机《末代皇帝》点豆瓣 TOP250 落到 28 集剧集）。
     *
     * 优先级（严格四级，同级保持到达顺序）：
     * 1. 年份匹配 且 形态兼容（电影目标下再优先卡片 contentType=="电影"）
     * 2. 形态兼容
     * 3. 年份匹配
     * 4. 片名最短回退
     *
     * @param candidates 聚合搜索结果（未按目标过滤）
     * @param keyword 目标片名
     * @param targetYear 目标年份（豆瓣卡片自带，可为空）
     * @param contentType 目标形态（"电影" / "剧集" / null）
     */
    fun selectTargetCard(
        candidates: List<VodAggregatedItem>,
        keyword: String,
        targetYear: String? = null,
        contentType: String? = null,
    ): VodAggregatedItem? =
        selectTargetCandidates(candidates, keyword, targetYear, contentType, limit = 1).firstOrNull()

    /**
     * 目标候选卡列表（纯函数，可单测）
     *
     * 首个元素即 [selectTargetCard] 的结果；其余按同优先级顺延，供「首卡降级时顺延再试」使用。
     * 候选可见性不变量：与搜索页同口径 [isTitleMatch] 取全集，搜索页能展示的同名卡详情页都必须能进候选池；
     * 精确片名、年份、形态只用于排序降权，绝不整卡剔除。
     *
     * 电影目标严格优先级（同档内：年份匹配 > 空年份 > 异年；精确片名匹配优先）：
     * 显式电影卡 → 同名未知形态卡 → 剧集卡；
     * 非电影目标：形态兼容卡优先，其次年份/片名匹配。
     *
     * @param limit 最多返回几张候选卡（首卡 + 顺延张数）
     */
    fun selectTargetCandidates(
        candidates: List<VodAggregatedItem>,
        keyword: String,
        targetYear: String? = null,
        contentType: String? = null,
        limit: Int = 1,
    ): List<VodAggregatedItem> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val cleanKeyword = cleanName(keyword)
        // 与搜索页过滤完全一致（isTitleMatch）：不再因清洗后片名多出后缀而把卡片硬剔除
        val nameMatches = candidates.filter { isTitleMatch(it.name, keyword) }
        if (nameMatches.isEmpty()) return emptyList()

        val year = cleanYear(targetYear.orEmpty())
        val trimmedType = contentType?.trim()
        val isMovie = trimmedType == "电影"

        fun yearRank(item: VodAggregatedItem): Int {
            if (year.isEmpty()) return 0
            val itemYear = cleanYear(item.year)
            return when {
                itemYear == year -> 0
                itemYear.isEmpty() -> 1
                else -> 2
            }
        }

        fun exactNameRank(item: VodAggregatedItem): Int =
            if (cleanName(item.name) == cleanKeyword) 0 else 1

        fun formRank(item: VodAggregatedItem): Int = if (isMovie) {
            when (item.contentType?.trim()) {
                "电影" -> 0
                "剧集" -> 2
                else -> 1
            }
        } else {
            if (isFormCompatible(item, contentType)) 0 else 1
        }

        // 稳定排序：同级保持到达顺序（sortedWith 为稳定排序）
        val ordered = nameMatches.sortedWith(
            compareBy<VodAggregatedItem> { formRank(it) }
                .thenBy { yearRank(it) }
                .thenBy { exactNameRank(it) }
        )
        return ordered.take(limit)
    }

    /**
     * 搜索结果按目标「年份 + 形态」置顶（纯函数，可单测）
     *
     * 不删除任何卡片，只调整顺序：双重匹配置顶 → 形态匹配 → 年份匹配 → 其余保持相关度次序。
     * @param itemList 已按相关度排好序的结果列表
     */
    fun sortByTargetMatch(
        itemList: List<VodAggregatedItem>,
        targetYear: String? = null,
        contentType: String? = null,
    ): List<VodAggregatedItem> {
        val year = cleanYear(targetYear.orEmpty())
        val trimmedType = contentType?.trim()
        if (year.isEmpty() && trimmedType.isNullOrEmpty()) return itemList

        fun yearMatched(item: VodAggregatedItem): Boolean =
            year.isNotEmpty() && cleanYear(item.year) == year
        fun formCompatible(item: VodAggregatedItem): Boolean = isFormCompatible(item, contentType)

        // 稳定排序：rank 相同则保持原相关度次序（sortedWith 为稳定排序）
        return itemList.sortedWith(
            compareBy<VodAggregatedItem> { item ->
                when {
                    yearMatched(item) && formCompatible(item) -> 0
                    formCompatible(item) -> 1
                    yearMatched(item) -> 2
                    else -> 3
                }
            }
        )
    }

    /**
     * 线路展示档位（纯函数）：
     * 0 目标年份明确匹配且非多集剧 → 1 单集正片（≤2 集/电影信号） → 2 未知形态
     * → 3 多集剧（>2 集或集数信号） → 4 不同年份沉底
     */
    fun lineDisplayRank(item: VodItem, targetYear: String?): Int {
        val year = cleanYear(item.year)
        val target = cleanYear(targetYear.orEmpty())
        if (target.isNotEmpty() && year.isNotEmpty() && year != target) return 4

        val series = formOf(item) == VodForm.SERIES || episodeCountOf(item.remarks) > 2
        val movie = formOf(item) == VodForm.MOVIE || episodeCountOf(item.remarks) in 1..2
        return when {
            target.isNotEmpty() && year == target && !series -> 0
            movie -> 1
            series -> 3
            else -> 2
        }
    }

    /** 线路默认展示顺序：四档稳定排序，同级保持来源到达顺序 */
    fun sortLinesForDisplay(lines: List<VodItem>, targetYear: String? = null): List<VodItem> =
        lines.sortedWith(compareBy { lineDisplayRank(it, targetYear) })

    /**
     * 详情页拉取分集前的线路预排序（纯函数，可单测）
     *
     * 背景：同一张聚合卡片里线路按源到达顺序排列，`take(N)` 截断时正片源可能排在第 N 条之后，
     * 详情页就永远拉不到正片（真机《末代皇帝》）。这里在截断前先按目标形态/年份预排序：
     * - 电影目标：remarks 含正片/电影信号或集数 ≤2 的源排最前，剧集信号排后，异年沉底；
     * - 非电影目标沿用 [sortLinesForDisplay] 口径；
     * - 稳定排序，同级保持源到达顺序。
     */
    fun sortLinesForTarget(
        lines: List<VodItem>,
        targetYear: String? = null,
        contentType: String? = null,
    ): List<VodItem> {
        if (lines.isEmpty()) return lines
        if (contentType?.trim() != "电影") return sortLinesForDisplay(lines, targetYear)

        val target = cleanYear(targetYear.orEmpty())
        fun rank(item: VodItem): Int {
            val year = cleanYear(item.year)
            val yearMismatch = target.isNotEmpty() && year.isNotEmpty() && year != target
            if (yearMismatch) return 4

            // 先按集数判定形态：1~2 集或明确电影介质即视为电影正片；
            // 仅 >2 集或「无集数但命中剧集信号」才视为剧集，避免「全1集」被剧集正则误判沉底
            val epCount = episodeCountOf(item.remarks)
            val form = formOf(item)
            val isMovieFeature = epCount in 1..2 || form == VodForm.MOVIE
            val isSeries = epCount > 2 || (epCount == 0 && form == VodForm.SERIES)
            return when {
                isMovieFeature && !isSeries -> if (target.isNotEmpty() && year == target) 0 else 1
                isSeries -> 3
                else -> 2
            }
        }
        return lines.sortedWith(compareBy { rank(it) })
    }

    /** 线路去重 key（与 VodMerger.merge 及搜索页线路列表一致） */
    fun lineKeyOf(item: VodItem): String = "${item.apiUrl}|${item.apiName}|${item.vodId}|${item.playUrl}"

    /** 非正片干扰特征：预告 / 花絮 / 彩蛋 / 速看 / 解说类短视频 */
    // 解说类由 isExplanationEntry 精准判定，这里不写泛化的「解说」以免误伤「解说员」等正片
    private val nonFeatureSignalRegex =
        Regex("预告片|预告|花絮|彩蛋|片花|速看|几分钟看完|一口气看完", RegexOption.IGNORE_CASE)

    /** 身份词：子线路比主组多出这些词就属于另一部作品 */
    private val identitySignalRegex = Regex(
        "前传|番外|特别篇|电影版|剧场版|第[0-9一二三四五六七八九十百]+季|season\\s*\\d+|s\\d+$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 子线路二次严格校验（聚合搜索展示多条线路时逐条复核）
     *
     * ① 标题：`cleanName` 与主组完全一致，无额外身份词，且不是解说/预告/花絮类干扰条目；
     * ② 年份：主组已有明确锚点年份时，子线路年份非空且不同一律丢弃（空年份按既有回填闸门放行）；
     * ③ 形态：主组为电影/正片时丢弃 >2 集或带集数信号线路；剧集组丢弃明确电影介质单集线路。
     */
    fun isCompatibleSubLine(
        entry: VodItem,
        groupTitle: String,
        groupYear: String,
        groupForm: VodForm,
        strictKeyword: String? = null,
    ): Boolean {
        val title = cleanName(groupTitle)
        if (title.isBlank() || cleanName(entry.name) != title) return false
        if (identitySignalRegex.containsMatchIn(entry.name) &&
            !identitySignalRegex.containsMatchIn(groupTitle)
        ) return false
        if (shouldApplyHeuristicFilters(entry.name, strictKeyword) &&
            (isExplanationEntry(entry.name) || nonFeatureSignalRegex.containsMatchIn(entry.name))
        ) return false

        val year = cleanYear(entry.year)
        val anchor = cleanYear(groupYear)
        if (anchor.isNotEmpty() && year.isNotEmpty() && year != anchor) return false

        val series = formOf(entry) == VodForm.SERIES || episodeCountOf(entry.remarks) > 2
        val movie = formOf(entry) == VodForm.MOVIE || episodeCountOf(entry.remarks) in 1..2
        return when (groupForm) {
            VodForm.MOVIE -> !series
            VodForm.SERIES -> !movie
            VodForm.UNKNOWN -> true
        }
    }

    /** 入列前二次拦截：只保留能被 [merge] 采纳为有效子线路的新条目 */
    fun acceptedSubLines(
        accumulated: List<VodItem>,
        incoming: List<VodItem>,
        strictKeyword: String? = null,
    ): List<VodItem> {
        if (incoming.isEmpty()) return emptyList()
        val validKeys = merge(accumulated + incoming, strictKeyword)
            .flatMap { group -> group.lines.map(::lineKeyOf) }
            .toSet()
        return incoming.filter { lineKeyOf(it) in validKeys }
    }

    /** 归并组：key 一旦创建就不再变化，保证流式回填时卡片焦点稳定 */
    private class MergeGroup(
        val key: String,
        val groupYear: String,
        var form: VodForm,
        val items: MutableList<VodItem> = mutableListOf(),
    )

    /**
     * 单条展示质量分：明确年份、与锚点年份一致、非占位高清海报、简介长度、remarks 完整度
     * 同分时 maxByOrNull 保留先到的条目，保证每次快照结果一致
     */
    private fun qualityOf(item: VodItem, groupYear: String): Int {
        var score = 0
        if (cleanYear(item.year).isNotEmpty()) score += 40
        // 与分组锚点年份一致才当主条目，避免同名异年串片抢占海报/年份展示
        if (groupYear.isNotEmpty() && cleanYear(item.year) == groupYear) score += 25
        if (item.poster.isNotBlank() && !lowQualityPosterRegex.containsMatchIn(item.poster)) score += 30
        score += minOf(item.description.trim().length / 10, 10)
        if (item.remarks.isNotBlank()) score += 5
        return score
    }

    /**
     * 归并点播条目（两阶段，输入顺序即卡片顺序）
     *
     * 阶段一：按身份取「首条出现年份」作为锚点，锚点年份组用稳定 key `身份|锚点年份`；
     * 阶段二：空年份条目仅在「同身份唯一明确年份组 + 形态信号不冲突」时回填主组（不新建卡片、不改 key），
     * 否则独立成 `身份||pending` 卡片；年份与锚点不同或形态冲突时另起一组。
     * 这样既能让「空年份先到、明确年份后到」原地补上年份，又不会让无关短片/剧集混入同一张海报。
     */
    fun merge(itemList: List<VodItem>, strictKeyword: String? = null): List<VodAggregatedItem> {
        // 身份 → 首条出现的年份（决定该身份主组的稳定 key，后续快照不会变）
        // 首条为空年份时，再用第一条明确年份做分组依据，保证不同年份仍被隔离
        val anchorMap = LinkedHashMap<String, String>()
        val firstExplicitYearMap = HashMap<String, String>()
        val explicitYearSetMap = HashMap<String, MutableSet<String>>()
        itemList.forEach { item ->
            val identity = cleanName(item.name)
            if (identity.isBlank()) return@forEach
            if (!anchorMap.containsKey(identity)) anchorMap[identity] = cleanYear(item.year)
            val year = cleanYear(item.year)
            if (year.isNotEmpty()) {
                if (!firstExplicitYearMap.containsKey(identity)) firstExplicitYearMap[identity] = year
                explicitYearSetMap.getOrPut(identity) { mutableSetOf() }.add(year)
            }
        }

        // 主组（唯一明确年份组）的形态信号：空年份条目回填时据此做电影/剧集互斥
        val primaryFormMap = HashMap<String, VodForm>()
        itemList.forEach { item ->
            val identity = cleanName(item.name)
            val year = cleanYear(item.year)
            if (identity.isBlank() || year.isEmpty()) return@forEach
            val groupYear = anchorMap[identity].orEmpty().ifEmpty {
                firstExplicitYearMap[identity].orEmpty()
            }
            if (year == groupYear && !primaryFormMap.containsKey(identity)) {
                val form = formOf(item)
                if (form != VodForm.UNKNOWN) primaryFormMap[identity] = form
            }
        }

        val buckets = LinkedHashMap<String, MutableList<MergeGroup>>()
        itemList.forEach { item ->
            if (item.name.isBlank()) return@forEach
            val identity = cleanName(item.name)
            if (identity.isBlank()) return@forEach

            val anchor = anchorMap[identity].orEmpty()
            val year = cleanYear(item.year)
            val groupYear = anchor.ifEmpty { firstExplicitYearMap[identity].orEmpty() }
            val form = formOf(item)
            // 空年份回填闸门：仅同身份存在唯一明确年份组且形态信号不冲突时才允许回填
            val uniqueExplicitYear = explicitYearSetMap[identity]?.size == 1
            val canBackfill = year.isEmpty() && groupYear.isNotEmpty() && uniqueExplicitYear &&
                    !isFormConflict(primaryFormMap[identity] ?: VodForm.UNKNOWN, form)
            val pendingKey = "$identity||pending"
            val bucketKey = when {
                year.isNotEmpty() && groupYear.isNotEmpty() && year != groupYear -> "$identity|$year"
                year.isEmpty() && !canBackfill && groupYear.isNotEmpty() -> pendingKey
                else -> "$identity|$anchor"
            }
            // 异年桶必须使用自身年份做子线路年份复核，否则会被锚点年份拦截导致整桶线路丢失
            val keyGroupYear = when {
                bucketKey == pendingKey -> ""
                year.isNotEmpty() && year != groupYear -> year
                else -> groupYear
            }

            val groupList = buckets.getOrPut(bucketKey) { mutableListOf() }
            val group = groupList.firstOrNull { !isFormConflict(it.form, form) }
            if (group != null) {
                group.items.add(item)
                if (group.form == VodForm.UNKNOWN) group.form = form
            } else {
                // 形态冲突时给后到的一组加后缀，先到的组保持原 key
                val key = if (groupList.isEmpty()) bucketKey else "$bucketKey|${form.name.lowercase()}"
                groupList.add(MergeGroup(key, keyGroupYear, form, mutableListOf(item)))
            }
        }

        val merged = buckets.values.flatten().map { group ->
            // 展示字段整体取自质量最高的主条目，避免「A 年份 + B 海报 + C 简介」拼装错位
            val main = group.items.maxByOrNull { qualityOf(it, group.groupYear) } ?: group.items.first()
            val maxEpisodeCount = group.items.maxOfOrNull { episodeCountOf(it.remarks) } ?: 0
            val forms = group.items.map { formOf(it) }
            val groupForm = when {
                forms.any { it == VodForm.SERIES } || maxEpisodeCount > 2 -> VodForm.SERIES
                forms.any { it == VodForm.MOVIE } -> VodForm.MOVIE
                else -> VodForm.UNKNOWN
            }
            val contentTypeHint = when (groupForm) {
                VodForm.SERIES -> "剧集"
                VodForm.MOVIE -> "电影"
                VodForm.UNKNOWN -> ""
            }
            // 双重拦截之一：组装最终线路前逐条复核标题/年份/形态，再去重
            val lines = group.items
                .filter { isCompatibleSubLine(it, main.name, group.groupYear, groupForm, strictKeyword) }
                .distinctBy { lineKeyOf(it) }
            // 只把最终展示线路的形态提示外显，避免被拦截的干扰线路污染副标题
            val acceptedMaxEpisodeCount = lines.maxOfOrNull { episodeCountOf(it.remarks) } ?: 0
            val episodeHint = episodeHintOf(lines)

            VodAggregatedItem(
                name = main.name.trim(),
                year = cleanYear(main.year),
                poster = main.poster,
                remarks = main.remarks,
                description = main.description,
                // 评分取主条目；主条目无评分时回退组内首个有效评分线路
                rating = main.rating.ifBlank {
                    lines.firstOrNull { it.rating.isNotBlank() }?.rating.orEmpty()
                },
                lines = lines,
                mergeKey = group.key,
                contentType = contentTypeHint,
                maxEpisodeCount = acceptedMaxEpisodeCount,
                episodeHint = episodeHint,
            )
        }
        return sortWithinIdentity(merged)
    }

    /**
     * 是否为「影视解说/速看」短视频条目
     *
     * 只认片名首/尾或括号内的精确特征词；片名中间的正常词汇（如「解说员」）不算。
     */
    fun isExplanationEntry(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false

        val bracketHit = bracketRegex.findAll(trimmed).any { match ->
            val inner = match.value.substring(1, match.value.length - 1).trim()
            explanationTokenRegex.matchEntire(inner) != null
        }
        if (bracketHit) return true

        val plain = bracketRegex.replace(trimmed, "").trim()
        return explanationSuffixRegex.containsMatchIn(plain) ||
                explanationPrefixRegex.containsMatchIn(plain)
    }

    /** 关键词本身带解说意图时不启用解说过滤 */
    fun hasExplanationIntent(keyword: String): Boolean =
        explanationIntentRegex.containsMatchIn(keyword)

    /** 是否应把该条目当作解说干扰项过滤掉 */
    fun shouldFilterExplanation(name: String, keyword: String): Boolean =
        !hasExplanationIntent(keyword) && isExplanationEntry(name)
}
