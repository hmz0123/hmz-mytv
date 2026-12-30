package top.yogiczy.mytv.data.repositories

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yogiczy.mytv.AppGlobal
import java.io.File

/**
 * 用于将数据缓存至本地
 */
abstract class FileCacheRepository(
    private val fileName: String,
) {
    /** 当前缓存文件名：默认取构造参数，可按请求上下文切换（如不同 EPG 源/频道集） */
    @Volatile
    private var activeFileName = fileName

    /** 切换本次读取/写入使用的缓存文件名（需为合法文件名） */
    protected fun useCacheFile(name: String) {
        activeFileName = name
    }

    private fun getCacheFile() = File(AppGlobal.cacheDir, activeFileName)

    private suspend fun getCacheData(): String? = withContext(Dispatchers.IO) {
        val file = getCacheFile()
        if (file.exists()) file.readText()
        else null
    }

    /**
     * 仅读取本地缓存数据（不发起任何网络请求），无缓存或读取异常时返回 null
     * 供启动阶段做极轻量读取使用
     */
    suspend fun getCachedDataOrNull(): String? = runCatching { getCacheData() }.getOrNull()

    private suspend fun setCacheData(data: String) = withContext(Dispatchers.IO) {
        val file = getCacheFile()
        // 缓存目录可能被清理掉：先补建父目录，否则 writeText 会抛 FileNotFoundException，
        // 导致此后所有缓存都写不进去（只能重启应用才恢复）
        file.parentFile?.mkdirs()
        file.writeText(data)
    }

    /**
     * 写入缓存（供「强制刷新成功后覆盖缓存」使用）
     * 空数据不落盘，避免把空桩缓存写进去一整天
     */
    protected suspend fun writeCacheData(data: String) {
        if (data.isNotBlank()) setCacheData(data)
    }

    protected suspend fun getOrRefresh(cacheTime: Long, refreshOp: suspend () -> String): String {
        return getOrRefresh(
            { lastModified, _ -> System.currentTimeMillis() - lastModified >= cacheTime },
            refreshOp,
        )
    }

    fun clearCache() {
        try {
            getCacheFile().delete()
        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    protected suspend fun getOrRefresh(
        isExpired: (lastModified: Long, cacheData: String?) -> Boolean,
        refreshOp: suspend () -> String,
    ): String {
        var data = getCacheData()

        if (isExpired(getCacheFile().lastModified(), data)) {
            data = null
        }

        if (data.isNullOrBlank()) {
            data = refreshOp()
            // 空结果（如不支持的 EPG 格式）不落盘，避免把空桩缓存一整天
            if (data.isNotBlank()) setCacheData(data)
        }

        return data
    }

    companion object {
        /** cacheDir 下按前缀命名的缓存文件（海报、点播源解析结果、按源区分的 EPG 与直播源缓存等） */
        private val CACHE_FILE_PREFIXES = listOf("poster_", "vod_", "epg_", "iptv_")

        /** cacheDir 下按固定文件名存放的缓存（iptv.txt / epg.json 为旧版本文件名，保留用于清理残留） */
        private val CACHE_FILE_NAMES = listOf(
            "iptv.txt", "iptv_v2.txt",
            "epg.json", "epg_v2.json", "epg.xml",
            "latest.apk", "uploaded_apk.apk",
        )

        /** cacheDir 下的缓存子目录（spider 包及其 odex） */
        private val CACHE_DIR_NAMES = listOf("spider", "spider_odex")

        /**
         * 清理应用缓存（内部切 IO 线程，可安全地从主线程调用）
         *
         * 只删「已知的」缓存文件与目录，**绝不删 cacheDir 根目录**：
         * 根目录被删后，后续 writeText 会因父目录不存在而持续失败，缓存永久失效且只能重启恢复。
         */
        suspend fun clearAppCache(): Unit = withContext(Dispatchers.IO) {
            runCatching {
                val cacheDir = AppGlobal.cacheDir

                CACHE_FILE_NAMES.forEach { name ->
                    File(cacheDir, name).takeIf { it.exists() }?.delete()
                }

                CACHE_DIR_NAMES.forEach { name ->
                    File(cacheDir, name).takeIf { it.exists() }?.deleteRecursively()
                }

                // 前缀命名的缓存文件数量不固定，逐个判断后删除
                cacheDir.listFiles()?.forEach { child ->
                    if (CACHE_FILE_PREFIXES.any { child.name.startsWith(it) }) {
                        if (child.isDirectory) child.deleteRecursively() else child.delete()
                    }
                }
            }
        }
    }
}