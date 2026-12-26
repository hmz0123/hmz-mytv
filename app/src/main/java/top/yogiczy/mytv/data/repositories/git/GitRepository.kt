package top.yogiczy.mytv.data.repositories.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.data.repositories.git.parser.GitReleaseParser
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.utils.Loggable
import java.util.concurrent.TimeUnit

class GitRepository : Loggable() {

    suspend fun latestRelease(url: String) = withContext(Dispatchers.IO) {
        // 国内访问 GitHub API 常超时：按「直连 → 主代理 → 备用代理」逐条尝试，
        // 短超时避免单条线路长时间卡住更新检测；任一条返回合法 Release 即结束
        val candidates = listOf(
            url,
            Constants.GITHUB_PROXY + url,
            Constants.GITHUB_PROXY_BACKUP + url,
        )
        val parser = GitReleaseParser.instances.first { it.isSupport(url) }
        val client = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()

        var lastError: Exception? = null
        for (candidate in candidates) {
            val request = Request.Builder().url(candidate).build()
            try {
                with(client.newCall(request).execute()) {
                    if (!isSuccessful) {
                        throw Exception("获取最新发行版失败: $code")
                    }
                    return@withContext parser.parse(body!!.string())
                }
            } catch (ex: Exception) {
                log.e("获取最新发行版失败（线路: $candidate）", ex)
                lastError = ex
            }
        }
        throw Exception("获取最新发行版失败，请检查网络连接", lastError)
    }
}
