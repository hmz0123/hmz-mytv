# Media3 升级：改动清单与分步执行计划（待命令，未实施）

日期：2026-12-26｜范围：`hmz-mytv` 消费端  
**状态：仅审核与清单，未修改任何代码、依赖或 CI 配置。等待明确指令后再执行。**

---

## 零、本次审核纠正的关键事实

逐个下载官方 AAR 读取 `META-INF/com/android/build/gradle/aar-metadata.properties`，得到**实测门槛**：

| Media3 版本       | `minCompileSdk` | 对应最低 AGP  | 对应最低 Gradle | 对本项目含义                |
| --------------- | --------------: | --------- | ----------- | --------------------- |
| 1.3.1（当前）、1.4.0 |              34 | 8.5.0（现有） | 8.7（现有）     | **零构建配置改动**           |
| 1.5.0 ~ 1.9.0   |              35 | 8.6.0     | 8.7（现有）     | 只需改 2 处，wrapper/CI 不动 |
| 1.10.0 ~ 1.11.2 |          **36** | **8.9.1** | **8.11.1**  | 需整套升级 + CI 联动         |

> **更正此前 `播放器版本升级可行性分析.md`**：其中写「1.11.2 需 compileSdk 35」，实测应为 **36**；AGP 8.5.0 + compileSdk 36 也不被官方支持，必须一并升 AGP ≥ 8.9.1、Gradle ≥ 8.11.1。此外 1.10+ 移除手动 `@DoNotInline`，要求新版 R8（AGP 8.9.1 自带）。

**本地环境实测**：`D:\Android\Sdk\platforms` 只有 `android-34`、`android-37.0`（**无 35、无 36**）；`build-tools` 有 `34.0.0`、`36.0.0`；`D:\Gradle_Local` 只有 `gradle-8.7-bin.zip`；`D:\Android\Sdk` 下**没有 `cmdline-tools` / `sdkmanager`**，但已安装 Android Studio，可通过其 SDK Manager 安装 platform 35/36，或下载官方 commandline-tools。

**两份既有报告存在结论分歧，需先拍板**：

- `docs/Media3升级回归评估.md`（2026-12-25）：建议停靠 **1.5.x / 1.6.x**，不上 1.10/1.11，理由是 `@UnstableApi` 回调风险与收益边际递减；
- `播放器版本升级可行性分析.md`（2026-12-26）：建议目标 **1.11.2**，阶梯 `1.3.1 → 1.9.0 → 1.11.2`。

---

## 一、可选路线（先选路线，再按对应步骤执行）

| 路线              | 目标版本     | 构建配置改动量                                                              | 收益                                                               | 风险                        |
| --------------- | -------- | -------------------------------------------------------------------- | ---------------------------------------------------------------- | ------------------------- |
| **A. 零配置试水**    | `1.4.0`  | 仅 1 行 `media3` 版本号                                                   | 1.4.0 的 HLS/解码修复                                                 | 最低，不动 SDK/AGP/CI          |
| **B. 稳妥停靠（推荐）** | `1.9.0`  | 3 处：版本、compileSdk 35、AGP 8.6.0                                       | 覆盖 1.5~1.9 全部播放稳定性与调度修复                                          | 中，需装 SDK 35，wrapper/CI 不动 |
| **C. 追新**       | `1.11.2` | 6 处：版本、compileSdk 36、AGP 8.9.1、Gradle 8.11.1、CI Gradle URL、CI SDK 36 | 再加 1.10 MediaCodec 动态调度、1.11 HLS Content Steering / RTSP UDP 修复等 | 较高，构建链整体升级                |

建议 **路线 B（1.9.0）**：`compileSdk 35 + AGP 8.6.0 + Gradle 8.7` 全在现有 wrapper 与 CI 的兼容范围内，不需要改 CI 的 Gradle 下载地址，也不需要动 `targetSdk`（保留 34，避免 Android 15/16 行为变更）；同时拿到 1.5~1.9 的绝大部分播放修复。若后续确需 1.11.2，可在 B 验证通过后再单独走 C。

---

## 二、完整改动清单（按文件，标注「必须 / 条件 / 可选」）

### 1. `gradle/libs.versions.toml`

| 行    | 现值                     | 目标                                    | 性质         |
| ---- | ---------------------- | ------------------------------------- | ---------- |
| L12  | `media3 = "1.3.1"`     | A: `1.4.0` / B: `1.9.0` / C: `1.11.2` | **必须**     |
| L2   | `agp = "8.5.0"`        | A: 不动；B: `8.6.0`；C: `8.9.1`           | **B/C 必须** |
| L3   | `kotlin = "2.0.0"`     | 先不动；仅当 KSP / Compose 编译报错时再评估         | **条件**     |
| L20  | `ksp = "2.0.0-1.0.21"` | 先不动；与 AGP 8.9.1 联调报错时同步调整             | **条件**     |
| 其余全部 | 原值                     | 不动（遵循 AGENTS.md 增量原则，不夹带其他依赖升级）       | —          |

### 2. `app/build.gradle.kts`

| 行        | 现值                                              | 目标                    | 性质                                                  |
| -------- | ----------------------------------------------- | --------------------- | --------------------------------------------------- |
| L20      | `compileSdk = 34`                               | A: 不动；B: `35`；C: `36` | **B/C 必须**                                          |
| L27      | `targetSdk = 34`                                | **保持 34**             | 不动（避免 Android 15/16 行为变更扩大回归面）                      |
| L26      | `minSdk = 26`                                   | **保持 26**             | 不动（1.11.2 要求 21，无冲突，README 最低系统说明仍准确）               |
| L31-32   | `versionCode = 10000` / `versionName = "1.0.0"` | **不动**                | 发版时由 tag 注入，本次升级单独打 `v1.0.2` → 10002                |
| L48-53   | `isMinifyEnabled = true` + proguard             | **不动**                | B/C 靠新版 AGP/R8 满足自动 out-of-line；若 C 出现类校验失败再加 R8 规则 |
| L56-64   | Java 17 / JVM 17                                | **不动**                | AGP 8.9.1 仍要求 JDK 17，与本机/OpenJDK 17 一致              |
| L114-117 | 3 个 `media3-*` 依赖                               | **不动**                | 由 `libs.versions.toml` 的 `media3` 统一驱动              |

### 3. `vendor/catvod/build.gradle.kts` L12、`vendor/quickjs/build.gradle.kts` L14

- 现值均为 `compileSdk = 34`。
- **可选同步**到与 app 相同（B: 35 / C: 36），消除工具链版本不一致告警；不强制，AGP 允许库模块 compileSdk 低于宿主。
- `minSdk = 26`、Java 17、consumer-rules 均不动。

### 4. `gradle/wrapper/gradle-wrapper.properties`

- L3 现值 `distributionUrl=file:///D:/Gradle_Local/gradle-8.7-bin.zip`。
- **路线 A/B：不动**（Gradle 8.7 满足 AGP 8.5/8.6）。
- **路线 C：必须升级**到 `gradle-8.11.1-bin.zip`（或更高），本机 `D:\Gradle_Local` 需放入对应 zip，或改为官方 https URL。

### 5. `.github/workflows/release.yml`

| 行       | 现值                           | 改动                                                                               | 性质              |
| ------- | ---------------------------- | -------------------------------------------------------------------------------- | --------------- |
| L57     | `sed ... gradle-8.7-bin.zip` | A/B: 不动；C: 同步改为 `gradle-8.11.1-bin.zip`（否则 CI 用 8.7 配 AGP 8.9.1 直接失败）            | **C 必须**        |
| L21-25  | `setup-java` zulu 17         | 不动                                                                               | —               |
| L59-64  | `./gradlew assembleRelease`  | 不动                                                                               | —               |
| 新增 step | 无                            | C（及 B 为可复现）建议显式安装 SDK platform：`platforms;android-36`（B 为 `35`），避免依赖 runner 预装版本 | **C 必须 / B 建议** |
| L77-85  | Release body                 | 可选补一句「升级内置 Media3 播放器至 x.y.z」                                                    | 可选              |

### 6. `app/src/main/java/top/yogiczy/mytv/ui/screens/leanback/video/player/Media3VideoPlayer.kt`（唯一业务源码文件）

- 全仓只有这个文件 import `androidx.media3.*`（25 个 import）；`VideoPlayer.kt` 的 `PlaybackException` 是本项目自定义 data class，与 Media3 无关。
- **原则：先试编译，以编译错误为准逐项适配，不主动重构业务策略。**
- 逐项核对点：

| API                                                                                     | 位置                  | 风险     | 处理原则                                                                                                                                                                                       |
| --------------------------------------------------------------------------------------- | ------------------- | ------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `@OptIn(UnstableApi::class)` / `@UnstableApi`                                           | L33、L89、L295、L400   | 高      | 编译报错再调整 `@OptIn` 注解位置或导入                                                                                                                                                                   |
| `AnalyticsListener` 5 个回调                                                               | L295-361            | **最高** | `onVideoInputFormatChanged`、`onVideoDecoderInitialized`、`onAudioInputFormatChanged`、`onAudioDecoderInitialized`、`onRenderedFirstFrame` 签名若变化，按新签名改 override；**回调内业务逻辑（分辨率/解码器名/首帧标记）原样保留** |
| `DecoderReuseEvaluation`                                                                | L16、L299、L333       | 中      | 参数类型若调整则同步；未使用其字段，影响小                                                                                                                                                                      |
| `EventLogger()`                                                                         | L24、L80、L363、L375   | 中      | 构造/包名若变化则按新 API 调整                                                                                                                                                                         |
| `DefaultRenderersFactory.setEnableDecoderFallback(true)` / `EXTENSION_RENDERER_MODE_ON` | L17-18、L64-72       | 中      | 硬解优先+软解兜底是 AGENTS.md 第 1 条红线，**不可降级或删除**                                                                                                                                                   |
| `HlsMediaSource.Factory` / `RtspMediaSource.Factory` / `ProgressiveMediaSource.Factory` | L21-23、L108-129     | 低~中    | 1.10.0 `MediaSource.prepareSource` 签名变更（新增 `PlayerId`），本项目走 Factory 间接调用，试编译确认                                                                                                             |
| `DefaultHttpDataSource.Factory`                                                         | L15、L98-104         | 低      | `setKeepPostFor302Redirects` / `setAllowCrossProtocolRedirects` 若有调整则同步                                                                                                                    |
| `PlaybackException.ERROR_CODE_*`                                                        | L123、L240、L245、L257 | 低      | 错误码常量稳定；`isSslTrustFailure()` cause 链逻辑不动                                                                                                                                                  |

- 明确**未使用**的破坏性 API（无需处理）：1.11.0 移除的 `MetadataRetriever` / `MediaExtractorCompat`、1.11.1 的 HAGC 标志迁移、`C.generateAudioSessionIdV21`。

### 7. 测试文件

- `app/src/test/java/.../video/player/DecoderFallbackPolicyTest.kt`（4 个纯策略用例）：与 Media3 无直接耦合，**不动，必须全绿**。
- `ExampleUnitTest.kt` 等其余 7 个测试文件：**不动**。
- 可选新增依赖版本一致性检查（Gradle task 或单测断言 `releaseRuntimeClasspath` 中所有 `androidx.media3:*` 版本一致），防止未来版本分裂；非必须。

### 8. 文档

- `README.md`：**无需改动**（L106 只写「4K 视频硬解」，未写死 Media3 版本号；最低系统要求 Android 8.0 仍成立）。
- `播放器版本升级可行性分析.md`（工作区根目录、未纳入 git）：需更正 compileSdk 35 → 36 及 AGP/Gradle 门槛。
- `docs/Media3升级回归评估.md`：与最终选定路线对齐（若选 B/C，其「不推荐 1.10/1.11、停靠 1.5/1.6」结论需修订或标注为历史评估）。
- `变更说明-发版与简报修复-20261226.md`：与本次无关，不动。

---

## 三、分步执行计划（每步可独立验收，任一步失败即停）

### Step 0 · 决策与环境准备（不进代码仓库）

1. 用户确认路线（推荐 B：`1.9.0` + `compileSdk 35` + `AGP 8.6.0`）。
2. 通过 Android Studio → SDK Manager 安装 `Android SDK Platform 35`（路线 C 装 `36`；若选 C 还需 `Gradle 8.11.1+` 发行包）。
3. 记录基线：`app-release.apk` 的体积、SHA-256、签名证书指纹、`aapt2 dump badging` 输出。

### Step 1 · 试编译（只改版本相关配置，不动业务代码）

1. 改 `libs.versions.toml`（media3 + 必要时 agp）与 `app/build.gradle.kts`（必要时 compileSdk）；路线 C 另改 wrapper + CI。
2. 执行 `./gradlew clean assembleRelease --offline`（首次需联网拉新依赖，去 `--offline`）。
3. 若编译报 `@UnstableApi` 回调签名或 KSP 错误 → 进入 Step 2；否则跳过 Step 2。

### Step 2 · 源码最小化适配（仅 `Media3VideoPlayer.kt`）

- 仅针对编译错误改 override 签名 / 构造调用，**不改任何兜底策略与业务常量**（`NO_VIDEO_FRAME_TIMEOUT_MS = 8000L`、`DecoderFallbackPolicy`、TLS 白名单等）。
- 重跑 `./gradlew clean assembleRelease` 与 `./gradlew test`，直至 12 个单测全绿。

### Step 3 · 构建产物验收（本机）

1. `./gradlew app:dependencies --configuration releaseRuntimeClasspath` 核对所有 `androidx.media3:*` 版本一致、无冲突。
2. `apksigner verify --verbose --print-certs`：v2 签名与证书指纹 `439b0d24...` 不变。
3. `aapt2 dump badging`：ABI 仍为 `arm64-v8a` + `armeabi-v7a`，`minSdk 26` / `targetSdk 34` 不变；记录体积增量。
4. 与基线 APK 对比并记录到变更说明。

### Step 4 · 电视实机回归（雷鸟鹤6，U 盘覆盖安装）

- 安装前确认电视现装版本；新包 `versionCode` 必须更大（若打 `v1.0.2` 则为 10002，可覆盖任意已装包）。
- **直播**：默认源 4K/HDR 与 1080p 各若干台；上下换台、左右换线、卡顿 >4 秒自动切源、无信号换线、健康分沉底。
- **点播**：豆瓣榜单首页 → 详情 → 流式选集 → HLS 4K/1080p 起播；测速排序、失败自动换线、10s/60s 快进、数字分钟跳转、0.75x~2.0x 倍速、断点续播与换线不丢进度。
- **异常兜底**：4K 硬解失败 → 软解降级 → `rejectSoftwareDecodeForUhd` 放弃线路换线；「有声无画」8 秒看门狗重建；TLS 证书异常按单域名放开重试；RTSP 源（如有）。
- **稳定性**：连续换台 30 次 + 连续播放 30 分钟，抓 logcat 确认无 `PlaybackException` 暴增、无内存异常增长。

### Step 5 · 发版（回归通过后才做）

1. 提交本次改动（单独 commit，不夹带其他功能），先推 `main`。
2. 打 `v1.0.2` tag 并推送 → `.github/workflows/release.yml` 自动构建、签名并创建新 Release；`v1.0.0` / `v1.0.1` 留在历史版本。
3. 电视端 APP 内更新检测按 `versionName` 提示，或 U 盘直接覆盖安装。
4. 若 Step 4 不通过：**不推 tag**，回退本地改动即可，线上不受任何影响。

---

## 四、待确认事项（等命令）

1. **选哪条路线**：A（1.4.0 零配置）／ **B（1.9.0，推荐）** ／ C（1.11.2 追新）／ 先停在 1.6.0（与旧评估文档一致）。
2. **是否授权修改依赖版本号**：`AGENTS.md` 第 4 条禁止擅自改动 Gradle 依赖版本，需明确授权。
3. **是否允许安装本机 SDK Platform**（Android Studio SDK Manager 装 35 或 36）。
4. **是否同步 CI**：路线 A/B 不用改 CI；路线 C 必须联动改 `release.yml` 的 Gradle URL 与 SDK 安装。
5. **是否先只做 Step 0~1 试编译**：确认能编译通过后再决定是否继续实机回归与发版。

