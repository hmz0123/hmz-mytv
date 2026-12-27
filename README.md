<div align="center">
    <h1>我的电视</h1>
<div align="center">

![License: GPL-3.0](https://img.shields.io/badge/License-GPL%20v3-blue.svg)
![Platform: Android TV](https://img.shields.io/badge/Platform-Android%20TV-3DDC84.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-Media3%20%2B%20Leanback-7F52FF.svg)

</div>
    <p>面向 Android TV 遥控器的直播 / 点播聚合播放器，配套 hmz-auto-iptv-sources 自动维护源</p>
</div>

## 使用

### 操作方式

> 遥控器操作方式与主流视频播放软件类似；

- 频道切换：使用上下方向键，或者数字键切换频道；屏幕上下滑动；
- 频道选择：OK键；单击屏幕；
- 设置页面：按下菜单、帮助键，长按OK键；双击、长按屏幕；

#### 点播播放按键

- 确认键：播放 / 暂停；播放失败时直接换下一条线路；数字跳转输入中则立即执行跳转；
- 左右方向键：快退 / 快进 10 秒；长按连续快进 / 快退；
- 实体快进 / 快退键：大步长快进 / 快退 60 秒；
- 数字键：输入分钟数快速跳转（2 秒后自动确认，确认键立即跳转，返回键取消）；
- 菜单键 / 长按确认键：呼出选集面板（可切换分集、循环倍速 0.75x~2.0x、从头播放本集、退出点播）；
- 返回键：关闭面板 / 退出点播；全部线路播放失败时提供「换线路 / 选集 / 返回详情」三个出口。

### 触摸键位对应

- 方向键：屏幕上下左右滑动
- OK键：点击屏幕
- 长按OK键：长按屏幕
- 菜单、帮助键：双击屏幕

### 自定义设置

- 访问以下网址：`http://<设备IP>:10481/?t=<6位PIN>`（设置页二维码已带 PIN）
- 打开应用设置界面，移到最后一项
- 支持自定义订阅源、自定义节目单、缓存时间等等
- 须知：首次启动会自动生成 6 位访问 PIN，所有接口需携带 `X-Auth-Token` 鉴权；服务仅绑定本机网卡 IP，不开放跨源请求；设置网页与脚本已本地化，无需外网 CDN

### 自定义订阅源

- 设置入口：自定义设置网址
- 格式支持：m3u格式、tvbox格式

### 多订阅源

- 设置入口：打开应用设置界面，选中`自定义订阅源`项，点击后将弹出历史订阅源列表
- 历史订阅源列表：短按可切换当前订阅源，长按将清除历史记录；该功能类似于`多仓`，主要用于简化订阅源切换流程
- 须知：
    1. 当订阅源数据获取成功时，会将该订阅源保存到历史订阅源列表中
    2. 当订阅源数据获取失败时，会将该订阅源移出历史订阅源列表

### 多线路

- 功能描述：同一频道拥有多个播放地址，相关标识位于频道名称后面
- 切换线路：左右方向键；屏幕左右滑动
- 自动切换：当当前线路播放失败后，将自动播放下一个线路，直至最后
- 须知：
    1. 当某一线路播放成功后，会将该线路的`域名`保存到`可播放域名列表`中
    2. 当某一线路播放失败后，会将该线路的`域名`移出`可播放域名列表`
    3. 当播放某一频道时，将优先选择匹配`可播放域名列表`的线路

### 自定义节目单

- 设置入口：自定义设置网址
- 格式支持：.xml、.xml.gz格式

### 多节目单

- 设置入口：打开应用设置界面，选中`自定义节目单`项，点击后将弹出历史节目单列表
- 具体功能请参照`多订阅源`

### 当天节目单

- 功能入口：打开应用选台界面，选中某一频道，按下菜单、帮助键、双击屏幕，将打开当天节目单
- 须知：由于该应用不支持回放功能，所以更早的节目单没必要展示

### 频道收藏

- 功能入口：打开应用选台界面，选中某一频道，长按OK键、长按屏幕，将收藏/取消收藏该频道
- 切换显示收藏列表：首先移动到频道列表顶部，然后再次按下方向键上，将切换显示收藏列表；手机长按频道信息切换

## 下载与版本更新

- **安装包**：从 [Releases](https://github.com/hmz0123/hmz-mytv/releases) 下载最新 `hmz-mytv-<版本>.apk`，或拉取代码本地编译。
- **构建产物规范**：本地与 CI 统一由 `app/build.gradle.kts` 命名并输出到仓库根目录 `dist/`——release 为 `hmz-mytv-<版本>.apk`，debug 为 `hmz-mytv-<版本>-debug.apk`。本地执行 `./gradlew assembleRelease` 即可在 `dist/` 得到可直接 U 盘安装的安装包；需要指定版本时传 `-PmytvVersionName=<版本> -PmytvVersionCode=<整数>`。
- **安装方式**：电视端 U 盘安装，或通过内置设置服务（`http://<设备IP>:10481/?t=<6位PIN>`）推送升级；Release 包与本地包使用同一签名，新包 `versionCode` 不低于旧包时可直接覆盖安装，设置与播放进度不丢（低于旧包会被系统判为降级拒装，需先卸载）。
- **版本规则**：首版为 `v1.0.0`，之后按语义化版本递增（如 `v1.0.1`、`v1.1.0`）；每次打新 tag 会生成独立 Release，**旧版永久保留在历史 Releases 中**，可随时回退。

### 自动检测与更新

- **检测时机**：进入直播/主界面后才检查一次，启动阶段不发网络请求。请求 `https://api.github.com/repos/hmz0123/hmz-mytv/releases/latest`，按当前版本号比较决定是否提示「新版本」。
- **国内可访问性（多路自动兜底）**：检测与下载均按多条线路依次尝试，任一成功即停止，无需在电视上配置代理：
  - 版本检测：GitHub API 直连 → `gh-proxy.com` 加速 → `ghproxy.net` 备用（连接 4s / 读取 8s 短超时，避免卡住）；
  - 安装包下载：`gh-proxy.com` → `ghproxy.net` → GitHub Release 直连（连接 6s / 读取 30s，单条失败自动清理半成品并切下一条）。
- **完整性校验**：自动更新只认 GitHub Release 资源自带的官方 `digest`（SHA-256）；下载时流式计算并比对，不匹配立即删除并拒绝安装，缺少校验值也一律拒绝，避免代理链路被投毒。
- **发版自动化**：推送 `v*.*.*` tag 后，`.github/workflows/release.yml` 自动由 tag 推导 `versionName` 与递增的 `versionCode`、用仓库 Secrets 签名打包并创建新 Release（`allowUpdates: false`，不会覆盖历史版本）；Release 正文直接读取 `docs/releases/版本更新说明-v<版本>.md`（归档缺失则中止发版），无需再改工作流。`versionCode` 按 `major*10000 + minor*100 + patch` 计算（v1.0.0=10000、v1.0.1=10001、v1.1.0=10100），随 tag 严格递增，本地默认构建也与 v1.0.0 的 10000 对齐；本地打包另可通过 `-PmytvVersionName` / `-PmytvVersionCode` 指定版本。

## 说明

- 面向 Android TV 遥控器交互设计，重点优化低端电视上的 4K 视频硬解播放与焦点流畅度
- 仅支持Android8.0（API 26）及以上（点播解析内核依赖 API 26 的 `java.time` / `java.nio.file`）
- 只在自家电视上测过，其他电视稳定性未知

## 点播解析内核（TVBox / FongMi 兼容）

点播源的 `type=3` 第三方站点由 FongMi/TV 的 `catvod` + `quickjs` 两个模块解析（源码方式引入，
见 `vendor/`）。默认关闭，需在设置中开启「TVBox Spider 实验性支持」后才会参与聚合搜索。

- **jar 站点**：`api` 形如 `csp_XBPQ`，从配置的 `spider`（或站点 `jar`）字段下载 spider 包，
  用 `DexClassLoader` 加载后按 `com.github.catvod.crawler.Spider` 契约调用
  `init/searchContent/detailContent/playerContent/homeContent/categoryContent`；
  宿主 APK 内置 catvod 运行库，因此 jar 中只有站点类也能正常工作。
- **js 站点**：`api` 以 `.js` 结尾（drpy2 等），由内置 QuickJS 执行，脚本与依赖库随 APK 打包。
- **不支持的站点**会明确提示原因：`.py` 站点（未内置 Python 运行时）、缺少 jar/地址无法解析、
  md5 校验失败（包被替换或加固壳）、包内没有对应 `csp_` 类、ABI 缺少 QuickJS 原生库等，
  不会静默变成「搜索无结果」。
- **原生库 ABI**：`libquickjs-wrapper.so` 由上游提供 `arm64-v8a`、`armeabi-v7a` 两个 ABI；
  x86_64（模拟器）没有该库，js 站点会提示「当前设备 ABI 没有 quickjs 原生库」，jar 站点不受影响。
- 原有的站点过滤（`searchable=0` / `hide`）、接口去重、分批并发（Semaphore(6)）、
  单接口 3 秒 / 总计 15 秒超时与「站点不可用」汇总提示全部保留。

## 点播与观看体验

- **首页片单**：首页分类由豆瓣公开榜单驱动，屏蔽采集站杂乱分类；点击海报仅传递片名、年份、海报 URL 与简介，进入详情页后再按片名流式匹配可播放线路。
- **聚合搜索**：并发请求多个点播源后按「清洗后片名 + 年份」归并，聚合全部可用线路；支持遥控器软键盘拼音首字母输入（含 18 个影视高频多音字映射）、拼音候选词与系统输入法中文输入，并会把搜索到的片名回流成本地候选词库。
- **边搜边播**：搜索结果与详情页线路均为流式输出，首个结果到达即可选片、起播，不必等待全部站点返回；线路详情带 30 分钟进程内缓存。
- **测速与容错**：单接口超时 3 秒、总预算 15 秒、最大并发 6；解析 `.m3u8` 首个 `.ts` 分片发起 `Range: bytes=0-524288` 测速（超时 3000ms），按速率降序重排线路；播放失败自动切换下一条线路，全部失败时提供手动换线 / 选集 / 返回详情入口。
- **分集与续播**：支持选集、切集自动续播目标集进度、详情页「已看」进度标记，退出后按「清洗片名 + 年份」保留断点，换线路不丢进度。
- **诊断面板**：设置中提供「源健康度」只读面板，汇总直播线路健康分与点播接口命中率；启动时有 Logo 与进度提示占位，避免黑屏等待。

## 功能

- [x] 换台反转
- [x] 数字选台
- [x] 节目单
- [x] 开机自启
- [x] 自动更新
- [x] 多订阅源
- [x] 多线路
- [x] 自定义订阅源
- [x] 多节目单
- [x] 自定义节目单
- [x] 频道收藏
- [x] 应用自定义设置
- [x] 豆瓣榜单首页与海报墙
- [x] 点播聚合搜索（中文 / 拼音首字母）与流式出结果
- [x] 点播分集选集与断点续播
- [x] 点播倍速、快进分档与数字跳转
- [x] 点播线路测速排序与失败自动换线
- [x] 源健康度诊断面板

## 更新日志

[版本发布记录（含历史版本）](https://github.com/hmz0123/hmz-mytv/releases)；详细版本更新说明归档于 [`docs/releases/`](./docs/releases/)，分析与优化记录见 [`docs/optimization/`](./docs/optimization/)。

## 声明

此项目（我的电视）是个人为了兴趣而开发, 仅用于学习和测试。 所用API皆从官方网站收集, 不提供任何破解内容。

## 许可证

本项目按 **GPL-3.0** 分发（原 MIT 版本的历史权利声明仍然有效）。

由于点播解析内核引入了 [FongMi/TV](https://github.com/FongMi/TV)（GPL-3.0）的 `catvod`、`quickjs` 源码，
整体必须遵循 GPL-3.0：分发二进制时需同时提供对应源码并保留 `LICENSE` 与 [NOTICE](./NOTICE)。
第三方来源、快照版本与全部适配改动见 [NOTICE](./NOTICE) 与 [vendor/VENDOR.md](./vendor/VENDOR.md)。

## 致谢

- [my-tv](https://github.com/lizongying/my-tv)
- [FongMi/TV](https://github.com/FongMi/TV)（点播解析内核 catvod / quickjs，GPL-3.0）
- [CatVodSpider](https://github.com/FongMi/CatVodSpider)（spider 站点契约参考）
- [参考设计稿](https://github.com/lizongying/my-tv/issues/594)
- [IPV6直播源](https://github.com/zhumeng11/IPTV)
- [live](https://github.com/fanmingming/live)
- 等等
