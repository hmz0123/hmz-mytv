package top.yogiczy.mytv.data.repositories.vod.spider

import android.content.Context
import com.fongmi.quickjs.crawler.Loader as QuickJsLoaderBackend
import com.github.catvod.crawler.Spider
import com.github.catvod.net.Net
import com.github.catvod.utils.Crypto
import com.github.catvod.utils.Local
import dalvik.system.DexClassLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.AppGlobal
import top.yogiczy.mytv.data.repositories.vod.VodSiteTips
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Logger
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * spider 不可用异常：message 为可直接展示给用户的原因
 * 只在 spider 内部流转，最终由仓库层转成「该站点不可用」提示，绝不向上抛出
 */
internal class SpiderUnavailableException(message: String) : Exception(message)

/**
 * 把第三方异常转换成简短可读的原因（用于日志与界面提示）
 */
internal fun Throwable.spiderBrief(): String = when (this) {
    is SpiderUnavailableException -> message.orEmpty()
    is NoClassDefFoundError -> "缺少类 ${message.orEmpty()}"
    is ClassNotFoundException -> "类缺失 ${message.orEmpty()}"
    is NoSuchMethodError -> "方法签名不匹配 ${message.orEmpty()}"
    is NoSuchFieldError -> "缺少字段 ${message.orEmpty()}"
    is UnsatisfiedLinkError -> "缺少 native 库 ${message.orEmpty()}"
    is ExceptionInInitializerError -> "类初始化失败 ${(cause ?: this).message.orEmpty()}"
    is LinkageError -> "链接错误 ${message.orEmpty()}"
    else -> message ?: javaClass.simpleName
}

/**
 * md5 校验结论（纯逻辑，可单测）
 *
 * 为什么不再「md5 不符即拒绝」：真实配置里声明的 md5 经常过期（实测 tvbox.json 有 21 个站点
 * 声明值与实际包不一致），一旦硬拒绝这些站点会全部不可用。现在 md5 只作为**告警**，
 * 站点是否可用只看「能不能下载、内容是否可加载、类是否存在」。
 */
internal sealed class JarMd5Check {
    /** md5 一致，正常加载 */
    object Matched : JarMd5Check()

    /** 配置未声明 md5（或无法计算实际 md5），跳过校验 */
    object NotDeclared : JarMd5Check()

    /** md5 不一致：不再拒绝加载，记告警继续尝试（真实配置 md5 过期是常态） */
    data class Mismatched(val warning: String) : JarMd5Check()
}

/** md5 不一致时给用户看的告警文案（含「md5 不符」关键字，便于归到独立分类） */
internal fun md5MismatchWarning(expectedMd5: String, actualMd5: String): String =
    "md5 不符（声明 ${expectedMd5.take(6)}… 实际 ${actualMd5.take(6)}…），已忽略校验继续加载"

/**
 * 比对配置声明的 md5 与实际包 md5
 *
 * expected 为空或实际值取不到（读文件失败返回空串）时都算「未声明」，避免把 IO 异常当成不符；
 * 大小写不敏感（配置里常用大写）。
 */
internal fun checkJarMd5(expectedMd5: String?, actualMd5: String?): JarMd5Check {
    if (expectedMd5.isNullOrBlank() || actualMd5.isNullOrBlank()) return JarMd5Check.NotDeclared
    if (expectedMd5.trim().equals(actualMd5.trim(), ignoreCase = true)) return JarMd5Check.Matched
    return JarMd5Check.Mismatched(md5MismatchWarning(expectedMd5.trim(), actualMd5.trim()))
}

/**
 * 包内容是否为可加载格式（zip/jar 或裸 dex）
 *
 * 这是替代原「md5 闸门」的可用性判据：md5 只做告警，真正判不可用看内容像不像包。
 * zip/jar 魔数为 "PK"，裸 dex 魔数为 "dex\n"。
 */
internal fun isLoadableSpiderPackage(header: ByteArray): Boolean {
    if (header.size < 4) return false

    val isZip = header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
    val isDex = header[0] == 'd'.code.toByte() && header[1] == 'e'.code.toByte() &&
            header[2] == 'x'.code.toByte() && header[3] == '\n'.code.toByte()
    return isZip || isDex
}

/**
 * TVBox / FongMi spider 站点加载器（catvod 内核）
 *
 * 契约（与 FongMi/TV 的 api/loader/JarLoader + JsLoader 对齐）：
 * 1. 配置顶层 `"spider": "http://.../spider.jar;md5;xxx"` 指定第三方包，站点也可用 `jar` 字段覆盖；
 * 2. type=3 且 `api` 以 `csp_` 开头 → jar 内 `com.github.catvod.spider.<去掉 csp_ 的类名>`，实例是
 *    com.github.catvod.crawler.Spider 的子类，直接按编译期契约调用（不再反射逐个方法）；
 * 3. type=3 且 `api` 以 `.js` 结尾 → 交给 quickjs（com.fongmi.quickjs）执行，drpy2 等 js 站点走这条路径；
 * 4. 类加载器必须是**父优先**（标准 DexClassLoader）：catvod 运行库由宿主 APK 提供，
 *    这样 jar 里的 Spider 才能被强转成宿主的 Spider 类型；三方包里自带同名类时以宿主为准；
 * 5. `;md5;` 只作**告警**不作准入：与声明不符仍继续加载（配置里的 md5 常过期），
 *    判不可用只看下载失败、内容不是 zip/dex、站点类缺失。
 *
 * 缓存口径：类加载器按「含 md5 的包地址」缓存，同一包多个站点只下载/加载一次；
 * 同时驻留数量受 [Constants.VOD_SPIDER_JAR_MAX_LOADED] 约束，超出按加载顺序淘汰最早的。
 */
internal object SpiderJarLoader {
    private val log = Logger.create("SpiderJarLoader")

    /** spider 包下载客户端：连接/读取/整体超时均显式设置，避免弱网长时间挂起 */
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(Constants.VOD_SPIDER_JAR_TIMEOUT, TimeUnit.MILLISECONDS)
            .callTimeout(Constants.VOD_SPIDER_JAR_TIMEOUT, TimeUnit.MILLISECONDS)
            .build()
    }

    /** 包地址（含 md5 标记）→ 类加载器；失败结果短暂缓存，避免每次搜索都重复下载坏包 */
    private val loaderCache = ConcurrentHashMap<String, LoadedJar>()

    /** 已成功加载的 jar 地址顺序（LRU 淘汰用），只在 [loadMutex] 内读写 */
    private val loadedOrder = ArrayDeque<String>()

    /** 「md5 与配置声明不一致但仍加载成功」的包告警：jar 地址 → 告警文案，供站点级提示上报 */
    private val md5Warnings = ConcurrentHashMap<String, String>()

    /** 串行化加载：同一时刻只下载/建一个类加载器，避免低内存设备并发加载多个 dex */
    private val loadMutex = Mutex()

    /** quickjs 侧脚本加载器（懒加载，避免未使用 js 站点时加载 native 库） */
    private val jsBackend by lazy { QuickJsLoaderBackend() }

    private class LoadedJar(
        val loader: DexClassLoader? = null,
        val error: String = "",
        val failedAt: Long = 0L,
    )

    /**
     * 站点类型判定：jar / js / py / 不支持
     * 判定只看配置声明，不做任何 IO，便于解析阶段就给出准确提示
     */
    fun classify(siteClass: String, jarUrl: String = ""): SpiderKind {
        val api = siteClass.trim()
        val script = api.substringBefore('?').lowercase()
        return when {
            api.isEmpty() -> SpiderKind.UNSUPPORTED
            script.endsWith(".js") -> SpiderKind.JS
            script.endsWith(".py") -> SpiderKind.PYTHON
            api.startsWith("csp_", ignoreCase = true) && jarUrl.isNotBlank() -> SpiderKind.JAVA
            else -> SpiderKind.UNSUPPORTED
        }
    }

    /**
     * 创建并初始化一个站点实例
     * 所有异常都在此转成 [SpiderUnavailableException]，由上层标记该站点不可用
     */
    suspend fun createRuntime(
        context: Context,
        jarUrl: String,
        siteName: String,
        siteClass: String,
    ): SpiderRuntime {
        CatVodKernel.ensure(context)
        CatVodKernel.failureReason()?.let { throw SpiderUnavailableException("解析内核初始化失败：$it") }

        val kind = classify(siteClass, jarUrl)
        val siteKey = siteClass.trim().ifBlank { siteName.ifBlank { "spider" } }

        val spider = when (kind) {
            SpiderKind.JAVA -> newJavaSpider(context, jarUrl, siteClass, siteKey)
            SpiderKind.JS -> newJsSpider(context, jarUrl, siteClass, siteKey)
            SpiderKind.PYTHON -> throw SpiderUnavailableException("python 站点暂不支持（本应用未内置 Python 运行时）")
            SpiderKind.UNSUPPORTED -> throw SpiderUnavailableException(
                "不支持的站点类型：${siteClass.ifBlank { "未声明 api" }}（仅支持 csp_ 开头的 jar 站点与 .js 站点）"
            )
        }

        // 包 md5 与配置声明不符但加载成功：按「站点告警」上报（站点仍可用，不计入不可用）
        reportJarMd5Warning(jarUrl, siteName)

        return SpiderRuntime(siteKey = siteKey, siteName = siteName, kind = kind, spider = spider)
    }

    /**
     * 把「md5 不符但仍加载成功」的告警记进站点提示体系（[VodSiteTips] 的分类统计）
     * 只在加载成功后上报：加载失败的站点由仓库层自己上报不可用原因，避免同一站点出现两种原因
     */
    private fun reportJarMd5Warning(jarUrl: String, siteName: String) {
        val warning = md5Warnings[jarUrl] ?: return
        VodSiteTips.report(
            siteName = siteName.ifBlank { jarUrl.substringAfterLast('/').ifBlank { "spider 站点" } },
            reason = warning,
        )
    }

    /**
     * jar 站点：加载类 → 实例化 → 注入 catvod 的 net/local
     */
    private suspend fun newJavaSpider(
        context: Context,
        jarUrl: String,
        siteClass: String,
        siteKey: String,
    ): Spider {
        val loader = loadDexLoader(jarUrl, context)
        val className = "com.github.catvod.spider." + siteClass.trim().removePrefix("csp_")

        val clazz = try {
            CatVodSpiderFactory.requireSpiderClass(className, loader)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: ClassNotFoundException) {
            throw SpiderUnavailableException(
                "spider 包内没有站点类 $className（可能为加固/加密包，或配置类名与包不匹配）"
            )
        } catch (ex: Throwable) {
            throw SpiderUnavailableException("站点类 $className 校验失败：${ex.spiderBrief()}")
        }

        // catvod 契约：实例化后注入 siteKey / net / local（与 FongMi JarLoader 一致），
        // 该注入由 CatVodSpiderFactory 完成，避免 Kotlin 直接写 catvod 的公共字段
        return try {
            CatVodSpiderFactory.newSpider(clazz, siteKey, CatVodHost)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Throwable) {
            throw SpiderUnavailableException("站点类 $className 实例化失败：${ex.spiderBrief()}")
        }
    }

    /**
     * js 站点：由 quickjs 执行脚本，同样套用 catvod Spider 契约
     * 少数 js 站点还会声明 jar（提供 com.github.catvod.js.Function 等扩展），有 jar 时一并加载
     */
    private suspend fun newJsSpider(
        context: Context,
        jarUrl: String,
        jsApi: String,
        siteKey: String,
    ): Spider {
        val dex = if (jarUrl.isBlank()) null else loadDexLoader(jarUrl, context)

        return try {
            jsBackend.spider(jsApi, dex, CatVodHost).apply { this.siteKey = siteKey }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: UnsatisfiedLinkError) {
            throw SpiderUnavailableException(
                "js 站点暂不可用：当前设备 ABI（${android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}）没有 quickjs 原生库"
            )
        } catch (ex: Throwable) {
            throw SpiderUnavailableException("js 站点创建失败：${ex.spiderBrief()}")
        }
    }

    /**
     * 加载（或复用）spider 包的类加载器
     */
    private suspend fun loadDexLoader(jarUrl: String, context: Context): DexClassLoader {
        loaderCache[jarUrl]?.let { cached ->
            cached.loader?.let { return it }
            // 失败缓存只在短时间内生效，网络恢复后还能再试
            if (System.currentTimeMillis() - cached.failedAt < Constants.VOD_SPIDER_JAR_RETRY_DELAY) {
                throw SpiderUnavailableException(cached.error)
            }
        }

        return loadMutex.withLock {
            loaderCache[jarUrl]?.loader?.let { return@withLock it }

            val loader = try {
                val jarFile = prepareJarFile(jarUrl)
                createDexLoader(jarFile.absolutePath)
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Throwable) {
                val reason = if (ex is SpiderUnavailableException) ex.message.orEmpty()
                else "spider 包加载失败：${ex.spiderBrief()}"
                loaderCache[jarUrl] = LoadedJar(error = reason, failedAt = System.currentTimeMillis())
                log.e(reason, ex)
                throw SpiderUnavailableException(reason)
            }

            loaderCache[jarUrl] = LoadedJar(loader = loader)
            rememberLoader(jarUrl)
            loader
        }
    }

    /**
     * 记录已加载的 jar，并在数量超限时淘汰最早加载的一个
     * 调用方必须已持有 [loadMutex]；被淘汰的 jar 下次使用时按缓存文件重建类加载器（不会重新下载）
     */
    private fun rememberLoader(jarUrl: String) {
        loadedOrder.remove(jarUrl)
        loadedOrder.addLast(jarUrl)

        while (loadedOrder.size > Constants.VOD_SPIDER_JAR_MAX_LOADED) {
            loaderCache.remove(loadedOrder.removeFirst())
        }
    }

    /**
     * 下载并缓存 spider 包（jar/zip/裸 dex 均可），返回本地文件
     * 已存在同名缓存时直接复用；`;md5;` 标记参与缓存键，包被替换后会自动重新下载。
     *
     * md5 校验口径（已放宽）：配置里声明的 md5 经常过期（实测 21 个站点全部过期），
     * 所以 md5 不一致**不再拒绝加载**，只记告警并继续；判不可用只看下载失败与内容不可加载
     * （见 [isLoadableSpiderPackage]），类缺失则由上层按加载异常归因。
     */
    private suspend fun prepareJarFile(jarUrl: String): File = withContext(Dispatchers.IO) {
        val downloadUrl = jarUrl.substringBefore(";md5;").trim()
        if (!downloadUrl.startsWith("http://", true) && !downloadUrl.startsWith("https://", true)) {
            throw SpiderUnavailableException("spider 包地址无效：$jarUrl")
        }

        val expectedMd5 = jarUrl.substringAfter(";md5;", "").trim()
            .takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }

        val dir = File(AppGlobal.cacheDir, "spider").apply { mkdirs() }
        val fileName = UUID.nameUUIDFromBytes(jarUrl.toByteArray()).toString()
        val jarFile = File(dir, "$fileName.jar")

        if (jarFile.exists() && jarFile.length() > 0) {
            val cachedMd5Check = checkJarMd5(expectedMd5, expectedMd5?.let { Crypto.md5(jarFile) })
            if (cachedMd5Check !is JarMd5Check.Mismatched) return@withContext jarFile

            // 缓存包与声明的 md5 不一致：md5 过期是常态，只要内容还是 zip/dex 就直接复用，
            // 避免每次冷启动都重新下载整个包；只有内容不可加载才丢弃重下
            if (isLoadableSpiderPackage(jarFile.readHeader())) {
                md5Warnings[jarUrl] = cachedMd5Check.warning
                log.w("spider 包 md5 与配置声明不一致，继续复用缓存包：$downloadUrl（${cachedMd5Check.warning}）")
                return@withContext jarFile
            }
            jarFile.delete()
        }

        // 走全局网络闸门（最多 6 路并发），防止与直播源/其它点播源抢带宽
        AppGlobal.networkSemaphore.withPermit {
            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", SP.videoPlayerUserAgent)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw SpiderUnavailableException("下载 spider 包失败：HTTP ${response.code}")
                }
                val body = response.body ?: throw SpiderUnavailableException("spider 包内容为空")
                if (body.contentLength() > Constants.VOD_SPIDER_JAR_MAX_BYTES) {
                    throw SpiderUnavailableException("spider 包超过大小上限（${Constants.VOD_SPIDER_JAR_MAX_BYTES / 1024 / 1024}MB）")
                }

                val tmpFile = File(dir, "$fileName.jar.tmp")
                body.byteStream().use { input ->
                    tmpFile.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > Constants.VOD_SPIDER_JAR_MAX_BYTES) {
                                tmpFile.delete()
                                throw SpiderUnavailableException("spider 包超过大小上限")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }

                if (tmpFile.length() <= 0) {
                    tmpFile.delete()
                    throw SpiderUnavailableException("spider 包内容为空")
                }

                // 内容闸门替代原 md5 闸门：不是 zip/dex 说明下回来的其实是网页/错误内容，判不可用
                if (!isLoadableSpiderPackage(tmpFile.readHeader())) {
                    tmpFile.delete()
                    throw SpiderUnavailableException("spider 包加载失败：内容不是有效的 zip/dex（可能被替换为网页或错误内容）")
                }

                // md5 与声明不一致只告警、继续加载，站点仍可用
                when (val md5Check = checkJarMd5(expectedMd5, expectedMd5?.let { Crypto.md5(tmpFile) })) {
                    is JarMd5Check.Mismatched -> {
                        md5Warnings[jarUrl] = md5Check.warning
                        log.w("spider 包 md5 与配置声明不一致，已忽略校验继续加载：$downloadUrl（${md5Check.warning}）")
                    }

                    else -> md5Warnings.remove(jarUrl)
                }

                if (jarFile.exists()) jarFile.delete()
                if (!tmpFile.renameTo(jarFile)) {
                    tmpFile.delete()
                    throw SpiderUnavailableException("spider 包缓存失败")
                }
            }
        }

        jarFile
    }

    /** 读取文件头若干字节，用于判断包内容是否可加载（读失败返回空数组） */
    private fun File.readHeader(size: Int = 8): ByteArray = runCatching {
        val buffer = ByteArray(size)
        var read = 0
        inputStream().use { input ->
            while (read < size) {
                val count = input.read(buffer, read, size - read)
                if (count <= 0) break
                read += count
            }
        }
        buffer.copyOf(read)
    }.getOrDefault(ByteArray(0))

    /**
     * 建立类加载器（父优先）
     * 父加载器为应用自身：catvod / okhttp / org.json 等运行库由宿主提供；
     * 与 FongMi 的 JarLoader 一致，加载后调用包内 com.github.catvod.spider.Init.init(Context) 做站点全局初始化（若存在）。
     */
    private fun createDexLoader(dexPath: String): DexClassLoader {
        val optimizedDir = File(AppGlobal.cacheDir, "spider_odex").apply { mkdirs() }
        val loader = DexClassLoader(
            dexPath,
            optimizedDir.absolutePath,
            null,
            SpiderJarLoader::class.java.classLoader,
        )

        runCatching {
            val initClass = loader.loadClass("com.github.catvod.spider.Init")
            initClass.getMethod("init", Context::class.java)
                .invoke(null, AppGlobal.appContext)
        }.onFailure { ex ->
            // Init 缺失属于正常情况（大多数包没有），只有真正执行失败才记录
            if (ex !is ClassNotFoundException) log.w("spider 包 Init 初始化失败：${ex.spiderBrief()}")
        }

        return loader
    }
}
