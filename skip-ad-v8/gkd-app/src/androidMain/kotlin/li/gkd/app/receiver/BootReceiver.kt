package li.gkd.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking
import li.gkd.app.service.StatusService
import li.gkd.app.service.fixRestartAutomatorService
import li.gkd.app.service.recoverA11yAfterSystemEvent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                val event = if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) "my_package_replaced" else "boot"
                fixRestartAutomatorService()
                StatusService.autoStart()
                // v2.1.77：覆盖安装/开机后按用户意图恢复无障碍登记（此前开过且非显式关闭
                // 才有动作；需写安全设置权限）。goAsync + 独立线程避免广播返回后进程被回收。
                val pending = goAsync()
                Thread(
                    {
                        try {
                            runBlocking { recoverA11yAfterSystemEvent(event) }
                        } catch (_: Throwable) {
                            // 恢复链失败不影响广播收尾
                        } finally {
                            runCatching { pending.finish() }
                        }
                    },
                    "a11y-system-event",
                ).start()
            }
        }
    }
}
