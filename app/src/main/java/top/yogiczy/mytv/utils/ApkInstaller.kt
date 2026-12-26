package top.yogiczy.mytv.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File

object ApkInstaller : Loggable() {
    /**
     * 安装 APK
     *
     * 安装前必须通过「包名 + 签名」一致性校验：签名与当前应用不一致的包直接拒绝，
     * 即使更新包在传输过程中被替换成同包名的恶意包也装不上（更新链的最后一道闸门）。
     *
     * @return 是否已成功拉起系统安装器
     */
    @SuppressLint("SetWorldReadable")
    fun installApk(context: Context, filePath: String): Boolean = runCatching {
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) {
            log.e("安装包不存在或为空: $filePath")
            return@runCatching false
        }

        if (!isInstallableApk(context, file)) {
            log.e("安装包校验失败（包名或签名与应用不一致），已拒绝安装: $filePath")
            file.delete()
            return@runCatching false
        }

        // 已经在 cacheDir 下的包无需再复制一份（原先的 readBytes 会把整包读进堆内存）
        val cachedApkFile = if (file.parentFile?.canonicalPath == context.cacheDir.canonicalPath) {
            file
        } else {
            File(context.cacheDir, file.name).also { dest ->
                file.copyTo(dest, overwrite = true)
            }
        }

        // 解决 Android6 无法解析安装包
        cachedApkFile.setReadable(true, false)

        val uri =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) FileProvider.getUriForFile(
                context, context.packageName + ".FileProvider", cachedApkFile
            )
            else Uri.fromFile(cachedApkFile)

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            setDataAndType(uri, "application/vnd.android.package-archive")
        }

        context.startActivity(installIntent)
        true
    }.getOrElse {
        log.e("拉起安装器失败: $filePath", it)
        false
    }

    /**
     * 校验一个文件是否为「可以覆盖安装当前应用」的合法 APK
     * 判据：能被系统解析成安装包 + 包名一致 + 签名一致
     */
    fun isInstallableApk(context: Context, file: File): Boolean = runCatching {
        if (!file.exists() || file.length() <= 0L) return@runCatching false

        val archiveInfo = packageArchiveInfo(context, file) ?: return@runCatching false
        if (archiveInfo.packageName != context.packageName) return@runCatching false

        val archiveSignatures = signaturesOf(archiveInfo)
        val selfSignatures = signaturesOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
        )

        archiveSignatures.isNotEmpty() && archiveSignatures == selfSignatures
    }.getOrDefault(false)

    private fun packageArchiveInfo(context: Context, file: File): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageArchiveInfo(
                file.path,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES)
        }

    private fun signaturesOf(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()

        val signatures: Array<Signature>? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners ?: info.signingInfo?.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            }

        return signatures?.map { it.toCharsString() }?.toSet().orEmpty()
    }
}
