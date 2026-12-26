package top.yogiczy.mytv.data.repositories.vod

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.yogiczy.mytv.data.entities.VodSource
import top.yogiczy.mytv.ui.utils.SP

/**
 * 点播源列表管理
 * 统一持久化在 SP 中，设置页与后续聚合搜索共用同一份数据
 */
object VodSourceRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * 点播源列表的写锁
     * HTTP 服务线程、批量导入线程、设置页（主线程）都会做「读取-修改-写回」，
     * 无锁时后写会覆盖先写（表现为刚添加的点播源丢失），这里统一串行化
     */
    private val writeLock = Any()

    /**
     * 读取全部点播源：数据损坏时返回空列表，绝不崩溃
     */
    fun getSourceList(): List<VodSource> = runCatching {
        val cacheData = SP.vodSourceListJson
        if (cacheData.isBlank()) emptyList()
        else json.decodeFromString<List<VodSource>>(cacheData)
    }.getOrDefault(emptyList())

    private fun saveSourceList(sourceList: List<VodSource>) {
        SP.vodSourceListJson = json.encodeToString(sourceList)
    }

    /**
     * 添加点播源（已存在时直接返回已有项），地址为空返回 null
     * 整个「读取-判重-写回」在锁内完成，避免并发添加时互相覆盖
     *
     * @param name 可选的展示名称（为空时界面展示地址），用于区分同一配置的灾备镜像源
     */
    fun addSource(url: String, name: String = ""): VodSource? = synchronized(writeLock) {
        val sourceUrl = url.trim()
        if (sourceUrl.isBlank()) return@synchronized null

        val sourceList = getSourceList()
        sourceList.firstOrNull { it.url == sourceUrl }?.let { return@synchronized it }

        val source = VodSource(url = sourceUrl, name = name.trim())
        saveSourceList(sourceList + source)
        source
    }

    /**
     * 更新点播源（成功解析后回写格式/名称）
     */
    fun updateSource(source: VodSource) = synchronized(writeLock) {
        saveSourceList(getSourceList().map { if (it.url == source.url) source else it })
    }

    /**
     * 回写该点播源配置内声明的直播源地址（TVBox 的 lives 字段）
     *
     * 只改 liveUrlList 一个字段：调用方（设置页识别流程）拿到的是「加载前的源对象」，
     * 用它整条覆盖会把并发写入的其它字段（格式、网盘标记）改回旧值。
     * 内容没变化时不写库，避免每次加载点播源都重写整份列表。
     */
    fun updateLiveUrlList(url: String, liveUrlList: List<String>) = synchronized(writeLock) {
        val sourceList = getSourceList()
        val source = sourceList.firstOrNull { it.url == url } ?: return@synchronized
        if (source.liveUrlList == liveUrlList) return@synchronized

        saveSourceList(
            sourceList.map { if (it.url == url) it.copy(liveUrlList = liveUrlList) else it }
        )
    }

    /**
     * 删除点播源；若删除的是当前源，自动切换到剩余的任意一个源
     */
    fun removeSource(url: String) = synchronized(writeLock) {
        saveSourceList(getSourceList().filterNot { it.url == url })
        if (SP.vodSourceUrl == url) {
            SP.vodSourceUrl = getSourceList().firstOrNull()?.url ?: ""
        }
    }

    /**
     * 当前点播源，未配置时返回 null
     */
    fun getCurrentSource(): VodSource? = getSourceList().firstOrNull { it.url == SP.vodSourceUrl }

    /**
     * 切换当前点播源
     */
    fun setCurrentSource(url: String) {
        SP.vodSourceUrl = url
    }
}
