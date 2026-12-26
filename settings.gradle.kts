pluginManagement {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        google()
        mavenCentral()
        // FongMi quickjs 的 Java 绑定（wrapper-java.jar）以本地仓库坐标引入：
        // 若用 files(...) 直接引用，AGP 8.5 会对该 jar 单独 dex 并因其中 record 类报
        // “global synthetic for Record desugaring”，走仓库坐标则回到常规外部依赖 dex 流程
        flatDir { dirs(settingsDir.resolve("vendor/quickjs/libs")) }
    }
}

rootProject.name = "My TV"
include(":app")

// FongMi/TV 解析内核（vendored 源码模块，GPL-3.0，见 NOTICE）
include(":vendor:catvod")
include(":vendor:quickjs")
 