package top.yogiczy.mytv.data.repositories.epg

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.entities.Epg
import top.yogiczy.mytv.data.entities.EpgList
import top.yogiczy.mytv.data.entities.EpgProgramme
import top.yogiczy.mytv.data.entities.EpgProgrammeList
import top.yogiczy.mytv.data.repositories.FileCacheRepository
import top.yogiczy.mytv.data.repositories.epg.fetcher.EpgFetcher
import top.yogiczy.mytv.data.utils.EpgChannelNameNormalizer
import top.yogiczy.mytv.utils.Logger
import java.io.StringReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 节目单获取
 *
 * 缓存文件名带 v2 后缀：节目单解析从「严格字符串匹配频道名」升级为「归一化频道名匹配」，
 * 旧版本按旧规则裁剪过的 epg.json 会让新规则失效，换名即可让旧缓存自然失效（无需用户手动清缓存）
 */
class EpgRepository : FileCacheRepository("epg_v2.json") {
    private val log = Logger.create(javaClass.simpleName)
    private val epgXmlRepository = EpgXmlRepository()

    /**
     * 解析节目单xml
     */
    private suspend fun parseFromXml(
        xmlString: String,
        filteredChannels: List<String> = emptyList(),
    ) = withContext(Dispatchers.Default) {
        val parser: XmlPullParser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xmlString))

        val epgMap = mutableMapOf<String, Epg>()

        // 频道过滤也走归一化：直播源写「CCTV-1 综合」、51zmt 写「CCTV1」，
        // 若仍按原字符串过滤，这些频道会在解析阶段就被裁掉，后面再怎么匹配都命中不了
        val normalizedFilterChannels = filteredChannels.mapTo(HashSet()) {
            EpgChannelNameNormalizer.normalize(it)
        }

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "channel") {
                        val channelId = parser.getAttributeValue(null, "id")
                        parser.nextTag()
                        val channelName = parser.nextText()

                        if (normalizedFilterChannels.isEmpty() ||
                            EpgChannelNameNormalizer.normalize(channelName) in normalizedFilterChannels
                        ) {
                            epgMap[channelId] = Epg(channelName, EpgProgrammeList())
                        }
                    } else if (parser.name == "programme") {
                        val channelId = parser.getAttributeValue(null, "channel")
                        val startTime = parser.getAttributeValue(null, "start")
                        val stopTime = parser.getAttributeValue(null, "stop")
                        parser.nextTag()
                        val title = parser.nextText()

                        fun parseTime(time: String): Long {
                            if (time.length < 14) return 0

                            return SimpleDateFormat("yyyyMMddHHmmss Z", Locale.getDefault()).parse(
                                time
                            )?.time ?: 0
                        }

                        if (epgMap.containsKey(channelId)) {
                            epgMap[channelId] = epgMap[channelId]!!.copy(
                                programmes = EpgProgrammeList(
                                    epgMap[channelId]!!.programmes + listOf(
                                        EpgProgramme(
                                            startAt = parseTime(startTime),
                                            endAt = parseTime(stopTime),
                                            title = title,
                                        )
                                    )
                                )
                            )
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        log.i("解析节目单完成，共${epgMap.size}个频道")
        return@withContext EpgList(epgMap.values.toList())
    }

    suspend fun getEpgList(
        xmlUrl: String,
        filteredChannels: List<String> = emptyList(),
        refreshTimeThreshold: Int,
    ) = withContext(Dispatchers.Default) {
        try {
            if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < refreshTimeThreshold) {
                log.d("未到时间点，不刷新节目单")
                return@withContext EpgList()
            }

            // 缓存按「EPG 地址 + 频道集」摘要区分：同日换源或换直播源不会误读旧缓存
            val cacheKey = MessageDigest.getInstance("SHA-256")
                .digest((xmlUrl + "|" + filteredChannels.sorted().joinToString(",")).toByteArray())
                .take(6).joinToString("") { "%02x".format(it) }
            useCacheFile("epg_v2_$cacheKey.json")

            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

            val xmlJson = getOrRefresh({ lastModified, _ ->
                dateFormat.format(System.currentTimeMillis()) != dateFormat.format(lastModified)
            }) {
                val xmlString = epgXmlRepository.getEpgXml(xmlUrl)
                val epgList = if (xmlString.isBlank()) emptyList()
                else parseFromXml(xmlString, filteredChannels).value
                // 无有效频道时返回空串，由 FileCacheRepository 跳过写缓存
                if (epgList.isEmpty()) "" else Json.encodeToString(epgList)
            }

            if (xmlJson.isBlank()) return@withContext EpgList()
            EpgList(Json.decodeFromString<List<Epg>>(xmlJson))
        } catch (ex: Exception) {
            log.e("获取节目单失败", ex)
            throw Exception(ex)
        }
    }
}

/**
 * 节目单xml获取
 */
private class EpgXmlRepository : FileCacheRepository("epg.xml") {
    private val log = Logger.create(javaClass.simpleName)

    /**
     * 节目单请求客户端：显式超时，避免电视端弱网时长时间挂起
     */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(28, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 获取远程xml
     */
    private suspend fun fetchXml(url: String): String = withContext(Dispatchers.IO) {
        log.d("获取远程节目单xml: $url")

        val request = Request.Builder().url(url).build()

        try {
            // 走全局网络闸门（最多 6 路并发），防止并发请求过多导致低内存设备 OOM
            AppGlobal.networkSemaphore.withPermit {
                with(client.newCall(request).execute()) {
                    if (!isSuccessful) {
                        throw Exception("获取远程节目单xml失败: $code")
                    }

                    val fetcher = EpgFetcher.instances.first { it.isSupport(url) }

                    fetcher.fetch(this)
                }
            }
        } catch (ex: Exception) {
            throw Exception("获取远程节目单xml失败，请检查网络连接", ex)
        }
    }

    /**
     * 获取xml
     */
    suspend fun getEpgXml(url: String): String {
        // 按 URL 摘要区分缓存文件，同日切换 EPG 地址不会误用旧 XML
        val key = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray())
            .take(6).joinToString("") { "%02x".format(it) }
        useCacheFile("epg_${key}.xml")
        return getOrRefresh(0) {
            val xml = fetchXml(url)
            // DefaultEpgFetcher 对不支持格式只返回 XML 声明，视为空结果不落盘
            if (xml.contains("<channel") || xml.contains("<programme")) xml else ""
        }
    }
}
