package top.yogiczy.mytv.data.entities

import androidx.compose.runtime.Immutable

/**
 * 网盘站点所属的网盘品牌
 *
 * 网盘站的播放地址不是 http 视频直链，而是「网盘文件引用」，必须先在该网盘 App 内登录授权，
 * 由 spider 换取真实直链后才能播放。本应用没有网盘授权态，因此这类站点起播必然失败
 * （Media3 会抛 UnrecognizedInputFormatException）。
 *
 * [UNKNOWN] 表示「确认是网盘站，但识别不出具体是哪家网盘」（如 AList 聚合、盘搜站）。
 */
@Immutable
enum class VodPanProvider(val title: String) {
    BAIDU("百度网盘"),
    QUARK("夸克网盘"),
    UC("UC网盘"),
    ALI("阿里云盘"),
    TIANYI("天翼网盘"),
    PAN115("115网盘"),
    XUNLEI("迅雷网盘"),

    /** 网盘站，但识别不出具体品牌 */
    UNKNOWN("未知网盘"),
}

/**
 * 网盘站识别结果
 *
 * [provider] 为空表示「不是网盘站」（普通采集站），非空表示该站点需要网盘授权、本应用不支持直接播放。
 * [evidence] 记录判定依据（命中的类名/配置/站点名关键字），用于日志与弹窗文案，方便用户判断是不是误判。
 */
@Immutable
data class VodPanInfo(
    val provider: VodPanProvider? = null,
    val evidence: String = "",
) {
    /** 是否网盘站（网盘站必须在起播前拦下，不能当成「线路坏了」） */
    val isPanSite: Boolean get() = provider != null

    /** 展示用网盘名（如「百度网盘」），不是网盘站时为空串 */
    val providerTitle: String get() = provider?.title.orEmpty()

    companion object {
        /** 不是网盘站 */
        val NONE = VodPanInfo()
    }
}
