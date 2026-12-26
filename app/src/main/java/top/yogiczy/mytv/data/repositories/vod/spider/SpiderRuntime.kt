package top.yogiczy.mytv.data.repositories.vod.spider

import android.content.Context
import com.github.catvod.crawler.Spider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yogiczy.mytv.data.utils.Constants

/**
 * spider 站点内核类型
 */
internal enum class SpiderKind {
    /** jar 内 com.github.catvod.spider.XXX（csp_XXX）Java 站点 */
    JAVA,

    /** drpy2 等 js 站点，由 quickjs 执行 */
    JS,

    /** python 站点，本应用不内置 Python 运行时 */
    PYTHON,

    /** 其它未知/不支持的声明（例如加固壳、非 csp_ 类名） */
    UNSUPPORTED,
}

/**
 * 单个 spider 站点实例的调用包装
 *
 * 与自研反射层的区别：内核改用 FongMi/TV 的 catvod 契约（com.github.catvod.crawler.Spider），
 * 方法签名在编译期已确定，不再依赖字符串反射；站点实例由 [SpiderJarLoader] 按 jar/js 分别创建。
 *
 * 隔离说明：所有异常（含 NoClassDefFoundError 之类的 Error）都会先转成 [SpiderUnavailableException]
 * 再交给仓库层，确保第三方代码的故障只影响该站点自身；超时策略与改造前保持一致。
 */
internal class SpiderRuntime(
    val siteKey: String,
    val siteName: String,
    val kind: SpiderKind,
    private val spider: Spider,
) {
    /**
     * 站点初始化：catvod 契约 init(Context, ext) 内部默认转发到 init(Context)
     * js 站点的 init 需要拉取脚本与依赖库，因此单独给更宽松的超时
     */
    suspend fun init(context: Context, ext: String) {
        val finished = try {
            withTimeoutOrNull(Constants.VOD_SPIDER_INIT_TIMEOUT) {
                withContext(Dispatchers.IO) { spider.init(context, ext) }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Throwable) {
            throw SpiderUnavailableException("站点 init 失败：${ex.spiderBrief()}")
        }

        if (finished == null) {
            throw SpiderUnavailableException("站点 init 超时（${Constants.VOD_SPIDER_INIT_TIMEOUT}ms）")
        }
    }

    /** 搜索：首页用两参入口，翻页用带页码的三参入口（与 catvod 契约一致） */
    suspend fun searchContent(keyword: String, quick: Boolean, page: Int): String =
        call("searchContent") {
            if (page > 1) spider.searchContent(keyword, quick, page.toString())
            else spider.searchContent(keyword, quick)
        }

    /** 详情：detailContent(List<String> ids) */
    suspend fun detailContent(vodId: String): String =
        call("detailContent") { spider.detailContent(listOf(vodId)) }

    /** 播放解析：playerContent(flag, id, vipFlags) */
    suspend fun playerContent(flag: String, id: String): String =
        call("playerContent") { spider.playerContent(flag, id, emptyList()) }

    /** 首页内容：homeContent(filter) */
    suspend fun homeContent(filter: Boolean): String =
        call("homeContent") { spider.homeContent(filter) }

    /** 分类内容：categoryContent(tid, pg, filter, extend) */
    suspend fun categoryContent(typeId: String, page: Int, filter: Boolean): String =
        call("categoryContent") {
            spider.categoryContent(typeId, page.toString(), filter, HashMap())
        }

    /** 释放站点实例（catvod 契约的 destroy，异常不外抛） */
    fun destroy() {
        runCatching { spider.destroy() }
    }

    /**
     * 受超时保护的调用外壳
     * 注意：第三方代码如果是纯阻塞调用（不响应协程取消），超时只能保证宿主不再等待，
     * 无法强行终止对方的阻塞线程，这是进程内加载第三方代码的固有边界。
     */
    private suspend fun call(action: String, block: () -> String): String = withContext(Dispatchers.IO) {
        val result = try {
            withTimeoutOrNull(Constants.VOD_SPIDER_CALL_TIMEOUT) { block() }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Throwable) {
            throw SpiderUnavailableException("$action 失败：${ex.spiderBrief()}")
        }

        result ?: throw SpiderUnavailableException(
            "$action 超时（${Constants.VOD_SPIDER_CALL_TIMEOUT}ms）"
        )
    }
}
