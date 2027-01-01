package top.yogiczy.mytv.data.utils

/**
 * 常量
 */
object Constants {
    /**
     * 应用 标题
     */
    const val APP_TITLE = "我的电视"

    /**
     * 应用 代码仓库
     */
    const val APP_REPO = "https://github.com/hmz0123/hmz-mytv"

    /**
     * IPTV源地址（默认）
     * hmz0123/hmz-auto-iptv-sources 的 tvbox_live.txt（#genre# 格式，日更）：
     * 365 个台 / 600 条线路、6 个分组，实测可拉流 76%（旧默认源 vbskycn m3u 仅 42%）；
     * 频道名带「CCTV-1 综合」「CCTV-12 社会与法」这类后缀，由 EpgChannelNameNormalizer
     * 归一化后与 51zmt 节目单对齐；GitHub raw 直连在电视端不可达，因此统一走 gh-proxy.com 镜像
     */
    const val IPTV_SOURCE_URL =
        "https://gh-proxy.com/https://raw.githubusercontent.com/hmz0123/hmz-auto-iptv-sources/main/tvbox_live.txt"

    /**
     * IPTV备用源地址（旧的默认源，保留用于回退）
     * vbskycn/iptv 社区维护的 m3u 列表；首次启动会预置进历史直播源列表，
     * 默认源暂时失效时可在「自定义直播源 → 历史直播源」里一键切回
     */
    const val IPTV_SOURCE_URL_BACKUP =
        "https://gh-proxy.com/https://raw.githubusercontent.com/vbskycn/iptv/master/tv/iptv4.m3u"

    /**
     * 直播源灾备镜像：生产端 hmz-auto-iptv-sources 自建 CF 域名（tv.hmz0123.eu.cc）直连
     * 与 [IPTV_SOURCE_URL] 指向同一份 tvbox_live.txt，但绕开 gh-proxy 中转，
     * 首启预置进历史清单，主源（gh-proxy 镜像）整体失效时可作第二候选自动切换
     */
    const val IPTV_SOURCE_URL_MIRROR_CF = "https://tv.hmz0123.eu.cc/tvbox_live.txt"

    /**
     * 内置兜底直播源标识（res/raw/live_builtin.m3u）
     * 仅作为解析器的格式识别用伪地址，不代表真实网络地址：
     * 外网默认源加载失败/超时、或首次安装无缓存时自动启用，保证一定有台可看
     */
    const val IPTV_BUILTIN_SOURCE_URL = "builtin://live_builtin.m3u"

    /**
     * IPTV源缓存时间（毫秒）
     */
    const val IPTV_SOURCE_CACHE_TIME = 1000 * 60 * 60 * 24L // 24小时

    /**
     * 节目单XML地址
     */
    const val EPG_XML_URL = "http://epg.51zmt.top:8000/e.xml.gz"

    /**
     * 节目单刷新时间阈值（小时）
     */
    const val EPG_REFRESH_TIME_THRESHOLD = 2 // 不到2点不刷新

    /**
     * Git最新版本信息
     */
    const val GIT_RELEASE_LATEST_URL =
        "https://api.github.com/repos/hmz0123/hmz-mytv/releases/latest"

    /**
     * GitHub加速代理地址
     * 2026-12 实测可用的镜像线路（mirror.ghproxy.com、ghfast.top、raw.gitmirror.com 均已失效）
     */
    const val GITHUB_PROXY = "https://gh-proxy.com/"

    /**
     * GitHub 备用加速代理（实测 2026-12 可用于 Release 资源下载；
     * 更新检测与 APK 下载按「优先线路 → 备用代理 → 直连」依次尝试，
     * 安装包仍以 GitHub Release 官方 digest 做 SHA-256 校验，代理不改变信任根）
     */
    const val GITHUB_PROXY_BACKUP = "https://ghproxy.net/"

    /**
     * HTTP请求重试次数
     */
    const val HTTP_RETRY_COUNT = 10L

    /**
     * HTTP请求重试间隔时间（毫秒）
     */
    const val HTTP_RETRY_INTERVAL = 3000L

    /**
     * 直播源单次加载超时（毫秒）
     * 超时即放弃本次尝试，避免单个源卡死导致界面长时间等待
     */
    const val IPTV_SOURCE_LOAD_TIMEOUT = 1000L * 15

    /**
     * 后台强制刷新（stale-while-revalidate）的最小间隔（毫秒）
     * 进入直播页 / 打开面板 / 换台空闲都会触发一次刷新，这里统一节流，
     * 避免频繁换台时反复拉取订阅源；刷新失败保留旧缓存，不影响当前播放。
     */
    const val IPTV_SOURCE_REFRESH_MIN_INTERVAL_MS = 1000L * 60

    /**
     * 节目单单次加载超时（毫秒）
     */
    const val EPG_LOAD_TIMEOUT = 1000L * 30

    /**
     * 默认点播源地址：生产端 hmz-auto-iptv-sources 专为 mytv-android 生成的精简配置 mytv.json
     * 顶层仅含 lives（直播镜像）与 sites（8~24 个已验证苹果CMS站点），是一个标准 TVBox 单仓，
     * 消费端现有 TvboxVodParser 可直接识别展开；GitHub raw 直连在电视端不可达，统一走 gh-proxy.com 镜像。
     * 直连地址：https://raw.githubusercontent.com/hmz0123/hmz-auto-iptv-sources/main/mytv.json
     */
    const val MYTV_CONFIG_URL =
        "https://gh-proxy.com/https://raw.githubusercontent.com/hmz0123/hmz-auto-iptv-sources/main/mytv.json"

    /**
     * 默认点播源灾备镜像：生产端自建 CF 域名（tv.hmz0123.eu.cc）直连同一份 mytv.json
     * 与 [MYTV_CONFIG_URL] 互为冗余，绕开 gh-proxy 中转；首启预置为独立的第二个点播源，
     * 两个源展开出的重复站点由聚合搜索的 dedupKey 去重，不会重复请求
     */
    const val MYTV_CONFIG_URL_MIRROR_CF = "https://tv.hmz0123.eu.cc/mytv.json"

    /**
     * 点播源缓存时间（毫秒）
     */
    const val VOD_SOURCE_CACHE_TIME = 1000 * 60 * 60 * 24L // 24小时

    /**
     * 点播源单次加载超时（毫秒）
     * 超时即放弃本次尝试，避免单个源卡死导致界面长时间等待
     */
    const val VOD_SOURCE_LOAD_TIMEOUT = 1000L * 15

    /**
     * 点播聚合搜索单接口超时（毫秒）
     * 原来 8 秒，弱网站点会把首发结果拖到十几秒之后；收紧到 3 秒，超时接口直接跳过不阻塞其它源。
     * 3 秒是「慢站/死站」与「正常站」的分水岭：正常苹果CMS接口 1~2 秒内返回，3 秒不返回基本可放弃，
     * 收紧后同预算内能覆盖更多站点（与生产端 estimate_dispatchable 的 request_timeout_ms=3000 对齐）。
     */
    const val VOD_SEARCH_TIMEOUT = 1000L * 3

    /**
     * 点播聚合搜索总耗时上限（毫秒）
     * 到点停止等待剩余接口，直接展示已经归并好的结果，保证「最坏也能在 15 秒内看到结果」。
     * 从 10 秒提到 15 秒：配合 3 秒单接口超时，6 并发下 15 秒内可覆盖约 20~24 个站点，
     * 覆盖翻倍且最坏等待仍在可接受范围（与生产端 estimate_dispatchable 的 budget_ms=15000 对齐）。
     */
    const val VOD_SEARCH_TOTAL_TIMEOUT = 1000L * 15

    /**
     * 点播聚合搜索最多请求的接口数量
     * 源配置里站点可能上百个，超出部分不参与本次搜索，避免弱网设备等待过久。
     * 上限从 20 提高到 40：接口表变大后（TVBox 配置展开的 JSON/XML/spider 站点）能覆盖更多来源，
     * 首屏时间靠「分批并发 + 总耗时上限」约束，不随接口数线性增长
     */
    const val VOD_SEARCH_MAX_API = 40

    /**
     * 聚合搜索并发度：与全局网络闸门 Semaphore(6) 对齐
     *
     * 调度改成「固定 6 个 worker 流式领取接口」后，这个名字不再是「批次大小」：
     * worker 各自独立领取下一个接口，慢接口只占用自己那一个 worker，
     * 不会像「一批跑完再开下一批」那样，让同批中已经返回的接口白等满 5 秒超时。
     */
    const val VOD_SEARCH_CONCURRENCY = 6

    /**
     * 聚合搜索最多留给 spider 站点的名额
     *
     * spider（TVBox type=3）是实验性渠道：依赖第三方 jar、失败率高、单次调用可能吃满数秒。
     * 全量 TVBox 配置里 spider 站点数常是 JSON 接口的 2~3 倍且排在配置前部，
     * 若按配置顺序直接截断 [VOD_SEARCH_MAX_API]，名额会被 spider 占满，
     * 大量可用的 JSON 接口 10 秒内根本轮不到（实测 325 站配置：83 个 JSON 只有 9 个进名单）。
     */
    const val VOD_SEARCH_SPIDER_MAX_API = 6

    /**
     * 点播搜索按需智能翻页的补搜总预算（毫秒）
     * 仅当首轮严格同名/目标年份命中不足时触发，补搜 pg=2、pg=3 独立预算，不触发时零额外耗时
     */
    const val VOD_SEARCH_EXTRA_BUDGET = 8000L

    /** 点播搜索按需补搜的最大页码（首轮 pg=1 之后最多补拉 pg=2、pg=3） */
    const val VOD_SEARCH_PAGING_MAX_PAGE = 3

    /** 点播搜索按需补搜参与站点上限（按首轮优先级取前 N 个满页 HTTP JSON/XML 站点） */
    const val VOD_SEARCH_PAGING_MAX_SOURCES = 8

    /** 首轮搜索固定预留给「未测试但延迟/健康分较好」HTTP 站点的探索位数量 */
    const val VOD_SEARCH_EXPLORE_SLOTS = 8

    /** 尾部覆盖波最多补搜的 HTTP 站点数量（从被首轮名额截断的站点中按优先级取前 N 个） */
    const val VOD_SEARCH_TAIL_MAX_SOURCES = 25

    /** 无 pagecount 时单站本页原始条目数达到该值即视为「满页」，可继续翻页 */
    const val VOD_SEARCH_FULL_PAGE_MIN_ITEMS = 10

    /** 严格同名卡片数量低于该阈值时触发按需补搜 */
    const val VOD_SEARCH_STRICT_MIN_CARDS = 3

    /**
     * TVBox 多仓最大展开层数（主仓为第 0 层）
     * 限制递归深度，防止仓中套仓无限展开
     */
    const val VOD_TVBOX_REPO_MAX_DEPTH = 3

    /**
     * TVBox 多仓单次最多拉取的子配置数量
     * 多仓动辄几十个仓库，超出的仓不再展开，避免一次拉爆网络
     */
    const val VOD_TVBOX_REPO_MAX_CONFIG = 16

    /**
     * TVBox 多仓展开出的接口数量上限
     */
    const val VOD_TVBOX_MAX_API = 60

    /**
     * 点播测速单次请求超时（毫秒），规范要求严格 3000ms（连接 / 读取）
     */
    const val VOD_SPEED_TEST_TIMEOUT = 3000L

    /**
     * 点播测速单次调用整体超时（毫秒）：放宽到 5000ms，
     * 避免合法 302 跳转或稍大的 m3u8 列表在 3000ms 内被整调用误杀
     */
    const val VOD_SPEED_TEST_CALL_TIMEOUT = 5000L

    /**
     * 点播测速预热字节数：先读这么多并直接抛弃，跳过 TCP 慢启动与首包波动，不计入速率
     */
    const val VOD_SPEED_TEST_WARMUP_BYTES = 65536L

    /**
     * 点播测速正式读取时长封顶（毫秒）：正式采样最多 2 秒，按「正式读取字节 / 正式读取纯耗时」折算速率
     */
    const val VOD_SPEED_TEST_MEASURE_WINDOW_MS = 2000L

    /**
     * 点播测速单条线路整体超时（毫秒）：拿到测速并发名额之后才起算，
     * 含 m3u8 解析 + 分片采样 + 最多 1 次轻量重试；排队等待不计入预算
     */
    const val VOD_SPEED_TEST_LINE_TIMEOUT = 1000L * 9

    /**
     * 点播测速专用并发上限：最多 3 条线路同时测速，避免弱网下互相抢占带宽造成假超时
     */
    const val VOD_SPEED_TEST_CONCURRENCY = 3

    /**
     * 点播测速失败步骤的轻量重试间隔（毫秒）：每条线路最多重试 1 次
     */
    const val VOD_SPEED_TEST_RETRY_DELAY = 250L

    /**
     * 实验性 spider 包（jar/dex）大小上限：超过即放弃加载，避免低内存设备被大包拖垮
     */
    const val VOD_SPIDER_JAR_MAX_BYTES = 40L * 1024 * 1024

    /**
     * 实验性 spider 包下载超时（毫秒）
     */
    const val VOD_SPIDER_JAR_TIMEOUT = 1000L * 20

    /**
     * spider 包加载失败后的重试间隔（毫秒）：期间重复搜索直接跳过，避免反复下载坏包
     */
    const val VOD_SPIDER_JAR_RETRY_DELAY = 1000L * 60 * 3

    /**
     * 同时驻留在内存中的 spider jar 类加载器上限
     * TVBox 配置里站点可各自声明 jar（可达几十个），全部驻留会占满 dex 内存（3GB 电视端易 OOM），
     * 超过上限时按加载顺序淘汰最早的 jar
     */
    const val VOD_SPIDER_JAR_MAX_LOADED = 4

    /**
     * spider 站点实例缓存上限：超出后整体清空，避免长期运行累积几十个第三方实例
     */
    const val VOD_SPIDER_SITE_CACHE_MAX = 24

    /**
     * spider 单次方法调用超时（毫秒）：第三方代码不可控，超时即放弃本次调用
     */
    const val VOD_SPIDER_CALL_TIMEOUT = 1000L * 4

    /**
     * spider 站点 init 超时（毫秒）
     * jar 站点的 init 一般只做配置缓存，js 站点的 init 需要拉取脚本与依赖库，因此比普通调用更宽松
     */
    const val VOD_SPIDER_INIT_TIMEOUT = 1000L * 8

    /**
     * spider 搜索后补全首集直链的总预算（毫秒），避免详情请求拖慢聚合搜索
     */
    const val VOD_SPIDER_SEARCH_BUDGET = 1000L * 6

    /**
     * spider 搜索后补全直链的单次详情预算（毫秒）与最多补全条数
     */
    const val VOD_SPIDER_DETAIL_BUDGET = 2500L
    const val VOD_SPIDER_DETAIL_MAX_ITEMS = 3

    /**
     * 点播测速采样字节数（请求头为 Range: bytes=0-524288）
     */
    const val VOD_SPEED_TEST_RANGE_BYTES = 524288L

    /**
     * 点播详情（分集列表）单条线路请求超时（毫秒）
     * 超时即放弃该线路，不影响其它线路的分集展示
     */
    const val VOD_DETAIL_TIMEOUT = 8000L

    /**
     * 点播详情首轮最多拉取分集的线路数量（按目标形态/年份预排序后取前 N 条）
     * 线路过多时只取前几条，避免一次打开详情页发几十个请求
     */
    const val VOD_DETAIL_MAX_LINE = 8

    /**
     * 点播详情同一张聚合卡片的总尝试线路上限
     * 首轮 [VOD_DETAIL_MAX_LINE] 条仍无正片时，在同卡内顺延补拉，累计不超过该上限
     */
    const val VOD_DETAIL_MAX_LINE_TOTAL = 14

    /**
     * 点播详情整体时间预算（毫秒）：拉线路详情前逐条检查剩余预算，超预算立即安全收尾
     */
    const val VOD_DETAIL_TOTAL_BUDGET = 1000L * 20

    /**
     * 点播快进/快退步长（毫秒）
     */
    const val VOD_SEEK_STEP = 10_000L

    /**
     * 点播大步长快进/快退（毫秒）：实体快进/快退键专用，用于「跳过片头」这类大跨度定位
     */
    const val VOD_SEEK_STEP_BIG = 60_000L

    /**
     * 点播数字跳转：输入分钟数后停手多久自动确认（毫秒）
     */
    const val VOD_SEEK_INPUT_TIMEOUT = 2000L

    /**
     * 点播快进/快退进度条：最后一次跳转后多久自动隐藏（毫秒）
     */
    const val VOD_SEEK_BAR_HIDE_DELAY = 1500L

    /**
     * 点播倍速档位（循环切换顺序）
     */
    val VOD_PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

    /**
     * 点播长按左右键连续快进的触发间隔（毫秒）
     */
    const val VOD_SEEK_REPEAT_INTERVAL = 300L

    /**
     * 点播断点续播：进度落库间隔（毫秒）
     */
    const val VOD_PROGRESS_SAVE_INTERVAL = 5000L

    /**
     * 点播断点续播：起播位置小于该值视为「从头开始」，不提示续播（毫秒）
     */
    const val VOD_RESUME_MIN_POSITION = 10_000L

    /**
     * 点播断点续播：距离结尾不足该值视为已看完，不再续播（毫秒）
     */
    const val VOD_RESUME_TAIL_MARGIN = 30_000L

    /**
     * 点播片头自动跳过：片头时长上限（毫秒，10 分钟）
     */
    const val VOD_SKIP_INTRO_MAX_MS = 10L * 60 * 1000

    /**
     * 点播片尾自动切集：片尾提前时长上限（毫秒，10 分钟）
     */
    const val VOD_SKIP_OUTRO_MAX_MS = 10L * 60 * 1000

    /**
     * 点播片头跳过安全余量：片头终点距总时长不足该值时视为无效配置，避免短片被跳过整集（毫秒）
     */
    const val VOD_SKIP_INTRO_SAFETY_MARGIN_MS = 30_000L

    /**
     * 点播跳过配置最多保留条数（按最近设置时间淘汰）
     */
    const val VOD_SKIP_CONFIG_MAX_COUNT = 100

    /**
     * 点播宽屏优选：切到备用线路后等待首帧尺寸的超时（毫秒）
     * 与 8 秒「音视频双轨」看门狗对齐：超过该时间仍拿不到首帧就不再纠缠，交给既有故障链路处理
     */
    const val VOD_WIDESCREEN_FIRST_FRAME_TIMEOUT = 8000L

    /**
     * 豆瓣公开榜单接口前缀（移动端公开集合接口，参数依次为：集合 id、条数）
     * 首页海报墙唯一数据来源，屏蔽采集站原始杂乱分类
     */
    const val DOUBAN_CHART_API =
        "https://m.douban.com/rexxar/api/v2/subject_collection/%s/items?start=0&count=%d"

    /**
     * 豆瓣接口 UA：使用移动端 UA 才会返回 year/description 等完整字段
     */
    const val DOUBAN_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"

    /**
     * 豆瓣接口 Referer：缺少该头会被反爬拦截，直接返回空内容
     */
    const val DOUBAN_REFERER = "https://m.douban.com/"

    /**
     * 豆瓣榜单单次请求超时（毫秒）
     */
    const val DOUBAN_CHART_TIMEOUT = 8000L

    /**
     * 豆瓣榜单每个分类拉取条数
     */
    const val DOUBAN_CHART_COUNT = 40

    /**
     * 海报图片下载超时（毫秒）
     */
    const val POSTER_IMAGE_TIMEOUT = 10000L

    /**
     * 海报磁盘缓存总大小上限（字节）
     * 超出后按最旧（最后修改时间最早）淘汰，避免 cacheDir 无限膨胀挤占 3GB 设备的存储与内存映射
     */
    const val POSTER_DISK_CACHE_MAX_BYTES = 200L * 1024 * 1024

    /**
     * 系统内存吃紧后暂停海报预取的时长（毫秒）
     * 预取只是体验优化，内存压力下应让路；定时自动恢复，避免永久关闭
     */
    const val POSTER_PRELOAD_PAUSE_MS = 1000L * 60

    /**
     * 播放器 userAgent
     */
    const val VIDEO_PLAYER_USER_AGENT = "ExoPlayer"

    /**
     * 直播源健康分初始值
     */
    const val LIVE_HEALTH_INITIAL = 100

    /**
     * 直播源超时（探活失败/加载超时/卡顿）单次扣分
     */
    const val LIVE_HEALTH_TIMEOUT_PENALTY = 30

    /**
     * 直播源健康分沉底阈值：低于该分数自动沉底（排到线路列表最后）
     */
    const val LIVE_HEALTH_SINK_THRESHOLD = 40

    /**
     * 直播源播放成功/探活成功时恢复的分数（上限 100）
     */
    const val LIVE_HEALTH_RECOVER_STEP = 10

    /**
     * 直播卡顿判定阈值（毫秒）：播放位置停滞超过该时间即视为卡顿，自动切换下一路高分源
     */
    const val LIVE_STALL_TIMEOUT = 4000L

    /**
     * 同一次播放故障的去重间隔（毫秒）
     * onError 与 onCutoff 常在同一次断流中先后触发，间隔内只处理一次，避免重复扣分与重复切源
     */
    const val LIVE_FAULT_DEDUPE_INTERVAL = 2000L

    /**
     * 自动切源节流：窗口时长（毫秒）与窗口内最多自动切源次数
     * 多路全坏时避免每 4~15 秒无限互切并反复弹提示，超限后停止自动切源等用户手动选择
     */
    const val LIVE_AUTO_SWITCH_WINDOW = 60_000L
    const val LIVE_AUTO_SWITCH_MAX_PER_WINDOW = 3

    /**
     * 直播线路「刚失败」冷却时长（毫秒）
     * 冷却期内该线路不参与自动选源、也不接受探活恢复分数，避免自动切源马上又选回刚失败的那条；
     * 只影响自动选择，用户手动切线路不受限制。冷却表只在进程内保存，不落库。
     */
    const val LIVE_FAILED_COOLDOWN_MS = 1000L * 60 * 10 // 10 分钟

    /**
     * 直播线路「地址失效」时长（毫秒）：播放地址返回 401/403/404/410 时判定失效
     * 这类失败重连同一地址永远无效，因此失效期远长于普通冷却（24 小时），
     * 并跳过静默重连；名单落 SP 跨重启生效，订阅源文本更新后自动解除已不在源里的地址。
     */
    const val LIVE_URL_INVALID_TTL_MS = 1000L * 60 * 60 * 24

    /**
     * 直播停在终态（线路均不可用 / 音视频双轨缺失 / 切源超限）后的低频自检间隔（毫秒）
     * 每 45 秒重新评估一次线路池（含期间热更新到达的新线路）并重试一次；
     * 用户换台或退出点播即停止，避免无限重试刷提示。
     */
    const val LIVE_TERMINAL_RETRY_INTERVAL_MS = 1000L * 45

    /**
     * 没有「更高分线路」时对当前线路的静默重连次数上限，超过即停止重试
     */
    const val LIVE_RECONNECT_MAX_WITHOUT_BETTER = 2

    /**
     * 直播探活单次请求超时（毫秒）
     */
    const val LIVE_HEALTH_PROBE_TIMEOUT = 3000L

    /**
     * 直播源主动巡检：源加载成功后延迟多久再执行（毫秒）
     * 避开启动/加载高峰，避免与正在进行的播放、节目单拉取抢网络与 IO
     */
    const val IPTV_PATROL_DELAY_MS = 1000L * 8

    /**
     * 直播源主动巡检：距上次巡检的最短间隔（毫秒）
     * 巡检是「一天一次」级别的维护性任务，节流避免频繁全量探活浪费流量
     */
    const val IPTV_PATROL_INTERVAL_MS = 1000L * 60 * 60 * 6 // 6 小时

    /**
     * 直播源主动巡检：单次最多探活的线路数
     * 全量直播源动辄几百条线路，全探一次要几分钟；限定上限、优先覆盖各频道首选线路，
     * 让失效源「提前沉底」的收益在可控成本内拿到
     */
    const val IPTV_PATROL_MAX_URLS = 120

    /**
     * 直播源主动巡检：分批大小（批内并发探活，批间串行）
     * 复用 [top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository.probe] 的并发逻辑，
     * 分批避免一次性 launch 几百个协程
     */
    const val IPTV_PATROL_BATCH_SIZE = 30

    /**
     * 「源健康度」面板最多展示的直播线路条数（超出部分不展示，避免列表过长）
     */
    const val LIVE_HEALTH_SOURCE_HEALTH_MAX_LINES = 20

    /**
     * 「源健康度」面板最多展示的点播接口条数
     */
    const val VOD_SEARCH_HEALTH_MAX_APIS = 20

    /**
     * 「源健康度」面板里点播接口命中率的「健康」判定阈值（>= 该值视为正常，低于视为偏弱）
     */
    const val VOD_SEARCH_HEALTH_OK_RATE = 0.5

    /**
     * 日志历史最大保留条数
     */
    const val LOG_HISTORY_MAX_SIZE = 50

    /**
     * 播放器加载超时
     */
    const val VIDEO_PLAYER_LOAD_TIMEOUT = 1000L * 15 // 15秒

    /**
     * 播放器首帧超时（毫秒）：prepare 后该时间内仍未出首帧即判定起播失败，交给上层换线
     * 5500ms 比 15 秒加载超时更早介入，避免坏线路让用户干等；
     * 与 8 秒「有声无画」看门狗、4 秒卡顿判定并存，互不替代（规范禁止放宽看门狗）。
     */
    const val VIDEO_PLAYER_FIRST_FRAME_TIMEOUT = 5500L

    /**
     * 有视频轨但迟迟未就绪时的首帧超时（毫秒）
     * 与 8 秒「有声无画」看门狗对齐：视频轨延迟出画是正常现象，不能比看门狗更早换线；
     * 线路本身没有视频轨（纯音频/广播流）时不触发首帧超时，交给看门狗按「无画面」处理。
     */
    const val VIDEO_PLAYER_FIRST_FRAME_TIMEOUT_WITH_VIDEO_TRACK = 8000L

    /**
     * 「需要软解优先」的线路地址名单上限（条）
     * 名单落 SP 跨重启生效，超出后按最早加入顺序淘汰，避免长期运行累积过多地址。
     */
    const val VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX = 32

    /**
     * 直播档缓冲参数（毫秒），仅直播生效；点播沿用 Media3 默认值
     *
     * - 起播缓冲从 Media3 默认 2500ms 收紧到 1200ms：切台首帧更快；
     * - 重缓冲阈值 2000ms：卡顿后恢复更快；
     * - 缓冲下限 5000ms / 上限 20000ms（默认 50 秒）：3GB 内存设备上减少常驻缓冲占用。
     * 代价是弱网下更容易触发卡顿换线，需实机确认。
     */
    const val LIVE_BUFFER_FOR_PLAYBACK_MS = 1200
    const val LIVE_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2000
    const val LIVE_MIN_BUFFER_MS = 5000
    const val LIVE_MAX_BUFFER_MS = 20000

    /**
     * 界面 超时未操作自动关闭界面
     */
    const val UI_SCREEN_AUTO_CLOSE_DELAY = 1000L * 15 // 15秒

    /**
     * 界面 时间显示前后范围
     */
    const val UI_TIME_SHOW_RANGE = 1000L * 30 // 前后30秒

    /**
     * 界面 临时面板界面显示时间
     */
    const val UI_TEMP_PANEL_SCREEN_SHOW_DURATION = 1500L // 1.5秒
}