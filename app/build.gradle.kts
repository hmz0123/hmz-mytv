import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val keystorePropertiesFile = rootProject.file("key.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

android {
    namespace = "top.yogiczy.mytv"
    compileSdk = 35

    defaultConfig {
        applicationId = "top.yogiczy.mytv"
        // FongMi catvod 内核依赖 java.time / java.nio.file / java.util.stream（均为 API 26+），
        // 与其依赖 core library desugaring 的复杂组合，不如把最低系统版本对齐到 Android 8.0
        minSdk = 26
        targetSdk = 34
        // 默认与 CI 的 v1.0.0 对齐（versionCode = major*10000 + minor*100 + patch）；
        // 发版工作流通过 -PmytvVersionCode / -PmytvVersionName 按 tag 自动注入，
        // 保证每次打新 tag 都严格递增，旧版 Release 原样保留在历史中，本地直打也不会与 CI 体系冲突
        versionCode = (findProperty("mytvVersionCode") as String?)?.toIntOrNull() ?: 10000
        versionName = (findProperty("mytvVersionName") as String?) ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            // 默认只打 arm 两个 ABI（雷鸟鹤6 等电视均为 arm 架构）；
            // x86_64 仅供 debug 模拟器使用，由下方 buildTypes.debug 单独追加，避免打进 release 包白占体积
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a"))
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        // 与 FongMi 内核（Java 17 源码）对齐：AGP 8.5 只有在 Java 语言级别 > 14 或非 debug 构建时，
        // 才会为 record 反糖生成 global synthetics，从而允许 quickjs 绑定 jar 中的 record 类被正常 dex
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // lib-decoder-ffmpeg-release.aar 等依赖自带 x86/x86_64 的 .so，
            // 电视端只用 arm，release 排除 x86 目录进一步减小 APK 体积（debug 保留供模拟器）
            excludes += setOf("lib/x86/**", "lib/x86_64/**")
        }
    }
    signingConfigs {
        create("release") {
            storeFile =
                file(System.getenv("KEYSTORE") ?: keystoreProperties["storeFile"] ?: "keystore.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
                ?: keystoreProperties.getProperty("storePassword")
            keyAlias = System.getenv("KEY_ALIAS") ?: keystoreProperties.getProperty("keyAlias")
            keyPassword =
                System.getenv("KEY_PASSWORD") ?: keystoreProperties.getProperty("keyPassword")
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // 统一 APK 命名规则（本地构建与 CI 发版共用同一套规则）：
    // release -> hmz-mytv-<versionName>.apk，debug -> hmz-mytv-<versionName>-debug.apk
    // AGP 8.6 尚无替代 API 自定义 APK 文件名，故局部抑制 ApkVariantOutput 的废弃告警
    applicationVariants.configureEach {
        val variantVersion = versionName ?: "0.0.0"
        val isRelease = buildType.name == "release"
        outputs.configureEach @Suppress("DEPRECATION") {
            if (this is com.android.build.gradle.api.ApkVariantOutput) {
                outputFileName =
                    if (isRelease) "hmz-mytv-$variantVersion.apk" else "hmz-mytv-$variantVersion-debug.apk"
            }
        }
    }
}

// 统一产物位置：所有 assemble 后的 APK 汇总到仓库根目录 dist/，
// 本地 U 盘安装、CI Release 上传、adb 部署脚本都从此处取，避免散落在 build 目录或桌面
val apkDistDir = rootProject.layout.projectDirectory.dir("dist")
tasks.register<Copy>("collectReleaseApk") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release"))
    include("hmz-mytv-*.apk")
    into(apkDistDir)
}
tasks.register<Copy>("collectDebugApk") {
    dependsOn("assembleDebug")
    from(layout.buildDirectory.dir("outputs/apk/debug"))
    include("hmz-mytv-*.apk")
    into(apkDistDir)
}
// AGP 的 assemble* 任务在配置阶段之后才注册，用 configureEach 挂接收尾复制
tasks.configureEach {
    when (name) {
        "assembleRelease" -> finalizedBy("collectReleaseApk")
        "assembleDebug" -> finalizedBy("collectDebugApk")
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.androidx.material.icons.extended)

    // TV Compose
    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)

    // 播放器
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.rtsp)

    // 序列化
    implementation(libs.kotlinx.serialization)

    // 网络请求
    implementation(libs.okhttp)
    implementation(libs.androidasync)

    // 二维码
    implementation(libs.qrose)

    // 本地数据库（直播源健康分）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))

    // FongMi/TV 解析内核（vendored 源码模块，GPL-3.0，详见 NOTICE）
    implementation(project(":vendor:catvod"))
    implementation(project(":vendor:quickjs"))

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}