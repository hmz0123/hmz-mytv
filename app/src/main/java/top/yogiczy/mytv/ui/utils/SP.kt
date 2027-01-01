package top.yogiczy.mytv.ui.utils

import android.content.Context
import android.content.SharedPreferences
import top.yogiczy.mytv.data.utils.Constants

/**
 * 应用配置存储
 */
object SP {
    private const val SP_NAME = "mytv"
    private const val SP_MODE = Context.MODE_PRIVATE
    private lateinit var sp: SharedPreferences

    /** 「读取-修改-写回」类配置的写锁：避免多线程同时改写同一份列表导致丢源 */
    private val writeLock = Any()

    fun getInstance(context: Context): SharedPreferences =
        context.getSharedPreferences(SP_NAME, SP_MODE)

    fun init(context: Context) {
        sp = getInstance(context)

        // 预置备用直播源（旧的 vbskycn 源）到历史列表：新默认源（hmz）临时失效时可一键回退。
        // 用独立标记保证只预置一次，用户主动从历史里删除后不会在下次启动又冒出来
        if (!sp.getBoolean(KEY.IPTV_SOURCE_BACKUP_SEEDED.name, false)) {
            updateIptvSourceUrlHistoryList { it + Constants.IPTV_SOURCE_URL_BACKUP }
            sp.edit().putBoolean(KEY.IPTV_SOURCE_BACKUP_SEEDED.name, true).apply()
        }
    }

    enum class KEY {
        /** ==================== 应用 ==================== */
        /** 开机自启 */
        APP_BOOT_LAUNCH,

        /** 上一次最新版本 */
        APP_LAST_LATEST_VERSION,

        /** 设备显示类型 */
        APP_DEVICE_DISPLAY_TYPE,

        /** ==================== 调式 ==================== */
        /** 显示fps */
        DEBUG_SHOW_FPS,

        /** 播放器详细信息 */
        DEBUG_SHOW_VIDEO_PLAYER_METADATA,

        /** ==================== 直播源 ==================== */
        /** 上一次直播源序号 */
        IPTV_LAST_IPTV_IDX,

        /** 换台反转 */
        IPTV_CHANNEL_CHANGE_FLIP,

        /** 直播源精简 */
        IPTV_SOURCE_SIMPLIFY,

        /** 直播源url */
        IPTV_SOURCE_URL,

        /** 直播源缓存时间（毫秒） */
        IPTV_SOURCE_CACHE_TIME,

        /** 直播源可播放host列表 */
        IPTV_PLAYABLE_HOST_LIST,

        /** 直播线路「地址失效」名单（地址 + 失效截止时间戳，换行拼接） */
        IPTV_INVALID_URL_LINES,

        /** 直播劣质线路「频道维度黑名单」（归一化频道名 + 地址 + 失效截止时间戳，换行拼接） */
        IPTV_CHANNEL_URL_BLACKLIST_LINES,

        /** 直播源历史列表 */
        IPTV_SOURCE_URL_HISTORY_LIST,

        /** 是否已把备用直播源预置进历史列表（只预置一次，用户删除后不再重复添加） */
        IPTV_SOURCE_BACKUP_SEEDED,

        /** 直播源主动巡检：上次执行时间戳（毫秒），用于节流（0 表示从未巡检过） */
        IPTV_LAST_PATROL_AT,

        /** 是否启用数字选台 */
        IPTV_CHANNEL_NO_SELECT_ENABLE,

        /** 是否启用直播源频道收藏 */
        IPTV_CHANNEL_FAVORITE_ENABLE,

        /** 显示直播源频道收藏列表 */
        IPTV_CHANNEL_FAVORITE_LIST_VISIBLE,

        /** 直播源频道收藏列表 */
        IPTV_CHANNEL_FAVORITE_LIST,

        /** 允许跳过 TLS 证书校验的域名列表（按需逐域名放开，默认为空=严格校验） */
        IPTV_INSECURE_TLS_HOST_LIST,

        /** ==================== 局域网设置服务 ==================== */
        /** 设置服务访问 PIN（6 位数字），首次生成后持久化 */
        HTTP_SERVER_TOKEN,

        /** ==================== 点播源 ==================== */
        /** 当前点播源 url */
        VOD_SOURCE_URL,

        /** 点播源列表（JSON 字符串） */
        VOD_SOURCE_LIST,

        /** 是否已预置默认点播源（mytv.json，只预置一次，用户清空后不再重复添加） */
        VOD_SOURCE_SEEDED,

        /** 点播收藏列表（JSON 字符串，仅存四标准字段） */
        VOD_FAVORITE_LIST,

        /** 点播观看历史列表（JSON 字符串，仅存四标准字段） */
        VOD_HISTORY_LIST,

        /** 点播播放进度（JSON 字符串，断点续播用） */
        VOD_PLAYBACK_PROGRESS,

        /** TVBox Spider（type=3 jar/dex）实验性支持开关，默认关闭 */
        VOD_SPIDER_EXPERIMENTAL_ENABLE,

        /** 网盘站点是否参与聚合搜索，默认关闭（网盘分享链接仍需网盘 App 授权） */
        VOD_PAN_SEARCH_ENABLE,

        /** 点播接口搜索命中统计（JSON 字符串，用于下次搜索按命中率优先） */
        VOD_SEARCH_API_STAT,

        /** 已应答过的「点播源内含直播源」提示（sourceUrl|liveUrl），避免每次加载都重复询问 */
        VOD_LIVE_SOURCE_HINT_HANDLED_LIST,

        /** 聚合搜索命中的中文片名词库（回流，用于遥控器拼音首字母检索「越用越准」） */
        VOD_SEARCH_LEARNED_TITLES,

        /** 点播搜索历史关键词（JSON 字符串，最近搜索在前，由 VodSearchHistory 读写） */
        VOD_SEARCH_HISTORY,

        /** ==================== 节目单 ==================== */
        /** 启用节目单 */
        EPG_ENABLE,

        /** 节目单 xml url */
        EPG_XML_URL,

        /** 节目单刷新时间阈值（小时） */
        EPG_REFRESH_TIME_THRESHOLD,

        /** 节目单历史列表 */
        EPG_XML_URL_HISTORY_LIST,

        /** ==================== 界面 ==================== */
        /** 显示节目进度 */
        UI_SHOW_EPG_PROGRAMME_PROGRESS,

        /** 使用经典选台界面 */
        UI_USE_CLASSIC_PANEL_SCREEN,

        /** 界面密度缩放比例 */
        UI_DENSITY_SCALE_RATIO,

        /** 界面字体缩放比例 */
        UI_FONT_SCALE_RATIO,

        /** 时间显示模式 */
        UI_TIME_SHOW_MODE,

        /** 画中画模式 */
        UI_PIP_MODE,

        /** ==================== 更新 ==================== */
        /** 更新强提醒（弹窗形式） */
        UPDATE_FORCE_REMIND,

        /** ==================== 播放器 ==================== */
        /** 播放器 自定义ua */
        VIDEO_PLAYER_USER_AGENT,

        /** 播放器 加载超时 */
        VIDEO_PLAYER_LOAD_TIMEOUT,

        /** 播放器 画面比例 */
        VIDEO_PLAYER_ASPECT_RATIO,

        /** 点播片头/片尾跳过配置（JSON 字符串，仅由 VodSkipRepository 读写） */
        VOD_SKIP_CONFIG_JSON,

        /** 播放器 需要软解优先的线路地址列表（按加入顺序，上限由调用方维护） */
        VIDEO_PLAYER_SOFTWARE_DECODE_URL_LIST,
    }

    /** ==================== 应用 ==================== */
    /** 开机自启 */
    var appBootLaunch: Boolean
        get() = sp.getBoolean(KEY.APP_BOOT_LAUNCH.name, false)
        set(value) = sp.edit().putBoolean(KEY.APP_BOOT_LAUNCH.name, value).apply()

    /** 上一次最新版本 */
    var appLastLatestVersion: String
        get() = sp.getString(KEY.APP_LAST_LATEST_VERSION.name, "")!!
        set(value) = sp.edit().putString(KEY.APP_LAST_LATEST_VERSION.name, value).apply()

    /** 设备显示类型 */
    var appDeviceDisplayType: AppDeviceDisplayType
        get() = AppDeviceDisplayType.fromValue(sp.getInt(KEY.APP_DEVICE_DISPLAY_TYPE.name, 0))
        set(value) = sp.edit().putInt(KEY.APP_DEVICE_DISPLAY_TYPE.name, value.value).apply()

    /** ==================== 调式 ==================== */
    /** 显示fps */
    var debugShowFps: Boolean
        get() = sp.getBoolean(KEY.DEBUG_SHOW_FPS.name, false)
        set(value) = sp.edit().putBoolean(KEY.DEBUG_SHOW_FPS.name, value).apply()

    /** 播放器详细信息 */
    var debugShowVideoPlayerMetadata: Boolean
        get() = sp.getBoolean(KEY.DEBUG_SHOW_VIDEO_PLAYER_METADATA.name, false)
        set(value) = sp.edit().putBoolean(KEY.DEBUG_SHOW_VIDEO_PLAYER_METADATA.name, value).apply()

    /** ==================== 直播源 ==================== */
    /** 上一次直播源序号 */
    var iptvLastIptvIdx: Int
        get() = sp.getInt(KEY.IPTV_LAST_IPTV_IDX.name, 0)
        set(value) = sp.edit().putInt(KEY.IPTV_LAST_IPTV_IDX.name, value).apply()

    /** 换台反转 */
    var iptvChannelChangeFlip: Boolean
        get() = sp.getBoolean(KEY.IPTV_CHANNEL_CHANGE_FLIP.name, false)
        set(value) = sp.edit().putBoolean(KEY.IPTV_CHANNEL_CHANGE_FLIP.name, value).apply()

    /** 直播源精简 */
    var iptvSourceSimplify: Boolean
        get() = sp.getBoolean(KEY.IPTV_SOURCE_SIMPLIFY.name, false)
        set(value) = sp.edit().putBoolean(KEY.IPTV_SOURCE_SIMPLIFY.name, value).apply()

    /** 直播源 url */
    var iptvSourceUrl: String
        get() = (sp.getString(KEY.IPTV_SOURCE_URL.name, "")
            ?: "").ifBlank { Constants.IPTV_SOURCE_URL }
        set(value) = sp.edit().putString(KEY.IPTV_SOURCE_URL.name, value).apply()

    /** 直播源缓存时间（毫秒） */
    var iptvSourceCacheTime: Long
        get() = sp.getLong(KEY.IPTV_SOURCE_CACHE_TIME.name, Constants.IPTV_SOURCE_CACHE_TIME)
        set(value) = sp.edit().putLong(KEY.IPTV_SOURCE_CACHE_TIME.name, value).apply()

    /** 直播源主动巡检：上次执行时间戳（毫秒），0 表示从未巡检过，用于节流判定 */
    var iptvLastPatrolAt: Long
        get() = sp.getLong(KEY.IPTV_LAST_PATROL_AT.name, 0L)
        set(value) = sp.edit().putLong(KEY.IPTV_LAST_PATROL_AT.name, value).apply()

    /** 直播源可播放host列表 */
    var iptvPlayableHostList: Set<String>
        get() = sp.getStringSet(KEY.IPTV_PLAYABLE_HOST_LIST.name, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY.IPTV_PLAYABLE_HOST_LIST.name, value).apply()

    /**
     * 原子更新「可播放 host」列表
     * 播放线程（成功/失败时增删）与设置页（清空）都会改写它，加锁避免互相覆盖
     */
    fun updateIptvPlayableHostList(transform: (Set<String>) -> Set<String>) {
        synchronized(writeLock) {
            iptvPlayableHostList = transform(iptvPlayableHostList)
        }
    }

    /**
     * 直播线路「地址失效」名单（`地址\t失效截止时间戳`，换行拼接）
     * 由 [top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository] 维护：
     * 防盗链/下架导致的 401/403/404/410 落这里，24 小时内不参与自动选源，订阅源更新后自动解除。
     */
    var iptvInvalidUrlLines: String
        get() = sp.getString(KEY.IPTV_INVALID_URL_LINES.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.IPTV_INVALID_URL_LINES.name, value).apply()

    /**
     * 直播劣质线路「频道维度黑名单」（`归一化频道名\t地址\t失效截止时间戳`，换行拼接）
     * 由 [top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository] 维护：
     * 用户按遥控器拉黑马赛克/串台线路时，只在当前频道名下 24 小时跳过并沉底，不做全局封杀。
     */
    var iptvChannelUrlBlacklistLines: String
        get() = sp.getString(KEY.IPTV_CHANNEL_URL_BLACKLIST_LINES.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.IPTV_CHANNEL_URL_BLACKLIST_LINES.name, value).apply()

    /** 直播源历史列表 */
    var iptvSourceUrlHistoryList: Set<String>
        get() = sp.getStringSet(KEY.IPTV_SOURCE_URL_HISTORY_LIST.name, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY.IPTV_SOURCE_URL_HISTORY_LIST.name, value).apply()

    /**
     * 原子更新直播源历史列表
     * 主线程、HTTP 服务线程、批量导入线程都会做「读取-修改-写回」，
     * 无锁时后写会覆盖先写（表现为刚添加的源莫名其妙丢失），这里统一加锁串行化
     */
    fun updateIptvSourceUrlHistoryList(transform: (Set<String>) -> Set<String>) {
        synchronized(writeLock) {
            iptvSourceUrlHistoryList = transform(iptvSourceUrlHistoryList)
        }
    }

    /** 是否启用数字选台 */
    var iptvChannelNoSelectEnable: Boolean
        get() = sp.getBoolean(KEY.IPTV_CHANNEL_NO_SELECT_ENABLE.name, true)
        set(value) = sp.edit().putBoolean(KEY.IPTV_CHANNEL_NO_SELECT_ENABLE.name, value).apply()

    /** 是否启用直播源频道收藏 */
    var iptvChannelFavoriteEnable: Boolean
        get() = sp.getBoolean(KEY.IPTV_CHANNEL_FAVORITE_ENABLE.name, true)
        set(value) = sp.edit().putBoolean(KEY.IPTV_CHANNEL_FAVORITE_ENABLE.name, value).apply()

    /** 显示直播源频道收藏列表 */
    var iptvChannelFavoriteListVisible: Boolean
        get() = sp.getBoolean(KEY.IPTV_CHANNEL_FAVORITE_LIST_VISIBLE.name, false)
        set(value) = sp.edit().putBoolean(KEY.IPTV_CHANNEL_FAVORITE_LIST_VISIBLE.name, value)
            .apply()

    /** 直播源频道收藏列表 */
    var iptvChannelFavoriteList: Set<String>
        get() = sp.getStringSet(KEY.IPTV_CHANNEL_FAVORITE_LIST.name, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY.IPTV_CHANNEL_FAVORITE_LIST.name, value).apply()

    /**
     * 允许跳过 TLS 证书校验的域名列表
     * 默认为空（全部严格校验）；只有用户在播放时确实遇到证书不受信任的源，
     * 才会把该域名逐个加进来，不再全局关闭 TLS 校验
     */
    var iptvInsecureTlsHostList: Set<String>
        get() = sp.getStringSet(KEY.IPTV_INSECURE_TLS_HOST_LIST.name, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY.IPTV_INSECURE_TLS_HOST_LIST.name, value).apply()

    /** ==================== 局域网设置服务 ==================== */
    /**
     * 设置服务访问 PIN（6 位数字）
     * 首次读取时随机生成并持久化，之后的扫码地址与接口鉴权都用同一个 PIN
     */
    val httpServerToken: String
        get() = synchronized(this) {
            val saved = sp.getString(KEY.HTTP_SERVER_TOKEN.name, "") ?: ""
            if (saved.matches(Regex("\\d{6}"))) return@synchronized saved

            val generated = (100000..999999).random().toString()
            sp.edit().putString(KEY.HTTP_SERVER_TOKEN.name, generated).apply()
            generated
        }

    /** ==================== 点播源 ==================== */
    /** 当前点播源 url */
    var vodSourceUrl: String
        get() = sp.getString(KEY.VOD_SOURCE_URL.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_SOURCE_URL.name, value).apply()

    /** 点播源列表（JSON 字符串） */
    var vodSourceListJson: String
        get() = sp.getString(KEY.VOD_SOURCE_LIST.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_SOURCE_LIST.name, value).apply()

    /** 是否已预置默认点播源（mytv.json），只预置一次 */
    var vodSourceSeeded: Boolean
        get() = sp.getBoolean(KEY.VOD_SOURCE_SEEDED.name, false)
        set(value) = sp.edit().putBoolean(KEY.VOD_SOURCE_SEEDED.name, value).apply()

    /** 点播收藏列表（JSON 字符串，仅存四标准字段） */
    var vodFavoriteListJson: String
        get() = sp.getString(KEY.VOD_FAVORITE_LIST.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_FAVORITE_LIST.name, value).apply()

    /** 点播观看历史列表（JSON 字符串，仅存四标准字段） */
    var vodHistoryListJson: String
        get() = sp.getString(KEY.VOD_HISTORY_LIST.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_HISTORY_LIST.name, value).apply()

    /** 点播播放进度（JSON 字符串，断点续播用） */
    var vodPlaybackProgressJson: String
        get() = sp.getString(KEY.VOD_PLAYBACK_PROGRESS.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_PLAYBACK_PROGRESS.name, value).apply()

    /**
     * TVBox Spider（type=3 jar/dex）实验性支持开关
     * 默认关闭：只有用户显式开启后，才会尝试加载 csp_ 开头的第三方 jar/dex 站点
     */
    var vodSpiderExperimentalEnable: Boolean
        get() = sp.getBoolean(KEY.VOD_SPIDER_EXPERIMENTAL_ENABLE.name, false)
        set(value) = sp.edit().putBoolean(KEY.VOD_SPIDER_EXPERIMENTAL_ENABLE.name, value).apply()

    /**
     * 网盘站点是否参与聚合搜索
     * 默认关闭：网盘站的播放地址是网盘文件引用，必须先在该网盘 App 内登录授权，
     * 本应用拿不到授权态，纳入搜索只会白占搜索名额；用户想检索 4K 网盘资源时可手动开启，
     * 开启后搜索结果会带「网盘」角标，起播前仍会弹出授权说明面板。
     */
    var vodPanSearchEnable: Boolean
        get() = sp.getBoolean(KEY.VOD_PAN_SEARCH_ENABLE.name, false)
        set(value) = sp.edit().putBoolean(KEY.VOD_PAN_SEARCH_ENABLE.name, value).apply()

    /**
     * 点播接口搜索命中统计（JSON 字符串）
     * 记录每个接口命中的次数与最近命中时间，下次聚合搜索时优先请求更容易出结果的接口
     */
    var vodSearchApiStatJson: String
        get() = sp.getString(KEY.VOD_SEARCH_API_STAT.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_SEARCH_API_STAT.name, value).apply()

    /**
     * 已应答过的「点播源内含直播源」提示
     * 键形如 `点播源地址|直播源地址`：无论用户点了「添加」还是「取消」都记下来，
     * 同一个源只询问一次，避免每次加载点播源都弹一遍
     */
    var vodLiveSourceHintHandledList: Set<String>
        get() = sp.getStringSet(KEY.VOD_LIVE_SOURCE_HINT_HANDLED_LIST.name, emptySet()) ?: emptySet()
        set(value) = sp.edit()
            .putStringSet(KEY.VOD_LIVE_SOURCE_HINT_HANDLED_LIST.name, value)
            .apply()

    /**
     * 原子更新「已应答提示」列表
     * 设置页（点播/直播两个分类）与后续可能的推送线程都会写它，加锁避免互相覆盖
     */
    fun updateVodLiveSourceHintHandledList(transform: (Set<String>) -> Set<String>) {
        synchronized(writeLock) {
            vodLiveSourceHintHandledList = transform(vodLiveSourceHintHandledList)
        }
    }

    /**
     * 聚合搜索命中的中文片名词库（回流，用于拼音首字母检索）
     */
    var vodSearchLearnedTitles: Set<String>
        get() = sp.getStringSet(KEY.VOD_SEARCH_LEARNED_TITLES.name, emptySet()) ?: emptySet()
        set(value) = sp.edit()
            .putStringSet(KEY.VOD_SEARCH_LEARNED_TITLES.name, value)
            .apply()

    /**
     * 原子更新「学习到的片名词库」
     */
    fun updateVodSearchLearnedTitles(transform: (Set<String>) -> Set<String>) {
        synchronized(writeLock) {
            vodSearchLearnedTitles = transform(vodSearchLearnedTitles)
        }
    }

    /** 点播搜索历史关键词（JSON 字符串，仅由 [top.yogiczy.mytv.data.repositories.vod.VodSearchHistory] 读写） */
    var vodSearchHistoryJson: String
        get() = sp.getString(KEY.VOD_SEARCH_HISTORY.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_SEARCH_HISTORY.name, value).apply()

    /** ==================== 节目单 ==================== */
    /** 启用节目单 */
    var epgEnable: Boolean
        get() = sp.getBoolean(KEY.EPG_ENABLE.name, true)
        set(value) = sp.edit().putBoolean(KEY.EPG_ENABLE.name, value).apply()

    /** 节目单 xml url */
    var epgXmlUrl: String
        get() = (sp.getString(KEY.EPG_XML_URL.name, "") ?: "").ifBlank { Constants.EPG_XML_URL }
        set(value) = sp.edit().putString(KEY.EPG_XML_URL.name, value).apply()

    /** 节目单刷新时间阈值（小时） */
    var epgRefreshTimeThreshold: Int
        get() = sp.getInt(KEY.EPG_REFRESH_TIME_THRESHOLD.name, Constants.EPG_REFRESH_TIME_THRESHOLD)
        set(value) = sp.edit().putInt(KEY.EPG_REFRESH_TIME_THRESHOLD.name, value).apply()

    /** 节目单历史列表 */
    var epgXmlUrlHistoryList: Set<String>
        get() = sp.getStringSet(KEY.EPG_XML_URL_HISTORY_LIST.name, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY.EPG_XML_URL_HISTORY_LIST.name, value).apply()

    /** ==================== 界面 ==================== */
    /** 显示节目进度 */
    var uiShowEpgProgrammeProgress: Boolean
        get() = sp.getBoolean(KEY.UI_SHOW_EPG_PROGRAMME_PROGRESS.name, true)
        set(value) = sp.edit().putBoolean(KEY.UI_SHOW_EPG_PROGRAMME_PROGRESS.name, value).apply()

    /** 使用经典选台界面 */
    var uiUseClassicPanelScreen: Boolean
        get() = sp.getBoolean(KEY.UI_USE_CLASSIC_PANEL_SCREEN.name, false)
        set(value) = sp.edit().putBoolean(KEY.UI_USE_CLASSIC_PANEL_SCREEN.name, value).apply()

    /** 界面密度缩放比例 */
    var uiDensityScaleRatio: Float
        get() = sp.getFloat(KEY.UI_DENSITY_SCALE_RATIO.name, 1f)
        set(value) = sp.edit().putFloat(KEY.UI_DENSITY_SCALE_RATIO.name, value).apply()

    /** 界面字体缩放比例 */
    var uiFontScaleRatio: Float
        get() = sp.getFloat(KEY.UI_FONT_SCALE_RATIO.name, 1f)
        set(value) = sp.edit().putFloat(KEY.UI_FONT_SCALE_RATIO.name, value).apply()

    /** 时间显示模式 */
    var uiTimeShowMode: UiTimeShowMode
        get() = UiTimeShowMode.fromValue(sp.getInt(KEY.UI_TIME_SHOW_MODE.name, 0))
        set(value) = sp.edit().putInt(KEY.UI_TIME_SHOW_MODE.name, value.value).apply()

    /** 画中画模式 */
    var uiPipMode: Boolean
        get() = sp.getBoolean(KEY.UI_PIP_MODE.name, false)
        set(value) = sp.edit().putBoolean(KEY.UI_PIP_MODE.name, value).apply()

    /** ==================== 更新 ==================== */
    /** 更新强提醒（弹窗形式） */
    var updateForceRemind: Boolean
        get() = sp.getBoolean(KEY.UPDATE_FORCE_REMIND.name, false)
        set(value) = sp.edit().putBoolean(KEY.UPDATE_FORCE_REMIND.name, value).apply()

    /** ==================== 播放器 ==================== */
    /** 播放器 自定义ua */
    var videoPlayerUserAgent: String
        get() = (sp.getString(KEY.VIDEO_PLAYER_USER_AGENT.name, "") ?: "").ifBlank {
            Constants.VIDEO_PLAYER_USER_AGENT
        }
        set(value) = sp.edit().putString(KEY.VIDEO_PLAYER_USER_AGENT.name, value).apply()

    /** 播放器 加载超时 */
    var videoPlayerLoadTimeout: Long
        get() = sp.getLong(KEY.VIDEO_PLAYER_LOAD_TIMEOUT.name, Constants.VIDEO_PLAYER_LOAD_TIMEOUT)
        set(value) = sp.edit().putLong(KEY.VIDEO_PLAYER_LOAD_TIMEOUT.name, value).apply()

    /** 播放器 画面比例 */
    var videoPlayerAspectRatio: VideoPlayerAspectRatio
        get() = VideoPlayerAspectRatio.fromValue(
            sp.getInt(KEY.VIDEO_PLAYER_ASPECT_RATIO.name, VideoPlayerAspectRatio.ORIGINAL.value)
        )
        set(value) = sp.edit().putInt(KEY.VIDEO_PLAYER_ASPECT_RATIO.name, value.value).apply()

    /**
     * 点播片头/片尾跳过配置（JSON 字符串，仅由 [top.yogiczy.mytv.data.repositories.vod.VodSkipRepository] 读写）
     * 老版本无该键时默认空串，解析失败一律回落空列表，不影响既有 SP 数据
     */
    var vodSkipConfigJson: String
        get() = sp.getString(KEY.VOD_SKIP_CONFIG_JSON.name, "") ?: ""
        set(value) = sp.edit().putString(KEY.VOD_SKIP_CONFIG_JSON.name, value).apply()

    /**
     * 播放器 需要软解优先的线路地址列表（按加入顺序保存）
     *
     * 触发过「有声无画」的线路要软解优先；这份名单落 SP 后重启仍然生效，
     * 避免同一条坏线路每次重启都要再走一遍 8 秒看门狗。上限由调用方维护
     * （[Constants.VIDEO_PLAYER_SOFTWARE_DECODE_URL_MAX]）。
     *
     * 用换行拼接而不是 StringSet：StringSet 不保证顺序，无法按「最早加入」淘汰。
     */
    var videoPlayerSoftwareDecodeUrlList: List<String>
        get() = (sp.getString(KEY.VIDEO_PLAYER_SOFTWARE_DECODE_URL_LIST.name, "") ?: "")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        set(value) = sp.edit()
            .putString(
                KEY.VIDEO_PLAYER_SOFTWARE_DECODE_URL_LIST.name,
                value.filter { it.isNotBlank() }.joinToString("\n"),
            )
            .apply()

    enum class UiTimeShowMode(val value: Int) {
        /** 隐藏 */
        HIDDEN(0),

        /** 常显 */
        ALWAYS(1),

        /** 整点 */
        EVERY_HOUR(2),

        /** 半点 */
        HALF_HOUR(3);

        companion object {
            fun fromValue(value: Int): UiTimeShowMode {
                return entries.firstOrNull { it.value == value } ?: ALWAYS
            }
        }
    }

    enum class AppDeviceDisplayType(val value: Int) {
        /** tv端 */
        LEANBACK(0),

        /** 手机端 */
        MOBILE(1),

        /** 平板端 */
        PAD(2);

        companion object {
            fun fromValue(value: Int): AppDeviceDisplayType {
                return entries.firstOrNull { it.value == value } ?: LEANBACK
            }
        }
    }

    enum class VideoPlayerAspectRatio(val value: Int) {
        /** 原始 */
        ORIGINAL(0),

        /** 16:9 */
        SIXTEEN_NINE(1),

        /** 4:3 */
        FOUR_THREE(2),

        /** 自动拉伸 */
        AUTO(3);

        companion object {
            fun fromValue(value: Int): VideoPlayerAspectRatio {
                return entries.firstOrNull { it.value == value } ?: ORIGINAL
            }
        }
    }
}