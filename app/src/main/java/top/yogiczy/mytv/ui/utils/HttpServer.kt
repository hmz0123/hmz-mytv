package top.yogiczy.mytv.ui.utils

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.koushikdutta.async.AsyncServerSocket
import com.koushikdutta.async.AsyncServer
import com.koushikdutta.async.callback.ListenCallback
import com.koushikdutta.async.http.body.JSONObjectBody
import com.koushikdutta.async.http.body.MultipartFormDataBody
import com.koushikdutta.async.http.server.AsyncHttpServer
import com.koushikdutta.async.http.server.AsyncHttpServerRequest
import com.koushikdutta.async.http.server.AsyncHttpServerResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.R
import top.yogiczy.mytv.data.repositories.epg.EpgRepository
import top.yogiczy.mytv.data.repositories.iptv.IptvRepository
import top.yogiczy.mytv.data.repositories.BatchSourceImportResult
import top.yogiczy.mytv.data.repositories.SourceBatchImporter
import top.yogiczy.mytv.data.repositories.vod.VodSourceRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.utils.ApkInstaller
import top.yogiczy.mytv.utils.Loggable
import top.yogiczy.mytv.utils.Logger
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException

object HttpServer : Loggable() {
    private const val SERVER_PORT = 10481

    /** 上传安装包体积上限（200MB）：超过直接拒绝，避免恶意大包打满存储 */
    private const val MAX_APK_UPLOAD_BYTES = 200L * 1024 * 1024

    /** 接口鉴权头：所有 /api 接口都必须携带 */
    private const val AUTH_HEADER = "X-Auth-Token"

    private val uploadedApkFile = File(AppGlobal.cacheDir, "uploaded_apk.apk")

    private var showToast: (String) -> Unit = { }

    @Volatile
    private var server: AsyncHttpServer? = null

    /** 访问 PIN（6 位数字）：首次生成后持久化，扫码地址携带，所有接口校验 */
    val accessToken: String
        get() = SP.httpServerToken

    /** 设置页二维码/文字展示的访问地址：带令牌，扫码即可进入 */
    val serverUrl: String by lazy {
        "http://${getLocalIpAddress()}:${SERVER_PORT}/?t=$accessToken"
    }

    /**
     * 网页上传且已通过校验、等待电视端二次确认安装的安装包路径
     * 非空时界面弹出确认框：安装属于敏感操作，必须由电视前的用户在遥控器上确认
     */
    var pendingInstallApkPath by mutableStateOf<String?>(null)
        private set

    /** 最近一次上传包在公共 Download 目录的副本路径：安装器拉起失败时供用户手动查找 */
    var lastUploadedDownloadPath by mutableStateOf<String?>(null)
        private set

    fun start(context: Context, showToast: (String) -> Unit) {
        // 重复调用（如 Activity 重建）不再重复监听端口
        if (server != null) return

        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val httpServer = AsyncHttpServer()
                // 只绑定当前局域网 IP，不再监听 0.0.0.0
                httpServer.listen(LocalAddressAsyncServer(getLocalIpAddress()), SERVER_PORT)

                registerRoutes(httpServer, context)

                server = httpServer
                HttpServer.showToast = showToast
                log.i("设置服务已启动: $serverUrl（接口需携带 PIN）")
            }.onFailure { ex ->
                log.e("服务启动失败: ${ex.message}", ex)
                launch(Dispatchers.Main) {
                    Toast.makeText(context, "设置服务启动失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** 用户在电视端确认安装 / 取消安装后清理待安装状态 */
    fun clearPendingInstall() {
        pendingInstallApkPath = null
    }

    private fun registerRoutes(httpServer: AsyncHttpServer, context: Context) {
        // 静态页面本身不含敏感数据，允许不带令牌访问；敏感数据与写操作全部在 /api 下，必须带令牌
        httpServer.get("/") { _, response ->
            runCatching { handleRawResource(response, context, "text/html", R.raw.index) }
                .onFailure { log.e("返回设置页面失败", it) }
        }
        httpServer.get("/index_css.css") { _, response ->
            runCatching { handleRawResource(response, context, "text/css", R.raw.index_css) }
                .onFailure { log.e("返回样式文件失败", it) }
        }
        httpServer.get("/index_js.js") { _, response ->
            runCatching { handleRawResource(response, context, "text/javascript", R.raw.index_js) }
                .onFailure { log.e("返回脚本文件失败", it) }
        }

        httpServer.get("/api/settings") { request, response ->
            handleApiRequest(request, response) { handleGetSettings(response) }
        }

        httpServer.post("/api/settings") { request, response ->
            handleApiRequest(request, response) { handleSetSettings(request, response) }
        }

        httpServer.post("/api/sources/batch") { request, response ->
            handleApiRequest(request, response) { handleBatchAddSources(request, response) }
        }

        httpServer.post("/api/upload/apk") { request, response ->
            handleApiRequest(request, response) { handleUploadApk(request, response, context) }
        }
    }

    /**
     * 接口统一入口：先校验 PIN，再执行具体逻辑
     * 任何异常都只返回错误码并记日志，绝不让服务线程崩溃（单个请求出错不能影响服务与播放）
     */
    private fun handleApiRequest(
        request: AsyncHttpServerRequest,
        response: AsyncHttpServerResponse,
        block: () -> Unit,
    ) {
        runCatching {
            if (!isAuthorized(request)) {
                log.w("接口鉴权失败: ${request.path}")
                sendJson(response, 401, """{"message":"unauthorized"}""")
                return@runCatching
            }

            block()
        }.onFailure {
            log.e("处理接口请求失败: ${request.path}", it)
            runCatching { sendJson(response, 500, """{"message":"internal error"}""") }
        }
    }

    /** 校验请求携带的访问 PIN（不做 CORS 通配，浏览器跨源请求天然被拒） */
    private fun isAuthorized(request: AsyncHttpServerRequest): Boolean {
        val token = request.headers[AUTH_HEADER]?.trim()
        return !token.isNullOrBlank() && token == accessToken
    }

    private fun sendJson(response: AsyncHttpServerResponse, code: Int, body: String) {
        response.code(code)
        response.setContentType("application/json")
        response.send(body)
    }

    private fun handleRawResource(
        response: AsyncHttpServerResponse,
        context: Context,
        contentType: String,
        id: Int,
    ) {
        response.setContentType(contentType)
        response.send(context.resources.openRawResource(id).readBytes().decodeToString())
    }

    private fun handleGetSettings(response: AsyncHttpServerResponse) {
        response.setContentType("application/json")
        response.send(
            Json.encodeToString(
                AllSettings(
                    appTitle = Constants.APP_TITLE,
                    appRepo = Constants.APP_REPO,
                    iptvSourceUrl = SP.iptvSourceUrl,
                    vodSourceUrl = SP.vodSourceUrl,
                    epgXmlUrl = SP.epgXmlUrl,
                    videoPlayerUserAgent = SP.videoPlayerUserAgent,
                    logHistory = Logger.history,
                )
            )
        )
    }

    private fun handleSetSettings(
        request: AsyncHttpServerRequest,
        response: AsyncHttpServerResponse,
    ) {
        val body = request.getBody<JSONObjectBody>().get()
        // 全部字段用 optString：缺字段时不再抛 JSONException（原先缺字段会让回调直接抛异常）
        val iptvSourceUrl = body.optString("iptvSourceUrl", "").trim()
        val vodSourceUrl = body.optString("vodSourceUrl", "").trim()
        val epgXmlUrl = body.optString("epgXmlUrl", "").trim()
        val videoPlayerUserAgent = body.optString("videoPlayerUserAgent", "").trim()

        if (SP.iptvSourceUrl != iptvSourceUrl) {
            SP.iptvSourceUrl = iptvSourceUrl
            IptvRepository().clearCache()
        }

        // 推送点播源：加入点播源列表并切换为当前源，已存在时只做切换
        if (vodSourceUrl.isNotBlank() && vodSourceUrl != "null") {
            VodSourceRepository.addSource(vodSourceUrl)?.let { source ->
                VodSourceRepository.setCurrentSource(source.url)
            }
        }

        if (SP.epgXmlUrl != epgXmlUrl) {
            SP.epgXmlUrl = epgXmlUrl
            EpgRepository().clearCache()
        }

        SP.videoPlayerUserAgent = videoPlayerUserAgent

        response.send("success")
    }

    /**
     * 批量添加源：请求体 { "text": "多行地址，或 TXT 清单地址" }
     * 解析与入库全部放到 IO 线程（内部走全局网络闸门与显式超时），完成后回写汇总 JSON；
     * 这里等待整批完成再响应，浏览器才能拿到完整汇总
     */
    private fun handleBatchAddSources(
        request: AsyncHttpServerRequest,
        response: AsyncHttpServerResponse,
    ) {
        val text = runCatching {
            request.getBody<JSONObjectBody>().get().optString("text", "")
        }.getOrElse {
            log.e("批量添加源请求体解析失败", it)
            ""
        }

        val result = runCatching { runBlocking(Dispatchers.IO) { SourceBatchImporter.importBatch(text) } }
            .getOrElse { ex ->
                log.e("批量添加源失败", ex)
                BatchSourceImportResult(message = "批量添加失败：${ex.message ?: "未知错误"}")
            }

        response.setContentType("application/json")
        response.send(Json.encodeToString(result))
    }

    /**
     * 接收网页上传的安装包
     *
     * 安全约束：
     * 1. 必须带正确 PIN（由 handleApiRequest 统一校验）；
     * 2. Content-Length 与累计字节数都不得超过 [MAX_APK_UPLOAD_BYTES]；
     * 3. 只接受 .apk，并在落盘后校验「包名 + 签名」与当前应用一致；
     * 4. 校验通过也不安装，只置为待确认状态，由电视端用户二次确认后才会拉起安装器。
     */
    private fun handleUploadApk(
        request: AsyncHttpServerRequest,
        response: AsyncHttpServerResponse,
        context: Context,
    ) {
        val contentLength = request.headers["Content-Length"]?.toLongOrNull() ?: -1L
        if (contentLength <= 0L) {
            log.w("上传安装包被拒绝：缺少 Content-Length")
            sendJson(response, 411, """{"message":"缺少 Content-Length"}""")
            return
        }
        if (contentLength > MAX_APK_UPLOAD_BYTES) {
            log.w("上传安装包被拒绝：体积 $contentLength 超过上限")
            sendJson(response, 413, """{"message":"文件超过 200MB 上限"}""")
            return
        }

        uploadedApkFile.delete()

        val body = request.getBody<MultipartFormDataBody>()
        // 懒打开文件流：请求里没有文件（或客户端中途取消）时不会留下未关闭的句柄
        var output: java.io.OutputStream? = null
        var received = 0L
        var hasFilePart = false
        var rejectedReason: String? = null
        var lastProgress = -1

        body.setMultipartCallback { part ->
            if (part.isFile && !hasFilePart) {
                hasFilePart = true
                if (!part.filename.orEmpty().endsWith(".apk", ignoreCase = true)) {
                    rejectedReason = "只允许上传 .apk 文件"
                }

                body.setDataCallback { _, bb ->
                    if (rejectedReason != null) return@setDataCallback

                    val bytes = bb.allByteArray
                    received += bytes.size
                    if (received > MAX_APK_UPLOAD_BYTES) {
                        rejectedReason = "文件超过 200MB 上限"
                        return@setDataCallback
                    }

                    runCatching {
                        val stream = output ?: uploadedApkFile.outputStream().also { output = it }
                        stream.write(bytes)
                    }.onFailure { rejectedReason = "写入安装包失败" }

                    val progress = (received * 100f / contentLength).toInt()
                    if (progress != lastProgress) {
                        lastProgress = progress
                        showToast("正在接收安装包: $progress%")
                    }
                }
            }
        }

        body.setEndCallback {
            runCatching {
                body.dataEmitter.close()
                output?.let { stream ->
                    runCatching { stream.flush() }
                    runCatching { stream.close() }
                }
            }.onFailure { log.e("关闭上传流失败", it) }

            runCatching {
                val reason = rejectedReason
                if (reason != null) {
                    uploadedApkFile.delete()
                    showToast("安装包已拒绝：$reason")
                    log.w("上传安装包被拒绝：$reason")
                    return@runCatching
                }

                if (!hasFilePart || received <= 0L) {
                    uploadedApkFile.delete()
                    showToast("安装包已拒绝：文件为空")
                    return@runCatching
                }

                // 落盘后再做一次结构校验：包名与签名必须与当前应用一致，否则直接丢弃
                if (!ApkInstaller.isInstallableApk(context, uploadedApkFile)) {
                    uploadedApkFile.delete()
                    showToast("安装包校验失败（包名或签名不一致），已丢弃")
                    log.w("上传安装包校验失败，已丢弃")
                    return@runCatching
                }

                pendingInstallApkPath = uploadedApkFile.path
                log.i("已接收安装包，等待电视端确认安装")
                // 备份到公共 Download 属于大文件磁盘拷贝：放 IO 线程，避免阻塞设置服务的事件线程。
                // 系统安装器 / 未知来源权限出问题时，用户仍能按提示去公共 Download 手动安装
                CoroutineScope(Dispatchers.IO).launch {
                    val downloadPath = ApkInstaller.saveToPublicDownloads(context, uploadedApkFile)
                    lastUploadedDownloadPath = downloadPath
                    if (!ApkInstaller.canInstallUnknownSources(context)) {
                        showToast("请在系统设置-安全中允许安装未知来源应用")
                    } else {
                        showToast(
                            if (downloadPath != null) "安装包已保存至 $downloadPath，请在电视上确认安装"
                            else "网页上传了安装包，请在电视上确认安装"
                        )
                    }
                    log.i("安装包公共 Download 副本：$downloadPath")
                }
            }.onFailure { log.e("处理上传安装包失败", it) }
        }

        // 立即响应：上传只完成「接收 + 校验」，真正的安装必须等电视端二次确认
        sendJson(response, 200, """{"message":"已接收，请在电视端确认安装"}""")
    }

    private fun getLocalIpAddress(): String {
        val defaultIp = "0.0.0.0"

        try {
            val en = NetworkInterface.getNetworkInterfaces()
            while (en.hasMoreElements()) {
                val intf = en.nextElement()
                val enumIpAddr = intf.inetAddresses
                while (enumIpAddr.hasMoreElements()) {
                    val inetAddress = enumIpAddr.nextElement()
                    if (!inetAddress.isLoopbackAddress && inetAddress is Inet4Address) {
                        return inetAddress.hostAddress ?: defaultIp
                    }
                }
            }
            return defaultIp
        } catch (ex: SocketException) {
            log.e("IP Address: ${ex.message}", ex)
            return defaultIp
        }
    }

    /**
     * 只绑定指定网卡地址的 AsyncServer
     * AsyncHttpServer.listen(server, port) 固定传 null（等于 0.0.0.0，监听全部网卡），
     * 这里在委托前把 null 换成当前局域网 IP，缩小暴露面（拿不到 IP 时才退回监听全部）
     */
    private class LocalAddressAsyncServer(private val bindIp: String) : AsyncServer("mytv-http") {
        override fun listen(
            host: InetAddress?,
            port: Int,
            handler: ListenCallback,
        ): AsyncServerSocket {
            val address = host ?: runCatching { InetAddress.getByName(bindIp) }.getOrNull()
            return super.listen(address, port, handler)
        }
    }
}

@Serializable
private data class AllSettings(
    val appTitle: String,
    val appRepo: String,
    val iptvSourceUrl: String,
    val vodSourceUrl: String,
    val epgXmlUrl: String,
    val videoPlayerUserAgent: String,

    val logHistory: List<Logger.HistoryItem>,
)
