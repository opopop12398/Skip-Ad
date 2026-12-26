package li.gkd.app.service

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.delay
import li.gkd.app.app
import li.gkd.app.logging.LogUtils

/**
 * v2.1.77 无障碍开启/恢复配套（对照参考实现与 GKD 上游补齐的 Android 侧落地）。
 *
 * 三件事：
 * 1. **用户意图台账**（last_known_on / explicit_off）——覆盖安装或开机后只对
 *    「此前真的开过且不是用户显式关闭」的设备做自动恢复，不擅自复活用户主动关掉的服务；
 * 2. **受控重启标志**（controlledRestart）——`enableA11yService` 的
 *    「移除 → 等 1 秒 → 补回」期间，断开回调不得把总闸关成暂停，也不得记成用户关闭；
 * 3. **内部组件显隐**（触摸优化 / 伴生服务在清单里默认 `enabled=false`）——
 *    系统无障碍列表只暴露一个「开屏卫士」入口，避免用户误开「请勿手动开启」
 *    的内部条目（伴生服务无请求时会立即 disableSelf，体感就是「点了马上弹回/开不了」）；
 *    代码需要用到内部组件时才动态启用并等系统重新注册。
 */
object A11yRecovery {
    private const val PREFS = "a11y_recovery"
    private const val KEY_LAST_ON = "last_known_on"
    private const val KEY_EXPLICIT_OFF = "explicit_off"

    private const val COMPONENT_REGISTER_TIMEOUT_MS = 2500L

    /** 受控重启（移除→延时→补回）进行中：断开回调据此抑制「关总闸/记用户关闭」。 */
    @Volatile
    var controlledRestart: Boolean = false

    /** 自动重绑最近一次尝试时刻（elapsedRealtime），用于限频。 */
    @Volatile
    var lastAutoRebindAt: Long = 0L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lastKnownOn(context: Context = app): Boolean =
        runCatching { prefs(context).getBoolean(KEY_LAST_ON, false) }.getOrDefault(false)

    fun explicitOff(context: Context = app): Boolean =
        runCatching { prefs(context).getBoolean(KEY_EXPLICIT_OFF, false) }.getOrDefault(false)

    /** 服务成功连接 / 用户手动开启：记为「用户要它开」，并清掉显式关闭标记。 */
    fun markUserEnabled(context: Context = app) {
        runCatching {
            prefs(context)
                .edit()
                .putBoolean(KEY_LAST_ON, true)
                .putBoolean(KEY_EXPLICIT_OFF, false)
                .apply()
        }.onFailure { LogUtils.w("a11y markUserEnabled failed", it) }
    }

    /** 用户主动关闭（应用内停止/系统设置关闭确认）：记为显式关闭，覆盖安装后不再自动复活。 */
    fun markUserDisabled(context: Context = app) {
        runCatching {
            prefs(context)
                .edit()
                .putBoolean(KEY_LAST_ON, false)
                .putBoolean(KEY_EXPLICIT_OFF, true)
                .apply()
        }.onFailure { LogUtils.w("a11y markUserDisabled failed", it) }
    }

    /** 系统登记里仍有本组件（用户在系统设置重开/重绑）：清掉历史显式关闭标记。 */
    fun clearExplicitOff(context: Context = app) {
        runCatching {
            val p = prefs(context)
            if (p.getBoolean(KEY_EXPLICIT_OFF, false)) {
                p.edit().putBoolean(KEY_EXPLICIT_OFF, false).putBoolean(KEY_LAST_ON, true).apply()
            }
        }.onFailure { LogUtils.w("a11y clearExplicitOff failed", it) }
    }

    /** 系统无障碍登记里是否仍含本应用的主无障碍组件（标准/触摸优化）。 */
    fun ourComponentsListed(): Boolean =
        runCatching {
            val set = app.getSecureA11yServices()
            A11yService.standardComponent in set || A11yService.privilegedComponent in set
        }.getOrDefault(false)

    /** 内部组件（系统设置里默认隐藏、只在需要时动态启用）。 */
    fun internalComponents(): List<ComponentName> =
        listOfNotNull(
            runCatching { A11yService.privilegedComponent }.getOrNull(),
            runCatching { A11yService.companionComponent }.getOrNull(),
        )

    fun isInternalComponent(component: ComponentName): Boolean =
        internalComponents().any { it == component }

    /**
     * 启动 / 覆盖安装 / 系统事件后对账内部组件显隐：
     * 系统登记引用了哪个内部组件就启用哪个，其余保持禁用（列表只显示「开屏卫士」）。
     */
    fun syncInternalComponents(context: Context = app) {
        val registered = runCatching { app.getSecureA11yServices() }.getOrNull() ?: return
        val keys = registered.map { it.flattenToShortString() }.toSet()
        for (component in internalComponents()) {
            val wanted =
                A11yEnablePolicy.internalComponentNeeded(keys, component.flattenToShortString())
            setComponentEnabled(context, component, wanted)
        }
    }

    /**
     * 写入系统登记前确保组件可被系统绑定：
     * 标准组件恒为启用；内部组件先启用，再轮询 AccessibilityManager 直到系统重新注册
     * （PackageManager 启用返回早于无障碍框架发现组件，立即写登记会被系统忽略）。
     */
    suspend fun ensureComponentReady(component: ComponentName): Boolean {
        if (!isInternalComponent(component)) return true
        val context = app
        setComponentEnabled(context, component, true)
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val deadline = SystemClock.elapsedRealtime() + COMPONENT_REGISTER_TIMEOUT_MS
        while (true) {
            val known =
                runCatching {
                    manager?.getInstalledAccessibilityServiceList()?.any { info: AccessibilityServiceInfo ->
                        info.id?.let { ComponentName.unflattenFromString(it) } == component
                    } == true
                }.getOrDefault(false)
            if (known) return true
            if (SystemClock.elapsedRealtime() >= deadline) {
                LogUtils.w("a11y component registration timeout: ${component.flattenToShortString()}")
                return false
            }
            delay(60L)
        }
    }

    private fun setComponentEnabled(context: Context, component: ComponentName, enabled: Boolean) {
        runCatching {
            val pm = context.packageManager
            val wanted =
                if (enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
            if (pm.getComponentEnabledSetting(component) != wanted) {
                pm.setComponentEnabledSetting(component, wanted, PackageManager.DONT_KILL_APP)
            }
        }.onFailure {
            LogUtils.w("a11y setComponentEnabled failed: ${component.flattenToShortString()} enabled=$enabled", it)
        }
    }
}
