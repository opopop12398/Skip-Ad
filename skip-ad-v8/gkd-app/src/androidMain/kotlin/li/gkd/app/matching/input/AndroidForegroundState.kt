package li.gkd.app.matching.input

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import li.gkd.app.appScope
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.data.subscription.SubscriptionState
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.AndroidAutomationSessions
import li.gkd.app.matching.ForegroundRuleSnapshot
import li.gkd.app.matching.MatchInvalidationReason
import li.gkd.app.matching.MatchingRuntime
import li.gkd.app.matching.RuleAvailability
import li.gkd.app.matching.RuleExecutionHost
import li.gkd.app.matching.diagnostics.MatchPageObservation
import li.gkd.app.matching.diagnostics.MatchStage
import li.gkd.app.matching.retainUnaffectedExecution
import li.gkd.app.record.AppVisitInput
import li.gkd.app.record.EngineRuleFilterRecorder
import li.gkd.app.record.RuntimeRecordRepository
import li.gkd.app.rule.RuleSummary
import li.gkd.app.rule.TopActivity
import li.gkd.app.service.onTopTaskAppChanged
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.state.Loadable
import li.gkd.app.util.Constants
import li.gkd.app.util.monotonicTimeMillis
import li.gkd.app.util.launchLogged
import li.songe.codeorigin.CallSite

val foregroundRulesFlow: StateFlow<ForegroundRuleSnapshot>
    get() = AndroidForegroundState.foregroundRulesFlow

val currentTopActivity: TopActivity
    get() = foregroundRulesFlow.value.topActivity

data class AndroidForegroundObservation(
    // The latest system task, including observations the matcher filters during surface
    // transitions.
    val task: ForegroundIdentity?,
    val confirmed: ForegroundIdentity,
)

val topTaskAppIdFlow =
    AndroidForegroundState.observedForegroundFlow
        .map { it.task?.appId.orEmpty() }
        .distinctUntilChanged()
val topTaskAppId: String
    get() = AndroidForegroundState.observedForegroundFlow.value.task?.appId.orEmpty()

sealed class ActivityScene {
    data object ScreenOn : ActivityScene()

    data object A11y : ActivityScene()

    data object TaskStack : ActivityScene()

    data object Nodes : ActivityScene()

    data object ActiveWindow : ActivityScene()
}

object AndroidForegroundState {
    private val lock = Any()

    // Only state reads/commits belong here. Platform Binder queries must run outside this lock.
    fun <T> withTopActivityLock(block: () -> T): T = synchronized(lock, block)

    val foregroundRulesFlow: StateFlow<ForegroundRuleSnapshot>
        field =
            MutableStateFlow(
                ForegroundRuleSnapshot(
                    blockMatch = SettingsRepository.checkAppBlockMatch(Constants.systemUiAppId),
                    ruleAvailability = RuleAvailability.Loading,
                ),
            )
    val currentRule: ForegroundRuleSnapshot
        get() = synchronized(lock) { foregroundRulesFlow.value }

    val observedForegroundFlow: StateFlow<AndroidForegroundObservation>
        field =
            MutableStateFlow(
                AndroidForegroundObservation(
                    task = null,
                    confirmed = MatchingRuntime.inputs.foregroundSnapshot().confirmed,
                ),
            )

    private var page = Any()
    private var confirmedPage: Any? = null
    val currentPage: Any
        get() = synchronized(lock) { page }

    fun onWindowChanged(): Unit =
        synchronized(lock) {
            page = Any()
            MatchingRuntime.coordinator.invalidate(MatchInvalidationReason.ForegroundConflict)
        }

    fun onRulesChanged(snapshot: Loadable<RuleSummary>) {
        synchronized(lock) {
            if (SubscriptionState.ruleSummaryFlow.value !== snapshot) return
            val summary = snapshot.value ?: RuleSummary()
            if (currentRule.ruleSummary === summary) return
            val top = currentRule.topActivity
            applyTopActivity(
                top.appId,
                top.activityId,
                ActivityScene.A11y,
                "rules_updated",
                snapshot,
                true,
            )
        }
        AndroidAutomationSessions.service?.matchHost?.onRulesChanged()
    }

    fun onScreenForcedActive(): Unit =
        synchronized(lock) {
            val top = foregroundRulesFlow.value.topActivity
            updateTopActivity(top.appId, top.activityId, ActivityScene.ScreenOn)
        }

    private var lastValidActivity: TopActivity = foregroundRulesFlow.value.topActivity
        set(value) {
            if (value.activityId != null) {
                field = value
            }
        }

    /* v2.1.38（用户实锤「app 长久在后台再次切回去时出现广告无法跳过」）：
     * 最近一次 applyTopActivity 时刻（runtime 单调钟）。同应用同 Activity
     * 的「静默后回归」（后台/息屏期间引擎无任何前台观察 >10s——后台切回
     * 且未换 Activity、或 SCREEN_ON 广播被厂商省电策略延迟/丢弃的场景）
     * 此前不触发任何规则状态复位：规则 actionMaximum 消耗态跨会话残留
     * （同一 Activity 会话内已跳过一次开屏/弹窗 → 后台切回的新广告
     * 被判 ActionLimitReached 永不再点 = 用户看到「广告无法跳过」）。
     * 见 applyTopActivity 内 reenteredAfterSilence 闸（锚在
     * updateTopActivity 全路径刷新）。 */
    private var lastForegroundObservedAt: Long = 0L

    @Volatile
    var foregroundPending = false
        private set

    fun foregroundSnapshot() = synchronized(lock) { MatchingRuntime.inputs.foregroundSnapshot() }

    private const val REENTRY_RESET_SILENCE_MILLIS = 10_000L

    fun updateSystemSurface(covered: Boolean?, sourceTimeMillis: Long? = null): Unit =
        synchronized(lock) {
            val result =
                MatchingRuntime.inputs.accept(
                    MatchInput.SystemSurface(covered),
                    MatchingRuntime.coordinator.policy.value,
                    sourceTimeMillis,
                )
            val decision = checkNotNull(result.foreground)
            foregroundPending = decision.pending != null
            if (result.cancelWork) {
                page = Any()
                // Same soft invalidation as a page change: an already-started gesture completes.
                MatchingRuntime.coordinator.invalidate(MatchInvalidationReason.ForegroundConflict)
            }
            if (decision.reason != ForegroundDecisionReason.SurfaceUnchanged)
                AndroidAutomationSessions.service
                    ?.matchHost
                    ?.confirmForeground(
                        restart = decision.reason == ForegroundDecisionReason.SystemSurfaceExited,
                    )
        }

    private var lastVisitedAppId = Constants.systemUiAppId

    private fun recordVisit(appId: String, time: Long, refresh: Boolean = false) {
        val previousAppId = lastVisitedAppId
        if (!refresh && previousAppId == appId) return
        lastVisitedAppId = appId
        val visit = AppVisitInput(previousAppId, appId, time)
        appScope.launchLogged { RuntimeRecordRepository.recordVisit(visit) }
    }

    /** Returns whether this observation dispatched a top-task package change. */
    fun updateTopActivity(
        appId: String,
        activityId: String?,
        scene: ActivityScene = ActivityScene.A11y,
        sourceTimeMillis: Long? = null,
        windowId: Int? = null,
        activeRootLauncherAppId: String? = null,
        @CallSite loc: String = "",
    ): Boolean =
        synchronized(lock) {
            if (scene != ActivityScene.ScreenOn) {
                val source =
                    when (scene) {
                        ActivityScene.TaskStack -> ForegroundSource.TaskStack
                        ActivityScene.Nodes -> ForegroundSource.Nodes
                        ActivityScene.ActiveWindow -> ForegroundSource.ActiveWindow
                        else -> ForegroundSource.Accessibility
                    }
                val identity = ForegroundIdentity(appId, activityId)
                val inputDecision =
                    MatchingRuntime.inputs.accept(
                        MatchInput.Foreground(source, identity, windowId, activeRootLauncherAppId),
                        MatchingRuntime.coordinator.policy.value,
                        sourceTimeMillis,
                    )
                val decision = checkNotNull(inputDecision.foreground)
                /* v2.1.38 后台切回根治（用户实锤「app 长久在后台再次切回去时
                 * 出现广告无法跳过」）：前台观察锚 + 静默重入判定。任何场景
                 * （WindowState/Nodes/TaskStack）的观察先算与上一次观察的
                 * 间隔再刷新锚——间隔 >10s（后台/息屏/进程冻结期引擎无任何
                 * 前台观察，前台正常使用期间观察连绵不断不可能出现）即判定
                 * 「会话重入」，本次观察不再走同应用早退路径，直落
                 * applyTopActivity 做规则复位（见 reenteredAfterSilence 闸）。
                 * 时钟与 RuleRuntime 同源（monotonic）。 */
                val observedAt = monotonicTimeMillis()
                val reentryAfterSilence =
                    lastForegroundObservedAt > 0L &&
                        observedAt - lastForegroundObservedAt > REENTRY_RESET_SILENCE_MILLIS
                lastForegroundObservedAt = observedAt
                foregroundPending = decision.pending != null
                val previousTask = observedForegroundFlow.value.task
                val task = if (source == ForegroundSource.TaskStack) identity else previousTask
                val taskAppChanged =
                    source == ForegroundSource.TaskStack && appId != previousTask?.appId
                observedForegroundFlow.value =
                    AndroidForegroundObservation(task = task, confirmed = decision.confirmed)
                if (taskAppChanged) {
                    // A short task visit can end before the matcher confirms its nodes.
                    if (decision.reason != ForegroundDecisionReason.TaskBelowSystemSurface) {
                        recordVisit(appId, System.currentTimeMillis())
                    }
                    onTopTaskAppChanged(identity)
                }
                if (foregroundPending) {
                    if (inputDecision.cancelWork) {
                        page = Any()
                        MatchingRuntime.coordinator.invalidate(
                            MatchInvalidationReason.ForegroundConflict,
                        )
                    }
                    AndroidAutomationSessions.service?.matchHost?.confirmForeground()
                    return@synchronized taskAppChanged
                }
                if (
                    !decision.changed &&
                        !decision.appReentered &&
                        !reentryAfterSilence &&
                        (scene == ActivityScene.Nodes ||
                            scene == ActivityScene.ActiveWindow ||
                            scene == ActivityScene.TaskStack ||
                            decision.reason == ForegroundDecisionReason.TaskBelowConfirmedSurface ||
                            decision.reason == ForegroundDecisionReason.TaskBelowSystemSurface ||
                            decision.reason == ForegroundDecisionReason.ExitingSystemSurface)
                )
                    return@synchronized taskAppChanged
                applyTopActivity(
                    decision.confirmed.appId,
                    decision.confirmed.activityId,
                    scene,
                    loc,
                    appReentered = decision.appReentered,
                    silenceReentry = reentryAfterSilence,
                )
                return@synchronized taskAppChanged
            }
            applyTopActivity(appId, activityId, scene, loc)
            false
        }

    private fun applyTopActivity(
        appId: String,
        activityId: String?,
        scene: ActivityScene,
        loc: String,
        snapshot: Loadable<RuleSummary> = SubscriptionState.ruleSummaryFlow.value,
        rulesOnly: Boolean = false,
        appReentered: Boolean = false,
        silenceReentry: Boolean = false,
    ) {
        val ruleSummary = snapshot.value ?: RuleSummary()
        val availability =
            when (snapshot) {
                Loadable.Loading -> RuleAvailability.Loading
                is Loadable.Ready -> RuleAvailability.Ready
                is Loadable.Failure -> RuleAvailability.Failed
            }
        val wallTime = System.currentTimeMillis()
        val t = RuleExecutionHost.runtime.now()
        val oldActivity = foregroundRulesFlow.value.topActivity
        val oldActivityRule = foregroundRulesFlow.value
        val idChanged =
            (appReentered ||
                scene == ActivityScene.ScreenOn ||
                appId != oldActivityRule.topActivity.appId)
        val isSame =
            !appReentered &&
                scene != ActivityScene.ScreenOn &&
                oldActivity.sameAs(appId, activityId)
        val number =
            if (isSame) {
                oldActivity.number + 1
            } else {
                0
            }
        val topActivity =
            if (rulesOnly) oldActivity
            else
                TopActivity(
                    appId = appId,
                    activityId =
                        activityId ?: lastValidActivity.takeIf { it.appId == appId }?.activityId,
                    number = number,
                )
        lastValidActivity = oldActivity
        if (!rulesOnly)
            appScope.launchLogged {
                RuntimeRecordRepository.recordActivity(appId, activityId, wallTime)
            }
        // Keep foreground/visit bookkeeping active while no complete executable snapshot exists.
        // Presentation still observes Loading/Failure; the executor receives no runnable rules.
        val topChanged = idChanged || oldActivityRule.topActivity != topActivity
        val ruleChanged = oldActivityRule.ruleSummary !== ruleSummary
        /* v2.1.38 后台切回根治：同 App 同 Activity（isSame）但引擎静默
         * 超 10s（后台/息屏/进程冻结期无任何前台观察）→ 视作新会话回归：
         * 与 idChanged 同款全量复位（globalRules + 本应用规则 + runtime
         * appChangeTime 刷新——pageAge 归零，切回后的开屏/弹窗事件全程
         * 未稳态零地板，follow-up 全速 300ms，跳过速度与冷启动同口径）。
         * 静默判定用「上次 applyTopActivity 距今」而非「上次动作距今」：
         * 前台正常使用期间观察事件连绵不断（WindowState/Nodes 确认链
         * 持续到达），>10s 静默只可能发生在真正离开前台之后。复位只影响
         * 规则执行态（actionMaximum/冷却/MatchTimeout 全部清零 = 重新
         * 武装），不影响订阅与开关配置；误复位代价 = 重新武装（更激进
         * 跳过），与 Activity 切换复位同语义，无保守性风险。 */
        val reenteredAfterSilence = silenceReentry && !rulesOnly && isSame
        val idChangedOrReentry = idChanged || reenteredAfterSilence
        if (topChanged || ruleChanged) {
            if (ruleChanged) ruleSummary.retainUnaffectedExecution(oldActivityRule.ruleSummary)
            if (!isSame) {
                page = Any()
                MatchingRuntime.coordinator.invalidate(MatchInvalidationReason.PageChanged)
            }
            val newActivityRule =
                ForegroundRuleSnapshot(
                    ruleSummary = ruleSummary,
                    ruleAvailability = availability,
                    topActivity = topActivity,
                    blockMatch = SettingsRepository.checkAppBlockMatch(topActivity.appId),
                )
            if (idChangedOrReentry) {
                recordVisit(
                    appId,
                    wallTime,
                    refresh = appReentered || scene == ActivityScene.ScreenOn || reenteredAfterSilence,
                )
                RuleExecutionHost.runtime.onAppChanged(t)
                ruleSummary.globalRules.forEach { it.resetState(t) }
                ruleSummary.appIdToRules[oldActivityRule.topActivity.appId]?.forEach {
                    it.resetState(
                        t,
                    )
                }
                newActivityRule.appRules.forEach { it.resetState(t) }
            } else {
                newActivityRule.currentRules.forEach { r ->
                    val retained = oldActivityRule.currentRules.any { it.sameExecution(r) }
                    if (!isSame || !ruleChanged || !retained) {
                        r.onActivityTransition(t, previouslyMatched = retained)
                    }
                }
            }
            foregroundRulesFlow.value = newActivityRule
            // v8.1.0：规则过滤诊断（类 2/4/5 盲区）——停用组/不兼容组/版本门槛/
            // Activity 不匹配的规则首次可诊断（内部自备节流，无规则时零开销）。
            runCatching {
                EngineRuleFilterRecorder.onSnapshot(
                    topActivity.appId,
                    topActivity.activityId,
                    ruleSummary,
                    AppInfoRepository.snapshot?.apps?.get(topActivity.appId),
                )
            }
            val firstConfirmation = !rulesOnly && confirmedPage !== page
            if (!rulesOnly) confirmedPage = page
            if (MatchingRuntime.coordinator.diagnostics.enabled) {
                MatchingRuntime.coordinator.diagnostics.record(
                    0,
                    MatchStage.Root,
                    "page_confirmed",
                    pageObservation =
                        MatchPageObservation(
                            System.identityHashCode(page),
                            topActivity.appId,
                            topActivity.activityId,
                            firstConfirmation = firstConfirmation,
                        ),
                )
            }
            MatchingRuntime.coordinator.updateRules(newActivityRule)
            LogUtils.i(
                "${oldActivity.format()} -> ${topActivity.format()} " +
                    "(scene=$scene, rules=${newActivityRule.currentRules.size}" +
                    (if (newActivityRule.currentRules.isEmpty())
                        ", reason=${newActivityRule.emptyReason}"
                    else "") +
                    ")",
                loc = loc,
                tag = "updateTopActivity",
            )
        }
    }
}

fun updateTopActivity(
    appId: String,
    activityId: String?,
    scene: ActivityScene = ActivityScene.A11y,
    sourceTimeMillis: Long? = null,
    windowId: Int? = null,
    activeRootLauncherAppId: String? = null,
    @CallSite loc: String = "",
) =
    AndroidForegroundState.updateTopActivity(
        appId,
        activityId,
        scene,
        sourceTimeMillis,
        windowId,
        activeRootLauncherAppId,
        loc,
    )

val lastTriggerTime: Long
    get() = RuleExecutionHost.runtime.lastTriggerTime

val appChangeTime: Long
    get() = RuleExecutionHost.runtime.appChangeTime
