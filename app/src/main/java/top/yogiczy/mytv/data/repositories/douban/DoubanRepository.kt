package top.yogiczy.mytv.data.repositories.douban

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.entities.VodPosterItem
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.data.utils.VodRating
import top.yogiczy.mytv.utils.Logger
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 豆瓣公开榜单分类（元数据驱动，首页只展示这些榜单，不再使用采集站原始分类）
 * collectionId 为豆瓣移动端公开集合接口的集合标识，实测均可用：
 * https://m.douban.com/rexxar/api/v2/subject_collection/{collectionId}/items
 */
enum class DoubanChartCategory(
    val title: String,
    val collectionId: String,
    /** 内容类型（"电影" / "剧集"）：透传给 [VodPosterItem.contentType]，详情页据此做电影优先排序 */
    val contentType: String,
) {
    MOVIE_SHOWING("影院热映", "movie_showing", "电影"),
    TV_HOT("热门剧集", "tv_hot", "剧集"),
    MOVIE_TOP250("豆瓣Top250", "movie_top250", "电影"),
    MOVIE_SOON("即将上映", "movie_soon", "电影"),
}

/**
 * 豆瓣榜单仓库（首页海报墙数据源）
 * - 网络请求与 JSON 解析全部在 IO 线程执行，受全局网络闸门 Semaphore(6) 约束，带显式超时
 * - 拉取失败 / 返回格式变化一律 runCatching 兜底：返回 null 由上层回退本地缓存或空态提示
 * - 解析成功才写缓存，避免把反爬页面等异常响应缓存下来
 */
class DoubanRepository {
    private val log = Logger.create(javaClass.simpleName)

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private fun cacheFile(category: DoubanChartCategory) =
        File(AppGlobal.cacheDir, "douban_chart_${category.collectionId}.json")

    /**
     * 仅读取本地缓存的榜单（毫秒级，不发网络请求），用于首屏先行上屏，避免空白
     */
    suspend fun getCachedChartList(category: DoubanChartCategory): List<VodPosterItem>? =
        withContext(Dispatchers.IO) {
            val text = runCatching {
                cacheFile(category).takeIf { it.exists() }?.readText()
            }.getOrNull()

            text?.let { parseChartList(it, category) }?.takeIf { it.isNotEmpty() }
        }

    /**
     * 拉取豆瓣榜单
     * @return 解析后的影片列表；网络异常、超时或格式变化时返回 null（由上层决定降级表现）
     */
    suspend fun getChartList(
        category: DoubanChartCategory,
        count: Int = Constants.DOUBAN_CHART_COUNT,
    ): List<VodPosterItem>? = withContext(Dispatchers.IO) {
        val url = String.format(
            Locale.US,
            Constants.DOUBAN_CHART_API,
            category.collectionId,
            count,
        )

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Constants.DOUBAN_USER_AGENT)
            .header("Referer", Constants.DOUBAN_REFERER)
            .header("Accept", "application/json")
            .build()

        val text = runCatching {
            withTimeoutOrNull(Constants.DOUBAN_CHART_TIMEOUT) {
                // 走全局网络闸门（最多 6 路并发），避免并发过高导致电视端 OOM
                AppGlobal.networkSemaphore.withPermit {
                    with(client.newCall(request).execute()) {
                        if (!isSuccessful) throw Exception("豆瓣榜单请求失败: $code")
                        body?.string().orEmpty()
                    }
                }
            }
        }.getOrNull()

        if (text.isNullOrBlank()) {
            log.w("豆瓣榜单请求失败：${category.title}")
            return@withContext null
        }

        val itemList = parseChartList(text, category)
        if (itemList.isEmpty()) {
            log.w("豆瓣榜单解析为空：${category.title}")
            return@withContext null
        }

        runCatching { cacheFile(category).writeText(text) }
        log.i("豆瓣榜单加载完成：${category.title}，${itemList.size} 部")
        itemList
    }

    /**
     * 解析榜单 JSON：提取「片名、年份、海报、简介、评分」五个展示字段
     * （外加由榜单分类透传的 contentType，用于详情页电影优先排序）
     * 任何字段缺失或类型变化都按空值处理，单条异常跳过，绝不抛出
     */
    private fun parseChartList(
        text: String,
        category: DoubanChartCategory,
    ): List<VodPosterItem> = parseDoubanChartList(text, category)
}

/**
 * 豆瓣榜单 JSON 纯解析（无 Android / 网络依赖，便于单测）
 * 评分取自 rating.value（rating 可能为 null 或 0 分占位），无效时保留空串
 */
internal fun parseDoubanChartList(
    text: String,
    category: DoubanChartCategory,
): List<VodPosterItem> = runCatching {
    val root = doubanJson.parseToJsonElement(text).jsonObject
    val itemArray = root["subject_collection_items"]?.jsonArray ?: return@runCatching emptyList()

    itemArray.mapNotNull { element ->
        runCatching {
            val obj = element.jsonObject
            val name = obj.stringOrEmpty("title")
            if (name.isBlank()) return@runCatching null

            val cardSubtitle = obj.stringOrEmpty("card_subtitle")

            VodPosterItem(
                name = name,
                // year 字段偶尔缺失，退化为从 card_subtitle（如「2026 / 美国 / 剧情」）中取首個年份
                year = obj.stringOrEmpty("year").ifBlank { cardSubtitle.firstYear() },
                poster = obj.posterUrl(),
                // 简介优先 description，其次 comment（剧集简介），最后退回 info（类型/导演/主演摘要）
                description = obj.stringOrEmpty("description")
                    .ifBlank { obj.stringOrEmpty("comment") }
                    .ifBlank { obj.stringOrEmpty("info") }
                    .trim(),
                // 内容类型由榜单分类决定：电影榜给「电影」，剧集榜给「剧集」
                contentType = category.contentType,
                // 评分为 null（暂无评分/尚未上映）或 0 分占位时不展示
                rating = VodRating.fromDoubanRating(obj["rating"] as? JsonObject),
            )
        }.getOrNull()
    }.distinctBy { it.uniqueKey }
}.getOrElse { emptyList() }

private val doubanJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/** 安全读取字符串字段：字段缺失或非字符串时返回空串 */
private fun JsonObject.stringOrEmpty(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

/**
 * 提取海报地址
 * 四个榜单接口的画字段并不一致（实测 40 条/分类）：
 * - 影院热映 / 即将上映：cover.url
 * - 热门剧集：只有 pic.large（无 cover、无 description，简介在 comment）
 * - 豆瓣Top250：pic.large + cover_url 字符串，无 cover
 * 故按 cover.url → pic.large → pic.normal → cover_url → photos[0] 依次兜底
 */
private fun JsonObject.posterUrl(): String = sequenceOf(
    (this["cover"] as? JsonObject)?.stringOrEmpty("url").orEmpty(),
    (this["pic"] as? JsonObject)?.stringOrEmpty("large").orEmpty(),
    (this["pic"] as? JsonObject)?.stringOrEmpty("normal").orEmpty(),
    stringOrEmpty("cover_url"),
    (this["photos"] as? JsonArray)?.firstOrNull()
        ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
).firstOrNull { it.isNotBlank() }.orEmpty()

/** 从文本中提取首个 19xx/20xx 年份 */
private fun String.firstYear(): String = Regex("(19|20)\\d{2}").find(this)?.value.orEmpty()
