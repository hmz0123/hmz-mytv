package top.yogiczy.mytv.data.repositories.git.parser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import top.yogiczy.mytv.data.entities.GitRelease
import top.yogiczy.mytv.data.utils.Constants

class GithubGitReleaseParser : GitReleaseParser {
    override fun isSupport(url: String): Boolean {
        return url.contains("github.com")
    }

    override suspend fun parse(data: String): GitRelease {
        val json = Json.parseToJsonElement(data).jsonObject
        val asset = json.getValue("assets").jsonArray[0].jsonObject
        val rawUrl = asset["browser_download_url"]!!.jsonPrimitive.content

        return GitRelease(
            version = json.getValue("tag_name").jsonPrimitive.content.substring(1),
            downloadUrl = Constants.GITHUB_PROXY + rawUrl,
            // 多线路候选：主代理 → 备用代理 → 官方直连，逐条尝试直到 SHA-256 校验通过
            downloadUrls = listOf(
                Constants.GITHUB_PROXY + rawUrl,
                Constants.GITHUB_PROXY_BACKUP + rawUrl,
                rawUrl,
            ),
            description = json.getValue("body").jsonPrimitive.content,
            // GitHub Release 资源自带 digest（形如 sha256:xxxx），作为更新包完整性校验依据；
            // 老版本发行版可能没有该字段，此时留空，由下载环节拒绝自动更新
            sha256 = (asset["digest"] as? JsonPrimitive)?.contentOrNull
                ?.removePrefix("sha256:")
                ?.trim()
                .orEmpty(),
        )
    }
}
