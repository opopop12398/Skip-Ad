package li.gkd.app.matching

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.gkd.app.META
import li.gkd.app.data.subscription.SubscriptionState
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.action.ActionPerformer
import li.gkd.app.matching.diagnostics.MatchEventBatch
import li.gkd.app.matching.diagnostics.MatchEventDrop
import li.gkd.app.matching.diagnostics.MatchNodeProvenance
import li.gkd.app.matching.diagnostics.MatchNodeReadReason
import li.gkd.app.matching.diagnostics.MatchNodeRole
import li.gkd.app.matching.diagnostics.MatchNodeSource
import li.gkd.app.matching.diagnostics.MatchNodeSummary
import li.gkd.app.matching.diagnostics.MatchRejectedWindow
import li.gkd.app.matching.diagnostics.MatchServiceEvent
import li.gkd.app.matching.diagnostics.MatchStage
import li.gkd.app.matching.diagnostics.MatchWindowEvent
import li.gkd.app.matching.diagnostics.diagnosticText
import li.gkd.app.matching.input.A11yEvent
import li.gkd.app.matching.input.ActivityScene
import li.gkd.app.matching.input.AndroidForegroundState
import li.gkd.app.matching.input.CONTENT_CHANGED
import li.gkd.app.matching.input.ForegroundDecisionReason
import li.gkd.app.matching.input.ForegroundIdentity
import li.gkd.app.matching.input.ForegroundWindowTracker
import li.gkd.app.matching.input.MatchEventDecision
import li.gkd.app.matching.input.MatchEventKey
import li.gkd.app.matching.input.MatchEventKind
import li.gkd.app.matching.input.MatchEventQueue
import li.gkd.app.matching.input.STATE_CHANGED
import li.gkd.app.matching.input.appChangeTime
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.matching.input.foregroundRulesFlow
import li.gkd.app.matching.input.imeAppId
import li.gkd.app.matching.input.isActivity
import li.gkd.app.matching.input.isInteractive
import li.gkd.app.matching.input.isUseful
import li.gkd.app.matching.input.lastTriggerTime
import li.gkd.app.matching.input.launcherAppId
import li.gkd.app.matching.input.toA11yEvent
import li.gkd.app.matching.input.topTaskAppId
import li.gkd.app.matching.input.updateTopActivity
import li.gkd.app.matching.query.A11yQueryContext
import li.gkd.app.matching.query.MatchNodeReadUnavailable
import li.gkd.app.matching.query.RuleQueryNodes
import li.gkd.app.matching.query.isExpired
import li.gkd.app.matching.query.queryRules
import li.gkd.app.matching.query.readA11yWindow
import li.gkd.app.matching.query.setGeneratedTime
import li.gkd.app.model.ActionResult
import li.gkd.app.platform.lifecycle.MainActivityVisibility
import li.gkd.app.priv.privilegeContextFlow
import li.gkd.app.record.addActionLog
import li.gkd.app.record.EngineActionEffectTracker
import li.gkd.app.record.EngineEventIds
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.record.EngineMatchMissRecorder
import li.gkd.app.record.EngineMessages
import li.gkd.app.record.EngineRateGate
import li.gkd.app.record.EngineSkipOutcomeTracker
import li.gkd.app.record.MatchLatencyStats
import li.gkd.app.record.logActionFailure
import li.gkd.app.rule.*
import li.gkd.app.rule.ResolvedRule
import li.gkd.app.service.EventService
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.snapshot.captureScreenshotOnEvent
import li.gkd.app.state.EngineRuntimeCounters
import li.gkd.app.subscription.refreshSubscriptionsOnLauncher
import li.gkd.app.util.AndroidTarget
import li.gkd.app.util.AndroidToastUtils
import li.gkd.app.util.Constants
import li.gkd.app.util.monotonicTimeMillis

private val eventDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
private val diagnosticConnectionIds = AtomicLong()
private val diagnosticReadIds = AtomicLong()
private val diagnosticEventIds = AtomicLong()

private sealed interface ActiveWindowRead {
    data class Node(val node: AccessibilityNodeInfo) : ActiveWindowRead

    data class BlockedSystemUi(val windowId: Int) : ActiveWindowRead
}

private const val WECHAT_APP_ID = "com.tencent.mm"
private const val MINI_PROGRAM_FAST_WINDOW_MS = 2_500L
private const val MINI_PROGRAM_FAST_CADENCE_MS = 220L

/** 微信小程序容器（AppBrandUI、LaunchProxyUI、PluginUI 等）：进入后开屏广告只在数秒内存在。 */
private fun isWechatMiniProgramActivity(activityId: String?): Boolean {
    val a = activityId?.lowercase() ?: return false
    return a.contains("appbrand") || a.contains("minichatactivity") || a.contains("miniapp")
}

/** 节点是否含可评估内容（空壳根节点为 childCount=0 且无 text/desc）。 */
private fun nodeHasContent(node: AccessibilityNodeInfo): Boolean =
    runCatching {
        node.childCount > 0 || !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()
    }.getOrDefault(false)

class AndroidMatchHost(private val service: AndroidAutomationSession) {
    val connectionId = diagnosticConnectionIds.incrementAndGet()
    // This boundary belongs to the service connection, not to a diagnostic capture.
    private var firstQueryStarted = false
    private var querySource: PageNode? = null
    private var queryRoot: PageNode? = null
    private val windows = ForegroundWindowTracker()
    private val a11yContext =
        A11yQueryContext(
            getRoot = { queryRootNode() },
            onNodeUsed = ::observeQueryNode,
            diagnostics = MatchingRuntime.coordinator.diagnostics,
            nodeReader = MatchingRuntime.nodeReader,
        )
    private val queryNodes =
        object : RuleQueryNodes<AccessibilityNodeInfo> {
            override suspend fun root() =
                queryRootNode().also {
                    if (it == null) requestRoot(MatchNodeReadReason.MissingOrExpired)
                }

            override fun appId(node: AccessibilityNodeInfo) = node.packageName?.toString()

            override suspend fun refresh(node: AccessibilityNodeInfo) =
                a11yContext.refresh(node).also {
                    querySource = it?.let { refreshed ->
                        observedPageNode(
                            AndroidForegroundState.currentPage,
                            refreshed,
                            MatchNodeSource.Refresh,
                            MatchNodeReadReason.SourceReused,
                            querySource?.provenance?.readId,
                        )
                    }
                }

            override suspend fun match(rule: ResolvedRule, node: AccessibilityNodeInfo) =
                MatchingRuntime.nodeReader.query {
                    a11yContext.queryRule(rule, node, coordinator.diagnostics)
                }

            override suspend fun perform(
                rule: ResolvedRule,
                node: AccessibilityNodeInfo,
            ): ActionResult {
                if (!isActionContextCurrent(node)) {
                    throw CancellationException("action_window_changed")
                }
                val actionStartedAt = SystemClock.elapsedRealtime()
                val result =
                    ActionPerformer.getAction(
                        rule.parameters.action
                            ?: rule.parameters.position?.let {
                                ActionPerformer.ClickCenter.action
                            }
                            ?: rule.parameters.swipeArg?.let {
                                ActionPerformer.Swipe.action
                            },
                    )
                    .perform(node, rule.parameters, coordinator.diagnostics.enabled)
                // v8.0.8：动作实测耗时随结果上行（详细引擎日志 durationMs）
                return result.copy(durationMs = SystemClock.elapsedRealtime() - actionStartedAt)
            }
        }

    private fun isActionContextCurrent(node: AccessibilityNodeInfo): Boolean =
        AndroidForegroundState.withTopActivityLock {
            a11yContext.queryPage === AndroidForegroundState.currentPage &&
                !AndroidForegroundState.foregroundPending &&
                windows.isCurrentKnownWindow(node.windowId, node.packageName?.toString())
        }

    private val coordinator
        get() = MatchingRuntime.coordinator

    private val timing
        get() = coordinator.policy.value

    private val effective
        get() = AndroidAutomationSessions.isEffective(service)

    fun onRulesChanged() = startQueryJob(byChannel = "rules")

    fun onA11yConnected() {
        if (
            SettingsRepository.settings.value.enableBlockA11yAppList &&
                !SettingsRepository.actualBlockA11yAppList.contains(
                    topTaskAppId,
                )
        ) {
            startQueryJob(byForced = true, byChannel = "connected")
        } else {
            coordinator.diagnostics.entry("service_connected", "connection_query_not_required")
        }
    }

    fun onScreenForcedActive() {
        // 关闭屏幕 -> Activity::onStop -> 点亮屏幕 -> Activity::onStart -> Activity::onResume
        AndroidForegroundState.onScreenForcedActive()
        startQueryJob(byChannel = "screen")
    }

    /** 快照学习开始：作废在途扫描（在途动作不得在用户抓拍期间派发）。 */
    fun onLearningStarted() {
        a11yContext.queryJob?.cancel(kotlinx.coroutines.CancellationException("learning_started"))
    }

    /** 快照学习结束：恢复引擎（强制补一次扫描，不依赖下一条事件）。 */
    fun onLearningEnded() {
        startQueryJob(byForced = true, byChannel = "learning")
    }

    fun readActiveWindow(
        onUnavailable: ((RuntimeException?) -> Unit)? = null,
    ): AccessibilityNodeInfo? =
        readA11yWindow(coordinator.diagnostics, "ActiveWindow", onUnavailable) {
            service.windowNodeInfo?.setGeneratedTime()
        }

    private val scope
        get() = service.scope

    @Volatile private var latestStateEvent: A11yEvent? = null
    private var lastEventTime = 0L

    /** 最近一次扫描的页面键与切换时刻（微信小程序进入后短窗快扫用）。 */
    private var lastScannedPageKey: String? = null
    private var lastScannedPageChangeAt = 0L
    private val eventDeque =
        MatchEventQueue<A11yEvent>(64, { it.key }, { it.close() }) { removed, capacity ->
            val trace = coordinator.diagnostics
            if (trace.enabled) {
                trace.entry(
                    "event_queue",
                    "event_queue_overflow",
                    eventDrop =
                        MatchEventDrop(
                            removed.key,
                            capacity,
                            monotonicTimeMillis() - removed.time,
                        ),
                )
            }
        }
    private var eventConsumer: Job? = null

    fun onA11yEvent(event: AccessibilityEvent?) {
        // Own content changes are ignored by matching; omit their diagnostic noise as well.
        if (event?.eventType == CONTENT_CHANGED && event.packageName == META.appId) return
        val diagnosticEventId =
            if (event != null && coordinator.diagnostics.enabled)
                diagnosticEventIds.incrementAndGet()
            else null
        if (event != null && diagnosticEventId != null) {
            coordinator.diagnostics.record(
                0,
                MatchStage.Root,
                if (event.eventType == STATE_CHANGED) "accessibility_window_state_received"
                else "accessibility_event_received",
                windowEvent =
                    MatchWindowEvent(
                        event.eventType,
                        event.windowId,
                        event.contentChangeTypes,
                        if (AndroidTarget.P) event.windowChanges else null,
                        event.eventTime,
                        event.packageName?.toString(),
                        event.className?.toString(),
                        eventId = diagnosticEventId,
                        text = event.text.take(8).map { it.diagnosticText().orEmpty() },
                        contentDescription = event.contentDescription.diagnosticText(),
                    ),
            )
        }
        if (!effective) {
            coordinator.diagnostics.entry("event", "service_not_effective")
            return
        }
        if (!event.isUseful()) {
            coordinator.diagnostics.entry("event", "event_not_useful")
            return
        }
        val key =
            MatchEventKey(
                if (event.eventType == CONTENT_CHANGED) MatchEventKind.Content
                else MatchEventKind.WindowState,
                event.packageName.toString(),
                event.className.toString(),
            )
        val now = monotonicTimeMillis()
        val primaryDisplay = !AndroidTarget.TIRAMISU || event.displayId == Display.DEFAULT_DISPLAY
        if (primaryDisplay) {
            if (event.eventType == STATE_CHANGED) captureScreenshotOnEvent(event)
            if (event.packageName == launcherAppId) refreshSubscriptionsOnLauncher()
        }
        val accepted =
            MatchingRuntime.inputs.acceptAccessibility(
                key,
                isInteractive,
                META.appId,
                MainActivityVisibility.isVisible,
                imeAppId,
                currentTopActivity.appId,
                now - appChangeTime,
                now - lastTriggerTime,
                primaryDisplay,
                event.recordCount,
                event.action,
                event.isFullScreen,
                timing,
                event.eventTime,
            )
        if (!accepted) {
            // v2.1.45：被稳态地板吞掉的内容事件 arm 到期补偿扫描（根治
            // 「永不检出」：突发尾部渲入 + 页面静止后无任何触发源）。
            // ContentFloorDeferred 与 ContentMerged 分流——后者距上次接受
            // ≤100ms，管线查询已在途，无需补偿。
            if (MatchingRuntime.inputs.lastAccessibilityEventReason() ==
                MatchEventDecision.ContentFloorDeferred
            ) {
                scheduleFloorCompensation()
            }
            return
        }
        // 能耗画像计数(纯观测):事件已通过基础过滤、正式进入匹配管线,
        // 对应旧版 7.15.14 events 口径(masterOn/effective=false 与基础丢弃
        // 路径在上方已 return,不计)。
        EngineRuntimeCounters.addEvent()
        // v8.1.1：延迟画像锚点（事件到达→动作完成端到端口径，同上纯内存）
        MatchLatencyStats.onEventArrived(monotonicTimeMillis())
        val a11yEvent =
            event.toA11yEvent(key, diagnosticEventId)
                ?: run {
                    coordinator.diagnostics.entry("event", "event_metadata_unavailable")
                    return
                }
        EventService.logEvent(event)
        if (META.debuggable) {
            Log.d(
                "onNewA11yEvent",
                "type:${event.eventType}, time:${event.eventTime - lastEventTime}, app:${event.packageName}, cls:${event.className}",
            )
        }
        lastEventTime = event.eventTime
        if (event.eventType == STATE_CHANGED) {
            latestStateEvent = a11yEvent
            AndroidForegroundState.withTopActivityLock {
                val foreground = AndroidForegroundState.foregroundSnapshot()
                val appId = a11yEvent.key.appId
                val identity =
                    if (isActivity(appId, a11yEvent.key.name)) {
                        ForegroundIdentity(appId, a11yEvent.key.name)
                    } else {
                        windows.knownIdentity(event.windowId, appId)
                            ?: foreground.pending?.takeIf { it.appId == appId }
                            ?: foreground.confirmed.takeIf { it.appId == appId }
                            ?: ForegroundIdentity(appId)
                    }
                if (windows.observeState(event.windowId, identity)) {
                    AndroidForegroundState.onWindowChanged()
                }
            }
            // Window metadata is available without fetching source. Both service modes
            // must record visits even while their accessibility Binder reads are stalled.
            if (isActivity(a11yEvent.key.appId, a11yEvent.key.name)) {
                updateTopActivity(
                    a11yEvent.key.appId,
                    a11yEvent.key.name,
                    sourceTimeMillis = a11yEvent.sourceTimeMillis,
                    windowId = a11yEvent.windowId,
                )
            }
        }
        synchronized(eventDeque) {
            if (scope.coroutineContext[Job]?.isActive != true) {
                a11yEvent.close()
                coordinator.diagnostics.entry("event", "service_scope_closed")
                return
            }
            // Bound pending platform references even when a Binder read stalls.
            eventDeque.offer(a11yEvent)
            consumePendingEvents()
        }
    }

    private fun consumePendingEvents() {
        if (eventConsumer != null) return
        val job =
            scope.launch(eventDispatcher, start = CoroutineStart.LAZY) {
                while (true) {
                    val head = synchronized(eventDeque) { eventDeque.firstOrNull() } ?: break
                    // v8.0.8：单事件异常兜底——Binder 层偶发 RuntimeException
                    // （DeadObjectException / SecurityException 等）此前会冲出消费循环
                    // 终止事件处理；现在逐事件捕获、丢弃当前事件继续消费后续事件，
                    // 并以 action 前缀写入详细引擎日志（不重试不循环，天然有界）。
                    try {
                        consumeEvent(head)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LogUtils.e("consume event failed: ${e.javaClass.simpleName}", e)
                        runCatching {
                            EngineEventLogWriter.log(
                                kind = "event_consume_failed",
                                message = "❌ 事件处理异常（${e.javaClass.simpleName}）：${(e.message ?: "").take(120)} —— 已跳过该事件继续",
                                level = 2,
                                appId = head.key.appId,
                            )
                        }
                    }
                }
            }
        eventConsumer = job
        job.invokeOnCompletion {
            synchronized(eventDeque) {
                eventConsumer = null
                if (eventDeque.isNotEmpty() && scope.coroutineContext[Job]?.isActive == true)
                    consumePendingEvents()
            }
        }
        job.start()
    }

    private data class PageNode(
        val page: Any,
        val node: AccessibilityNodeInfo,
        val provenance: MatchNodeProvenance? = null,
    )

    private fun observedPageNode(
        page: Any,
        node: AccessibilityNodeInfo,
        source: MatchNodeSource,
        reason: MatchNodeReadReason,
        parentReadId: Long? = null,
        eventId: Long? = null,
    ): PageNode {
        val provenance =
            if (coordinator.diagnostics.enabled)
                MatchNodeProvenance(
                    readId = diagnosticReadIds.incrementAndGet(),
                    connectionId = connectionId,
                    service = service.mode,
                    source = source,
                    reason = reason,
                    page = System.identityHashCode(page),
                    appId = node.packageName?.toString().orEmpty(),
                    observedActivityId = currentTopActivity.activityId,
                    windowId = node.windowId,
                    acquiredAtMillis = monotonicTimeMillis(),
                    parentReadId = parentReadId,
                    eventId = eventId,
                    summary =
                        Rect().let { bounds ->
                            node.getBoundsInScreen(bounds)
                            MatchNodeSummary(
                                node.className?.toString(),
                                node.viewIdResourceName,
                                node.text.diagnosticText(),
                                node.contentDescription.diagnosticText(),
                                bounds.left,
                                bounds.top,
                                bounds.right,
                                bounds.bottom,
                                node.childCount,
                            )
                        },
                )
            else null
        if (provenance != null)
            coordinator.diagnostics.record(
                0,
                MatchStage.Root,
                "node_acquired",
                node = provenance,
            )
        return PageNode(page, node, provenance)
    }

    private fun queryRootNode(): AccessibilityNodeInfo? {
        val root = AndroidForegroundState.withTopActivityLock {
            availablePageRoot()?.takeIf {
                a11yContext.queryPage == null || it.page === a11yContext.queryPage
            }
        }
        queryRoot = root
        return root?.node
    }

    private fun observeQueryNode(node: AccessibilityNodeInfo, role: MatchNodeRole) {
        if (!coordinator.diagnostics.enabled) return
        val origin =
            when {
                querySource?.node === node -> querySource?.provenance
                queryRoot?.node === node -> queryRoot?.provenance
                else -> null
            }
        coordinator.diagnostics.record(
            a11yContext.queryRunId,
            MatchStage.Root,
            "node_used",
            rule = a11yContext.currentRule?.matchIdentity(),
            node = origin?.copy(ageMillis = monotonicTimeMillis() - origin.acquiredAtMillis),
            nodeRole = role,
        )
    }

    private val sourceLock = Any()
    private var pendingSource: PageNode? = null
    @Volatile private var rootNode: PageNode? = null

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion {
            eventDeque.clear()
            synchronized(sourceLock) { pendingSource = null }
            rootNode = null
        }
        // v2.1.48（规则不生效专项 · #3084 大麦 / #3119 微信小程序 实锤族）：
        // 无效点击自愈补点——EngineActionEffectTracker 判定「成功点击后广告
        // 仍在」（8s 窗内同规则持续命中 ≥3 轮）时，若规则当前仍可执行
        // （状态 Ready + 点击系动作），调度一次 verify 通道的补点评估。
        // 病灶形态：clickCenter/clickNode 手势「成功返回」但广告 SDK 未响应
        //（大麦开屏组 resetMatch:'app' + actionMaximum:1——一次无效点击烧完
        // 配额，同次开屏内不再补点 = 用户看到「规则开了、点了、广告还在」；
        // #3119 微信小程序 5s 内二次点击即成功的形态实证补点有效）。
        // 保守面：每 (规则,Activity) 窗口至多一次（Tracker 侧 retryScheduled
        // 门）；补点走正常评估链（状态/配额/冷却全部照常校验，非强制点击）；
        // ActionLimitReached/Cooldown 状态的规则在 queryRules 内自然跳过。
        li.gkd.app.record.EngineActionEffectTracker.onRetryNeeded = retryNoEffect@{ rule, appId, _ ->
            if (rule.status != li.gkd.app.rule.RuleStatus.Ready) return@retryNoEffect
            val action = rule.parameters.action ?: "click"
            if (action !in setOf("click", "clickNode", "clickCenter")) return@retryNoEffect
            if (appId != AndroidForegroundState.currentRule.topActivity.appId) return@retryNoEffect
            coordinator.diagnostics.entry("retry_no_effect", "scheduled")
            runCatching {
                coordinator.scheduleFollowUp(service, 150L) {
                    try {
                        queryAction(this, byChannel = "verify")
                    } finally {
                        checkFutureStartJob()
                    }
                }
            }
        }
    }

    private suspend fun consumeEvent(headEvent: A11yEvent) {
        val consumedEvents = eventDeque.takeBatch(headEvent)
        if (consumedEvents.isEmpty()) return
        try {
            val latestEvent = consumedEvents.last()
            if (coordinator.diagnostics.enabled) {
                coordinator.diagnostics.record(
                    0,
                    MatchStage.Root,
                    "event_batch_selected",
                    eventBatch =
                        MatchEventBatch(
                            consumedEvents.mapNotNull { it.diagnosticEventId },
                            latestEvent.diagnosticEventId,
                        ),
                )
            }
            val stateEvent = latestStateEvent
            if (stateEvent != null && latestEvent.sourceTimeMillis < stateEvent.sourceTimeMillis) {
                coordinator.diagnostics.entry("consume_event", "stale_event_before_source")
                return
            }
            val page = AndroidForegroundState.withTopActivityLock {
                val currentPage = AndroidForegroundState.currentPage
                // Skip root and source reads for content changes in a confirmed window
                // when matching is disabled, no rules apply, or every rule is
                // permanently dead for this window (ActionLimitReached /
                // PrerequisitePending / MatchTimeout — only an activity/app transition
                // or a new rule snapshot can revive them, and both publish a fresh
                // snapshot before the next event arrives). Window transitions and
                // foreground conflicts still need node evidence.
                val snapshotRules = foregroundRulesFlow.value
                if (
                    latestEvent.key.kind == MatchEventKind.Content &&
                        !AndroidForegroundState.foregroundPending &&
                        rootNode?.page === currentPage &&
                        windows.isCurrentKnownWindow(latestEvent.windowId, latestEvent.key.appId) &&
                        (!SettingsRepository.settings.value.enableMatch ||
                            snapshotRules.currentRules.isEmpty() ||
                            snapshotRules.skipConsumeEvent)
                ) {
                    null
                } else {
                    currentPage
                }
            }
            if (page == null) {
                coordinator.diagnostics.entry("consume_event", "confirmed_content_without_matching")
                return
            }
            // Root and source Binder reads run independently, outside the matching lane.
            val appId = latestEvent.key.appId
            /* v2.1.37（v2.1.35/v2.1.36 双召回终局）：前置闸门整体回退——
             * 恢复 v2.1.33/v2.1.34 已验证核心语义（按 GKD 源码与 33 版核心
             * 跳转代码对齐重造，用户指令）。
             *
             * 召回复盘（#2709 Xiaomi 2410DPN6CC + 用户实锤 v2.1.36 仍失效）：
             * v2.1.35 引入、v2.1.36 保留的「内容事件无规则/被拦截应用前置
             * 闸门 + hasNoRulesForApp 三元组 memo」是 v34→v36 引擎面唯一
             * 语义差异。其判定式虽与 v34 内联检查等价，但执行位提前到
             * requestRoot 之前：一旦无规则判定为假阳性（规则摘要处于过渡
             * 态/升级后状态异常——#2709 实测 270 事件 0 扫描），事件批次
             * 在 root 读取前被丢弃，rootNode/窗口身份链不再更新，且 memo
             * 将该 appId 记为「无规则」——自锁循环，引擎对全部内容事件
             * 静默，广告完全不拦截。v34 语义中无规则判定发生在 requestRoot
             * 之后：root 每批必读，即使判定为真也不断链，下批事件可用新
             * 规则摘要重新判定，天然自愈。
             * v2.1.37 决策：核心跳转热路径 100% 回退 v33/v34 实现，性能
             * 优化只在「不改变事件处理顺序与判定时机」的前提下另开小径
             * （节点缓存 TTL 已随 v34 验证保留）；状态异常面交给
             * RuleStateSelfHeal（本版新增）自动治愈。 */
            requestRoot(MatchNodeReadReason.Event, latestEvent)
            if (SettingsRepository.checkAppBlockMatch(appId)) {
                coordinator.diagnostics.entry("source_read", "source_app_blocked")
                return
            }
            val rules = SubscriptionState.ruleSummaryFlow.value.value
            if (
                rules != null &&
                    rules.appIdToRules[appId].isNullOrEmpty() &&
                    rules.globalRules.none { it.matchActivity(appId, activityId = null) }
            ) {
                coordinator.diagnostics.entry("source_read", "no_rules_for_app")
                // v8.0.8：「为什么没跳过」诊断链第一环：无规则应用节流落库（每应用每 10 分钟首条）
                // v8.2.0：系统界面静默（EngineMessages.NO_RULES_QUIET_APPS）——
                // 12h 实测 android/systemui/fingerprintui 合计 201 行纯噪音，永不补规则。
                if (!EngineMessages.shouldQuietNoRules(appId) &&
                    EngineRateGate.tryAcquire("app_no_rules:$appId", 10 * 60_000L)
                ) {
                    EngineEventLogWriter.log(
                        kind = "app_no_rules",
                        message = EngineMessages.appNoRules(appId),
                        level = 0,
                        appId = appId,
                    )
                }
                return
            }
            coordinator.diagnostics.entry("source_read", "source_read_started")
            val node =
                try {
                    readNode("Source", page) { latestEvent.takeSource() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: IllegalStateException) {
                    // A cleared event may no longer be sealed; the read operation retains its
                    // cause.
                    null
                }
                    ?: run {
                        coordinator.diagnostics.entry("source_read", "source_null")
                        return
                    }
            coordinator.diagnostics.entry("source_read", "source_ready")
            if (
                !effective ||
                    page !== AndroidForegroundState.currentPage ||
                    stateEvent !== latestStateEvent ||
                    (stateEvent != null &&
                        latestEvent.sourceTimeMillis < stateEvent.sourceTimeMillis) ||
                    node.packageName?.toString() != latestEvent.key.appId
            ) {
                recordRejectedWindow(
                    "consume_event",
                    "stale_or_mismatched_source",
                    node,
                    latestEvent,
                )
                return
            }
            val accepted = AndroidForegroundState.withTopActivityLock {
                if (
                    !effective ||
                        page !== AndroidForegroundState.currentPage ||
                        stateEvent !== latestStateEvent
                )
                    return@withTopActivityLock false
                val foreground = AndroidForegroundState.foregroundSnapshot()
                if (
                    latestEvent.key.appId != foreground.confirmed.appId &&
                        latestEvent.key.appId != foreground.pending?.appId
                ) {
                    recordRejectedWindow(
                        "consume_event",
                        "source_foreground_mismatch",
                        node,
                        latestEvent,
                    )
                    return@withTopActivityLock false
                }
                // A delayed source from another window must not confirm the active page.
                val windowId = node.windowId
                if (!windows.isCurrentKnownWindow(windowId, latestEvent.key.appId)) {
                    recordRejectedWindow(
                        "consume_event",
                        "source_window_mismatch",
                        node,
                        latestEvent,
                    )
                    return@withTopActivityLock false
                }
                updateTopActivity(
                    latestEvent.key.appId,
                    windows.identity?.activityId,
                    ActivityScene.Nodes,
                    windowId = windowId,
                )
                if (
                    AndroidForegroundState.foregroundPending ||
                        currentTopActivity.appId != latestEvent.key.appId
                )
                    return@withTopActivityLock false
                val activityRule = foregroundRulesFlow.value
                if (activityRule.skipConsumeEvent || !SettingsRepository.settings.value.enableMatch)
                    return@withTopActivityLock false
                synchronized(sourceLock) {
                    // 事件 source 是空壳（微信朋友圈/小程序层常见）时不把它当查询树：
                    // 交给 root 读取走窗口栈里的真实内容窗口，避免整轮规则对着空树空转。
                    pendingSource =
                        if (nodeHasContent(node)) {
                            observedPageNode(
                                AndroidForegroundState.currentPage,
                                node,
                                MatchNodeSource.Event,
                                MatchNodeReadReason.Event,
                                eventId = latestEvent.diagnosticEventId,
                            )
                        } else {
                            coordinator.diagnostics.entry("source_read", "source_empty_shell")
                            null
                        }
                }
                true
            }
            if (!accepted) return
            a11yContext.interruptKey++
            startQueryJob(byEvent = latestEvent)
        } catch (error: MatchNodeReadUnavailable) {
            coordinator.diagnostics.entry("Source", checkNotNull(error.message))
        } finally {
            consumedEvents.forEach { it.close() }
        }
    }

    private fun availablePageRoot(): PageNode? = rootNode?.takeIf {
        it.page === AndroidForegroundState.currentPage &&
            !it.node.isExpired(1000) &&
            windows.isCurrentKnownWindow(it.node.windowId, it.node.packageName?.toString())
    }

    /* v2.1.37：hasNoRulesForApp 三元组 memo（v2.1.35 引入）整体移除——
     * 双召回复盘定案：无规则判定回到 v33/v34 内联位置（consumeEvent
     * requestRoot 之后，见上），不缓存判定结果，每批以最新规则摘要
     * 现算。无规则应用的功耗由稳态扫描地板（settledContentFloorMillis）
     * 与节点缓存兜底，核心跳转语义不做任何让步。 */

    private fun recordRejectedWindow(
        source: String,
        reason: String,
        node: AccessibilityNodeInfo,
        event: A11yEvent? = null,
    ) {
        if (!coordinator.diagnostics.enabled) return
        coordinator.diagnostics.entry(
            source,
            reason,
            rejectedWindow =
                MatchRejectedWindow(
                    node.packageName?.toString(),
                    node.windowId,
                    event?.diagnosticEventId,
                ),
        )
    }

    private var rootRequest: Job? = null
    private var rootRequestPage: Any? = null

    /**
     * 本应用最上层「有内容」的应用窗口根节点（来自含隐藏窗口的窗口栈）。
     *
     * 微信朋友圈（ImproveSnsTimelineUI）/小程序把真实内容放在独立窗口层：
     * `rootInActiveWindow` 只给 childCount=0 的空壳，公开 `getWindows()` 还会过滤被应用
     * 屏蔽的窗口。窗口栈（隐藏 getWindowInfos 补齐）里的应用窗口 root 才带完整树。
     */
    private fun topAppWindowRoot(pkg: String): AccessibilityNodeInfo? {
        val windows = runCatching { service.windowInfos }.getOrNull().orEmpty()
        var emptyFallback: AccessibilityNodeInfo? = null
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { w.root }.getOrNull() ?: continue
            if (runCatching { root.windowId }.getOrNull() != w.id) continue
            if (runCatching { root.packageName?.toString() }.getOrNull() != pkg) continue
            if (nodeHasContent(root)) return root
            if (emptyFallback == null) emptyFallback = root
        }
        return emptyFallback
    }

    private fun activeWindowRoot(): AccessibilityNodeInfo? {
        val active = runCatching { service.windowNodeInfo }.getOrNull()
        val activeHasContent = active != null && nodeHasContent(active)
        val pkg = currentTopActivity.appId
        // 微信（朋友圈/小程序）优先取窗口栈最上层有内容的应用窗口；
        // 其它应用仅在 rootInActiveWindow 是空壳时回退窗口栈。
        if (pkg == WECHAT_APP_ID || !activeHasContent) {
            val top = topAppWindowRoot(pkg)
            if (top != null && (nodeHasContent(top) || active == null)) return top
        }
        return active
    }

    private fun readActiveWindowRoot(): ActiveWindowRead.Node? =
        activeWindowRoot()?.setGeneratedTime()?.let { ActiveWindowRead.Node(it) }

    private fun readRootAroundBlockedSystemUi(eventWindowId: Int?): ActiveWindowRead? {
        val window = service.windowInfos.firstOrNull { it.isActive }
        if (window != null) {
            val windowId = window.id
            if (windowId == eventWindowId) return ActiveWindowRead.BlockedSystemUi(windowId)
            val appId =
                AndroidForegroundState.withTopActivityLock { windows.knownAppId(windowId) }
                    ?: privilegeContextFlow.value?.accessibilityWindowPackage(windowId)
            if (appId == Constants.systemUiAppId) return ActiveWindowRead.BlockedSystemUi(windowId)
            if (appId != null) {
                window.root?.let {
                    return ActiveWindowRead.Node(it.setGeneratedTime())
                }
            }
        }
        if (AndroidForegroundState.foregroundSnapshot().surfaceCovered == true) return null
        return readActiveWindowRoot()
    }

    private fun confirmBlockedSystemUiWindow(page: Any, windowId: Int) {
        AndroidForegroundState.withTopActivityLock {
            val appId = Constants.systemUiAppId
            // v2.1.19：SystemUI 闸统一走 blocksMatch（仅名单内生效模式下语义
            // 反转——systemUi 不在名单 = 不参与匹配，窗口确认路径照常生效；
            // 默认模式下与旧判定等价（systemUi 在拦截名单））。
            if (
                !effective ||
                    page !== AndroidForegroundState.currentPage ||
                    !SettingsRepository.checkAppBlockMatch(appId)
            )
                return@withTopActivityLock
            val foreground = AndroidForegroundState.foregroundSnapshot()
            if (foreground.pending?.appId?.let { it != appId } == true) return@withTopActivityLock
            val identity = windows.knownIdentity(windowId, appId) ?: ForegroundIdentity(appId)
            if (windows.observeState(windowId, identity)) AndroidForegroundState.onWindowChanged()
            updateTopActivity(
                appId,
                identity.activityId,
                ActivityScene.ActiveWindow,
                windowId = windowId,
            )
        }
    }

    private fun requestRoot(reason: MatchNodeReadReason, event: A11yEvent? = null) {
        val job = AndroidForegroundState.withTopActivityLock {
            if (!effective) return@withTopActivityLock null
            val page = AndroidForegroundState.currentPage
            if (rootRequest?.isCompleted == false && rootRequestPage === page)
                return@withTopActivityLock null
            val systemUi = Constants.systemUiAppId
            // v2.1.19：同 confirmBlockedSystemUiWindow——统一走 blocksMatch
            //（仅名单内生效模式下语义反转；默认模式与旧判定等价）。
            val systemUiBlocked = SettingsRepository.checkAppBlockMatch(systemUi)
            val eventAppId = event?.key?.appId
            val checkCoveredTask =
                event?.key?.kind == MatchEventKind.Content &&
                    eventAppId != systemUi &&
                    privilegeContextFlow.value != null
            val foreground =
                if (
                    systemUiBlocked &&
                        (checkCoveredTask || reason == MatchNodeReadReason.ForegroundConfirmation)
                )
                    AndroidForegroundState.foregroundSnapshot()
                else null
            if (
                checkCoveredTask &&
                    foreground?.surfaceCovered == true &&
                    foreground.confirmed.appId == systemUi &&
                    foreground.pending == null &&
                    foreground.task?.appId == eventAppId
            ) {
                coordinator.diagnostics.entry("root_read", "root_skipped_under_system_ui")
                return@withTopActivityLock null
            }
            val blockedSystemUiWindowId =
                if (systemUiBlocked && eventAppId == systemUi) event.windowId else null
            val confirmSystemUiWindow =
                if (reason == MatchNodeReadReason.ForegroundConfirmation && foreground != null) {
                    if (
                        foreground.confirmed.appId == systemUi &&
                            foreground.reason == ForegroundDecisionReason.ActiveWindowConfirmed
                    )
                        return@withTopActivityLock null
                    foreground.pending?.appId == systemUi
                } else false
            rootRequest?.cancel()
            rootRequestPage = page
            scope
                .launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    coordinator.diagnostics.entry("root_read", "root_read_started")
                    val readRoot = {
                        if (blockedSystemUiWindowId != null || confirmSystemUiWindow)
                            readRootAroundBlockedSystemUi(blockedSystemUiWindowId)
                        else readActiveWindowRoot()
                    }
                    val result =
                        try {
                            if (!coordinator.diagnostics.enabled) {
                                readNode("Root", page) {
                                    readA11yWindow(
                                        coordinator.diagnostics,
                                        "ActiveWindow",
                                        read = readRoot,
                                    )
                                }
                            } else {
                                // Keep nested diagnostic publication outside the timed worker.
                                readA11yWindow(coordinator.diagnostics, "ActiveWindow") {
                                    readNode("Root", page, readRoot)
                                }
                            }
                        } catch (error: MatchNodeReadUnavailable) {
                            coordinator.diagnostics.entry("Root", checkNotNull(error.message))
                            return@launch
                        }
                    val node =
                        when (result) {
                            is ActiveWindowRead.Node -> result.node
                            is ActiveWindowRead.BlockedSystemUi -> {
                                confirmBlockedSystemUiWindow(page, result.windowId)
                                return@launch
                            }
                            null -> {
                                coordinator.diagnostics.entry("root_read", "root_unavailable")
                                return@launch
                            }
                        }
                    val accepted = AndroidForegroundState.withTopActivityLock {
                        if (!effective || page !== AndroidForegroundState.currentPage)
                            return@withTopActivityLock false
                        val appId = node.packageName?.toString() ?: return@withTopActivityLock false
                        val windowId = node.windowId
                        val foreground = AndroidForegroundState.foregroundSnapshot()
                        if (windows.observeRoot(windowId, appId, foreground.confirmed)) {
                            AndroidForegroundState.onWindowChanged()
                        }
                        val identity = windows.identity
                        if (identity == null) {
                            recordRejectedWindow("root_read", "window_identity_pending", node)
                            return@withTopActivityLock false
                        }
                        updateTopActivity(
                            appId,
                            identity.activityId,
                            ActivityScene.Nodes,
                            windowId = windowId,
                            // Only a fresh active root can disprove a launcher window event.
                            activeRootLauncherAppId =
                                launcherAppId.takeIf {
                                    it == foreground.pending?.appId &&
                                        privilegeContextFlow.value != null
                                },
                        )
                        if (
                            AndroidForegroundState.foregroundPending ||
                                currentTopActivity.appId != appId
                        )
                            return@withTopActivityLock false
                        rootNode =
                            observedPageNode(
                                AndroidForegroundState.currentPage,
                                node,
                                MatchNodeSource.Root,
                                reason,
                            )
                        true
                    }
                    if (accepted) {
                        coordinator.diagnostics.entry("root_read", "root_ready")
                        startQueryJob(byChannel = "root")
                    } else {
                        recordRejectedWindow("root_read", "stale_or_mismatched_root", node)
                    }
                }
                .also { rootRequest = it }
        }
        job?.start()
    }

    private suspend fun <T> readNode(
        name: String,
        page: Any,
        read: () -> T?,
    ): T? {
        val reader = MatchingRuntime.nodeReader
        val timeout = timing.rootWaitMillis
        return reader.query {
            reader.read(timeout, name = name, page = page, block = read)
        }
    }

    private var foregroundCheck: Job? = null

    @Synchronized
    fun confirmForeground(restart: Boolean = false) {
        if (foregroundCheck?.isActive == true) {
            if (!restart) return
            foregroundCheck?.cancel()
        }
        foregroundCheck =
            scope.launch(Dispatchers.IO) {
                val policy = timing
                val deadline = monotonicTimeMillis() + policy.foregroundWaitMillis
                do {
                    requestRoot(MatchNodeReadReason.ForegroundConfirmation)
                    if (!AndroidForegroundState.foregroundPending) break
                    delay(policy.foregroundRetryMillis)
                } while (
                    AndroidForegroundState.foregroundPending &&
                        effective &&
                        monotonicTimeMillis() < deadline
                )
                if (!AndroidForegroundState.foregroundPending) {
                    startQueryJob(byChannel = "foreground")
                    return@launch
                }
                coordinator.diagnostics.entry(
                    "foreground_confirmation",
                    if (effective) "foreground_wait_expired" else "service_not_effective",
                )
            }
    }

    // ══ v2.1.45：稳态地板补偿扫描 ══
    // 被 settledContentFloor 吞掉（ContentFloorDeferred）的内容事件在地板
    // 到期时补一次全量扫描（byForced=false，全量规则评估）。对照 GKD
    // v1.13.2 + 12h 反馈延迟画像（#2889 vivo p50=383ms/p95=2028ms）定位：
    // v2.1.38 地板把稳态页（微信已开>5s 再进小程序/信息流中后段）检出推到
    // 秒级，被吞事件直接丢弃（无补偿调度）——突发尾部渲入 + 页面静止 =
    // 永不检出。补偿后稳态检出上限钉在地板值（800ms），「永不检出」根治。
    // 到期时重读锚点：后移（新接受事件已自带查询）→ 跳过；无锚（服务
    // 重建重置）→ 跳过；未变 → 补扫。同锚重复 arm 幂等。
    private val floorCompensationLock = Any()
    private var floorCompensationJob: Job? = null
    private var floorCompensationExpiry: Long = 0L

    private fun scheduleFloorCompensation() {
        val policy = timing
        val expiry = MatchingRuntime.inputs.settledContentFloorExpiryMillis(policy) ?: return
        synchronized(floorCompensationLock) {
            if (floorCompensationJob?.isActive == true && floorCompensationExpiry == expiry) return
            floorCompensationJob?.cancel()
            floorCompensationExpiry = expiry
            floorCompensationJob =
                scope.launch(eventDispatcher) {
                    val now = monotonicTimeMillis()
                    if (expiry > now) delay(expiry - now)
                    // 到期重读：锚点后移 = 新接受事件已触发自己的查询 → 跳过
                    val current = MatchingRuntime.inputs.settledContentFloorExpiryMillis(policy)
                    if (current == null || current > monotonicTimeMillis()) return@launch
                    coordinator.diagnostics.entry("floor_compensation", "scan_dispatched")
                    // v2.1.45 日志详情：补偿派发计数（§5 检出通道窗口行）；
                    // 通道标签随 startQueryJob 传递，命中时计入 compensation 归因。
                    MatchLatencyStats.onFloorCompensationDispatched()
                    startQueryJob(byChannel = "compensation")
                }
        }
    }

    private fun startQueryJob(
        byEvent: A11yEvent? = null,
        byForced: Boolean = false,
        byChannel: String? = null,
    ) {
        if (queryBlocked("query_request")) return
        if (AndroidForegroundState.foregroundPending) {
            coordinator.diagnostics.entry("query_request", "foreground_pending")
            return confirmForeground()
        }
        val activityRule = foregroundRulesFlow.value
        if (activityRule.currentRules.isEmpty()) {
            coordinator.diagnostics.entry("query_request", activityRule.emptyReason)
            return
        }
        // v8.1.3：全死闸——全部规则处于不可再匹配状态（ActionLimitReached /
        // PrerequisitePending / MatchTimeout）时不再发起查询。这三种状态只能被
        // 活动/应用切换或规则快照刷新复活，而两者都会先发布新快照（
        // applyTopActivity）再进入下一事件，闸门随新快照自动重开，不会误伤。
        // 根治 MatchTimeout 洪流（#208 com.phoenix.read 7.3 分钟 21010 轮全
        // MatchTimeout：每事件批次 root 读 + 全量规则评估的无效循环——
        // requestRoot 完成回调不经 638 行闸门直启 startQueryJob）。
        if (activityRule.skipConsumeEvent) {
            coordinator.diagnostics.entry("query_request", "rules_not_alive")
            if (EngineRateGate.tryAcquire(
                    "no_alive_rules:${activityRule.topActivity.appId}",
                    60_000L,
                )
            ) {
                EngineEventLogWriter.log(
                    kind = "query_gated",
                    // v8.2.0：appId 入正文（此前仅 DB 列）——issue 镜像侧
                    // 终于可直接归因（12h 窗口 2988 条此前只能靠上下文行猜）
                    message = EngineMessages.rulesNotAlive(activityRule.topActivity.appId),
                    level = 0,
                    appId = activityRule.topActivity.appId,
                )
            }
            return
        }
        coordinator.request(service) {
            try {
                queryAction(this, byEvent, byForced, byChannel)
            } finally {
                checkFutureStartJob()
            }
        }
    }

    private fun queryBlocked(source: String, runId: Long = 0): Boolean {
        val reason =
            when {
                !effective -> "service_not_effective"
                !isInteractive -> "screen_not_interactive"
                !SettingsRepository.settings.value.enableMatch -> "matching_disabled"
                // 快照学习期间引擎休眠（与参考实现 pauseForSnapshot 同语义）：
                // 用户正在查看广告页准备抓拍，引擎不得抢先点击或派发动作。
                li.gkd.app.learning.LearningModule.active.value -> "learning_active"
                else -> return false
            }
        coordinator.diagnostics.entry(source, reason, runId)
        // v8.1.0：引擎闸门落库（类 12 频控/服务闸门）——之前只在调试通道可见，
        // 用户侧「广告为什么没被处理」的常见原因（服务无效/黑屏/开关关闭）首次可诊断。
        // 每原因 60 秒最多一条，绝不刷库。
        if (EngineRateGate.tryAcquire("query_gated:$reason", 60_000L)) {
            EngineEventLogWriter.log(
                kind = "query_gated",
                message = "⏸️ 扫描未执行（$reason）——引擎闸门拦截，广告不会被处理",
                level = 0,
                appId = AndroidForegroundState.currentRule.topActivity.appId,
            )
        }
        return true
    }

    private fun checkFutureStartJob() {
        if (queryBlocked("follow_up")) return
        val t = monotonicTimeMillis()
        val top = foregroundRulesFlow.value.topActivity
        // 微信小程序开屏广告生命周期只有数秒：进入容器后的短窗内以 220ms 快扫接管，
        // 不等稳态 800ms 地板 / 500ms forced 节拍（微信已常驻前台时同样生效）。
        val miniProgramFast =
            top.appId == WECHAT_APP_ID &&
                isWechatMiniProgramActivity(top.activityId) &&
                t - lastScannedPageChangeAt in 0..MINI_PROGRAM_FAST_WINDOW_MS
        val recent =
            t - lastTriggerTime < timing.followUpWindowMillis ||
                t - appChangeTime < timing.followUpWindowMillis ||
                miniProgramFast
        if (recent || foregroundRulesFlow.value.hasFeatureAction) {
            // v2.1.20 功耗治理（#2294/#2280 OnePlus PHK110 143%/153% 扫描比
            // 3.6万扫/2.5万事件 实锤）：forced 规则轮询（hasFeatureAction 撑起
            // 的 followUpMillis=300ms 自循环）在「页面稳态浏览」场景空转。
            //【v2.1.45 与地板解耦】节拍不再派生 settledContentFloorMillis
            // （随 v2.1.38 地板抬到 1600ms 后 forced 通道被压到 1600ms，
            // #2889 p95=2028ms 主因之一：667 订阅微信小程序组 forcedTime=
            // 10000 与本地 v9 组 forcedTime=30000 的 forced 窗口形同虚设）。
            // 改用独立 settledFollowUpMillis=500ms（v2.1.20 发布值，「稳态页
            // 扫描 ≤2/s，无论触发源」设计目标；#2294/#2280 抖音能耗实证基线）。
            // 三红线不动：动作后 3s 验证窗（recent）保持 300ms 全速；未稳态
            // 页/新窗口保持 300ms（与 GKD 上游 checkFutureStartJob 同拍）；
            // forced 规则重触发粒度 500ms（667 订阅 53 处 forcedTime≥4000ms，
            // 微信小程序 v9 组 forcedTime=30000 提速版复活，无感知）。
            val settled =
                !miniProgramFast &&
                    t - appChangeTime > timing.pageSettleMillis &&
                    t - lastTriggerTime > timing.followUpWindowMillis
            val cadenceMillis =
                when {
                    miniProgramFast -> MINI_PROGRAM_FAST_CADENCE_MS
                    settled -> timing.settledFollowUpMillis
                    else -> 0L
                }
            coordinator.scheduleFollowUp(service, cadenceMillis) {
                try {
                    queryAction(
                        this,
                        byForced = !recent && !miniProgramFast,
                        byChannel = when {
                            miniProgramFast -> "miniprogram"
                            recent -> "verify"
                            else -> "forced"
                        },
                    )
                } finally {
                    checkFutureStartJob()
                }
            }
        } else {
            coordinator.diagnostics.entry("follow_up", "follow_up_window_expired")
        }
    }

    private fun fixAppId(rightAppId: String) {
        if (currentTopActivity.appId == rightAppId) return
        val page = AndroidForegroundState.currentPage
        val context = privilegeContextFlow.value
        val topCpn = context?.topCpn()
        AndroidForegroundState.withTopActivityLock {
            if (
                page !== AndroidForegroundState.currentPage ||
                    context !== privilegeContextFlow.value
            )
                return@withTopActivityLock
            if (topCpn?.packageName == rightAppId) {
                updateTopActivity(topCpn.packageName, topCpn.className, ActivityScene.Nodes)
            } else {
                updateTopActivity(rightAppId, null, ActivityScene.Nodes)
            }
        }
        coordinator.scheduleFollowUp(service) {
            try {
                queryAction(this, byChannel = "app_fix")
            } finally {
                checkFutureStartJob()
            }
        }
    }

    private suspend fun queryAction(
        work: MatchWork,
        byEvent: A11yEvent? = null,
        byForced: Boolean = false,
        byChannel: String? = null,
    ) {
        // 能耗画像计数(纯观测):每发起一轮活动窗口规则扫描 +1,
        // 对应旧版 7.15.14 scans 口径(五层规则 DFS 扫描)。
        // 位于方法体最开始的任何早退之前:follow-up/scheduleRule/fixAppId
        // 直调本方法且不再经过 startQueryJob 的空规则早退;空规则应用的
        // no_rules 早退发生在调用方 startQueryJob,不真正遍历规则,不计。
        // v2.1.45 日志详情优化：本次扫描的调度归因快照（入口一次性计算，
        // completed 回调捕获使用——随触发行上传：检出通道/页态/页龄）。
        // 通道优先级：显式 byChannel > byEvent > byForced > 兜底 recheck。
        // 页态判据与 checkFutureStartJob 稳态分支同源（App 前台口径）。
        val detectChannel =
            byChannel
                ?: when {
                    byEvent != null -> "event"
                    byForced -> "forced"
                    else -> "recheck"
                }
        val pageAgeNowMs = monotonicTimeMillis() - appChangeTime
        val settledPage = pageAgeNowMs > timing.pageSettleMillis
        EngineRuntimeCounters.addScan()
        // v8.1.1：延迟画像锚点（扫描→命中 p50/p95 导出用，纯内存原子操作）
        MatchLatencyStats.onScanStarted(monotonicTimeMillis())
        work.ensureCurrent()
        if (queryBlocked("query_start", work.id)) return
        if (AndroidForegroundState.foregroundPending) {
            coordinator.diagnostics.entry("query_start", "foreground_pending", work.id)
            confirmForeground()
            return
        }
        if (!firstQueryStarted) {
            firstQueryStarted = true
            AndroidAutomationSessions.recordServiceEvent(service, MatchServiceEvent.QueryStarted)
        }
        val activityRule = AndroidForegroundState.currentRule
        val page = AndroidForegroundState.currentPage
        val scannedPageKey = "${activityRule.topActivity.appId}|${activityRule.topActivity.activityId.orEmpty()}"
        if (scannedPageKey != lastScannedPageKey) {
            lastScannedPageKey = scannedPageKey
            lastScannedPageChangeAt = monotonicTimeMillis()
        }
        work.trackRules(activityRule)
        querySource =
            synchronized(sourceLock) {
                pendingSource.also { pendingSource = null }?.takeIf { it.page === page }
            }
        val lastNode = querySource?.node

        if (!a11yContext.clearOldAppNodeCache()) {
            if (byEvent != null || lastNode != null) {
                // 新事件到来时, 若缓存清理不及时会导致无法查询到节点
                a11yContext.clearNodeCache(lastNode)
            }
        }
        // Only the serial matcher updates selector caches. A page transition must
        // not leave a previous page's root reachable through parent/root selectors.
        a11yContext.rootCache.value = queryRootNode()
        if (a11yContext.rootCache.value == null) {
            // 根节点缺失/过期时立即发起根读取：source 非空（事件通道）的轮次不会走到
            // nodes.root()，matchRoot/坐标落点规则会整轮拿不到根节点而静默跳过。
            requestRoot(MatchNodeReadReason.MissingOrExpired)
        }
        a11yContext.queryJob = currentCoroutineContext()[Job]
        a11yContext.queryRunId = work.id
        a11yContext.queryPage = page
        try {
            queryRules(
                work,
                activityRule,
                queryNodes,
                source = lastNode,
                forced = byForced,
                isCurrent = {
                    AndroidForegroundState.withTopActivityLock {
                        MatchExecutionState(
                                page = AndroidForegroundState.currentPage,
                                serviceEffective = effective,
                                interactive = isInteractive,
                                foregroundPending = AndroidForegroundState.foregroundPending,
                                windowKnown = windows.identity != null,
                                matchingEnabled = SettingsRepository.settings.value.enableMatch,
                            )
                            .permits(page)
                    }
                },
                schedule = { rule, kind, duration ->
                    coordinator.scheduleRule(service, rule, kind, duration) {
                        try {
                            queryAction(this, byChannel = "rule_delay")
                        } finally {
                            checkFutureStartJob()
                        }
                    }
                },
                correctApp = { appId -> scope.launch(eventDispatcher) { fixAppId(appId) } },
                completed = { rule, target, result ->
                    AndroidForegroundState.withTopActivityLock {
                        if (
                            page === AndroidForegroundState.currentPage &&
                                !AndroidForegroundState.foregroundPending &&
                                coordinator.canCommit(work.id, rule)
                        ) {
                            rule.trigger()
                            SettingsRepository.incrementActionCount()
                            if (result.action != ActionPerformer.None.action)
                                AndroidToastUtils.showAction(rule, work.id)
                        }
                    }
                    // v8.1.1：事件关联 ID——一次触发贯穿匹配→动作→结果确认
                    // （action_succeeded ≠ splash_dismissed：最终状态由观察窗证据决定）
                    val eventId = EngineEventIds.next()
                    // v8.1.0：动作后效果追踪锚点（类 11「点击成功但广告没关闭」代理信号）
                    if (result.result) {
                        EngineActionEffectTracker.onActionSuccess(
                            rule,
                            activityRule.topActivity.appId,
                            activityRule.topActivity.activityId,
                            eventId,
                        )
                        // v8.1.1：跳过结果状态机锚点（splash_dismissed / result_unknown）
                        EngineSkipOutcomeTracker.onActionSuccess(
                            eventId,
                            rule,
                            activityRule.topActivity.appId,
                            activityRule.topActivity.activityId,
                        )
                    }
                    // v8.1.1：延迟画像采样（动作完成，天然低频）
                    // v2.1.45：采样与归因同源（同一次 nowMs），归因四参随
                    // addActionLog 上传（消息尾部 + detail JSON 双载体）。
                    val doneMs = monotonicTimeMillis()
                    MatchLatencyStats.onActionCompleted(doneMs, result.durationMs ?: -1L)
                    MatchLatencyStats.onTriggerAttribution(detectChannel, settledPage)
                    addActionLog(
                        rule,
                        activityRule.topActivity,
                        target,
                        result,
                        eventId,
                        detectChannel,
                        if (settledPage) "settled" else "fresh",
                        pageAgeNowMs,
                        MatchLatencyStats.currentEventToActionMs(doneMs),
                    )
                },
                // v8.0.8：规则评估结果观察点——匹配未命中按应用聚合落库（8 秒窗口），
                // 动作失败（此前无任何日志）单独落库；纯内存操作，绝不阻塞匹配主链。
                // v8.1.0：补 not_matched 关键样本（规则名+选择器原文）与动作后效果追踪。
                observed = { rule, status, matched, result ->
                    if (result != null) {
                        if (!result.result) {
                            // v8.1.1：动作失败行携带 eventId（独立生成——失败路径无 completed 回调）
                            logActionFailure(
                                rule,
                                activityRule.topActivity,
                                result,
                                EngineEventIds.next(),
                            )
                            /* v2.1.56（#3402/#3396 动作失败实锤族）：click 系动作失败
                             * （特权 IOException + 手势回退同败——华为/三星部分 ROM 拒绝
                             * 合成手势）也获得一次补点机会（与 v2.1.47「成功但无效」
                             * 补点同一钩子同一保守闸：每窗口一次、Ready、点击系）。
                             * 失败常为瞬态（窗口切换中的 stale bounds/手势通道抖动），
                             * 下一轮评估重试即成功。 */
                            if (result.action in setOf("click", "clickNode", "clickCenter")) {
                                li.gkd.app.record.EngineActionEffectTracker.onRetryNeeded(
                                    rule,
                                    activityRule.topActivity.appId,
                                    activityRule.topActivity.activityId,
                                )
                            }
                        }
                        EngineMatchMissRecorder.record(
                            rule.subsItem.id,
                            rule.g.group.name,
                            activityRule.topActivity.appId,
                            status,
                            true,
                            activityId = activityRule.topActivity.activityId,
                        )
                    } else {
                        EngineMatchMissRecorder.record(
                            rule.subsItem.id,
                            rule.g.group.name,
                            activityRule.topActivity.appId,
                            status,
                            matched,
                            sampleRuleName =
                                if (status == "not_matched") {
                                    // 学习/手动规则原生 name 是长 id（learned:…），反馈里显示
                                    // 可读组名（如「开屏广告 · 已确认」），便于用户对照。
                                    rule.rule.name?.takeUnless {
                                        it.startsWith("learned:") || it.startsWith("manual:")
                                    } ?: rule.g.group.name.takeIf { it.isNotBlank() } ?: "规则${rule.index}"
                                } else {
                                    null
                                },
                            sampleSelector =
                                if (status == "not_matched") {
                                    rule.rule.matches.orEmpty().firstOrNull()
                                        ?: rule.rule.anyMatches.orEmpty().firstOrNull()
                                } else {
                                    null
                                },
                            // v8.1.1：规则 identity 去重（重复轮次零字符串分配）
                            ruleIdentity = System.identityHashCode(rule),
                            // v8.2.0：页面归因（开屏 vs 页内）——未命中窗口带首个 activityId
                            activityId = activityRule.topActivity.activityId,
                        )
                        // v8.1.0：动作后效果追踪（同一规则+Activity 持续命中 → 代理信号）
                        if (matched || status == "ActionLimitReached" || status == "Cooldown") {
                            EngineActionEffectTracker.onObserved(
                                rule,
                                activityRule.topActivity.appId,
                                activityRule.topActivity.activityId,
                            )
                        }
                        // v8.1.1：跳过结果证据采集（无在途条目时 O(1) 早退）
                        EngineSkipOutcomeTracker.onRuleEvaluated(
                            rule,
                            activityRule.topActivity.appId,
                            activityRule.topActivity.activityId,
                            status,
                            matched,
                        )
                        if (matched) {
                            // v8.1.1：延迟画像采样（本轮扫描首个命中）
                            MatchLatencyStats.onMatched(monotonicTimeMillis())
                        }
                    }
                },
            )
        } finally {
            a11yContext.queryJob = null
            a11yContext.queryPage = null
            querySource = null
            queryRoot = null
        }
    }
}
