// FongMi/TV 解析内核 quickjs 模块（vendored，GPL-3.0）
// 来源：https://github.com/FongMi/TV （quickjs 模块）
// 适配点：上游把 quickjs 作为"外部运行时插件 APK"安装后动态加载，本工程改为进程内源码模块：
//   - libs/wrapper-java.jar：QuickJS Java 绑定（com.fongmi.quickjs.QuickJS 等），上游原样引入
//   - src/main/jniLibs：从上游 libs/runtime-release.aar 中抽出的 libquickjs-wrapper.so
//     （仅 arm64-v8a / armeabi-v7a 两个 ABI，上游即未提供 x86_64）
//   - src/main/assets：js/lib、js/vendor 脚本，供 drpy2 等 js 站点使用
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fongmi.android.tv.quickjs"
    compileSdk = 34

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // 进程内运行：catvod 的 Spider / Net / Path 等由宿主提供（上游为 compileOnly 外部宿主）
    implementation(project(":vendor:catvod"))
    implementation(libs.androidx.annotation)
    implementation(libs.gson)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    // wrapper-java：本地仓库坐标（见 settings.gradle.kts 的 flatDir），避免 AGP 把该 jar 当作
    // 「文件依赖」单独 dex（其中含 record 类，AGP 8.5 会因缺少 global synthetics 而失败）
    implementation(mapOf("name" to "wrapper-java", "ext" to "jar"))
}
