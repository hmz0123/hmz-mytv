package top.yogiczy.mytv.data.repositories.iptv

import kotlinx.coroutines.CancellationException
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger

/**
 * 直播源主动巡检
 *
 * 背景：健康分原本只在「用户实际播放」时才被动更新——一条失效线路要等用户点到它、
 * 卡顿 4 秒、切源，才被扣一次分沉底。主动巡检把这一步提前到「用户不操作」时完成，
 * 让用户下次打开时线路列表已经是按真实存活率排好序的。
 *
 * 设计要点：
 * 1. 复用 [IptvHealthRepository.probe]：它已内置并发闸门（Semaphore(6)）、单条超时、
 *    扣分/恢复与内存镜像更新，巡检只负责「在合适的时机、以合适的规模」调用它；
 * 2. 节流：距上次巡检不足 [Constants.IPTV_PATROL_INTERVAL_MS] 直接跳过，
 *    避免每次启动都全量探活浪费流量；
 * 3. 限量 + 分批：全量直播源动辄几百条线路，全探一遍要几分钟。这里优先收集
 *    「每个频道的首选线路」并封顶 [Constants.IPTV_PATROL_MAX_URLS] 条，再按
 *    [Constants.IPTV_PATROL_BATCH_SIZE] 分小批串行执行，避免一次性 launch 几百协程；
 * 4. 全程兜底：单批失败只记日志继续下一批，绝不抛出导致崩溃；协程取消则原样上抛。
 */
object IptvSourcePatrol {
    private val log = Logger.create("IptvSourcePatrol")

    /**
     * 是否应该触发巡检（节流判定，纯函数便于单测）
     *
     * @param lastPatrolAt 上次巡检时间戳（毫秒），0 表示从未巡检过
     * @param now 当前时间戳，测试可注入
     */
    fun shouldPatrol(lastPatrolAt: Long, now: Long = System.currentTimeMillis()): Boolean =
        now - lastPatrolAt >= Constants.IPTV_PATROL_INTERVAL_MS

    /**
     * 从分组列表收集「值得巡检」的线路（纯函数便于单测）
     *
     * 策略：按「线路下标」逐轮取——第一轮取每个频道的第 0 条线路（首选线路），
     * 第二轮取第 1 条……直到凑满 [max] 条或没有更多线路。
     * 这样能在有限预算内优先覆盖到「每个频道至少一条」，而不是只探前面几个频道。
     *
     * 空白地址与重复地址会被去重跳过。
     */
    fun collectPatrolUrls(
        groupList: IptvGroupList,
        max: Int = Constants.IPTV_PATROL_MAX_URLS,
    ): List<String> {
        if (max <= 0) return emptyList()

        val channels = groupList.flatMap { it.iptvList }
        val maxLineCount = channels.maxOfOrNull { it.urlList.size } ?: 0
        if (maxLineCount == 0) return emptyList()

        val result = mutableListOf<String>()
        val seen = HashSet<String>()

        for (lineIdx in 0 until maxLineCount) {
            for (channel in channels) {
                if (result.size >= max) return result
                val url = channel.urlList.getOrNull(lineIdx)?.trim().orEmpty()
                if (url.isNotEmpty() && seen.add(url)) result.add(url)
            }
        }
        return result
    }

    /**
     * 执行一次巡检（后台协程调用，绝不阻塞主线程）
     *
     * 节流判定与「上次时间落库」都在进入实际探活前完成，避免并发重入导致重复巡检。
     */
    suspend fun patrol(groupList: IptvGroupList) {
        if (!shouldPatrol(SP.iptvLastPatrolAt)) {
            log.d("直播源巡检节流，跳过")
            return
        }

        val urls = collectPatrolUrls(groupList)
        if (urls.isEmpty()) {
            log.d("直播源巡检跳过：没有可探活的线路")
            return
        }

        // 先落库时间戳，再开始探活：即使中途被取消，本次也算做过，不会反复触发
        SP.iptvLastPatrolAt = System.currentTimeMillis()
        val batchCount = (urls.size + Constants.IPTV_PATROL_BATCH_SIZE - 1) /
                Constants.IPTV_PATROL_BATCH_SIZE
        log.i("开始直播源巡检：${urls.size} 条线路，分 $batchCount 批")

        urls.chunked(Constants.IPTV_PATROL_BATCH_SIZE).forEachIndexed { index, batch ->
            try {
                IptvHealthRepository.probe(batch)
            } catch (ex: CancellationException) {
                // 上层取消（离开页面/进程回收）原样上抛，不能吞掉
                throw ex
            } catch (ex: Exception) {
                // 单批失败只记日志继续下一批，巡检是维护性任务，绝不能因此崩溃
                log.e("直播源巡检第 ${index + 1} 批失败", ex)
            }
        }
        log.i("直播源巡检完成")
    }
}
