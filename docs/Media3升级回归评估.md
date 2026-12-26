# Media3 升级回归评估报告（1.3.1 → 1.11.x）

> 结论先行：**建议升级，但必须分两步走，且不能盲升到最新 1.11。** 当前项目大量使用 `@UnstableApi` 播放器 API，跨 8 个 minor 版本存在多处破坏性变更，直接跳版本会引发编译失败与行为回退。本文给出风险面、破坏点、回归清单与推荐路径。
>
> 生成时间：2026-12-25

---

## 一、现状

| 项 | 值 |
|---|---|
| 当前版本 | `androidx.media3 = 1.3.1`（2024 年初） |
| 最新稳定 | `1.11.2`（1.10.2 于 2026-12-21 发布） |
| 跨度 | **8 个 minor 版本**（1.4 → 1.11） |
| 依赖模块 | `media3-exoplayer` + `-hls` + `-rtsp`（三个） |
| 代码影响面 | 集中在 `Media3VideoPlayer.kt` 一个文件（25 个 import）；`VideoPlayer.kt` 的 `PlaybackException` 是自定义 data class，与 Media3 无关 |

**关键约束**：`AGENTS.md` 明确规定「严禁擅自更改 Gradle 依赖版本号」。因此本报告只做评估，不实际改版本号；升级需用户确认后另行执行。

---

## 二、本项目对 Media3 API 的真实依赖面（升级必须逐一核对）

`Media3VideoPlayer.kt` 中用到的、升级时**最可能受影响**的 API：

| API | 用途 | 升级风险 |
|---|---|---|
| `@OptIn(UnstableApi::class)` | 大量不稳定 API 的入口 | 高危：`@UnstableApi` 的 API 在 minor 版本间**随时可能改名/改签名/移除** |
| `DefaultRenderersFactory.setEnableDecoderFallback(true)` | 硬解失败降级软解（AGENTS.md 第 1 条核心） | 中：方法仍在但签名/语义可能微调 |
| `AnalyticsListener.onVideoDecoderInitialized` | 拿软解名判定「4K 落到软解」 | 高危：`AnalyticsListener` 的 override 方法签名可能变化 |
| `AnalyticsListener.onVideoInputFormatChanged(format, decoderReuseEvaluation)` | 拿分辨率 | 中：`DecoderReuseEvaluation` 参数可能变更 |
| `MediaItem.fromUri` / `HlsMediaSource.Factory` / `RtspMediaSource.Factory` / `ProgressiveMediaSource.Factory` | 三种源构造 | 低~中：`MediaSource.prepareSource` 签名已在 1.10 变更 |
| `PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW` / `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED` | 直播回退 / 换容器 | 低：错误码常量稳定 |
| `C.CONTENT_TYPE_HLS/RTSP/OTHER` | 内容类型推断 | 低 |
| `Util.inferContentType` | 推断类型 | 低 |

---

## 三、已确认的破坏性变更（1.3.1 → 1.11，来自官方 release notes）

以下是从官方发布说明中确认的、**跨版本真实存在**的破坏点，升级时必须处理：

1. **`MediaSource.prepareSource(MediaSourceCaller, TransferListener)` 被移除**（1.10.0）
   → 改为 `prepareSource(MediaSourceCaller, TransferListener, PlayerId)`。若项目里任何自建 MediaSource 调用旧签名会直接编译失败（本项目目前用 `Factory.createMediaSource`，间接调用，需确认不被波及）。

2. **`androidx.media3.exoplayer.MetadataRetriever` / `MediaExtractorCompat` 被移除**（1.11.0）
   → 迁到 `androidx.media3.inspector.*`。本项目未直接使用，但若未来引入需注意。

3. **HAGC 标志从 `MediaSource.Factory` 迁移到 `ExtractorsFactory`**（1.11.1）
   → `setExperimentalEnableHagcPlayback` 被移除，替换为 `ExtractorsFactory.setParseHagcMetadata`。

4. **`Format.channelMask` 新增**（1.11.0）
   → 新增字段不影响现有代码，但 `Util.getAudioTrackChannelConfig` 有新重载，老调用仍兼容。

5. **`@UnstableApi` 类/方法的连锁调整**
   → 这是本项目**最大的不确定因素**：`onVideoDecoderInitialized`、`onVideoInputFormatChanged` 等 `AnalyticsListener` 回调在 1.4~1.11 之间有过签名演进，需升级后以编译错误为准逐一定位。

---

## 四、分步升级建议（降低风险的关键）

**不要一步到位 1.11**，推荐两步：

| 步骤 | 目标版本 | 理由 |
|---|---|---|
| 第一步 | **1.4.x → 1.5.x**（相邻 minor） | 改动小、回归面窄，先验证 `setEnableDecoderFallback` 与 `AnalyticsListener` 回调在「就近升级」下是否稳定 |
| 第二步 | **1.6.x → 1.7.x**（视电视端实际解码需求） | 1.7 以后大量改动集中在 Compose UI / Inspector / Transformer 等**本项目不用的模块**，对纯播放器收益边际递减 |

**推荐停靠版本**：`1.5.x` 或 `1.6.x`（稳定、HLS/RTSP 修复充分、且 `@UnstableApi` 播放 API 变化相对温和）。**不推荐直接上 1.10/1.11**——其新增价值（VVC/Dolby Vision Profile 10 提取、PlayerPool 预载、Ktor 网络扩展）对「雷鸟鹤6 电视 + 苹果CMS 点播 + m3u8 直播」场景无实质收益，却要承担最大迁移成本。

---

## 五、升级后的回归清单（必做）

升级后必须在真机（雷鸟鹤6）逐项回归，缺一不可：

1. **硬解 → 软解降级链路**（AGENTS.md 第 1 条）：
   - 4K HDR10 片源硬解失败时，`setEnableDecoderFallback` 是否仍能降级软解；
   - 「4K 落到软解 → 放弃本线路换线」的 `rejectSoftwareDecodeForUhd` 判定是否仍触发（依赖 `onVideoDecoderInitialized` 拿软解名）。
2. **「有声无画」看门狗**：起播 8 秒无视频帧且音频正常 → 是否仍触发重建/切源。
3. **RTSP 直播**：`RtspMediaSource` 是否仍能正常起播（1.3→1.5 之间 RTSP 有过修复）。
4. **HLS 直播/点播**：m3u8 起播、直播落后窗口回退（`ERROR_CODE_BEHIND_LIVE_WINDOW`）、换容器重试。
5. **断点续播 + 进度心跳**：`onPlaybackStateChanged` 里的每秒进度回报是否正常。
6. **TLS 按域名放开重试**：证书握手失败 → `allowHost` → 重试一次，流程是否不受升级影响。
7. **x86/x64 无关**（已排除，见另一批改动），确认 APK 体积与 ABI 无回退。

---

## 六、风险评级总结

| 维度 | 评级 | 说明 |
|---|---|---|
| 编译风险 | 🟠 中 | `@UnstableApi` 回调签名可能变化，需以编译错误逐一定位 |
| 行为回退风险 | 🟠 中 | 硬解降级、有声无画看门狗两条兜底链路高度依赖 `AnalyticsListener` |
| 收益 | 🟡 低~中 | 1.3.1→1.5/1.6 主要收益是 HLS/RTSP bug 修复；1.7+ 收益边际递减 |
| 建议 | 🟢 | **分两步升到 1.5/1.6 停靠**，逐项回归；不上 1.10/1.11 |

---

## 七、本次已完成的「零风险加固」（不涉及版本号）

在不动版本号的前提下，本次已落地以下真正有价值的加固，与升级互补：

1. **多音字首字母映射表**（`VodSearchTitleIndex.POLYPHONE_INITIALS`）：修复 ICU 音译把「重庆→cq」「长城→zc」算错的问题，逐字用映射表覆盖 18 个影视高频多音字。
2. **`simplifyTest` 复用 EPG 归一化**：简化模式识别「央视5套」「CCTV-1 综合」「湖南卫视高清」等写法，不再漏判。
3. **TLS 白名单数量上限**：`TlsTrustOverride` 加 `MAX_INSECURE_HOSTS=20`，防恶意 spider 源诱导逐个放开大量域名。
