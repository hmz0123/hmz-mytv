# Media3 播放器继续升级至最新版对比评估与环境支撑

> 评估时间：2026-12-26 ｜ 当前线上版本：v1.0.2（Media3 **1.9.0**，电视实机回归通过）
> 最新稳定版：Media3 **1.11.2**（2026-12-21 发布）｜ 本轮**只评估，未改动任何代码或依赖**

---

## 一、结论先行

| 方案 | 版本 | 建议 | 说明 |
|---|---|---|---|
| 保持现状 | 1.9.0 | ✅ 稳妥 | 电视已验证通过，1.10/1.11 的新特性多数本项目用不上 |
| **升级到最新稳定版** | **1.11.2** | ✅ **若追求最新版，选此** | 收益集中在 1.10 的 HLS 冗余位置回退与播放调度优化；代价是构建链整套升级 + 一次实机回归 |
| 追预发布 | 1.12.0-rc02 | ❌ 不建议 | RC 版，实测 `minCompileSdk=37`，需 AGP 9.1.1/Gradle 9.3.1，且破坏性 API 变更多 |

**核心判断**：从 1.9.0 到 1.11.2 是**可行且低源码风险**的（本项目全仓只有 `Media3VideoPlayer.kt` 引用 Media3，未使用 1.10/1.11 大改的 Compose UI / Cast / Transformer 模块），但**不是改一行版本号**，必须同步补齐 `SDK Platform 36 + AGP 8.9.1 + Gradle 8.11.1` 并联动 CI。

---

## 二、版本与构建门槛实测

逐个下载官方 `media3-exoplayer-<ver>.aar` 读取 `META-INF/com/android/build/gradle/aar-metadata.properties`：

| Media3 | `minCompileSdk` | 最低 AGP | 最低 Gradle | 最低 JDK |
|---|---:|---|---|---|
| 1.3.1（原版） | 34 | 8.5.0 | 8.7 | 17 |
| **1.9.0（当前）** | **35** | **8.6.0** | **8.7** | 17 |
| 1.10.0 ~ 1.11.2 | **36** | **8.9.1** | **8.11.1** | 17 |
| 1.12.0-rc02（RC） | 37 | 9.1.1 | 9.3.1 | 17 |

依据 Google 官方兼容表：**API 36 最低要求 AGP 8.9.1**（8.9.0 只支持到 API 35），AGP 8.9 最低要求 **Gradle 8.11.1**、**JDK 17**；SDK Build Tools 最低 35.0.0（本机已有 36.0.0，满足）。

> 说明：`compileSdk` 只是**编译期门槛**，不会抬高运行门槛。APP 的 `minSdk=26` / `targetSdk=34` 均保持不变，雷鸟鹤6（Android 11 / API 30）照常安装运行，也不引入 Android 15/16 行为变更。

---

## 三、1.9.0 → 1.11.2 收益对比（按本项目实际场景裁剪）

本项目抖音/豆瓣元数据首页 + m3u8 直播 + 苹果CMS 点播，只用到 `media3-exoplayer`、`media3-exoplayer-hls`、`media3-exoplayer-rtsp` 三个模块（`Media3VideoPlayer.kt` 共 25 个 Media3 import）。

| 版本 | 新特性 / 修复 | 对本项目价值 |
|---|---|---|
| 1.10.0 | **HLS 加载错误时可回退到来自不同位置的冗余串流** | ⭐⭐⭐ 高：与「失败自动换线」直接互补，主线路 m3u8 内部多 variant/备用地址时自动兜底 |
| 1.10.0 | 实验性动态调度 `experimentalSetDynamicSchedulingEnabled()`（播放循环效率/性能） | ⭐⭐ 中：3GB/4GB RAM 电视上值得评估，但属实验性，需实机稳定性验证后再决定是否启用（**默认不开**） |
| 1.10.0 | MP4 容器内 Dolby Vision Profile 10 / VVC 轨道提取；HLS 插页广告 X-PLAYOUT-LIMIT/X-SNAP | ⭐ 低：本项目以 m3u8/TS 为主，无插页广告 |
| 1.10.x ~ 1.11.2 | 累积的 HLS 时间轴、MediaCodec 调度、音频轨、DRM、错误恢复 bugfix | ⭐⭐⭐ 高：两年多稳定性修复，是本次升级的主要价值 |
| 1.11.x | Compose `Player` 可组合项、`FocusRequester` D-pad 支持、`PlaybackSpeedState`、Cast 现代化、Ktor 数据源、Eclipsa HAGC HDR（API 37+） | ☆ 几乎为零：本项目用 Leanback 焦点链 + 自研播放器 UI，未引入 `media3-ui-compose` / `cast` / `datasource-ktor`；电视 Android 11 也用不到 API 37 的 HDR 特性 |
| 1.12.0-rc02 | JSpecify 空值注解替换、Compose slots 破坏性变更、`DashManifestParser` 子类破坏性变更 | ❌ 风险：预发布 + 破坏性变更多 + 需 compileSdk 37 |

**一句话**：真正值钱的是 **1.10 的 HLS 冗余位置回退 + 1.10~1.11 的底层稳定性修复**；1.11 宣传的 Compose/Cast/HDR 新功能对本项目基本无感。

---

## 四、需要增加安装的环境支撑清单

### 4.1 本机开发环境（现状 → 需补齐）

| 组件 | 现状 | 升级 1.11.2 要求 | 是否阻塞 |
|---|---|---|---|
| Android SDK Platform 36 | **无**（仅有 `android-34`、`android-35`、`android-37.0`） | 需安装 `platforms;android-36` | ✅ 阻塞，必须先装 |
| SDK Build Tools | `34.0.0`、`36.0.0` | ≥ 35.0.0 | ✅ 已满足 |
| AGP | `8.6.0` | **`8.9.1`** | ✅ 需改 |
| Gradle | `8.7`（`D:\Gradle_Local\gradle-8.7-bin.zip`） | **`8.11.1`** | ✅ 需下载并改 wrapper |
| JDK | `openjdk-17.0.2` | 17 | ✅ 已满足 |
| Kotlin / KSP | `2.0.0` / `2.0.0-1.0.21` | AGP 8.9 与 Kotlin 2.0.x 基本兼容；若试编译报版本警告，再条件升到 `2.0.21` 及配套 KSP | ⚠️ 条件调整 |
| R8 | AGP 8.6 自带 | Media3 1.10+ 移除手动 `@DoNotInline`，依赖新版 R8 自动 out-of-line；AGP 8.9.1 自带新版 R8 满足 | ✅ 随 AGP 满足 |
| 签名 / 产物规范 | keystore、Secrets、`dist/` 命名 | 不变 | ✅ 无影响 |

> 本地安装 Platform 36 的方式：Android Studio → SDK Manager 勾选 **Android SDK Platform 36**；本机没有独立 `sdkmanager`（升级时下载过 commandline-tools 但新版已被 Android CLI 取代），也可以用之前装 Platform 35 的办法直接下载官方 `platform-36_*.zip` 解压到 `D:\Android\Sdk\platforms\android-36`。Gradle 8.11.1 需下载 `gradle-8.11.1-bin.zip` 到 `D:\Gradle_Local\`。

### 4.2 CI 发版环境（`.github/workflows/release.yml`）

| 位置 | 现状 | 需同步改为 |
|---|---|---|
| 第 28~29 行 | 安装 `platforms;android-35` | 安装 `platforms;android-36` |
| 第 61 行 | sed 替换 wrapper 为 `gradle-8.7-bin.zip` | 改为 `gradle-8.11.1-bin.zip` |
| 第 22~25 行 | setup-java 17 | 不变（满足） |
| 第 31~34 行 | Secrets 解码 jks | 不变 |
| 第 70~78 行 | `dist/hmz-mytv-<版本>.apk` 上传 | 不变 |
| 第 79~94 行 | Release 说明 | 仅在真正发版时更新为对应版本说明 |

CI 使用ubuntu-latest 自带 `cmdline-tools/latest/bin/sdkmanager`，把平台号改 36 即可；Gradle 8.11.1 从官方地址拉取，无需额外 Secret。

---

## 五、逐文件改动清单（待授权后执行）

1. `gradle/libs.versions.toml`
   - L2 `agp = "8.6.0"` → `"8.9.1"`
   - L12 `media3 = "1.9.0"` → `"1.11.2"`
   - 其余依赖（Kotlin、Compose BOM、OkHttp、Room、KSP、vendor 内核）**一律不动**
2. `app/build.gradle.kts`
   - L20 `compileSdk = 35` → `36`
   - `targetSdk = 34`、`minSdk = 26`、versionCode 公式、abiFilters、签名配置、产物规范**全部不动**
3. `gradle/wrapper/gradle-wrapper.properties`
   - L5 `distributionUrl=file:///D:/Gradle_Local/gradle-8.7-bin.zip` → `.../gradle-8.11.1-bin.zip`
4. `.github/workflows/release.yml`
   - L27~29 注释与 SDK 平台 35 → 36
   - L61 Gradle 8.7 → 8.11.1
5. `app/src/main/java/.../video/player/Media3VideoPlayer.kt`
   - 全仓唯一引用 Media3 的文件；先试编译，**仅出现实际编译错误时**最小化适配 `@UnstableApi` 签名
   - 严禁改动硬解优先/软解兜底、4K 落软解换线、8 秒有声无画看门狗、TLS 单域名放开等策略
6. `vendor/catvod`、`vendor/quickjs` 的 `compileSdk=34`：可选同步至 36，非必须
7. 测试与文档：`DecoderFallbackPolicyTest`（4 项，与 Media3 无耦合）无需改；README 无需改；发版时更新 Release 说明即可

---

## 六、分步执行与验证清单

| 步骤 | 内容 | 通过标准 |
|---|---|---|
| Step 0 | 安装 `platforms;android-36`、下载 `gradle-8.11.1-bin.zip` 到 `D:\Gradle_Local\` | 目录存在 |
| Step 1 | 改上述 4 个配置文件（不动源码） | `./gradlew clean assembleRelease` BUILD SUCCESSFUL |
| Step 2 | 若报错，仅对 `Media3VideoPlayer.kt` 做最小化适配 | 不改播放策略 |
| Step 3 | `./gradlew test`；`app:dependencies --configuration releaseRuntimeClasspath` 核对所有 `androidx.media3:*` 均为 1.11.2 无冲突 | 单测全绿、版本一致 |
| Step 4 | 产物验收：`dist/hmz-mytv-<版本>.apk`、`versionCode`/`versionName` 正确、v2 签名证书 `CN=mytv`（`439b0d24…`）不变、仅 `arm64-v8a` + `armeabi-v7a`、minSdk 26 / targetSdk 34 不变、体积对比 | 全部符合 |
| Step 5 | 雷鸟鹤6 实机回归（关键）：直播换台、点播边搜边播与自动换线、4K 硬解失败落软解、8 秒有声无画看门狗、断点续播、倍速/快进分档、30 分钟稳定性 | 无异常 |
| Step 6 | 回归通过后才提交并打新 tag（如 `v1.0.3` → versionCode 10003）走 CI 自动发版 | Release 与更新说明同步；不通过则不推 tag，线上零影响 |

---

## 七、风险与注意事项

- **验证覆盖仍是短板**：播放器自动化单测只有 `DecoderFallbackPolicyTest` 的 4 个纯策略用例，不触碰 ExoPlayer，升级后必须依赖电视实机回归。
- **AGP 8.9 / Gradle 8.11.1 是跨大版本构建链升级**：Kotlin 2.0.0、KSP 2.0.0-1.0.21、Compose Compiler 插件可能出现兼容警告，需以试编译结果为准，必要时仅条件升级 Kotlin 到 2.0.21 及配套 KSP。
- **动态调度默认不启用**：`experimentalSetDynamicSchedulingEnabled()` 属实验性，若启用需单独做长时间直播稳定性验证，不建议随版本升级一并打开。
- **不要碰 1.12.0-rc02**：预发布版本，`minCompileSdk=37`，且含多项破坏性 API 变更，不适合生产电视 APP。
- **项目规范**：`AGENTS.md` 要求不擅自更改 Gradle 依赖版本号，因此本轮只输出评估；实际执行需明确授权。
