package top.yogiczy.mytv.data.repositories.vod.spider

import android.content.Context
import com.fongmi.quickjs.RuntimeEntry
import com.github.catvod.Runtime
import com.github.catvod.runtime.QuickJsProvider
import top.yogiczy.mytv.utils.Logger
import java.util.concurrent.CompletableFuture
import java.util.function.Supplier

/**
 * catvod 解析内核的进程级初始化
 *
 * catvod 的 Spider / Net / Path / Local / Js 等都会访问 [Runtime.context]，
 * 且上游把 QuickJS 作为「外部运行时插件」获取；本应用改为进程内源码模块，
 * 因此在这里做两件事：
 * 1. 注入 Context / Toast / Dialog（本应用无内置交互弹窗，dialog 直接给出「不支持」的明确原因）；
 * 2. 注册进程内 QuickJS 运行时，使 Spider.js 与 js.eval 可用。
 *
 * 只在第一次使用 spider 时执行一次，任何失败都不抛出，由调用方按「站点不可用」处理。
 */
internal object CatVodKernel {
    private val log = Logger.create("CatVodKernel")

    @Volatile
    private var ready = false

    @Volatile
    private var initError: String? = null

    /** quickjs 运行时入口（懒加载，避免未使用 spider 时加载 native 库） */
    private val quickJsEntry by lazy { RuntimeEntry() }

    fun ensure(context: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return

            val error = runCatching {
                Runtime.set(context.applicationContext)
                Runtime.setToast { text -> log.d("catvod: ${text.take(200)}") }
                Runtime.setDialog { _, _ ->
                    CompletableFuture<String>().apply {
                        completeExceptionally(
                            UnsupportedOperationException("站点需要人工交互（验证码/登录），本应用暂不支持")
                        )
                    }
                }
                // 本应用为 Compose 单界面，无第三方插件需要的 Activity 交互能力
                Runtime.setActivity(Supplier { null })
                QuickJsProvider.set(quickJsEntry)
            }.exceptionOrNull()

            if (error != null) {
                initError = error.spiderBrief()
                log.e("catvod 内核初始化失败", error)
            } else {
                ready = true
            }
        }
    }

    /** 内核初始化失败原因（成功时返回 null），供上层拼进「站点不可用」提示 */
    fun failureReason(): String? = initError
}
