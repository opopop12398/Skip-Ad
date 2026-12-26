package li.gkd.app.service

/**
 * v2.1.77 无障碍开启/断开/重绑/覆盖安装恢复的纯决策表（无 Android 依赖，JVM 可直测）。
 *
 * 背景（v2.1.76 用户反馈「更新新版本后无障碍开启不了」）：
 * 旧实现（继承自 GKD 上游 `AutomatorServiceSwitching.enableA11yService`）在受控重启时
 * 「先从系统登记移除 → 等 1 秒 → 再补回」，而 `A11yService.onDestroyed` 把任何断开
 * 都当成用户关闭去写 `enableAutomator=false`；移除触发的断开恰好把总闸关掉，
 * 1 秒后 `canContinueA11yRequest(automatic=true)` 因总闸为 false 判定中止——
 * 服务被移出系统登记却没有补回，体感「点开一下马上弹回、怎么都开不了」。
 * 同时系统回收（仍在登记）也会被误判成用户关闭，把总闸静默关成「已暂停」。
 *
 * 参考实现的做法是：把「用户意图（last_known_on / explicit_off）」与「系统事件」
 * 分开记账，受控切换不制造假 OFF 边，覆盖安装/重启后按意图自动恢复。本表抽出
 * 其中可判定部分，Android 侧（A11yRecovery / A11yService / AutomatorServiceSwitching）
 * 只按本表结论执行，便于模拟测试逐条锁死。
 */
object A11yEnablePolicy {
    /** 断开时是否应关闭总闸（enableAutomator）。 */
    fun shouldClearMasterOnDisconnect(
        replacementRequested: Boolean,
        controlledRestart: Boolean,
        tempShutdown: Boolean,
        stillRegistered: Boolean,
    ): Boolean = !replacementRequested && !controlledRestart && !tempShutdown && !stillRegistered

    /**
     * 受控重启「移除 → 延时」结束后是否继续把组件补回系统登记。
     *
     * 只认模式/首选组件这类真实用户意图变化；**不看 `enableAutomator`**——
     * 重启期间总闸状态可能正被本流程自己触碰，绝不能拿它当中止依据（旧病灶）。
     */
    fun shouldContinueRestart(
        useA11y: Boolean,
        preferredMatches: Boolean,
    ): Boolean = useA11y && preferredMatches

    /**
     * 系统回收（仍在系统登记但实例已断开）后是否应尝试自动重绑。
     * 需要写安全设置权限；按时间窗限频，避免与系统重绑/自身流程打架。
     */
    fun shouldAutoRebind(
        running: Boolean,
        stillRegistered: Boolean,
        useA11y: Boolean,
        enableAutomator: Boolean,
        writeSecure: Boolean,
        sinceLastAttemptMs: Long,
        minIntervalMs: Long = 10_000L,
    ): Boolean =
        !running &&
            stillRegistered &&
            useA11y &&
            enableAutomator &&
            writeSecure &&
            sinceLastAttemptMs >= minIntervalMs

    /** 覆盖安装（MY_PACKAGE_REPLACED）/ 开机后，对无障碍登记应做的恢复动作。 */
    enum class SystemEventRecovery {
        /** 无需处理：未开启过 / 用户显式关闭 / 非无障碍模式 / 无写安全设置权限。 */
        NONE,

        /** 系统仍登记本组件：只需确认绑定（已在跑则空操作）。 */
        REBIND,

        /** 系统已清除登记或总开关被关：重新写回登记与总开关。 */
        REENABLE,
    }

    fun systemEventRecovery(
        lastKnownOn: Boolean,
        explicitOff: Boolean,
        useA11y: Boolean,
        writeSecure: Boolean,
        stillRegistered: Boolean,
        enabledFlag: Boolean,
    ): SystemEventRecovery =
        when {
            !lastKnownOn || explicitOff || !useA11y || !writeSecure -> SystemEventRecovery.NONE
            stillRegistered && enabledFlag -> SystemEventRecovery.REBIND
            else -> SystemEventRecovery.REENABLE
        }

    /** 手动在系统设置开启服务后：总闸与匹配开关一起恢复为开（不再等 5 秒自愈翻回）。 */
    fun restoredMasterState(): Pair<Boolean, Boolean> = true to true

    /**
     * 内部组件（触摸优化 / 伴生服务）是否应启用：只在系统登记引用它时启用，其余时间隐藏。
     * 入参用扁平化组件键（`flattenToShortString` 同口径），保持本表零 Android 依赖。
     */
    fun internalComponentNeeded(
        registeredKeys: Set<String>,
        internalKey: String,
    ): Boolean = internalKey in registeredKeys
}
