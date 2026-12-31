package top.yogiczy.mytv.data.repositories.vod

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.TimeUnit

/**
 * 线路画幅探测（m3u8 主列表 RESOLUTION）
 *
 * 只读主列表文本、不起播，用于「不试播就知道这条线路是不是 4:3 老画幅」：
 * - 主列表带 RESOLUTION → 直接判定宽屏 / 窄屏；
 * - 媒体列表（只有分片）或非 m3u8 地址 → 返回 null，由上层试播首帧判定。
 *
 * 网络请求全部在 IO 线程、走全局网络闸门（最多 6 路并发）并带显式超时，
 * 任何失败都静默返回 null，绝不抛异常、绝不阻塞主线程。
 */
object VodWidescreenProbe {

    private val log = Logger.create("VodWidescreenProbe")

    /** 画幅探测超时：独立固定 7 秒，不与测速放宽后的单条超时耦合，保持播放器链路耗时不变 */
    private const val PROBE_TIMEOUT_MS = 7_000L

    /** 探测专用客户端：超时与点播测速对齐（严格 3000ms） */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(Constants.VOD_SPEED_TEST_TIMEOUT, TimeUnit.MILLISECONDS)
            .readTimeout(Constants.VOD_SPEED_TEST_TIMEOUT, TimeUnit.MILLISECONDS)
            .callTimeout(Constants.VOD_SPEED_TEST_TIMEOUT, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * 探测地址的主列表分辨率
     * @return 宽 x 高；无法判定（媒体列表 / 非 m3u8 / 请求失败）时返回 null
     */
    suspend fun probeResolution(url: String): Pair<Int, Int>? {
        if (url.isBlank()) return null
        if (!url.contains(".m3u8", ignoreCase = true)) return null

        return withContext(Dispatchers.IO) {
            runCatching {
                withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                    AppGlobal.networkSemaphore.withPermit {
                        val request = Request.Builder()
                            .url(url)
                            .header("User-Agent", SP.videoPlayerUserAgent)
                            .build()

                        client.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) return@withPermit null
                            val text = response.body?.string().orEmpty()
                            VodWidescreenPolicy.parseM3u8Resolution(text)
                        }
                    }
                }
            }.getOrElse { ex ->
                log.w("画幅探测失败：$url（${ex.message}）")
                null
            }
        }
    }
}
