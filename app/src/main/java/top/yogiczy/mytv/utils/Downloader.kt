package top.yogiczy.mytv.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object Downloader : Loggable() {
    /** 流式写盘的缓冲区大小：8KB，避免把整个安装包读进内存（低内存电视上极易 OOM） */
    private const val BUFFER_SIZE = 8 * 1024

    /**
     * 下载文件到本地（流式写入 + 边下边算 SHA-256）
     *
     * @param expectedSha256 期望的 SHA-256（十六进制，允许带 sha256: 前缀）；
     *        为空或与实际不一致时直接丢弃文件并抛异常。
     *        更新包必须「有校验值且校验通过」才允许继续安装，防止下载链路被投毒。
     * @param onProgressCb 下载进度回调（0~100），在 IO 线程串行回调，不再为每次读盘新建协程
     */
    suspend fun downloadTo(
        url: String,
        filePath: String,
        expectedSha256: String? = null,
        onProgressCb: ((Int) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        downloadTo(listOf(url), filePath, expectedSha256, onProgressCb)
    }

    /**
     * 多线路下载：按候选顺序逐条尝试，任一线路下载完成且 SHA-256 校验通过即返回；
     * 单条线路失败时清理半成品文件并自动切下一条，避免国内网络某条 GitHub 代理失效导致整体更新失败
     */
    suspend fun downloadTo(
        urls: List<String>,
        filePath: String,
        expectedSha256: String? = null,
        onProgressCb: ((Int) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        val expected = normalizeSha256(expectedSha256)
        // 没有校验值一律拒绝下载：宁可让用户手动去官方仓库下载，也不装来源不明的包
        if (expected == null) {
            throw IOException("更新包缺少 SHA-256 校验值，已拒绝自动下载")
        }
        var lastError: Exception? = null
        for (url in urls) {
            try {
                downloadSingle(url, filePath, expected, onProgressCb)
                return@withContext
            } catch (ex: Exception) {
                log.e("下载线路失败，尝试下一条: $url", ex)
                lastError = ex
            }
        }
        throw Exception(lastError?.message ?: "下载文件失败，请检查网络连接", lastError)
    }

    private fun downloadSingle(
        url: String,
        filePath: String,
        expected: String,
        onProgressCb: ((Int) -> Unit)?,
    ) {
        log.d("下载文件: $url")
        val client = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url(url).build()
        val file = File(filePath)

        try {
            with(client.newCall(request).execute()) {
                if (!isSuccessful) {
                    throw IOException("下载文件失败: $code")
                }

                val responseBody = body ?: throw IOException("下载文件失败：响应体为空")
                val contentLength = responseBody.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L

                responseBody.byteStream().use { input ->
                    file.parentFile?.mkdirs()
                    FileOutputStream(file).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break

                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read

                            if (contentLength > 0) {
                                onProgressCb?.invoke(
                                    (downloaded * 100 / contentLength).toInt().coerceIn(0, 100)
                                )
                            }
                        }
                        output.flush()
                    }
                }

                val actual = digest.digest().toHexString()
                if (!actual.equals(expected, ignoreCase = true)) {
                    file.delete()
                    log.e("更新包 SHA-256 校验失败: 期望 $expected，实际 $actual")
                    throw IOException("更新包校验失败（SHA-256 不匹配），已丢弃")
                }

                log.i("下载完成并校验通过: ${file.name}（$downloaded 字节）")
            }
        } catch (ex: IOException) {
            file.delete()
            log.e("下载文件失败", ex)
            throw Exception(ex.message ?: "下载文件失败，请检查网络连接", ex)
        } catch (ex: Exception) {
            file.delete()
            log.e("下载文件失败", ex)
            throw Exception("下载文件失败，请检查网络连接", ex)
        }
    }

    /** 归一化 SHA-256：去掉可能的 sha256: 前缀与空白，长度不合法时返回 null */
    private fun normalizeSha256(value: String?): String? = value
        ?.trim()
        ?.removePrefix("sha256:")
        ?.removePrefix("SHA256:")
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.length == 64 }

    private fun ByteArray.toHexString(): String {
        val hex = StringBuilder(size * 2)
        forEach { byte ->
            val value = byte.toInt() and 0xFF
            hex.append(HEX_CHARS[value ushr 4]).append(HEX_CHARS[value and 0x0F])
        }
        return hex.toString()
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
