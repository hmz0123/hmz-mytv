package top.yogiczy.mytv.data.repositories.vod.spider

import com.fongmi.quickjs.host.Host
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP

/**
 * js 站点（quickjs）向宿主回连的桥
 *
 * 只实现本应用能安全提供的能力：
 * - 调用超时与宿主保持一致（防止 js 侧无限等待把整次聚合搜索拖死）；
 * - User-Agent 与点播请求保持一致；
 * - Cookie 读写不落盘（本应用没有 WebView Cookie 容器），保持空实现；
 * - 对话框/打开网页等交互能力明确返回不支持，由站点调用链抛出可读原因。
 */
internal object CatVodHost : Host {

    override fun getCallTimeout(): Long = Constants.VOD_SPIDER_CALL_TIMEOUT

    override fun getUserAgent(): String = SP.videoPlayerUserAgent

    override fun getCookie(url: String): String = ""

    override fun setCookie(url: String, cookie: String): Boolean = false

    override fun openWeb(options: String): Boolean = false
}
