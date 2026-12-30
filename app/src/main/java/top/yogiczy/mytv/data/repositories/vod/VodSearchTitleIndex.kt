package top.yogiczy.mytv.data.repositories.vod

import android.os.Build
import androidx.annotation.RequiresApi
import top.yogiczy.mytv.ui.utils.SP
import java.util.concurrent.ConcurrentHashMap

/**
 * 点播搜索「拼音首字母」索引
 *
 * 遥控器软键盘只能敲字母，而豆瓣海报墙/采集站片名几乎全是中文，
 * 因此内置一份高频影视词库（片名 + 拼音首字母），用户敲 "mztkn" 即可命中《名侦探柯南》；
 * 外部片名（豆瓣海报墙、收藏、历史）在系统支持时用 ICU 的 Han-Latin 音译实时算首字母，
 * 不引入任何新依赖。输入中文时不做处理，直接交给原有搜索链路。
 */
object VodSearchTitleIndex {
    /**
     * 内置高频影视词库：片名 to 拼音首字母（数字原样保留，如「流浪地球2」→ lldq2）
     * 仅用于输入提示，命中后仍会把中文片名交给聚合搜索，因此不追求词库无限大
     */
    private val BUILTIN_TITLE_LIST: List<Pair<String, String>> = listOf(
        "名侦探柯南" to "mztkn",
        "流浪地球" to "lldq",
        "流浪地球2" to "lldq2",
        "三体" to "st",
        "狂飙" to "kb",
        "漫长的季节" to "mcdjj",
        "隐秘的角落" to "ymdjl",
        "沉默的真相" to "cmdzx",
        "白夜追凶" to "byzx",
        "无证之罪" to "wzzz",
        "庆余年" to "qyn",
        "庆余年2" to "qyn2",
        "甄嬛传" to "zhz",
        "琅琊榜" to "lyb",
        "伪装者" to "wzz",
        "山海情" to "shq",
        "觉醒年代" to "jxnd",
        "人世间" to "rsj",
        "都挺好" to "dth",
        "长安十二时辰" to "caessc",
        "陈情令" to "cql",
        "苍兰诀" to "clj",
        "长相思" to "cxs",
        "莲花楼" to "lhl",
        "长风渡" to "cfd",
        "卿卿日常" to "qqrc",
        "开端" to "kd",
        "隐秘而伟大" to "ymewd",
        "雪中悍刀行" to "xzhdx",
        "星汉灿烂" to "xhcl",
        "梦华录" to "mhl",
        "香蜜沉沉烬如霜" to "xmccjrs",
        "楚乔传" to "cqz",
        "花千骨" to "hqg",
        "步步惊心" to "bbjx",
        "士兵突击" to "sbtj",
        "亮剑" to "lj",
        "三国演义" to "sgyy",
        "水浒传" to "shz",
        "西游记" to "xyj",
        "红楼梦" to "hlm",
        "武林外传" to "wlwz",
        "爱情公寓" to "aqgy",
        "中国奇谭" to "zgqt",
        "火影忍者" to "hyrz",
        "海贼王" to "hzw",
        "进击的巨人" to "jjdjr",
        "鬼灭之刃" to "gmzr",
        "咒术回战" to "zshz",
        "间谍过家家" to "jdgjj",
        "灌篮高手" to "glgs",
        "龙珠" to "lz",
        "蜡笔小新" to "lbxx",
        "哆啦A梦" to "dlam",
        "千与千寻" to "qyqx",
        "你的名字" to "ndmz",
        "天气之子" to "tqzz",
        "铃芽之旅" to "lyzl",
        "爱乐之城" to "alzc",
        "星际穿越" to "xjcy",
        "盗梦空间" to "dmkj",
        "肖申克的救赎" to "xskdjs",
        "泰坦尼克号" to "ttnkh",
        "阿凡达" to "afd",
        "复仇者联盟" to "fczlm",
        "蜘蛛侠" to "zzx",
        "钢铁侠" to "gtx",
        "美国队长" to "mgdz",
        "变形金刚" to "bxjg",
        "速度与激情" to "sdyjq",
        "碟中谍" to "dzd",
        "沙丘" to "sq",
        "奥本海默" to "abhm",
        "芭比" to "bb",
        "疯狂动物城" to "fkdwc",
        "寻梦环游记" to "xmhyj",
        "冰雪奇缘" to "bxqy",
        "功夫熊猫" to "gfxm",
        "神偷奶爸" to "stnb",
        "让子弹飞" to "rzdf",
        "大话西游" to "dhxy",
        "我不是药神" to "wbsys",
        "战狼" to "zl",
        "战狼2" to "zl2",
        "红海行动" to "hhxd",
        "湄公河行动" to "mghxd",
        "长津湖" to "cjh",
        "八佰" to "bb",
        "满江红" to "mjh",
        "独行月球" to "dxyq",
        "你好李焕英" to "nhlhy",
        "唐人街探案" to "trjta",
        "羞羞的铁拳" to "xxdtq",
        "夏洛特烦恼" to "xltfn",
        "西虹市首富" to "xhssf",
        "飞驰人生" to "fcrs",
        "抓娃娃" to "zww",
        "热辣滚烫" to "rlgt",
        "第二十条" to "dest",
        "坚如磐石" to "jrps",
        "孤注一掷" to "gzyz",
        "消失的她" to "xsdt",
        "八角笼中" to "bjlz",
        "深海" to "sh",
        "熊出没" to "xcm",
        "喜羊羊与灰太狼" to "xyyyhtl",
        "灵笼" to "ll",
        "时光代理人" to "sgdlr",
        "一人之下" to "yrzx",
        "秦时明月" to "qsmy",
        "斗罗大陆" to "dldl",
        "斗破苍穹" to "dpcq",
        "完美世界" to "mwsj",
        "吞噬星空" to "tsxk",
        "仙逆" to "xn",
        "遮天" to "zt",
        "葬送的芙莉莲" to "zsdfl",
        "电锯人" to "djr",
        "排球少年" to "pqsn",
        "蓝色监狱" to "lsjy",
        "我的英雄学院" to "wdyxxy",
        "死神" to "ss",
        "银魂" to "yh",
        "命运石之门" to "myszm",
        "声之形" to "szx",
        "未闻花名" to "wwhm",
        "夏目友人帐" to "xmyrz",
        "四月是你的谎言" to "sysndhy",
        "秒速五厘米" to "mswlm",
        "言叶之庭" to "yyzt",
        "三生三世十里桃花" to "ssssslth",
        "我的姐姐" to "wdjj",
        "夺冠" to "dg",
        "我和我的祖国" to "whwdzg",
        "长空之王" to "ckzw",
        "万里归途" to "wlgt",
        "人生大事" to "rsds",
        // 经典剧集补充：真机反馈输入 sbdks 搜不到《斯巴达克斯》，采集站只支持中文片名
        // 追加在末尾，避免改变空输入时「高频片名」的前几条展示顺序
        "斯巴达克斯" to "sbdks",
        "权力的游戏" to "qldyx",
        "绝命毒师" to "jmds",
        "越狱" to "yy",
        "老友记" to "lyj",
        "生活大爆炸" to "shdbz",
        "行尸走肉" to "xszr",
        "黑镜" to "hj",
        "西部世界" to "xbsj",
        "大明王朝1566" to "dmwc1566",
        "雍正王朝" to "yzwc",
        "大秦帝国" to "dqdg",
        "走向共和" to "zxgh",
        "父母爱情" to "fmaq",
        "请回答1988" to "qhd1988",
    )

    /** 片名 → 首字母缓存（外部片名要实时音译，缓存避免每次按键都重算） */
    private val initialsCache = ConcurrentHashMap<String, String>()

    /**
     * 多音字首字母修正表：ICU 的 Han-Latin 音译按默认读音转拼音，会把影视片名里的多音字算错
     * （如「重庆森林」会被算成 cqsl 而不是 zqsl、「长城」算成 zc 而不是 cc）。
     * 这里按影视语境常用读音维护一份小表，在 [icuInitials] 取首字母时优先用它覆盖。
     * 键为单个汉字，值为该字在影视片名语境下的正确拼音首字母。
     */
    private val POLYPHONE_INITIALS: Map<Char, Char> = mapOf(
        '重' to 'c',   // 重庆/重案 → chóng
        '长' to 'c',   // 长城/长安 → cháng
        '行' to 'x',   // 银行家/同行 → xíng（影视语境以 xíng 为主）
        '传' to 'c',   // 传家/传世 → chuán
        '觉' to 'j',   // 觉醒/觉得 → jué
        '藏' to 'z',   // 西藏/藏地 → zàng（影视高频读 zàng）
        '还' to 'h',   // 还珠格格 → huán
        '曾' to 'z',   // 曾几何时/曾姓 → zēng
        '单' to 'd',   // 单身/单位 → dān
        '仇' to 'c',   // 复仇/仇怨 → chóu
        '解' to 'j',   // 解密/解忧 → jiě
        '调' to 'd',   // 调音师/调度 → diào
        '相' to 'x',   // 相逢/相爱 → xiāng
        '宿' to 's',   // 宿命 → sù
        '曲' to 'q',   // 曲终/曲艺 → qǔ
        '降' to 'j',   // 降龙/降临 → jiàng
        '血' to 'x',   // 血战 → xuè
        '壳' to 'k',   // 硬壳 → ké
    )

    /** 片名 → 首字母（内置词库优先） */
    private val builtinMap: Map<String, String> = BUILTIN_TITLE_LIST.toMap()

    /**
     * 根据输入给出中文片名候选
     *
     * @param input 软键盘/输入法当前关键词（只处理字母数字，中文输入直接返回空表示无需候选）
     * @param extraTitles 额外可检索片名（豆瓣海报墙、收藏、历史），用于把本地已知片名也纳入首字母匹配
     * @return 候选中文片名（去重，最多 [limit] 条）；输入为空时返回高频片名供直接选择
     */
    fun suggest(
        input: String,
        extraTitles: List<String> = emptyList(),
        limit: Int = 8,
    ): List<String> {
        val key = input.trim().lowercase()

        // 中文/空输入：空输入给出高频片名，非空中文交给搜索引擎，不再提示候选
        if (key.isEmpty()) return BUILTIN_TITLE_LIST.take(limit).map { it.first }
        if (key.any { it.code > 127 }) return emptyList()

        val result = LinkedHashSet<String>()

        // 1. 内置词库：首字母前缀命中即可
        BUILTIN_TITLE_LIST.forEach { (title, initials) ->
            if (result.size >= limit) return@forEach
            if (initials.startsWith(key)) result.add(title)
        }

        // 2. 本地已知片名（豆瓣海报墙/收藏/历史）：按实时音译的首字母匹配
        extraTitles.forEach { title ->
            if (result.size >= limit) return@forEach
            if (title.isBlank()) return@forEach
            val initials = initialsOf(title)
            if (initials.isNotBlank() && initials.startsWith(key)) result.add(title)
        }

        // 3. 学习词库（聚合搜索命中回流）：纳入匹配，让检索「越用越准」
        // SP 未初始化（如 JVM 单元测试）时静默跳过，不让联想拖垮界面
        runCatching { learnedTitles() }.getOrDefault(emptySet()).forEach { title ->
            if (result.size >= limit) return@forEach
            val initials = initialsOf(title)
            if (initials.isNotBlank() && initials.startsWith(key)) result.add(title)
        }

        return result.take(limit)
    }

    /**
     * 纯字母输入的「高匹配中文词」：拼音首字母与输入完全一致的片名
     *
     * 采集站只按中文片名检索，敲 sbdks 这类首字母串全网不会有结果；
     * 命中精确首字母时把搜索直接引导到中文片名（联想词行同时保留可点选的其它候选）。
     * 只认完全一致、且至少两个字符，避免把正常英文片名或短前缀误判成联想。
     *
     * @param extraTitles 本地已知片名（海报墙 + 收藏 + 观看历史）
     */
    fun bestMatch(input: String, extraTitles: List<String> = emptyList()): String? {
        val key = input.trim().lowercase()
        if (key.length < 2 || key.any { it.code > 127 }) return null

        BUILTIN_TITLE_LIST.firstOrNull { it.second == key }?.let { return it.first }
        extraTitles.firstOrNull { initialsOf(it) == key }?.let { return it }
        return runCatching { learnedTitles() }.getOrDefault(emptySet())
            .firstOrNull { initialsOf(it) == key }
    }

    /**
     * 学习到的片名词库（聚合搜索命中回流，持久化在 SP）
     */
    private fun learnedTitles(): Set<String> = SP.vodSearchLearnedTitles

    /**
     * 把聚合搜索命中的中文片名写入学习词库（供后续拼音首字母检索）
     *
     * 只保留纯中文片名（数字/字母片名对拼音检索无意义），去重后追加，
     * 超出上限时按简单策略裁剪最旧条目；失败静默忽略，不影响搜索主流程。
     */
    fun recordTitles(titles: List<String>) {
        val chineseOnly = titles
            .map { it.trim() }
            .filter { it.isNotBlank() && it.any { c -> c.code > 127 } }
        if (chineseOnly.isEmpty()) return

        SP.updateVodSearchLearnedTitles { existing ->
            val merged = (existing + chineseOnly).take(LEARNED_TITLE_LIMIT).toSet()
            merged
        }
    }

    /** 学习词库最多保留的片名条数，避免 SP 无限膨胀 */
    private const val LEARNED_TITLE_LIMIT = 500

    /**
     * 计算片名拼音首字母
     * 内置词库直接返回；其余片名走系统 ICU 音译（Android 10+），不支持的机型返回空串
     */
    fun initialsOf(title: String): String {
        builtinMap[title]?.let { return it }
        initialsCache[title]?.let { return it }

        // ICU 音译只在 Android 10+ 可用（更低版本找不到类），此时退化为「只有内置词库可匹配」；
        // 整体 runCatching 同时兜住 JVM 单元测试里 android.os.Build 为桩实现的情况
        val initials = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) icuInitials(title) else ""
        }.getOrDefault("")

        if (initials.isNotBlank()) initialsCache[title] = initials
        return initials
    }

    /**
     * 用 ICU 的 Han-Latin 音译把中文片名转成拼音，再取每个音节首字母
     * 例：《名侦探柯南》→ "ming zhen tan ke nan" → "mztkn"；数字音节原样保留（《流浪地球2》→ lldq2）
     *
     * 多音字处理：ICU 对整串音译时会把多音字按默认读音转，导致首字母算错（「重庆」→ cq 而非 zq）。
     * 因此这里逐字处理——命中 [POLYPHONE_INITIALS] 的字直接用映射首字母，其余字单独音译，
     * 保证每个字都能拿到影视语境下正确的首字母。
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun icuInitials(text: String): String {
        val transliterator = android.icu.text.Transliterator
            .getInstance("Han-Latin; Latin-ASCII")

        return buildString {
            text.forEach { ch ->
                when {
                    // 数字/字母原样保留（《流浪地球2》→ ...2）
                    ch.isLetterOrDigit() && ch.code <= 127 -> append(ch.lowercaseChar())
                    // 多音字：优先用映射表里的正确首字母
                    POLYPHONE_INITIALS.containsKey(ch) -> append(POLYPHONE_INITIALS[ch])
                    // 中文：单字音译取首字母；音译失败（非汉字符号等）跳过
                    ch.code > 127 -> {
                        val latin = transliterator.transliterate(ch.toString()).lowercase()
                        val first = latin.firstOrNull { it.isLetterOrDigit() }
                        if (first != null) append(first)
                    }
                    // 其它符号（空格、标点）跳过
                    else -> Unit
                }
            }
        }
    }
}
