package top.yogiczy.mytv.data.repositories

import top.yogiczy.mytv.data.repositories.vod.VodSourceRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP

/**
 * 首启预置默认源（点播 + 直播灾备镜像），只预置一次
 *
 * 打通「生产端 hmz-auto-iptv-sources → 消费端 hmz-mytv」的 mytv.json 断链：
 * 生产端每日筛选出 8~24 个已验证苹果CMS站点写入 mytv.json，这里在首次启动时
 * 把该配置作为默认点播源预置进列表，让点播「开箱即用」，用户无需手动填地址。
 *
 * 注意：本步骤只把 mytv.json 的「地址」写入点播源列表（纯本地 SP 操作，零网络请求），
 * 真正拉取与解析由用户进入点播/搜索时由 [top.yogiczy.mytv.data.repositories.vod.VodRepository]
 * 按需完成并缓存，符合「启动阶段绝不联网」的红线。
 */
object MyTvSourceSeeder {

    /**
     * 首启预置默认源：只执行一次
     * - 点播源列表为空时，预置 mytv.json 为默认点播源；
     * - 把生产端自建 CF 域名直播镜像并入历史清单，作为默认 gh-proxy 源之外的灾备候选。
     */
    fun seedIfNeeded() {
        // 已预置过就直接返回：用户主动清空/自定义过点播源，不再打扰
        if (SP.vodSourceSeeded) return
        SP.vodSourceSeeded = true

        // 点播源开箱即用：列表为空才预置，用户手动配过则尊重其配置。
        // 预置两个互为冗余的源（gh-proxy 镜像 + CF 直连），任一可达即可；重复站点由聚合搜索 dedupKey 去重
        if (VodSourceRepository.getSourceList().isEmpty()) {
            VodSourceRepository.addSource(Constants.MYTV_CONFIG_URL)
            VodSourceRepository.addSource(Constants.MYTV_CONFIG_URL_MIRROR_CF, name = "默认点播源（CF 镜像）")
        }

        // 直播源灾备增强：并入生产端自建 CF 域名镜像（走 SP 内部锁，避免并发丢源）
        SP.updateIptvSourceUrlHistoryList { it + Constants.IPTV_SOURCE_URL_MIRROR_CF }
    }
}
