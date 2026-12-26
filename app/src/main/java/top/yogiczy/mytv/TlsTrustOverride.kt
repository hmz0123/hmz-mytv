package top.yogiczy.mytv

import android.annotation.SuppressLint
import java.net.InetAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import top.yogiczy.mytv.ui.utils.SP
import top.yogiczy.mytv.utils.Loggable

/**
 * 按域名放开的 TLS 例外（取代原先「启动即全局信任所有证书」）
 *
 * 背景：部分直播源使用自签/不受系统信任的证书。原先的做法是启动时把 HttpsURLConnection 的默认
 * SSLSocketFactory 与 HostnameVerifier 全部改成「信任所有」，等于对进程内所有 HTTPS 连接（含
 * ExoPlayer 的 DefaultHttpDataSource，它走 HttpURLConnection）关闭了 TLS 防护，任何中间人都能劫持。
 *
 * 现在的做法：
 * 1. 默认全部严格校验：未在白名单中的域名委托系统默认实现（原样校验证书与主机名）；
 * 2. 白名单按域名逐个放开，持久化在 SP，由播放侧在「证书握手失败」时按域名加入；
 * 3. 白名单不会影响更新包下载（走 OkHttp，本身有独立校验）与其它任何域名。
 */
object TlsTrustOverride : Loggable() {
    /** 允许跳过证书校验的域名（统一小写，支持以 . 开头的子域后缀） */
    private val insecureHosts = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * 允许放开的域名数量上限
     * 正常情况下只有极少数源用自签证书，白名单不会超过个位数；恶意第三方 spider 站点
     * 理论上可诱导 App 对大量域名逐个放开 TLS，因此设一个硬上限，超出后拒绝继续放开
     */
    private const val MAX_INSECURE_HOSTS = 20

    @Volatile
    private var installed = false

    /**
     * 安装「按域名选择」的 TLS 策略（Application 启动时调用一次）
     * 任何异常都只记日志并保持系统默认（严格校验），绝不因为失败而放开校验
     */
    fun install() {
        if (installed) return
        installed = true

        runCatching {
            insecureHosts.clear()
            insecureHosts.addAll(
                SP.iptvInsecureTlsHostList.map { normalize(it) }.filter { it.isNotBlank() }
            )

            // 必须在覆盖默认实现之前取到系统默认（严格校验）实现，否则会自己引用自己
            val strictSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
            val strictHostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
            val trustAllSocketFactory = createTrustAllSocketFactory()

            HttpsURLConnection.setDefaultSSLSocketFactory(
                SelectiveSslSocketFactory(strictSocketFactory, trustAllSocketFactory)
            )
            HttpsURLConnection.setDefaultHostnameVerifier { hostname, session ->
                if (isInsecureHost(hostname)) true
                else runCatching { strictHostnameVerifier.verify(hostname, session) }
                    .getOrDefault(false)
            }

            log.i("TLS 策略已就绪：默认严格校验，按域名放开 ${insecureHosts.size} 个")
        }.onFailure {
            log.e("初始化 TLS 例外失败，保持系统默认严格校验", it)
        }
    }

    /**
     * 放行某个域名的证书校验（幂等，持久化，重启后依然有效）
     * 只在播放侧确认「该域名证书握手失败」时调用
     */
    fun allowHost(host: String?) {
        val normalized = normalize(host.orEmpty())
        if (normalized.isBlank()) return
        if (insecureHosts.contains(normalized)) return
        // 白名单数量上限：超出后拒绝继续放开，避免恶意源诱导逐个放开大量域名
        if (insecureHosts.size >= MAX_INSECURE_HOSTS) {
            log.w("TLS 例外域名已达上限（$MAX_INSECURE_HOSTS 个），拒绝再放开: $normalized")
            return
        }
        if (!insecureHosts.add(normalized)) return

        runCatching {
            SP.iptvInsecureTlsHostList = SP.iptvInsecureTlsHostList + normalized
        }.onFailure { log.e("保存 TLS 例外域名失败: $normalized", it) }

        log.w("已按域名放开证书校验: $normalized")
    }

    /** 该域名是否已被放行 */
    fun isInsecureHost(host: String?): Boolean {
        val normalized = normalize(host.orEmpty())
        if (normalized.isBlank()) return false

        return insecureHosts.any { entry ->
            normalized == entry || normalized.endsWith(".$entry")
        }
    }

    private fun normalize(host: String): String = host
        .trim()
        .lowercase()
        .substringBefore(':') // 去掉可能带上的端口
        .removePrefix("[")
        .removeSuffix("]")

    private fun createTrustAllSocketFactory(): SSLSocketFactory {
        val trustAllCerts = arrayOf<TrustManager>(TrustAllTrustManager())
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, trustAllCerts, SecureRandom())
        return sslContext.socketFactory
    }

    /** 信任所有证书的 TrustManager：只允许被白名单域名使用 */
    @SuppressLint("CustomX509TrustManager")
    private class TrustAllTrustManager : X509TrustManager {
        @SuppressLint("TrustAllX509TrustManager")
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        @SuppressLint("TrustAllX509TrustManager")
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** 按目标主机选择「严格」或「信任所有」的 SSLSocketFactory */
    private class SelectiveSslSocketFactory(
        private val strict: SSLSocketFactory,
        private val trustAll: SSLSocketFactory,
    ) : SSLSocketFactory() {
        private fun pick(host: String?): SSLSocketFactory =
            if (isInsecureHost(host)) trustAll else strict

        override fun getDefaultCipherSuites(): Array<String> = strict.defaultCipherSuites

        override fun getSupportedCipherSuites(): Array<String> = strict.supportedCipherSuites

        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean) =
            pick(host).createSocket(s, host, port, autoClose)

        override fun createSocket(host: String?, port: Int) = pick(host).createSocket(host, port)

        override fun createSocket(
            host: String?,
            port: Int,
            localHost: InetAddress?,
            localPort: Int,
        ) = pick(host).createSocket(host, port, localHost, localPort)

        override fun createSocket(host: InetAddress?, port: Int) =
            pick(host?.hostName).createSocket(host, port)

        override fun createSocket(
            address: InetAddress?,
            port: Int,
            localAddress: InetAddress?,
            localPort: Int,
        ) = pick(address?.hostName).createSocket(address, port, localAddress, localPort)
    }
}
