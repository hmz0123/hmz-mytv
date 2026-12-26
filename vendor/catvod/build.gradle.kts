// FongMi/TV 解析内核 catvod 模块（vendored，GPL-3.0）
// 来源：https://github.com/FongMi/TV （catvod 模块，snapshot 见 vendor/VENDOR.md）
// 仅做工程化适配：Java 21 -> 17（本工程 JDK 17）、minSdk 对齐宿主 21，
// 其余源码与包名（com.github.catvod.* / com.fongmi.quickjs.host.*）保持上游原样，
// 以便第三方 csp_XXX spider 包按 TVBox/FongMi 约定找到运行库。
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.github.catvod.crawler"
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
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.collection)
    implementation(libs.androidx.core)
    implementation(libs.gson)
    implementation(libs.guava)
    implementation(libs.logger)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
}
