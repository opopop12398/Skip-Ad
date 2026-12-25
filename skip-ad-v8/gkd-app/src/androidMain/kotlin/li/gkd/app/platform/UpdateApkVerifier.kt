package li.gkd.app.platform

import android.content.pm.PackageManager
import android.content.pm.Signature
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest
import li.gkd.app.META
import li.gkd.app.app
import li.gkd.app.logging.LogUtils
import li.gkd.app.network.sha256Hex
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.util.AndroidTarget

/**
 * v2.1.54 安装前四重校验（更新链安全闸）。
 *
 * 背景：下载完成时只有「大小 + SHA-256」两道闸，安装环节零校验——H5 路径的
 * installUpdate() 拿到文件就直接拉起系统安装器。SHA-256 只能防传输损坏，
 * 防不了「清单与安装包同源被篡改」：攻击者若同时控制清单与包，远端哈希
 * 照样对得上。最后一道防线必须建在设备端——本机内置的受信签名证书集合。
 *
 * 四道闸（任一不过即拒绝并删档，绝不把不可信的包交给安装器）：
 *  1. 大小：不低于 [MIN_APK_BYTES]，且与清单声明逐字节相等（清单声明了才比对）；
 *  2. SHA-256：清单提供了哈希就必须一致（失败即拒）；清单未提供（如 GitHub API
 *     兜底渠道资产无 digest）时本闸缺省，由第 4 闸兜底；
 *  3. 包身份：PackageManager 解析安装包，包名必须等于本应用，versionCode 必须
 *     与更新清单一致（清单给了版本号才比对）；
 *  4. 签名信任链：安装包签名证书的 SHA-256 必须属于 [TRUSTED_SIGNER_SHA256]
 *     （内置受信集合，与发布脚本证书基线、构建期签名铁闸同源），且与当前
 *     运行版的签名证书一致。未来签名轮换时在集合内追加新证书指纹即可，
 *     历史证书保留——新旧证书双集校验。
 *
 * 线程约定：全部是磁盘 IO + PackageManager 调用，调用方必须在 IO 线程
 * （桥线程零阻塞铁律）；桥方法只核对 [stamp]，不做任何重活。
 */
object UpdateApkVerifier {
    /** 官方签名证书指纹基线（SHA-256）。受信集合——签名轮换时追加，不删除历史指纹。 */
    internal val TRUSTED_SIGNER_SHA256 =
        setOf("05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79")

    /** 安装包大小下限：低于此值的文件不可能是完整的安装包。 */
    const val MIN_APK_BYTES = 512L * 1024

    /** 机器可读拒绝码（日志/诊断用）。 */
    enum class RejectKind {
        TOO_SMALL,
        SIZE_MISMATCH,
        SHA256_MISMATCH,
        PACKAGE_MISMATCH,
        VERSION_MISMATCH,
        SIGNATURE_MISMATCH,
        UNREADABLE,
    }

    sealed interface Decision {
        /** 四闸全过。 */
        data object Accepted : Decision

        /** @param reason 用户可读文案（不含任何地址）。 */
        class Rejected(val kind: RejectKind, val reason: String) : Decision
    }

    /** 更新清单对安装包的声明；未声明的字段为 null/0（对应闸缺省）。 */
    class Expectation(
        val sha256: String? = null,
        val size: Long = 0L,
        val versionCode: Int = 0,
    )

    /** 阻塞执行四重校验（IO 线程调用）。 */
    fun verifyBlocking(file: File, expectation: Expectation): Decision {
        val length = file.length()
        if (length < MIN_APK_BYTES) {
            return rejected(file, RejectKind.TOO_SMALL, "安装包不完整（仅 ${length / 1024}KB），已删除，请重新下载")
        }
        if (expectation.size > 0 && length != expectation.size) {
            return rejected(
                file,
                RejectKind.SIZE_MISMATCH,
                "安装包大小与更新清单不符（清单 ${expectation.size / 1024}KB，实收 ${length / 1024}KB），已删除，请重新下载",
            )
        }
        val expectedSha = expectation.sha256?.takeIf { it.isNotBlank() }
        if (expectedSha != null && !file.sha256Hex().equals(expectedSha, ignoreCase = true)) {
            return rejected(
                file,
                RejectKind.SHA256_MISMATCH,
                "安装包完整性校验未通过（SHA-256 不符），已删除，请重新下载",
            )
        }
        val archiveInfo =
            runCatching {
                if (AndroidTarget.P) {
                    app.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
                } else {
                    @Suppress("DEPRECATION")
                    app.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
                }
            }.getOrNull()
        if (archiveInfo == null) {
            return rejected(file, RejectKind.UNREADABLE, "安装包无法解析（不是有效的安装包），已删除，请重新下载")
        }
        if (archiveInfo.packageName != META.appId) {
            return rejected(file, RejectKind.PACKAGE_MISMATCH, "安装包身份不符（不是开屏卫士的安装包），已删除，请重新下载")
        }
        val archiveCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        if (expectation.versionCode > 0 && archiveCode != expectation.versionCode.toLong()) {
            return rejected(
                file,
                RejectKind.VERSION_MISMATCH,
                "安装包版本与更新清单不一致，已删除，请重新检查更新后再下载",
            )
        }
        val archiveCerts = signerCertificates(archiveInfo)
        val trusted = archiveCerts.isNotEmpty() && archiveCerts.all { it in TRUSTED_SIGNER_SHA256 }
        val runningCerts = runCatching { runningSignerCertificates() }.getOrDefault(emptySet())
        if (!trusted || runningCerts.isEmpty() || archiveCerts != runningCerts) {
            return rejected(
                file,
                RejectKind.SIGNATURE_MISMATCH,
                "安装包签名不符（不是官方签名的安装包），已删除——请从官方渠道重新下载",
            )
        }
        return Decision.Accepted
    }

    /**
     * 签名信任校验（与 [verifyApkSignature] 同语义，供 Compose 安装路径复用）：
     * 安装包签名证书必须属于内置受信集合，且与当前运行版一致；
     * 不通过抛 [SecurityException]。
     */
    fun checkSignatureTrusted(file: File) {
        val archiveInfo =
            if (AndroidTarget.P) {
                app.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                app.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            }
        val archiveCerts = signerCertificates(archiveInfo)
        val currentCerts = runningSignerCertificates()
        val trusted = archiveCerts.isNotEmpty() && archiveCerts.all { it in TRUSTED_SIGNER_SHA256 }
        if (!trusted || currentCerts.isEmpty() || archiveCerts != currentCerts) {
            throw SecurityException("update signature mismatch")
        }
    }

    /**
     * v2.1.54 装后清理：删除私有更新目录里「已安装版本及更早版本」的安装包
     * （包名是本应用且 versionCode ≤ 当前运行版），以及无法解析的残留 .apk。
     * 未安装的更新包（versionCode > 当前）保留——用户可能稍后还要安装。
     * 任何失败只记日志，绝不影响启动。
     */
    fun cleanupInstalledApks(directory: File) {
        runCatching {
            val files = directory.listFiles() ?: return
            for (f in files) {
                if (!f.isFile || !f.name.endsWith(".apk")) continue
                val info = runCatching { app.packageManager.getPackageArchiveInfo(f.absolutePath, 0) }.getOrNull()
                val ours = info != null && info.packageName == META.appId
                val installed = ours && PackageInfoCompat.getLongVersionCode(info) <= META.versionCode
                if (info == null || installed) {
                    if (f.delete()) LogUtils.i("update_apk_cleaned: ${f.name}")
                }
            }
        }.onFailure { LogUtils.w("update_apk_cleanup failed: ${it.javaClass.simpleName}") }
    }

    private fun rejected(file: File, kind: RejectKind, reason: String): Decision.Rejected {
        file.delete()
        LogUtils.w("update_apk_rejected: $kind")
        runCatching {
            EngineEventLogWriter.log(
                kind = "update_rejected",
                message = "更新安装包校验未通过（$kind），已删除——请重新下载",
                level = 1,
            )
        }
        return Decision.Rejected(kind, reason)
    }

    /** 安装包签名证书指纹集合（解析失败返回空集）。 */
    private fun signerCertificates(info: android.content.pm.PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signatures: Array<Signature>? =
            if (AndroidTarget.P) {
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            }
        return signatures.orEmpty().map { it.sha256() }.toSet()
    }

    private fun runningSignerCertificates(): Set<String> {
        val currentInfo =
            if (AndroidTarget.P) {
                app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNATURES)
            }
        return signerCertificates(currentInfo)
    }

    private fun Signature.sha256(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(toByteArray())
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
}
