package li.gkd.app.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * v2.1.77 无障碍开启/断开/重绑/覆盖安装恢复的模拟测试。
 *
 * 对应线上反馈（v2.1.76 · Xiaomi 23116PN5BC / Redmi M511CD · Android 17）：
 * 「更新新版本后无障碍开启不了」——日志呈现
 * `无障碍服务已连接` → 约 1 秒后 `无障碍服务已断开（系统回收/手动关闭）` →
 * `设置归一 enableMatch := false`，之后每次开启都在 1–2 秒内弹回。
 *
 * 本测试用纯 JVM 模拟器复刻「系统登记集合 + 总开关 + 绑定实例 + 用户意图台账」
 * 的状态机，锁死旧实现的三个病灶与新策略的正确结局：
 * 1. 受控重启（移除→延时→补回）中，移除触发的断开不得关总闸；延时后不得因
 *    总闸被自己关掉而中止（否则组件被移除却没补回 = 永远开不了）；
 * 2. 系统回收（系统登记仍在）不得把总闸静默关成「已暂停」，应按限频自动重绑；
 * 3. 覆盖安装后仅在「此前开过、非用户显式关闭、有写安全设置权限」时自动恢复；
 * 4. 内部组件（触摸优化/伴生）只在系统登记引用时启用，其余时间在列表中隐藏。
 */
class A11yEnableFlowSimulationTest {
    private val pkg = "com.zai.adshield"
    private val standard = "$pkg/com.google.android.accessibility.selecttospeak.SelectToSpeakService"
    private val privileged = "$pkg/com.google.android.accessibility.selecttospeak.SelectToSpeakServicePrivileged"
    private val companion = "$pkg/com.google.android.accessibility.selecttospeak.SelectToSpeakServiceCompanion"

    /**
     * 与 Android 侧（A11yService / A11yRecovery / AutomatorServiceSwitching）同构的纯状态机。
     * 所有分支判定都走 [A11yEnablePolicy]，模拟真实顺序与副作用。
     */
    private inner class SimSystem(
        var writeSecure: Boolean = true,
        var useA11y: Boolean = true,
        var enableAutomator: Boolean = true,
        var enableMatch: Boolean = true,
    ) {
        val registered = linkedSetOf<String>()
        val enabledComponents = mutableSetOf(standard)
        var accessibilityEnabled = false
        var bound: String? = null

        var lastKnownOn = false
        var explicitOff = false
        var controlledRestart = false
        var lastAutoRebindAt = 0L
        var nowMs = 0L
        var pendingFollowUp = false
        var pendingRebind = false
        val events = mutableListOf<String>()

        private val preferred: String
            get() = if (useA11y) standard else privileged

        private fun systemBind() {
            if (accessibilityEnabled) {
                bound = registered.firstOrNull { it == standard || it == privileged }
                if (bound != null) serviceConnected(bound!!)
            }
        }

        private fun systemUnbind() {
            bound = null
        }

        fun serviceConnected(component: String) {
            bound = component
            lastKnownOn = true
            explicitOff = false
            val (master, match) = A11yEnablePolicy.restoredMasterState()
            enableAutomator = master
            enableMatch = match
            events += "connected:$component"
        }

        /** 与 A11yService.onDestroyed 同构。 */
        fun serviceDestroyed(replacement: Boolean = false, temp: Boolean = false) {
            val stillRegistered = registered.any { it == standard || it == privileged }
            events += "disconnected:controlled=$controlledRestart,stillRegistered=$stillRegistered"
            if (bound != null) bound = null
            if (replacement) return
            when {
                controlledRestart -> Unit
                temp -> Unit
                stillRegistered -> pendingFollowUp = true
                else -> {
                    if (A11yEnablePolicy.shouldClearMasterOnDisconnect(replacement, controlledRestart, temp, stillRegistered)) {
                        enableAutomator = false
                        enableMatch = false
                    }
                    explicitOff = true
                    lastKnownOn = false
                }
            }
        }

        /** 断开 1200ms 后的复核（A11yService.scheduleDisconnectFollowUp 同构）。 */
        fun runDisconnectFollowUp() {
            if (!pendingFollowUp) return
            pendingFollowUp = false
            if (bound != null) return
            val stillRegistered = registered.any { it == standard || it == privileged }
            if (!stillRegistered) {
                if (A11yEnablePolicy.shouldClearMasterOnDisconnect(false, false, false, false)) {
                    enableAutomator = false
                    enableMatch = false
                }
                explicitOff = true
                lastKnownOn = false
                return
            }
            val sinceLast = if (lastAutoRebindAt == 0L) Long.MAX_VALUE else nowMs - lastAutoRebindAt
            if (
                A11yEnablePolicy.shouldAutoRebind(
                    running = false,
                    stillRegistered = true,
                    useA11y = useA11y,
                    enableAutomator = enableAutomator,
                    writeSecure = writeSecure,
                    sinceLastAttemptMs = sinceLast,
                )
            ) {
                lastAutoRebindAt = nowMs
                pendingRebind = true
            }
        }

        private fun ensureInternalReady(component: String): Boolean {
            if (component != companion && component != privileged) return true
            if (component in enabledComponents) return true
            // 模拟：内部组件未启用时写登记也不会被绑定 → 先启用再继续
            enabledComponents += component
            return true
        }

        /** 与 AutomatorServiceSwitching.enableA11yService（v2.1.77）同构。 */
        fun enableA11yService(
            component: String,
            restartIfEnabled: Boolean,
            onBeforeReAdd: (() -> Unit)? = null,
        ): Boolean {
            if (bound == component) return true
            if (!ensureInternalReady(component)) return false
            val previous = if (component == standard) privileged else standard
            accessibilityEnabled = true
            registered.remove(previous)
            val restart = restartIfEnabled && component in registered
            if (restart) {
                // A11yRecovery.clearExplicitOff 同构：登记仍是用户要它开的证据
                if (explicitOff) {
                    explicitOff = false
                    lastKnownOn = true
                }
                controlledRestart = true
                try {
                    registered.remove(component)
                    systemUnbind()
                    if (bound == null) serviceDestroyed()
                    // 延时窗口：允许测试注入并发事件（例如绑定回调迟到/用户切换模式）
                    onBeforeReAdd?.invoke()
                    if (
                        !A11yEnablePolicy.shouldContinueRestart(
                            useA11y = useA11y,
                            preferredMatches = component == preferred,
                        )
                    ) {
                        return false
                    }
                    registered.remove(previous)
                    registered.add(component)
                    if (component in enabledComponents) systemBind()
                    return true
                } finally {
                    controlledRestart = false
                }
            }
            registered.add(component)
            if (component in enabledComponents) systemBind()
            return true
        }

        /** 与 fixA11yService（automatic=true 路径）同构：登记仍在但未绑定 → 受控重启。 */
        fun fixA11yService(onBeforeReAdd: (() -> Unit)? = null): Boolean {
            val component = preferred
            if (bound == component) return true
            if (!writeSecure) return false
            if (component in registered && explicitOff) {
                explicitOff = false
                lastKnownOn = true
            }
            return enableA11yService(component, restartIfEnabled = true, onBeforeReAdd = onBeforeReAdd)
        }

        fun systemEventRecovery(stillRegistered: Boolean, enabledFlag: Boolean) =
            A11yEnablePolicy.systemEventRecovery(
                lastKnownOn = lastKnownOn,
                explicitOff = explicitOff,
                useA11y = useA11y,
                writeSecure = writeSecure,
                stillRegistered = stillRegistered,
                enabledFlag = enabledFlag,
            )

        /** 系统登记状态同步内部组件显隐（A11yRecovery.syncInternalComponents 同构）。 */
        fun syncInternalComponents() {
            val keys = registered.toSet()
            for (internal in listOf(privileged, companion)) {
                if (A11yEnablePolicy.internalComponentNeeded(keys, internal)) {
                    enabledComponents += internal
                } else {
                    enabledComponents -= internal
                }
            }
        }

        /** 系统无障碍列表里用户能看到的本应用条目（启用中的组件才算可见）。 */
        fun visibleOwnEntries(): Set<String> =
            listOf(standard, privileged, companion).filter { it in enabledComponents }.toSet()
    }

    @Test
    fun legacyRestartRace_reproducesCannotEnable() {
        // 旧实现：自动修复（fixA11yService）触发「移除→延时→补回」，
        // 移除触发的断开把 enableAutomator 关掉，延时后 canContinueA11yRequest
        // 因总闸为 false 判定中止 → 组件留在系统登记之外。
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.lastKnownOn = true
        sim.serviceConnected(standard)

        // 旧逻辑（v2.1.76）：移除组件 → 系统解开绑定 → onDestroyed 无条件关总闸
        sim.registered.remove(standard)
        sim.serviceDestroyed() // controlledRestart=false、stillRegistered=false → enableAutomator=false
        assertFalse(sim.enableAutomator, "旧实现移除触发的断开会把总闸关掉")
        // 旧续行判定 canContinueA11yRequest(automatic=true) 要求总闸为真 → 判 false 中止
        val legacyContinue = sim.useA11y && sim.enableAutomator &&
            standard == if (sim.useA11y) standard else privileged
        assertFalse(legacyContinue, "旧续行判定因总闸被自己关掉而失败")
        assertTrue(standard !in sim.registered, "旧实现中止后组件未补回 → 系统里开关保持关闭")
    }

    @Test
    fun controlledRestart_survivesRemovalDisconnect_andReAddsComponent() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.lastKnownOn = true
        sim.serviceConnected(standard)
        sim.bound = null // 视为绑定迟到/已被系统回收，fixA11yService 走重启

        val ok = sim.fixA11yService()
        assertTrue(ok, "受控重启应完成")
        assertTrue(sim.controlledRestart.not(), "重启标志必须复位")
        assertTrue(sim.enableAutomator, "受控重启期间断开不得关闭总闸")
        assertTrue(sim.enableMatch, "匹配开关保持开")
        assertTrue(sim.explicitOff.not(), "不得记成用户显式关闭")
        assertTrue(standard in sim.registered, "组件必须被补回系统登记")
        assertEquals(standard, sim.bound, "补回后系统重新绑定")
    }

    @Test
    fun delayedBindArrivesDuringRestartWindow_doesNotAbortRestart() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.lastKnownOn = true
        sim.bound = null

        // 模拟绑定回调迟到：重启移除后、延时结束前服务恰好连上又断开
        val ok = sim.fixA11yService(
            onBeforeReAdd = {
                sim.serviceConnected(standard)
                sim.serviceDestroyed()
            },
        )
        assertTrue(ok)
        assertTrue(sim.enableAutomator, "重启窗口内的断开不得关总闸")
        assertEquals(standard, sim.bound)
        assertTrue(standard in sim.registered)
    }

    @Test
    fun manualEnable_restoresMasterAndMatchTogether() {
        val sim = SimSystem(writeSecure = true)
        sim.enableAutomator = false
        sim.enableMatch = false
        sim.enabledComponents += standard

        // 用户在系统设置开启 → 服务连接
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.serviceConnected(standard)

        assertTrue(sim.enableAutomator, "服务连上即恢复总闸（旧实现已如此）")
        assertTrue(sim.enableMatch, "v2.1.77：匹配开关同步恢复，不再等 5 秒自愈、不出现 matching_disabled 窗口")
        assertTrue(sim.lastKnownOn)
        assertFalse(sim.explicitOff)
    }

    @Test
    fun systemRecycle_keepsMasterOn_andSchedulesThrottledRebind() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.serviceConnected(standard)

        // 系统回收：组件仍在系统登记中但绑定被解
        sim.bound = null
        sim.serviceDestroyed()
        assertTrue(sim.enableAutomator, "系统回收不得把总闸静默关成已暂停")
        assertTrue(sim.pendingFollowUp)

        sim.nowMs = 20_000L
        sim.runDisconnectFollowUp()
        assertTrue(sim.pendingRebind, "有写安全设置权限 + 登记仍在 → 触发自动重绑")
        assertTrue(sim.enableAutomator)

        // 限频：10 秒内再次回收不重复触发
        sim.pendingRebind = false
        sim.nowMs = 23_000L
        sim.bound = null
        sim.serviceDestroyed()
        sim.runDisconnectFollowUp()
        assertFalse(sim.pendingRebind, "10 秒窗口内不得反复重绑")

        // 超过 10 秒窗口后允许再次尝试
        sim.nowMs = 35_000L
        sim.bound = null
        sim.serviceDestroyed()
        sim.runDisconnectFollowUp()
        assertTrue(sim.pendingRebind, "过了限频窗口可再次自动重绑")
    }

    @Test
    fun userDisablesInSystemSettings_turnsMasterOffOnlyAfterFollowUpConfirms() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.serviceConnected(standard)

        // 用户在系统设置关掉：系统先/后移除登记，这里按「移除已完成」走
        sim.registered.remove(standard)
        sim.accessibilityEnabled = false
        sim.serviceDestroyed()
        assertFalse(sim.enableAutomator, "确认已被移出系统登记 → 按旧语义关总闸")
        assertTrue(sim.explicitOff, "记为用户显式关闭，覆盖安装后不再擅自复活")
        assertFalse(sim.pendingFollowUp)
    }

    @Test
    fun disconnectWithStaleRegistration_thenUserOffConfirmedAtFollowUp() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.serviceConnected(standard)

        // 断开回调先到、系统登记稍后才删（顺序不定）
        sim.bound = null
        sim.serviceDestroyed()
        assertTrue(sim.enableAutomator, "回调当下登记仍在：先不关总闸，等复核")
        assertTrue(sim.pendingFollowUp)

        sim.registered.remove(standard)
        sim.runDisconnectFollowUp()
        assertFalse(sim.enableAutomator, "复核时登记已消失 = 用户关闭 → 关总闸")
        assertTrue(sim.explicitOff)
        assertFalse(sim.pendingRebind)
    }

    @Test
    fun packageReplaced_recoveryDecisionMatrix() {
        val base = SimSystem(writeSecure = true)
        base.lastKnownOn = true
        assertEquals(
            A11yEnablePolicy.SystemEventRecovery.REENABLE,
            base.systemEventRecovery(stillRegistered = false, enabledFlag = false),
            "更新后被 ROM 清掉登记 → 重新写回",
        )
        assertEquals(
            A11yEnablePolicy.SystemEventRecovery.REBIND,
            base.systemEventRecovery(stillRegistered = true, enabledFlag = true),
            "登记与总开关都在 → 只需确认绑定",
        )
        assertEquals(
            A11yEnablePolicy.SystemEventRecovery.REENABLE,
            base.systemEventRecovery(stillRegistered = true, enabledFlag = false),
            "登记在但总开关被关 → 重新恢复",
        )

        val noWss = SimSystem(writeSecure = false)
        noWss.lastKnownOn = true
        assertEquals(
            A11yEnablePolicy.SystemEventRecovery.NONE,
            noWss.systemEventRecovery(stillRegistered = false, enabledFlag = false),
            "无写安全设置权限：绝不伪造恢复",
        )

        val explicitOff = SimSystem(writeSecure = true)
        explicitOff.lastKnownOn = false
        explicitOff.explicitOff = true
        assertEquals(
            A11yEnablePolicy.SystemEventRecovery.NONE,
            explicitOff.systemEventRecovery(stillRegistered = false, enabledFlag = false),
            "用户显式关闭：覆盖安装不得复活",
        )

        val neverOn = SimSystem(writeSecure = true)
        assertEquals(
            A11yEnablePolicy.SystemEventRecovery.NONE,
            neverOn.systemEventRecovery(stillRegistered = false, enabledFlag = false),
        )
    }

    @Test
    fun packageReplaced_reEnableRestoresServiceEndToEnd() {
        val sim = SimSystem(writeSecure = true)
        sim.lastKnownOn = true
        // 更新后 ROM 把本应用从无障碍登记清空
        sim.registered.clear()
        sim.accessibilityEnabled = false
        val action = sim.systemEventRecovery(stillRegistered = false, enabledFlag = false)
        assertEquals(A11yEnablePolicy.SystemEventRecovery.REENABLE, action)

        val ok = sim.enableA11yService(standard, restartIfEnabled = false)
        assertTrue(ok)
        assertTrue(standard in sim.registered)
        assertTrue(sim.accessibilityEnabled, "总开关写回 1")
        assertEquals(standard, sim.bound)
        assertTrue(sim.enableAutomator && sim.enableMatch, "连接后总闸与匹配一起恢复")
    }

    @Test
    fun restartAbortedWhenUserSwitchesToAutomationMode_isIntended() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.accessibilityEnabled = true
        sim.lastKnownOn = true
        sim.bound = null
        val ok = sim.fixA11yService(onBeforeReAdd = { sim.useA11y = false })
        assertFalse(ok)
        assertFalse(sim.controlledRestart, "中止也必须复位重启标志")
        assertTrue(standard !in sim.registered, "用户切到自动化模式：不补回无障碍登记是预期结果")
    }

    @Test
    fun internalComponents_hiddenUntilReferenced() {
        val sim = SimSystem(writeSecure = true)
        sim.registered += standard
        sim.lastKnownOn = true
        sim.serviceConnected(standard)
        sim.syncInternalComponents()

        assertEquals(setOf(standard), sim.visibleOwnEntries(), "系统列表只应出现『开屏卫士』一个入口")
        assertTrue(companion !in sim.enabledComponents, "伴生服务默认隐藏（旧实现误开即立刻自禁用 → 体感无法开启）")
        assertTrue(privileged !in sim.enabledComponents, "触摸优化默认隐藏")

        // 自动化会话需要伴生服务：先动态启用并注册，再写入登记
        sim.registered += companion
        sim.syncInternalComponents()
        assertTrue(companion in sim.enabledComponents, "登记引用时才启用")
        assertTrue(privileged !in sim.enabledComponents)

        // 自动化结束：登记移除后重新隐藏
        sim.registered.remove(companion)
        sim.syncInternalComponents()
        assertTrue(companion !in sim.enabledComponents)

        // 策略表直测
        assertFalse(A11yEnablePolicy.internalComponentNeeded(setOf(standard), companion))
        assertTrue(A11yEnablePolicy.internalComponentNeeded(setOf(standard, companion), companion))
    }

    @Test
    fun autoRebindGuards() {
        assertFalse(
            A11yEnablePolicy.shouldAutoRebind(
                running = true, stillRegistered = true, useA11y = true,
                enableAutomator = true, writeSecure = true, sinceLastAttemptMs = 100_000L,
            ),
        )
        assertFalse(
            A11yEnablePolicy.shouldAutoRebind(
                running = false, stillRegistered = false, useA11y = true,
                enableAutomator = true, writeSecure = true, sinceLastAttemptMs = 100_000L,
            ),
        )
        assertFalse(
            A11yEnablePolicy.shouldAutoRebind(
                running = false, stillRegistered = true, useA11y = false,
                enableAutomator = true, writeSecure = true, sinceLastAttemptMs = 100_000L,
            ),
        )
        assertFalse(
            A11yEnablePolicy.shouldAutoRebind(
                running = false, stillRegistered = true, useA11y = true,
                enableAutomator = false, writeSecure = true, sinceLastAttemptMs = 100_000L,
            ),
        )
        assertFalse(
            A11yEnablePolicy.shouldAutoRebind(
                running = false, stillRegistered = true, useA11y = true,
                enableAutomator = true, writeSecure = false, sinceLastAttemptMs = 100_000L,
            ),
        )
        assertTrue(
            A11yEnablePolicy.shouldAutoRebind(
                running = false, stillRegistered = true, useA11y = true,
                enableAutomator = true, writeSecure = true, sinceLastAttemptMs = 10_000L,
            ),
        )
    }

    @Test
    fun clearMasterTruthTable() {
        // 受控重启 / 切换自动化 / 临时局部关闭 / 仍在登记 → 一律不关总闸
        assertFalse(A11yEnablePolicy.shouldClearMasterOnDisconnect(false, true, false, false))
        assertFalse(A11yEnablePolicy.shouldClearMasterOnDisconnect(true, false, false, false))
        assertFalse(A11yEnablePolicy.shouldClearMasterOnDisconnect(false, false, true, false))
        assertFalse(A11yEnablePolicy.shouldClearMasterOnDisconnect(false, false, false, true))
        // 只有「普通断开且系统登记已无本组件」才视为用户关闭
        assertTrue(A11yEnablePolicy.shouldClearMasterOnDisconnect(false, false, false, false))
    }
}
