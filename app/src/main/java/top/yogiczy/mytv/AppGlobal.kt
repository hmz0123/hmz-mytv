package top.yogiczy.mytv

import android.content.Context
import kotlinx.coroutines.sync.Semaphore
import java.io.File

/**
 * 应用全局变量
 */
object AppGlobal {
    /**
     * 应用 Context（Application 级）
     * 供需要 Context 的底层能力使用（如实验性 spider 的 init(Context, ext)）
     */
    lateinit var appContext: Context

    /**
     * 缓存目录
     */
    lateinit var cacheDir: File

    /**
     * 网络请求并发闸门
     * 直播源、节目单等外部接口请求统一从这里取许可，最多 6 路并发，
     * 避免电视端（3GB/4GB 内存）并发过高触发系统杀后台（OOM）
     */
    val networkSemaphore = Semaphore(permits = 6)
}
