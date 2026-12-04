package li.gkd.app.dns

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * 版本号来源。
 *
 * 原来读的是 Gradle 生成的 `BuildConfig`，但本项目是 aapt2 + javac + d8 的手工构建，
 * 没有 BuildConfig 这个类。改成运行时问 `PackageManager` —— 版本号本来就写在
 * AndroidManifest 里，构建脚本注入一次，这里读回来的就是最终装到手机上的那个值，
 * 不会出现「诊断导出里的版本和系统里显示的不一致」。
 */
object DnsInfo {

    @Volatile
    var VERSION_NAME: String = "?"
        private set

    @Volatile
    var VERSION_CODE: Long = 0L
        private set

    fun init(ctx: Context) {
        if (VERSION_NAME != "?" && VERSION_CODE != 0L) return
        runCatching {
            val pm = ctx.packageManager
            val pi = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ctx.packageName, 0)
            }
            VERSION_NAME = pi.versionName ?: "?"
            VERSION_CODE = if (Build.VERSION.SDK_INT >= 28) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
        }
    }
}
