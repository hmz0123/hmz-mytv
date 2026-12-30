package top.yogiczy.mytv.data.repositories.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.R
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList
import top.yogiczy.mytv.data.entities.IptvList
import top.yogiczy.mytv.data.repositories.FileCacheRepository
import top.yogiczy.mytv.data.repositories.iptv.parser.IptvParser
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.data.utils.EpgChannelNameNormalizer
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.TimeUnit

/**
 * 直播源获取
 *
 * 缓存文件名带 v2 后缀：默认直播源已从 vbskycn m3u 换成 hmz 的 #genre# 列表，
 * 若不换名，升级后最长 24 小时仍会解析旧源的缓存内容；换名即可让旧缓存自然失效
 */
class IptvRepository : FileCacheRepository("iptv_v2.txt") {
    private val log = Logger.create(javaClass.simpleName)

    /**
     * 按源地址绑定缓存文件：不同订阅源各用各的缓存，切源后不会误读旧源内容
     * （不再依赖调用方在切源前手动 clearCache）
     */
    private fun bindCacheFile(sourceUrl: String) {
        val hash = sourceUrl.trim().hashCode().toString(16)
        useCacheFile("iptv_v2_$hash.txt")
    }

    /**
     * 直播源请求客户端：显式设置连接/读取/整体超时，
     * 避免电视端网络异常时请求长时间挂起（启动阶段尤其敏感）
     */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 获取远程直播源数据
     */
    private suspend fun fetchSource(sourceUrl: String) = withContext(Dispatchers.IO) {
        log.d("获取远程直播源: $sourceUrl")

        val request = Request.Builder().url(sourceUrl).build()

        try {
            // 走全局网络闸门（最多 6 路并发），防止并发请求过多导致低内存设备 OOM
            AppGlobal.networkSemaphore.withPermit {
                with(client.newCall(request).execute()) {
                    if (!isSuccessful) {
                        throw Exception("获取远程直播源失败: $code")
                    }

                    body!!.string()
                }
            }
        } catch (ex: Exception) {
            log.e("获取远程直播源失败", ex)
            throw Exception("获取远程直播源失败，请检查网络连接", ex)
        }
    }

    /**
     * 简化规则：只保留央视（CCTV）与卫视类频道
     * 复用 [EpgChannelNameNormalizer.normalize] 归一化后再判定，
     * 能正确识别「CCTV-1 综合」「央视5套」「湖南卫视高清」这类带后缀/中文数字的写法，
     * 而不是只认「cctv」前缀和「卫视」后缀的粗糙匹配
     */
    private fun simplifyTest(group: IptvGroup, iptv: Iptv): Boolean {
        val normalized = EpgChannelNameNormalizer.normalize(iptv.name)
        if (normalized.isEmpty()) return false
        return normalized.startsWith("cctv") || normalized.endsWith("卫视")
    }

    /**
     * 解析直播源数据为分组列表（纯解析，不含网络请求）
     * 解析在 Default 线程池执行，绝不占用主线程
     */
    private suspend fun parseSource(
        sourceUrl: String,
        sourceData: String,
        simplify: Boolean,
    ): IptvGroupList = withContext(Dispatchers.Default) {
        val parser = IptvParser.instances.first { it.isSupport(sourceUrl, sourceData) }
        // 解析阶段就丢弃家庭宽带无法播放的线路（rtp/rtmp/udp 等）：
        // 这类线路留在列表里只会让自动切源反复失败，频道与分组本身不受影响
        val filtered = IptvUrlFilter.filter(parser.parse(sourceData))
        val groupList = filtered.groupList
        if (filtered.removedUrlCount > 0) {
            log.i(
                "已过滤 ${filtered.removedUrlCount} 条不可播放线路（rtp/rtmp/udp 等），" +
                        "丢弃无可用线路的频道 ${filtered.removedChannelCount} 个"
            )
        }
        log.i("解析直播源完成：${groupList.size}个分组，${groupList.flatMap { it.iptvList }.size}个频道")

        if (!simplify) return@withContext groupList

        IptvGroupList(groupList.map { group ->
            IptvGroup(
                name = group.name, iptvList = IptvList(group.iptvList.filter { iptv ->
                    simplifyTest(group, iptv)
                })
            )
        }.filter { it.iptvList.isNotEmpty() })
    }

    /**
     * 获取直播源分组列表（优先使用未过期的本地缓存，否则发起网络请求）
     *
     * @param forceRefresh 强制刷新（stale-while-revalidate）：无论缓存是否过期都拉一次新源；
     *        拉取或解析失败时**保留并回落旧缓存**，只有「刷新失败且没有任何缓存」才抛错，
     *        避免一次网络抖动把正在观看的线路池清空。
     */
    suspend fun getIptvGroupList(
        sourceUrl: String,
        cacheTime: Long,
        simplify: Boolean = false,
        forceRefresh: Boolean = false,
    ): IptvGroupList {
        try {
            bindCacheFile(sourceUrl)

            if (!forceRefresh) {
                val sourceData = getOrRefresh(cacheTime) {
                    fetchSource(sourceUrl)
                }
                return parseSource(sourceUrl, sourceData, simplify)
            }

            // 强制刷新：只有「拉取成功且解析出可用频道」才覆盖缓存，避免把坏内容写进缓存
            val fresh = runCatching { fetchSource(sourceUrl) }
                .onFailure { log.w("强制刷新直播源失败，回落旧缓存：$sourceUrl", it) }
                .getOrNull()

            if (!fresh.isNullOrBlank()) {
                val parsed = runCatching { parseSource(sourceUrl, fresh, simplify) }.getOrNull()
                if (parsed != null && parsed.iptvList.isNotEmpty()) {
                    writeCacheData(fresh)
                    log.i("强制刷新直播源成功：${parsed.iptvList.size} 个频道")
                    return parsed
                }
                log.w("强制刷新内容解析失败，保留旧缓存：$sourceUrl")
            }

            val cached = getCachedDataOrNull()
                ?: throw Exception("强制刷新失败且没有可用缓存")
            return parseSource(sourceUrl, cached, simplify)
        } catch (ex: Exception) {
            log.e("获取直播源失败", ex)
            throw Exception(ex)
        }
    }

    /**
     * 仅从本地缓存解析直播源（启动阶段使用，不发起任何网络请求）
     * 无缓存或解析失败时返回 null，由调用方静默跳过，绝不影响启动
     */
    suspend fun getIptvGroupListFromCache(
        sourceUrl: String,
        simplify: Boolean = false,
    ): IptvGroupList? =
        runCatching {
            bindCacheFile(sourceUrl)
            val sourceData = getCachedDataOrNull() ?: return@runCatching null
            parseSource(sourceUrl, sourceData, simplify)
        }.onFailure {
            log.e("解析本地直播源缓存失败", it)
        }.getOrNull()

    /**
     * 读取并解析内置兜底直播源（res/raw/live_builtin.m3u）
     * 纯本地文件读取 + 协程解析，不发起任何网络请求，耗时毫秒级；
     * 供外网默认源加载失败/超时、或首次安装无缓存时兜底，保证一定有台可看。
     * 任何异常（资源缺失、编码错误等）都静默返回 null，绝不闪退
     */
    suspend fun getBuiltinIptvGroupList(simplify: Boolean = false): IptvGroupList? =
        runCatching {
            val sourceData = withContext(Dispatchers.IO) {
                AppGlobal.appContext.resources.openRawResource(R.raw.live_builtin)
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            }
            parseSource(Constants.IPTV_BUILTIN_SOURCE_URL, sourceData, simplify)
        }.onFailure {
            log.e("解析内置兜底直播源失败", it)
        }.getOrNull()
}
