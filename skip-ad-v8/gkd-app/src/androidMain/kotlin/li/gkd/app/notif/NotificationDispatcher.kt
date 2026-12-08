package li.gkd.app.notif

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.net.toUri
import li.gkd.app.MainActivity
import li.gkd.app.app
import li.gkd.app.logging.LogUtils
import li.gkd.app.permission.PermissionStates
import li.gkd.app.resources.*
import li.gkd.app.util.AndroidTarget
import li.gkd.app.util.componentName

object NotificationDispatcher {
    // Latest successfully published snapshots, removed when their owning service ends.
    private val foregroundNotifications = mutableMapOf<Int, ForegroundNotification>()

    private val pendingIntentFlags
        get() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun build(spec: AppNotificationSpec): Notification {
        /* v2.1.22：下载完成通知的点击行为 = 直接拉起安装器（AutoUpdateProject
         * 式「点通知即装」）；文件经 FileProvider 授权——与页内 installUpdate
         * 同一 URI 同一授权链（安装授权预检由安装器弹窗链路负责，此处仅
         * 拉起；未授权时系统安装器引导用户授权）。 */
        val installApk = (spec as? PostedNotification)?.installApk
        val contentIntent =
            if (installApk != null && installApk.exists()) {
                PendingIntent.getActivity(
                    app,
                    spec.id,
                    Intent().apply {
                        component = MainActivity::class.componentName
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        action = Intent.ACTION_VIEW
                        data =
                            androidx.core.content.FileProvider.getUriForFile(
                                app,
                                "${app.packageName}.provider",
                                installApk,
                            )
                        type = "application/vnd.android.package-archive"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    pendingIntentFlags,
                )
            } else {
                PendingIntent.getActivity(
                    app,
                    spec.id,
                    Intent().apply {
                        component = MainActivity::class.componentName
                        // MainActivity 使用 singleTask，由 onNewIntent 接收跳转；不能清空已有任务栈。
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        data = spec.uri?.toUri()
                    },
                    pendingIntentFlags,
                )
            }
        val posted = spec as? PostedNotification
        val builder =
            NotificationCompat.Builder(app, spec.channel.id)
                .setSmallIcon(app.notificationSmallIcon)
                .setContentTitle(spec.title)
                .setContentText(spec.text)
                .setContentIntent(contentIntent)
                .setOngoing(spec.ongoing)
                .setAutoCancel(spec.autoCancel)
        /* v2.1.22：进度条（下载进度百分比 / 连接期不确定态） */
        if (posted?.progressIndeterminate == true) {
            builder.setProgress(0, 0, true)
        } else if (posted?.progressPercent != null) {
            builder.setProgress(100, posted.progressPercent.coerceIn(0, 100), false)
        }

        spec.stopService?.let { serviceClass ->
            val stopIntent =
                PendingIntent.getBroadcast(
                    app,
                    spec.id,
                    StopServiceReceiver.getIntent(serviceClass),
                    pendingIntentFlags,
                )
            builder
                .setDeleteIntent(stopIntent)
                .addAction(0, Res.string.action_stop.getSync(), stopIntent)
        }
        return builder.build()
    }

    fun post(notification: PostedNotification) {
        if (!PermissionStates.notification.updateAndGet()) return
        @SuppressLint("MissingPermission")
        NotificationManagerCompat.from(app).notify(notification.id, build(notification))
    }

    /** v2.1.22：移除已发布通知（版本更新进度通知的收场——取消/失败时；
     * 未授权/通知不存在时静默无害） */
    fun cancel(id: Int) {
        NotificationManagerCompat.from(app).cancel(id)
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun refreshForegroundLanguages() {
        val manager = NotificationManagerCompat.from(app)
        // StatusService computes its translated status from its own state flow.
        foregroundNotifications.values
            .filter { it.key != ForegroundNotificationKey.Status }
            .forEach { manager.notify(it.id, build(it)) }
    }

    @Synchronized
    fun forgetForeground(id: Int) {
        foregroundNotifications.remove(id)
    }

    private fun Service.canStartForeground(): Boolean {
        if (!AndroidTarget.UPSIDE_DOWN_CAKE) return true
        val serviceInfo =
            packageManager.getServiceInfo(
                ComponentName(this, javaClass),
                PackageManager.ComponentInfoFlags.of(0),
            )
        val usesSpecialUse =
            serviceInfo.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE !=
                0
        return !usesSpecialUse || PermissionStates.foregroundServiceSpecialUse.updateAndGet()
    }

    @Synchronized
    fun startForeground(service: Service, notification: ForegroundNotification): Boolean {
        if (!service.canStartForeground()) {
            service.stopSelf()
            return false
        }
        return try {
            // 系统自动重启 startRequested 的 Service 时不会经过应用侧的启动检查，
            // 且权限可能在检查后发生变化，因此这里仍需兜底 SecurityException。
            ServiceCompat.startForeground(
                service,
                notification.id,
                build(notification),
                if (AndroidTarget.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST else -1,
            )
            foregroundNotifications[notification.id] = notification
            true
        } catch (e: SecurityException) {
            service.canStartForeground()
            LogUtils.e("前台服务启动失败", service.javaClass.name, e)
            service.stopSelf()
            false
        }
    }
}
