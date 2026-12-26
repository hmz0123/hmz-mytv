package top.yogiczy.mytv.ui.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.utils.Logger
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 海报图片加载器（不引入第三方图片库，避免新增依赖）
 * 三级缓存：内存 LruCache → 本地文件 → 网络。
 * 下载使用独立闸门 Semaphore(3)，不挤占豆瓣榜单接口的 6 路全局网络闸门；
 * 解码按目标尺寸降采样，防止 4K 海报在 3GB/4GB 内存的电视上 OOM。
 */
object PosterImageLoader {
    private val log = Logger.create(javaClass.simpleName)

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val semaphore = Semaphore(permits = 3)

    private val memoryCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun cacheFile(url: String) = File(AppGlobal.cacheDir, "poster_${url.hashCode()}.img")

    /**
     * 加载海报
     * @param reqWidthPx 目标宽度（像素），用于降采样
     * @return 解码后的位图；任何异常返回 null，由界面显示占位内容
     */
    suspend fun load(url: String, reqWidthPx: Int, reqHeightPx: Int): Bitmap? {
        if (url.isBlank()) return null

        memoryCache.get(url)?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val cachedBytes = readCacheFile(url)
                val bytes = cachedBytes ?: download(url)
                val bitmap = bytes?.let { decodeSampled(it, reqWidthPx, reqHeightPx) }

                if (bitmap == null) {
                    // 解码失败（空响应 / 反爬页面 / 缓存损坏）：清掉坏缓存，界面显示占位，不影响翻页
                    if (cachedBytes != null) runCatching { cacheFile(url).delete() }
                    null
                } else {
                    // 只有能正常解码的图片才落盘，避免把异常响应缓存下来
                    if (cachedBytes == null && bytes != null) writeCacheFile(url, bytes)
                    memoryCache.put(url, bitmap)
                    bitmap
                }
            }.getOrNull()
        }
    }

    /**
     * 预取海报：只把图片字节下载并写入磁盘缓存，不解码、不进内存 Bitmap 缓存。
     * 用途：海报墙翻页时对「当前视口前后一屏」的海报提前下载，后续真正显示时
     * [load] 直接从磁盘缓存命中，减少翻页瞬间的白块闪烁。
     * 已有缓存（磁盘或内存）时直接返回，不重复下载；任何异常静默跳过。
     */
    suspend fun preload(url: String) {
        if (url.isBlank()) return
        if (memoryCache.get(url) != null) return
        if (cacheFile(url).exists()) return

        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = download(url)
                if (bytes != null) writeCacheFile(url, bytes)
            }
        }
    }

    private fun readCacheFile(url: String): ByteArray? = runCatching {
        cacheFile(url).takeIf { it.exists() }?.readBytes()
    }.getOrNull()

    private fun writeCacheFile(url: String, bytes: ByteArray) {
        runCatching { cacheFile(url).writeBytes(bytes) }
    }

    private suspend fun download(url: String): ByteArray? = runCatching {
        withTimeoutOrNull(Constants.POSTER_IMAGE_TIMEOUT) {
            semaphore.withPermit {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", Constants.DOUBAN_USER_AGENT)
                    .header("Referer", Constants.DOUBAN_REFERER)
                    .build()

                with(client.newCall(request).execute()) {
                    if (!isSuccessful) throw Exception("海报下载失败: $code")
                    body?.bytes()
                }
            }
        }
    }.onFailure { log.w("海报下载失败：$url") }.getOrNull()

    /**
     * 先读图片头拿到原始尺寸，再按 2 的幂降采样解码，控制内存占用
     */
    private fun decodeSampled(bytes: ByteArray, reqWidthPx: Int, reqHeightPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (reqWidthPx > 0 && bounds.outWidth / (sampleSize * 2) >= reqWidthPx) {
            sampleSize *= 2
        }
        while (reqHeightPx > 0 && bounds.outHeight / (sampleSize * 2) >= reqHeightPx) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }
            .getOrNull()
    }
}
