package top.yogiczy.mytv.data.entities

/**
 * git版本
 */
data class GitRelease(
    val version: String = "0.0.0",
    val downloadUrl: String = "",
    val description: String = "",

    /**
     * 安装包的 SHA-256 摘要（十六进制小写，取自 Release 资源的 digest 字段）
     * 为空表示该发行版没有提供校验值：此时拒绝自动更新，避免安装来源不明的包
     */
    val sha256: String = "",
)
