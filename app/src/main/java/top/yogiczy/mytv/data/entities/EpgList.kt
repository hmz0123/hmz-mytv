package top.yogiczy.mytv.data.entities

import androidx.compose.runtime.Immutable
import top.yogiczy.mytv.data.entities.Epg.Companion.currentProgrammes
import top.yogiczy.mytv.data.utils.EpgChannelNameNormalizer

@Immutable
data class EpgList(
    val value: List<Epg> = emptyList(),
) : List<Epg> by value {
    /**
     * 归一化频道名 → 节目单 索引
     * 直播源与 51zmt 对同一频道的写法不同（`CCTV-1 综合` / `CCTV1`），
     * 首次查询时构建一次映射，之后按频道查节目单都是 O(1)，
     * 避免每个频道卡片每帧都重新做归一化字符串处理
     */
    private val normalizedIndex: Map<String, Epg> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val index = HashMap<String, Epg>(value.size * 2)
        value.forEach { epg ->
            index.putIfAbsent(EpgChannelNameNormalizer.normalize(epg.channel), epg)
        }
        index
    }

    companion object {
        /**
         * 按归一化频道名查找节目单
         * 兼容「CCTV-1 综合」与「CCTV1」、「湖南卫视高清」与「湖南卫视」等写法差异
         */
        fun EpgList.epgOf(iptv: Iptv): Epg? =
            normalizedIndex[EpgChannelNameNormalizer.normalize(iptv.channelName)]

        /**
         * 当前节目/下一个节目
         */
        fun EpgList.currentProgrammes(iptv: Iptv): EpgProgrammeCurrent? {
            return epgOf(iptv)?.currentProgrammes()
        }
    }
}
