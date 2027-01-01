package top.yogiczy.mytv.data.repositories.vod.parser

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import top.yogiczy.mytv.data.entities.VodApi
import top.yogiczy.mytv.data.entities.VodEpisode
import top.yogiczy.mytv.data.entities.VodItem
import top.yogiczy.mytv.data.entities.VodParseResult
import top.yogiczy.mytv.data.entities.VodPlayLine
import top.yogiczy.mytv.data.entities.VodSourceType

/**
 * 点播源数据解析接口
 * parseApiList 负责「源配置 → 接口列表」，buildListUrl/parseVodList 负责「接口 → 点播条目」
 */
interface VodParser {
    /** 该解析器对应的点播源格式 */
    val sourceType: VodSourceType

    /** 是否支持该点播源格式 */
    fun isSupport(url: String, data: String): Boolean

    /**
     * 解析点播源配置，得到可用接口列表
     * @param fetcher 拉取子配置文本（TVBox 多仓递归展开时需要访问网络；单仓/苹果CMS/m3u 不会调用）
     */
    suspend fun parseApiList(
        sourceUrl: String,
        data: String,
        fetcher: suspend (String) -> String,
    ): VodParseResult

    /** 构建点播列表（搜索）请求地址 */
    fun buildListUrl(api: VodApi, keyword: String, page: Int): String

    /**
     * 备用列表地址：部分苹果CMS站点的 ac=videolist 搜不到内容，
     * 可回退 ac=detail 再试一次；返回 null 表示该格式没有备用地址
     */
    fun buildFallbackListUrl(api: VodApi, keyword: String, page: Int): String? = null

    /** 解析接口返回数据为点播条目 */
    fun parseVodList(api: VodApi, data: String): List<VodItem>

    /** 解析接口响应里的总页数 pagecount；协议未返回或解析失败时返回 null */
    fun parseVodPageCount(data: String): Int? = null

    companion object {
        /**
         * 解析器注册顺序即格式识别优先级：
         * m3u 播放列表 > TVBox多仓 > TVBox单仓 > 苹果CMS XML > 苹果CMS JSON
         * TvboxXmlVodParser 只服务 TVBox type=0 站点（由配置展开产生），不参与按地址自动识别，放最后
         */
        val instances: List<VodParser> = listOf(
            M3uVodParser(),
            TvboxMultiVodParser(),
            TvboxVodParser(),
            MacCmsXmlVodParser(),
            MacCmsVodParser(),
            TvboxXmlVodParser(),
        )
    }
}

/**
 * 安全读取 JSON 字段文本：字段缺失、为 null 或非基本类型时返回空串，避免解析异常
 */
internal fun JsonObject.textOrEmpty(key: String): String = when (val element = this[key]) {
    null, is JsonNull -> ""
    is JsonPrimitive -> element.content.trim()
    else -> ""
}

/**
 * 安全读取 JSON 整数字段：TVBox 配置里 searchable/hide 可能是数字、字符串或布尔
 * 读不到时返回 null（表示「未声明」，与「声明为 0」区分开）
 */
internal fun JsonObject.intOrNull(key: String): Int? = when (val element = this[key]) {
    null, is JsonNull -> null
    is JsonPrimitive -> element.content.trim().toIntOrNull()
        ?: element.content.trim().toBooleanStrictOrNull()?.let { if (it) 1 else 0 }
    else -> null
}

/**
 * 清洗简介中的 html 标签，避免详情页展示乱码
 */
internal fun String.stripHtml(): String =
    replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").trim()

/** 合法直链：从 http(s) 开始，遇到 `$` / `#` / 空白立即截断，隔离 $$$ 线路组粘连 */
private val cleanPlayUrlRegex = Regex("^https?://[^#\\s$]+", RegexOption.IGNORE_CASE)

/**
 * 清洗单条播放地址：先去掉 `$$$` 之后的线路组与 `#` 之后的分集，
 * 再兼容「集名$地址」格式，最后用 [cleanPlayUrlRegex] 截断残留的 `$` / `$$$` 尾巴。
 * 只接受合法 HTTP(S) 直链，脏数据一律返回空串。
 */
fun sanitizePlayUrl(raw: String): String {
    val firstGroup = raw.trim()
        .substringBefore("\$\$\$")
        .substringBefore('#')
        .trim()
    cleanPlayUrlRegex.find(firstGroup)?.value?.let { return it }
    // 「第01集$https://...」这类集名前缀：去掉集名后再取一次
    val withoutEpisodeName = if (firstGroup.contains('$')) {
        firstGroup.substringAfter('$').trim()
    } else {
        firstGroup
    }
    return cleanPlayUrlRegex.find(withoutEpisodeName)?.value.orEmpty()
}

/**
 * 取播放地址串里的首条直链（供搜索列表阶段测速/兜底起播使用）
 * 顺序：`$$$` 取第一线路组 → `#` 取第一集 → [sanitizePlayUrl] 清洗 `$` 尾巴
 */
fun firstPlayUrl(vodPlayUrl: String): String = sanitizePlayUrl(
    vodPlayUrl.substringBefore("\$\$\$").substringBefore('#')
)

/**
 * 解析苹果CMS 的播放地址串为「线路 + 分集」
 *
 * 原始格式：`线路1$$$线路2` + `第01集$url#第02集$url$$$第01集$url#...`
 * 即：`$$$` 分组线路、`#` 分隔分集、`$` 分隔集名与播放地址。
 * 单条线路解析失败（无有效 http 地址）时静默跳过，不影响其它线路。
 */
internal fun parseMacCmsPlayLines(
    playFrom: String,
    playUrl: String,
): List<VodPlayLine> {
    if (playUrl.isBlank()) return emptyList()

    val fromList = playFrom.split("\$\$\$")
    val groupList = playUrl.split("\$\$\$")

    return groupList.mapIndexedNotNull { groupIndex, group ->
        val episodes = group.split("#").mapIndexedNotNull { entryIndex, entry ->
            val name = entry.substringBefore("\$", "").trim()
            // 分集内也做一次防御性清洗，防止畸形 $$$ / $ 尾巴落进地址
            val url = sanitizePlayUrl(entry)
            if (!url.isHttpUrl()) return@mapIndexedNotNull null

            VodEpisode(name = name.ifBlank { "第${entryIndex + 1}集" }, url = url)
        }

        if (episodes.isEmpty()) {
            null
        } else {
            VodPlayLine(
                name = fromList.getOrNull(groupIndex).orEmpty().ifBlank { "线路${groupIndex + 1}" },
                episodes = episodes,
            )
        }
    }
}

/**
 * 是否为 http/https 地址，过滤 TVBox 配置里的本地 spider 标识
 */
internal fun String.isHttpUrl(): Boolean =
    startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)

/**
 * 取域名作为接口展示名称，解析失败时退回地址本身
 */
internal fun String.hostNameOrSelf(): String = runCatching {
    java.net.URI(this).host ?: this
}.getOrDefault(this)

/**
 * 苹果CMS 接口基础地址：去掉查询参数，保留 at/xml 之类的路径特征
 */
internal fun String.macCmsBaseUrl(): String = trim().substringBefore("?")

/**
 * 读取 TVBox 配置顶层的 spider 包地址
 *
 * TVBox 单仓配置形如 `"spider": "http://host/spider.jar;md5;xxxx"`，也兼容写在 `jar` 字段；
 * 相对路径（如 `./jar/spider.jar`）按配置文件地址补全。返回空串表示该配置没有可用的 spider 包。
 * 返回结果保留 `;md5;` 标记，便于 spider 包更新后自动重新下载。
 */
internal fun resolveSpiderJar(root: JsonObject, sourceUrl: String): String {
    val raw = root.textOrEmpty("spider").ifBlank { root.textOrEmpty("jar") }
    return resolveJarUrl(raw, sourceUrl)
}

/**
 * 把配置里的 jar 声明解析成可直接下载的地址
 * 兼容两种写法：`./jars/xxx.jar`（相对配置文件地址）与 `http(s)://...jar`；
 * `;md5;` 标记原样保留，作为缓存键的一部分（包更新后自动重新下载）。
 * 地址非法时返回空串，由调用方决定「该站点不可用」。
 */
internal fun resolveJarUrl(raw: String, sourceUrl: String): String {
    if (raw.isBlank()) return ""

    val path = raw.substringBefore(";md5;").trim()
    val md5Tag = raw.substringAfter(";md5;", "").trim()
    if (path.isBlank()) return ""

    val jarUrl = if (path.isHttpUrl()) {
        path
    } else {
        // 相对路径按配置文件地址补全；配置文件本身不是 http 地址（例如本地文件）时解析失败
        runCatching { java.net.URI(sourceUrl.trim()).resolve(path).toString() }.getOrNull().orEmpty()
    }
    if (!jarUrl.isHttpUrl()) return ""

    return if (md5Tag.isBlank()) jarUrl else "$jarUrl;md5;$md5Tag"
}

/**
 * 解析 TVBox 配置顶层的 `lives` 字段（配置自带的直播源声明）
 *
 * 一份点播配置顺带把直播源配好是 TVBox 源的常见写法，`lives` 有三种形态：
 * - 字符串数组：`"lives": ["http://host/live.m3u", "./live/tv.txt"]`
 * - 单个字符串：`"lives": "http://host/live.m3u"`
 * - 对象数组：`"lives": [{"name": "直播", "url": "http://host/live.m3u"}]`（兼容 `api` / `link` 写法）
 *
 * 处理规则：
 * 1. 相对路径按该配置文件自身的地址用 URI.resolve 补成绝对地址（与站点 jar 的处理一致）；
 * 2. `;md5;xxxx` 之类的校验后缀直接剥掉：直播列表带 md5 只会让地址失效，没有缓存键需求；
 * 3. 只保留 http/https 地址，按出现顺序去重；
 * 4. 字段缺失或类型异常（数字、布尔、普通对象、空数组元素）一律返回空列表，绝不抛异常。
 *
 * 只做识别与提取，不影响 `sites` 的既有解析结果。
 */
internal fun parseTvboxLives(root: JsonObject, sourceUrl: String): List<String> {
    // 没有 lives 字段（绝大多数苹果CMS 风格的 TVBox 配置）是最常见情况，直接返回空
    val element = root["lives"] ?: return emptyList()

    val rawList: List<String> = when (element) {
        // 单个字符串写法
        is JsonPrimitive -> listOf(element.content).filter { element.isString }
        is JsonArray -> element.mapNotNull { item ->
            when (item) {
                // 字符串数组的单个元素
                is JsonPrimitive -> item.content.takeIf { item.isString }
                // 对象数组：地址字段常见为 url，也兼容 api / link
                is JsonObject -> item.textOrEmpty("url")
                    .ifBlank { item.textOrEmpty("api") }
                    .ifBlank { item.textOrEmpty("link") }
                    .takeIf { it.isNotBlank() }

                else -> null
            }
        }
        // 对象/数字/布尔等非预期类型：忽略整段字段
        else -> emptyList()
    }

    return rawList.mapNotNull { resolveLiveSourceUrl(it, sourceUrl) }.distinct()
}

/**
 * 把单条 `lives` 声明解析成可直接使用的直播源地址
 *
 * - `;md5;`、`;` 之后的校验后缀一律剥掉（沿用 jar 地址的剥离思路，只是直播不需要保留 md5 标记）；
 * - 相对路径按配置文件地址补全；
 * - 补全后仍不是 http(s) 地址（本地文件、rtp/udp 组播等）时返回 null，交给调用方跳过。
 */
internal fun resolveLiveSourceUrl(raw: String, sourceUrl: String): String? {
    val path = raw.substringBefore(';').trim()
    if (path.isBlank()) return null

    val absolute = if (path.isHttpUrl()) {
        path
    } else {
        // 配置文件本身不是 http 地址（例如本地文件）时解析会失败，按「无效」跳过
        runCatching { java.net.URI(sourceUrl.trim()).resolve(path).toString() }.getOrNull().orEmpty()
    }

    return absolute.takeIf { it.isHttpUrl() }
}

/**
 * 读取站点级 jar 声明（TVBox 站点可用 `jar` 字段单独指定自己的 spider 包）
 *
 * 优先级：站点自带 jar > 配置顶层 spider/jar。只有站点**没有声明 jar** 时才回落到顶层包；
 * 声明了却解析不出来（例如相对路径无法按配置地址补全）时返回空串，由调用方把该站点标记为不可用，
 * 避免「站点私有 jar 缺失却塞进公共包」导致类找不到、表现成搜索无结果。
 * @param cache 同一次配置解析内的路径解析缓存，多个站点共用同一 jar 时不重复做 URI 解析
 */
internal fun resolveSiteJar(
    site: JsonObject,
    sourceUrl: String,
    fallbackJar: String,
    cache: MutableMap<String, String>? = null,
): String {
    val raw = site.textOrEmpty("jar")
    if (raw.isBlank()) return fallbackJar

    return cache?.let { cacheMap ->
        cacheMap.getOrPut(raw) { resolveJarUrl(raw, sourceUrl) }
    } ?: resolveJarUrl(raw, sourceUrl)
}

/**
 * 解析 js 站点脚本地址（drpy2 等）
 *
 * 判定：api 以 `.js` 结尾（忽略 query）。返回 null 表示「不是 js 站点」；
 * 返回空串表示「是 js 站点但地址无法解析」，由调用方把该站点标记为不可用。
 * 支持三种写法：http(s) 直链、assets:// 内置脚本、相对于配置文件的路径。
 */
internal fun resolveSiteScriptUrl(raw: String, sourceUrl: String): String? {
    val api = raw.trim()
    if (api.isBlank()) return null
    if (!api.substringBefore('?').lowercase().endsWith(".js")) return null

    if (api.isHttpUrl() || api.startsWith("assets://", ignoreCase = true)) return api

    return runCatching { java.net.URI(sourceUrl.trim()).resolve(api).toString() }.getOrNull().orEmpty()
}

/**
 * 归一化点播接口地址
 *
 * 配置里同一个接口常以多种写法出现（带 `?ac=videolist`/`?ac=detail` 历史尾巴、带锚点、带尾部斜杠），
 * 不归一化时同一个站点会占掉两个搜索名额。这里统一去掉 query、锚点与尾部斜杠。
 */
internal fun normalizeVodApiUrl(raw: String): String =
    raw.trim().substringBefore("?").substringBefore("#").trimEnd('/')

/**
 * 接口去重 key
 * spider 站点共用同一个包地址，必须带上类名；其余接口按归一化地址去重（同一地址的 type=0/1 视为同一站点）
 */
internal fun VodApi.dedupKey(): String =
    if (type == VodSourceType.TVBOX_SPIDER) "spider|$url|$spiderClass" else "http|$url"
