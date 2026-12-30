# 雷鸟鹤6 (Android TV) 视频聚合播放器 - AI 开发规范

> 本文件是 AI 维护规范的**唯一真源**；`GEMINI.md` 为其镜像，由工作流自动同步，禁止单独修改。
> 本文件只写约束与验收，功能与产物说明归 `README.md`，避免互相复制。

## 1. 硬件与系统运行环境约束
- **目标设备**：雷鸟鹤6 26款（Android TV 底层，灵控系统 3.0，4K UI 渲染，3GB/4GB RAM，MT9952；软解上限约 2048x2048）。
- **性能红线**：严禁在主线程（UI Thread）执行任何网络请求、JSON 解析或测速任务；高并发网络请求必须使用 Kotlin 协程配合全局 `Semaphore(6)`（`AppGlobal.networkSemaphore`）限流，聚合搜索 worker 数与 `Constants.VOD_SEARCH_CONCURRENCY = 6` 对齐，防止低内存触发系统杀后台（OOM）。
- **启动零联网**：`MyTVApplication.onCreate` 仅做本地 SP 初始化、默认源预置（`MyTvSourceSeeder` 纯本地写、只预置一次）、TLS 策略安装与 Room 后台预加载；版本更新检测只在进入直播/主界面后触发一次，严禁在启动阶段发网络请求。
- **解码器规范**：优先 AndroidX Media3 (ExoPlayer) 硬解（4K HDR10 / 杜比视界）；按 `DecoderFallbackPolicy` 判定——1080p 及以下硬解失败保留软解兜底，超过软解能力（4K 及以上落软解）时放弃该线路改走自动换线；另有 8 秒「音视频双轨完整性」看门狗兜底，直播与点播均要求画面与声音同时存在，纯音频流、视频轨中途消失（有声无画）及有画无声一律判为线路异常，自动重建/换线并明确提示；当频道没有其它可用线路时，必须停止单轨播放并持续显示失败提示，禁止静默重连同一条单轨线路。禁止擅自放宽或删除上述策略。

## 2. 遥控器焦点与 TV 交互铁律（最高优先级）
- **禁止破坏焦点链**：修改 TV 端（LeanbackActivity）任何 UI 布局时，必须确保所有可交互组件（海报卡片、Tab 栏、线路按钮、设置项）显式设置 `.focusable()`（XML 则 `focusable="true"` 与 `focusableInTouchMode="true"`）。
- **视觉反馈清晰**：组件获得焦点（`isFocused`）时必须提供明显视觉高亮（1.05 倍微缩放、亮色描边或背景高亮），严禁出现「遥控器按了没反应 / 看不见光标在哪」。
- **全局焦点高亮底座（唯一真源）**：所有 TV 可聚焦控件的视觉高亮只能由 `ui/theme/FocusStyle.kt` 的 `Modifier.leanbackFocusHighlight`（高对比度主色填充 + 发光描边 + 微缩放）或 `Modifier.leanbackFocusOutline`（仅发光描边 + 微缩放，用于海报卡/输入框）驱动，同一可聚焦节点禁止再手写 `border` / `background` / `scale` 焦点样式，避免双重描边与底色叠加；颜色、描边宽度、缩放与动画时长集中在 `LeanbackTheme.kt` 的 `LocalLeanbackFocusTokens`，新增控件可复用 `ModifierUtils.kt` 的 `leanbackFocusTarget`；纯排版父容器不得设 `.focusable()`，`tools/check_agents_conventions.py` 对此有静态护栏。
- **按键统一入口**：TV 按键统一走 `ui/utils/ModifierUtils.kt` 的 `handleLeanbackKeyEvents` 与 `LeanbackConfirmKeyCodes`（DPAD_CENTER / ENTER / NUMPAD_ENTER），禁止在各 Screen 散落自定义 KeyEvent 判断。
- **按键语义（与当前实现一致，勿臆造功能）**：
  - 菜单 / 帮助键（`KEYCODE_MENU` / `SETTINGS` / `HELP` / `H`）：全局设置入口；直播面板打开当天节目单 / 关闭面板；点播详情页展示站点诊断；点播播放页呼出选集与倍速面板（0.75x~2.0x）。本项目无「清晰度切换」功能。
  - 长按确认键：直播选台为收藏 / 取消收藏；点播播放页为呼出选集面板。
  - 短按确认键：直播播放态不呼出底部选台面板（与左侧分组频道列表重复），频道选择统一走返回键呼出的左侧树形列表；点播播放态为播放 / 暂停，失败态为换下一条线路。
  - 返回键：关闭面板 / 退出点播；直播播放中首次返回直接呼出左侧「全部频道」并展开当前频道所属分组，焦点与高亮落在组内「正在播放的频道」（由 `MainContent.kt` 的 `openChannelList` 控制），上下键在展开组内选频道（首尾停住、不跨组）、确认键换台并收起，返回键收起展开并把焦点精确移回该分组行、分组级上下键切分组、确认键展开并定位组内正在播放频道（无则首频道），分组级再按返回收起列表并退回点播首页海报墙（由 `LeanbackApp.kt` 的 `isLiveVisible = false` 完成），不可一次返回直接离开直播；仅应用根界面（首页）有「再按一次退出应用」Toast 二次确认（`LeanbackApp.kt`），全屏播放页无「再按一次退出播放」提示。
  - 焦点与高亮单一真源：左侧树形列表的焦点行 key 与高亮必须由同一个状态驱动，上下键在面板根容器显式消费以推进该状态，禁止依赖原生焦点搜索在懒列表行间漂移（会导致「按上下键高亮消失」）；行自身绑定 `FocusRequester` 后以 `runCatching` 重试请求焦点，禁止父级集中持有 `FocusRequester` 引发 `FocusRequester is not initialized` 闪退。
- **禁止引入触屏专属控件**：TV 端严禁使用依赖手指滑动且未绑定遥控器左右键的 ViewPager；列表统一使用 Compose `LazyVerticalGrid` / `LazyRow` 或 Leanback `VerticalGridView` / `HorizontalGridView`。触摸交互仅限 `MobileActivity` / `PadActivity` 分支。

## 3. 核心业务模块代码规范
- **主页分类（元数据驱动）**：屏蔽采集站原始杂乱分类，首页数据统一从豆瓣电影 / 剧集公开榜单接口获取；点击海报进入详情页仅传递 `VodPosterItem` 四个标准字段：`片名`、`上映年份`、`海报URL`、`简介`。
- **聚合搜索归并**：并发请求多个点播源后，必须经过 `VodMerger` 处理：剔除片名中的空格、标点及「第X季 / 国语版」等后缀噪声，按 `清洗后片名 + 年份` 作为唯一 Key 合并为单张卡片，聚合所有可用线路列表；单接口超时 3 秒、总预算 15 秒、最大并发 6，结果与线路流式输出。
- **测速探活与排序**：
  - 点播测速：异步解析 `.m3u8` 提取首个 `.ts` 分片，发起 `Range: bytes=0-524288` 请求（超时严格 3000ms，`Constants.VOD_SPEED_TEST_TIMEOUT`），计算下载速率（KB/s），按速率降序自动重排线路列表 UI。
  - 直播探活：使用 Room `IptvHealthDatabase` 记录每个直播源的 `healthScore`（初始 100 分、超时扣 30 分、低于 40 分自动沉底）；播放卡顿超过 4 秒（`Constants.LIVE_STALL_TIMEOUT`）触发换线；`IptvSourcePatrol` 加载成功后延迟 8 秒巡检、6 小时节流、单批封顶 120 条。
- **源链路与灾备**：仅消费生产端 `hmz-auto-iptv-sources` 下发的 `mytv.json` 与直播镜像，禁止硬编码站点 URL；跨源灾备切源前须先清缓存，整体断网时不得清空历史源清单；富数据排序遵守「当前源优先 → 历史命中率优先 → 生产端延迟 / 健康分 / 不可用天数」次序。

## 4. 安全与发版红线
- **TLS**：严禁启动时全局关闭证书校验；仅允许 `TlsTrustOverride` 按域名白名单逐个放开自签 / 不受信任证书，且不得影响更新包下载链路。
- **本地设置服务**：`HttpServer` 端口 10481 必须保留 6 位 PIN + `X-Auth-Token` 鉴权、仅绑定本机网卡 IP，禁止 CORS 通配。
- **自动更新**：只认 GitHub Release 官方 `digest`（SHA-256）；缺少校验值或校验失败一律拒绝安装，多路代理兜底不得改变信任根。
- **版本与产物**：`versionCode = major*10000 + minor*100 + patch`，tag 须符合 `vMAJOR.MINOR.PATCH` 且 `MINOR`/`PATCH` < 100；CI 从 Secrets 签名，证书 `CN=mytv`（SHA-256 `439b0d24…`）保持不变；release 仅 `arm64-v8a` + `armeabi-v7a`，产物统一输出至 `dist/hmz-mytv-<版本>.apk`；历史 Release 由 `allowUpdates: false` 保护，不得覆盖。

## 5. AI 代码修改执行纪律
- **增量修改原则**：每次只修改用户指定的单个功能模块，严禁擅自重构无关文件或更改现有的 Gradle 依赖版本号（依赖升级须单独授权）。
- **防崩溃兜底**：所有外部接口返回的 JSON 解析与网络请求必须包裹在 `try-catch` 或 `runCatching` 中，遇到单个源接口超时或格式错误时静默跳过，绝不允许导致整个 APP 闪退。
- **注释要求**：所有新增的核心算法类（如归并算法、TS 分片测速、焦点控制）必须附带简明扼要的中文注释，方便后续维护。
- **验收闭环**：改动后执行 `./gradlew compileDebugKotlin` 与 `./gradlew testDebugUnitTest`；涉及播放 / 网络 / 源链路的改动须经雷鸟鹤6 实机回归（换台、断网切源、首启点播预置、4K 硬解落软解换线、8 秒看门狗、断点续播）后再打 tag；禁止放宽质量门禁或删除测试来「变绿」。

## 6. 文档归档规范
- **根目录白名单**：仓库根目录仅保留 `README.md`、`AGENTS.md`、`GEMINI.md` 三个规范 / 说明文件；所有分析、评估、执行清单、变更说明与版本更新说明类 Markdown 一律禁止直接放在根目录。
- **双目录分流**：`版本更新说明-vX.Y.Z.md` 等发版说明统一归档至 `docs/releases/`（作为 GitHub Releases 正文来源）；分析、优化、审计、执行清单及变更说明统一归档至 `docs/optimization/`，与生产端 `hmz-auto-iptv-sources` 保持同目录体系。
- **自动归档兜底**：若因任何途径将说明类 MD 推入根目录，`.github/workflows/archive-docs.yml` 会自动按上述规则 `git mv` 归位并推送回 `main`（同名文件追加 UTC 时间戳后缀，不覆盖历史文档）。
- **发版同步**：每次打 `v*.*.*` tag 前，必须先在 `docs/releases/版本更新说明-v<版本>.md` 留档；`.github/workflows/release.yml` 通过 `bodyFile` 直接读取该文件作为 Release 正文，不再手写工作流 `body`，归档缺失时 CI 中止发版。

## 7. 规范自我进化与自动同步
- **唯一真源与自动同步**：`AGENTS.md` 为唯一真源，`GEMINI.md` 由 `.github/workflows/sync-agents-docs.yml` 在推送 `main` 后自动对齐并推送回主分支；改动规范只需编辑 `AGENTS.md`。
- **规范自我进化**：每次深度优化或架构变更后，须同步把新发现的结构性约束回写本文件，保证规范与代码共同进化；本文件只写约束与验收，特性与产物说明归 `README.md`。
- **静态护栏**：`tools/check_agents_conventions.py` 将根目录白名单、双文件一致性、核心章节、关键常量、全局焦点高亮底座与安全 / 发版工作流等可机检红线固化为纯离线检查，随 `sync-agents-docs.yml` 自动执行；禁止放宽或绕过护栏。
