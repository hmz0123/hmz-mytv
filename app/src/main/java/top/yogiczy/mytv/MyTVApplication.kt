package top.yogiczy.mytv

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.repositories.MyTvSourceSeeder
import top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository
import top.yogiczy.mytv.ui.utils.SP

class MyTVApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        AppGlobal.appContext = applicationContext
        AppGlobal.cacheDir = applicationContext.cacheDir
        SP.init(applicationContext)

        // 首启预置默认点播源（mytv.json）与直播灾备镜像：纯本地 SP 写，不联网、不阻塞启动
        MyTvSourceSeeder.seedIfNeeded()

        // TLS 策略：默认严格校验，仅对「播放时确认证书握手失败」的域名逐个放开（不再全局关闭校验）
        TlsTrustOverride.install()

        // 直播源健康分：仅建立数据库实例，历史分数在后台线程异步加载，绝不阻塞启动
        IptvHealthRepository.init(applicationContext)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            IptvHealthRepository.preload()
        }
    }
}
