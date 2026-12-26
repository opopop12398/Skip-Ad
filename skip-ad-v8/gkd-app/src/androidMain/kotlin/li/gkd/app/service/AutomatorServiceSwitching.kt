package li.gkd.app.service

import android.content.ComponentName
import android.provider.Settings
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.error.BusinessError
import li.gkd.app.error.ErrorMessage
import li.gkd.app.matching.input.ForegroundIdentity
import li.gkd.app.matching.input.systemRecentCn
import li.gkd.app.matching.input.topTaskAppId
import li.gkd.app.permission.PermissionStates
import li.gkd.app.priv.AutomationService
import li.gkd.app.priv.privilegeContextFlow
import li.gkd.app.priv.recoverPrivilegeContext
import li.gkd.app.priv.requestPrivilegeRecovery
import li.gkd.app.priv.uiAutomationFlow
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.resources.*
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.settings.SettingsRepository.settings
import li.gkd.app.store.AppStore.updateEnableAutomator
import li.gkd.app.ui.app.showAccessRestrictedSettingsDialog
import li.gkd.app.ui.share.launchUi
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.componentName
import li.gkd.app.util.launchLogged
import li.songe.codeorigin.CallSite

private const val A11Y_AWAIT_START_TIME = 2000L
private const val A11Y_AWAIT_FIX_TIME = 1000L

private fun isA11yBound(component: ComponentName): Boolean =
    A11yService.instance?.let { it::class.componentName } == component

private suspend fun awaitA11yBinding(component: ComponentName): Boolean =
    withTimeoutOrNull(A11Y_AWAIT_START_TIME.milliseconds) {
        A11yService.instanceFlow.first { service ->
            service?.let { it::class.componentName } == component
        }
    } != null

private fun canContinueA11yRequest(component: ComponentName, automatic: Boolean): Boolean {
    val current = settings.value
    return current.useA11y &&
        (!automatic || (current.enableAutomator && !currentAppBlocked)) &&
        component == A11yService.preferredComponent
}

private class A11ySettingsWriteFailure(operation: String, cause: SecurityException? = null) :
    IllegalStateException("Accessibility settings write failed: $operation", cause), BusinessError {
    override val errorCode = "a11y_settings_write_failed"
    override val errorMessage = ErrorMessage.Resource(Res.string.a11y_enable_failed)
}

private inline fun writeA11ySetting(operation: String, write: () -> Boolean) {
    val written =
        try {
            write()
        } catch (error: SecurityException) {
            throw A11ySettingsWriteFailure(operation, error)
        }
    if (!written) throw A11ySettingsWriteFailure(operation)
}

private suspend fun enableA11yService(
    component: ComponentName,
    restartIfEnabled: Boolean,
    automatic: Boolean = false,
): Boolean {
    // v2.1.77：判定/等待期间服务恰好已经连上——直接成功，绝不把刚连上的服务移除重绑
    if (isA11yBound(component)) return true
    // 内部组件（触摸优化/伴生）在清单里默认隐藏：写登记前先启用并等系统重新注册
    if (!A11yRecovery.ensureComponentReady(component)) return false
    var names = app.getSecureA11yServices()
    val previousComponent =
        if (component == A11yService.standardComponent) A11yService.privilegedComponent
        else A11yService.standardComponent
    writeA11ySetting("enable ACCESSIBILITY_ENABLED") {
        app.putSecureInt(Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }
    val previousService = A11yService.instance
    fun submit(operation: String) {
        val write = { app.putSecureA11yServices(names) }
        writeA11ySetting(operation) {
            previousService?.writeReplacement(write) ?: write()
        }
    }
    names.remove(previousComponent)
    val restart = restartIfEnabled && names.contains(component)
    if (restart) {
        // v2.1.77 受控重启：移除→延时→补回全程置位。旧实现移除触发的断开回调会把
        // 总闸关掉，延时后 canContinueA11yRequest(automatic=true) 误判「用户取消」而
        // 中止——组件已移出系统登记却没补回，体感「点开一下马上弹回、再也开不了」。
        A11yRecovery.clearExplicitOff()
        A11yRecovery.controlledRestart = true
        try {
            // 无障碍出现故障，先移除再添加以触发系统重启服务。
            names.remove(component)
            submit("remove ${component.flattenToShortString()} before restart")
            // 必须等待一段时间，否则概率不会触发系统重启无障碍。
            delay(A11Y_AWAIT_FIX_TIME.milliseconds)
            if (!canContinueRestart(component)) return false
            names = app.getSecureA11yServices()
            names.remove(previousComponent)
            names.add(component)
            submit("restore after removal ${component.flattenToShortString()}")
            return true
        } finally {
            A11yRecovery.controlledRestart = false
        }
    }
    names.add(component)
    submit("enable ${component.flattenToShortString()}")
    return true
}

/**
 * v2.1.77：受控重启延时后的续行条件。
 * 只看模式与首选组件这类真实用户意图；不看总闸（enableAutomator）——旧实现正是
 * 拿它当续行依据，而被重启移除自己触发的断开改成了 false，导致重启半途而废。
 */
private fun canContinueRestart(component: ComponentName): Boolean =
    A11yEnablePolicy.shouldContinueRestart(
        useA11y = settings.value.useA11y,
        preferredMatches = component == A11yService.preferredComponent,
    )

private suspend fun startA11yService() {
    if (!PermissionStates.writeSecureSettings.updateAndGet()) {
        ToastUtils.show(Res.string.secure_settings_permission_required.getSync())
        return
    }
    val component = A11yService.preferredComponent
    if (isA11yBound(component) || !enableA11yService(component, restartIfEnabled = true)) return
    // https://github.com/orgs/gkd-kit/discussions/799
    if (!awaitA11yBinding(component) && canContinueA11yRequest(component, automatic = false)) {
        ToastUtils.show(Res.string.a11y_enable_failed.getSync())
        showAccessRestrictedSettingsDialog()
    }
}

fun switchAutomatorService(@CallSite loc: String = "") =
    launchServiceControl(loc = loc) {
        if (A11yService.isRunning.value || uiAutomationFlow.value != null) {
            A11yRecovery.markUserDisabled()
            updateEnableAutomator(false)
            A11yService.instance?.shutdown()
            uiAutomationFlow.value?.shutdown()
        } else if (settings.value.useA11y) {
            requestPrivilegeRecovery()
            startA11yService()
        } else if (privilegeContextFlow.value == null) {
            appScope.launchLogged(Dispatchers.IO) {
                recoverPrivilegeContext()
                withServiceControl {
                    if (!settings.value.useA11y) AutomationService.tryConnect()
                }
            }
        } else {
            AutomationService.tryConnect()
        }
        CompanionServiceController.update()
    }

private suspend fun fixA11yService() {
    val component = A11yService.preferredComponent
    if (isA11yBound(component) || !PermissionStates.writeSecureSettings.updateAndGet()) return
    if (component in app.getSecureA11yServices()) {
        // 系统登记仍在 = 用户要它开（可能刚在系统设置手动打开）：清掉历史显式关闭标记
        A11yRecovery.clearExplicitOff()
        // A scoped resume may have submitted the component before its bind callback arrives.
        if (awaitA11yBinding(component) || !canContinueA11yRequest(component, automatic = true))
            return
    }
    if (!enableA11yService(component, restartIfEnabled = true, automatic = true)) return
    if (!awaitA11yBinding(component) && canContinueA11yRequest(component, automatic = true)) {
        ToastUtils.show(Res.string.a11y_restart_failed.getSync())
        showAccessRestrictedSettingsDialog()
    }
}

private fun fixAutomationService() {
    if (uiAutomationFlow.value == null && privilegeContextFlow.value != null) {
        AutomationService.tryConnect(true)
    }
}

fun fixRestartAutomatorService(@CallSite loc: String = "") =
    launchServiceControl(loc = loc) {
        if (settings.value.enableAutomator && !currentAppBlocked) {
            requestPrivilegeRecovery()
            if (settings.value.useA11y) {
                fixA11yService()
            } else {
                fixAutomationService()
            }
        }
        CompanionServiceController.update()
    }

fun switchA11yServiceForPrivilegeChange(@CallSite loc: String = "") =
    launchServiceControl(loc = loc) {
        val current = settings.value
        if (!current.enableAutomator || !current.useA11y || currentAppBlocked)
            return@launchServiceControl
        val component = A11yService.preferredComponent
        if (isA11yBound(component) || !PermissionStates.writeSecureSettings.updateAndGet()) {
            return@launchServiceControl
        }
        enableA11yService(component, restartIfEnabled = false)
        CompanionServiceController.update()
    }

val currentAppBlocked
    get() =
        settings.value.enableBlockA11yAppList &&
            topTaskAppId in SettingsRepository.actualBlockA11yAppList

private fun updateScopedService(
    disabled: Boolean,
    @CallSite loc: String = "",
) =
    launchServiceControl(loc = loc) {
        if (!settings.value.enableAutomator || disabled != currentAppBlocked) {
            return@launchServiceControl
        }
        if (disabled) {
            A11yService.instance?.shutdown(true)
            uiAutomationFlow.value?.shutdown(true)
            return@launchServiceControl
        }
        if (settings.value.useA11y) {
            if (!PermissionStates.writeSecureSettings.value) {
                return@launchServiceControl
            }
            val component = A11yService.preferredComponent
            if (!isA11yBound(component)) enableA11yService(component, restartIfEnabled = false)
        } else {
            AutomationService.tryConnect(true)
        }
    }

private const val SERVICE_SCOPE_AWAIT_TIME = 3000L

private var pendingScopeChange: Job? = null

fun onTopTaskAppChanged(task: ForegroundIdentity) {
    appScope.launch(Dispatchers.Main) {
        pendingScopeChange?.cancel()
        CompanionServiceController.update()
        val blocked = currentAppBlocked
        pendingScopeChange = launchUi {
            // 只在最近任务界面延迟恢复带手势能力的无障碍。
            val delayResume =
                !blocked &&
                    task.appId == systemRecentCn.packageName &&
                    task.activityId == systemRecentCn.className &&
                    settings.value.useA11y &&
                    withContext(Dispatchers.IO) {
                        A11yService.preferredComponent == A11yService.standardComponent
                    }
            if (!blocked && !delayResume) {
                updateScopedService(false)
            }
            delay(SERVICE_SCOPE_AWAIT_TIME.milliseconds)
            if (currentAppBlocked) {
                updateScopedService(true)
            } else if (delayResume) {
                updateScopedService(false)
            }
        }
    }
}

/**
 * v2.1.77：覆盖安装（MY_PACKAGE_REPLACED）与开机（BOOT_COMPLETED）后的无障碍恢复。
 *
 * 对照参考实现的 system_event 恢复：只对「此前真的开过且不是用户显式关闭」的设备动作，
 * 且必须持有写安全设置权限（无权限时不伪造恢复，落一条 level=1 日志提示用户手动重开）。
 * 覆盖安装后部分 ROM 会把本应用从系统无障碍登记里清掉——旧实现没有 MY_PACKAGE_REPLACED
 * 入口，用户更新后只能看到「未开启/已暂停」，再手动打开又可能撞上开启竞态。
 * 注意：不凭空复活用户主动关闭的服务（explicitOff 阻止恢复）。
 */
suspend fun recoverA11yAfterSystemEvent(event: String) {
    withServiceControl {
        runCatching { A11yRecovery.syncInternalComponents() }
        val cur = settings.value
        val listed = runCatching { app.getSecureA11yServices() }.getOrDefault(emptySet())
        val component = A11yService.preferredComponent
        val stillRegistered =
            component in listed ||
                A11yService.standardComponent in listed ||
                A11yService.privilegedComponent in listed
        val enabledFlag =
            runCatching {
                Settings.Secure.getInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            }.getOrDefault(false)
        val writeSecure = PermissionStates.writeSecureSettings.updateAndGet()
        val action =
            A11yEnablePolicy.systemEventRecovery(
                lastKnownOn = A11yRecovery.lastKnownOn(),
                explicitOff = A11yRecovery.explicitOff(),
                useA11y = cur.useA11y,
                writeSecure = writeSecure,
                stillRegistered = stillRegistered,
                enabledFlag = enabledFlag,
            )
        if (action == A11yEnablePolicy.SystemEventRecovery.NONE) {
            if (A11yRecovery.lastKnownOn() && !A11yRecovery.explicitOff() && cur.useA11y && !writeSecure) {
                EngineEventLogWriter.log(
                    kind = "a11y_system_recovery",
                    level = 1,
                    message =
                        "⚠️ 系统事件（$event）后无障碍可能被系统关闭，但缺少写安全设置权限，" +
                            "无法自动恢复——请手动到系统设置重新开启",
                    detail = "listed=$stillRegistered,enabledFlag=$enabledFlag,writeSecure=false",
                )
            }
            return@withServiceControl
        }
        if (action == A11yEnablePolicy.SystemEventRecovery.REBIND && isA11yBound(component)) {
            return@withServiceControl
        }
        val ok =
            if (action == A11yEnablePolicy.SystemEventRecovery.REBIND) {
                if (awaitA11yBinding(component)) {
                    true
                } else {
                    enableA11yService(component, restartIfEnabled = true, automatic = true)
                }
            } else {
                enableA11yService(component, restartIfEnabled = false, automatic = true)
            }
        EngineEventLogWriter.log(
            kind = "a11y_system_recovery",
            level = if (ok) 0 else 1,
            message =
                if (ok) {
                    "♻️ 系统事件（$event）后已恢复无障碍服务登记（$action）"
                } else {
                    "⚠️ 系统事件（$event）后自动恢复无障碍失败（$action）——请手动到系统设置重新开启"
                },
            detail = "listed=$stillRegistered,enabledFlag=$enabledFlag,writeSecure=$writeSecure,component=$component",
        )
    }
}
