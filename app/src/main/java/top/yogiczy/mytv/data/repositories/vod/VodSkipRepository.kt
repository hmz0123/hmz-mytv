package top.yogiczy.mytv.data.repositories.vod

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP

/**
 * 单部剧集的片头/片尾跳过配置（按 vodKey 即「清洗片名 + 年份」整部剧共享）
 * introMs：进入每集时自动跳过的片头时长；outroMs：播放到距离结尾不足该值时自动切下一集
 */
@Serializable
data class VodSkipConfig(
    val vodKey: String = "",
    val introMs: Long = 0L,
    val outroMs: Long = 0L,
    /** 最近一次设置/修改时间，用于超出上限时淘汰最旧配置 */
    val updatedAt: Long = 0L,
)

/** 设置校验结果：ok=true 时 valueMs 为要写入的时长，失败时 message 为可直接 Toast 的提示 */
data class VodSkipValidation(
    val ok: Boolean,
    val valueMs: Long = 0L,
    val message: String = "",
)

/** 片头跳过与断点续播合并结果：skip=true 时 targetPositionMs 为合并后的起播位置 */
data class VodIntroResolution(
    val skip: Boolean,
    val targetPositionMs: Long,
    val skippedIntroMs: Long = 0L,
)

/**
 * 片头/片尾跳过纯策略（无 Android 依赖，便于单测）
 */
object VodSkipPolicy {
    /** 校验「把当前位置设为片头时长」：需 >0、不超过 10 分钟、且不贴着结尾（时长已知时） */
    fun validateIntro(positionMs: Long, durationMs: Long): VodSkipValidation {
        if (positionMs <= 0L) {
            return VodSkipValidation(false, message = "请先播放到片头结束位置再设置")
        }
        if (positionMs > Constants.VOD_SKIP_INTRO_MAX_MS) {
            return VodSkipValidation(false, message = "片头设置不能超过 10 分钟")
        }
        if (durationMs > 0L &&
            positionMs >= durationMs - Constants.VOD_SKIP_INTRO_SAFETY_MARGIN_MS
        ) {
            return VodSkipValidation(false, message = "片头位置过于接近结尾，请重新设置")
        }
        return VodSkipValidation(true, valueMs = positionMs)
    }

    /**
     * 校验「把剩余时长设为片尾提前量」：
     * 总时长已知、剩余在 (0, 10 分钟] 且当前位置已过半，避免开场误设导致整集被瞬间跳过
     */
    fun validateOutro(positionMs: Long, durationMs: Long): VodSkipValidation {
        if (durationMs <= 0L) {
            return VodSkipValidation(false, message = "当前视频时长未知，暂时无法设置片尾")
        }
        val remainingMs = durationMs - positionMs
        if (remainingMs <= 0L) {
            return VodSkipValidation(false, message = "已接近片尾，无法设置片尾时长")
        }
        if (positionMs * 2 < durationMs) {
            return VodSkipValidation(false, message = "请播放到片尾附近再设置片尾")
        }
        if (remainingMs > Constants.VOD_SKIP_OUTRO_MAX_MS) {
            return VodSkipValidation(false, message = "距片尾超过 10 分钟，请接近片尾时再设置")
        }
        return VodSkipValidation(true, valueMs = remainingMs)
    }

    /**
     * 合并「片头自动跳过」与「断点续播」：
     * - 无片头设置 / 片头贴结尾（无效）→ 保留原续播位置
     * - 从头播放或进度小于片头终点 → 跳到片头终点
     * - 已有进度 >= 片头终点 → 优先续播原进度，不倒退
     */
    fun resolveIntroStart(
        startPositionMs: Long,
        introMs: Long,
        durationMs: Long,
    ): VodIntroResolution {
        val start = startPositionMs.coerceAtLeast(0L)
        if (introMs <= 0L) return VodIntroResolution(false, start)
        // 片头终点过于贴近结尾（或超出时长）：视为无效配置，不改动起播位置
        if (durationMs > 0L &&
            introMs >= durationMs - Constants.VOD_SKIP_INTRO_SAFETY_MARGIN_MS
        ) {
            return VodIntroResolution(false, start)
        }
        if (start <= 0L || start < introMs) {
            val target = if (durationMs > 0L) {
                introMs.coerceAtMost((durationMs - 1000L).coerceAtLeast(0L))
            } else {
                introMs
            }
            return VodIntroResolution(true, target, introMs)
        }
        return VodIntroResolution(false, start)
    }

    /** 片尾自动切集判定（无状态纯函数）：最后一集、暂停、无设置、无时长/位置均不触发 */
    fun shouldSkipOutro(
        positionMs: Long,
        durationMs: Long,
        outroMs: Long,
        hasNextEpisode: Boolean,
        isPaused: Boolean,
    ): Boolean {
        if (!hasNextEpisode || isPaused) return false
        if (outroMs <= 0L || durationMs <= 0L || positionMs <= 0L) return false
        return durationMs - positionMs <= outroMs
    }
}

/**
 * 片尾自动切集防抖器：同一集只允许触发一次，换集/重新起播时重置
 */
class VodOutroTriggerGuard {
    private var lastTriggeredEpisodeKey: String? = null

    /**
     * 尝试触发一次片尾切集
     * @return true 表示本次应当切到下一集（并已记录该集已触发）
     */
    fun tryTrigger(
        episodeKey: String,
        positionMs: Long,
        durationMs: Long,
        outroMs: Long,
        hasNextEpisode: Boolean,
        isPaused: Boolean,
    ): Boolean {
        if (lastTriggeredEpisodeKey == episodeKey) return false
        if (!VodSkipPolicy.shouldSkipOutro(
                positionMs = positionMs,
                durationMs = durationMs,
                outroMs = outroMs,
                hasNextEpisode = hasNextEpisode,
                isPaused = isPaused,
            )
        ) return false
        lastTriggeredEpisodeKey = episodeKey
        return true
    }

    /** 新起播/退出点播时复位 */
    fun reset() {
        lastTriggeredEpisodeKey = null
    }
}

/** 解码跳过配置列表：空串/坏 JSON 一律回落空列表，非法条目跳过，时长夹到合法区间 */
internal fun decodeVodSkipConfigs(text: String): List<VodSkipConfig> = runCatching {
    if (text.isBlank()) return@runCatching emptyList()
    vodSkipJson.decodeFromString<List<VodSkipConfig>>(text)
        .filter { it.vodKey.isNotBlank() }
        .map { it.normalized() }
        .distinctBy { it.vodKey }
        .sortedByDescending { it.updatedAt }
        .take(Constants.VOD_SKIP_CONFIG_MAX_COUNT)
}.getOrDefault(emptyList())

/** 编码跳过配置列表 */
internal fun encodeVodSkipConfigs(list: List<VodSkipConfig>): String =
    vodSkipJson.encodeToString(list)

/**
 * 更新/新增一条跳过配置（纯函数，可单测）：
 * 时长自动夹到 [0, 上限]；片头片尾都为 0 时移除该条；最多保留最近 [Constants.VOD_SKIP_CONFIG_MAX_COUNT] 条
 */
internal fun upsertVodSkipConfig(
    list: List<VodSkipConfig>,
    vodKey: String,
    introMs: Long? = null,
    outroMs: Long? = null,
    now: Long = System.currentTimeMillis(),
): List<VodSkipConfig> {
    if (vodKey.isBlank()) return list
    val existing = list.firstOrNull { it.vodKey == vodKey } ?: VodSkipConfig(vodKey = vodKey)
    val nextIntro = (introMs ?: existing.introMs)
        .coerceIn(0L, Constants.VOD_SKIP_INTRO_MAX_MS)
    val nextOutro = (outroMs ?: existing.outroMs)
        .coerceIn(0L, Constants.VOD_SKIP_OUTRO_MAX_MS)
    val others = list.filterNot { it.vodKey == vodKey }
    if (nextIntro <= 0L && nextOutro <= 0L) {
        return others.sortedByDescending { it.updatedAt }.take(Constants.VOD_SKIP_CONFIG_MAX_COUNT)
    }
    val updated = VodSkipConfig(
        vodKey = vodKey,
        introMs = nextIntro,
        outroMs = nextOutro,
        updatedAt = now,
    )
    return (listOf(updated) + others)
        .sortedByDescending { it.updatedAt }
        .take(Constants.VOD_SKIP_CONFIG_MAX_COUNT)
}

private fun VodSkipConfig.normalized(): VodSkipConfig = copy(
    introMs = introMs.coerceIn(0L, Constants.VOD_SKIP_INTRO_MAX_MS),
    outroMs = outroMs.coerceIn(0L, Constants.VOD_SKIP_OUTRO_MAX_MS),
    updatedAt = updatedAt.coerceAtLeast(0L),
)

private val vodSkipJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
}

/**
 * 片头/片尾跳过配置持久化（SP + JSON 字符串）
 * 所有写操作串行化避免并发读改写覆盖；读操作在 IO 线程由调用方调度，数据损坏时回落空配置
 */
object VodSkipRepository {
    private val writeLock = Any()

    /** 读取某部剧的跳过配置（无配置返回空配置，不抛异常） */
    fun getConfig(vodKey: String): VodSkipConfig {
        if (vodKey.isBlank()) return VodSkipConfig()
        return decodeVodSkipConfigs(SP.vodSkipConfigJson)
            .firstOrNull { it.vodKey == vodKey }
            ?: VodSkipConfig(vodKey = vodKey)
    }

    /** 设置/覆盖片头时长，返回更新后的该剧配置 */
    fun setIntro(vodKey: String, introMs: Long): VodSkipConfig = update(vodKey) { list, now ->
        upsertVodSkipConfig(list, vodKey, introMs = introMs, now = now)
    }

    /** 清除片头设置，返回更新后的该剧配置（片尾保留） */
    fun clearIntro(vodKey: String): VodSkipConfig = update(vodKey) { list, now ->
        upsertVodSkipConfig(list, vodKey, introMs = 0L, now = now)
    }

    /** 设置/覆盖片尾提前量，返回更新后的该剧配置 */
    fun setOutro(vodKey: String, outroMs: Long): VodSkipConfig = update(vodKey) { list, now ->
        upsertVodSkipConfig(list, vodKey, outroMs = outroMs, now = now)
    }

    /** 清除片尾设置，返回更新后的该剧配置（片头保留） */
    fun clearOutro(vodKey: String): VodSkipConfig = update(vodKey) { list, now ->
        upsertVodSkipConfig(list, vodKey, outroMs = 0L, now = now)
    }

    private fun update(
        vodKey: String,
        transform: (List<VodSkipConfig>, Long) -> List<VodSkipConfig>,
    ): VodSkipConfig = synchronized(writeLock) {
        if (vodKey.isBlank()) return VodSkipConfig()
        val current = decodeVodSkipConfigs(SP.vodSkipConfigJson)
        val nextList = transform(current, System.currentTimeMillis())
        SP.vodSkipConfigJson = encodeVodSkipConfigs(nextList)
        nextList.firstOrNull { it.vodKey == vodKey } ?: VodSkipConfig(vodKey = vodKey)
    }
}
