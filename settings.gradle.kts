pluginManagement {
    repositories {
        // 官方源优先：GitHub Actions 上阿里云镜像偶发 502，而 Gradle 对同一模块
        // 在前序仓库命中 POM 后不会回退其它仓库下载 JAR，因此把 aliyun 全部降为兜底
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // FongMi quickjs 的 Java 绑定（wrapper-java.jar）以本地仓库坐标引入：
        // 若用 files(...) 直接引用，AGP 8.5 会对该 jar 单独 dex 并因其中 record 类报
        // “global synthetic for Record desugaring”，走仓库坐标则回到常规外部依赖 dex 流程
        flatDir { dirs(settingsDir.resolve("vendor/quickjs/libs")) }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
    }
}

rootProject.name = "My TV"
include(":app")

// FongMi/TV 解析内核（vendored 源码模块，GPL-3.0，见 NOTICE）
include(":vendor:catvod")
include(":vendor:quickjs")
