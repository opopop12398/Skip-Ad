package li.gkd.app.matching.input

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import li.gkd.app.util.monotonicTimeMillis

@Serializable
enum class MatchEventKind {
    Content,
    WindowState,
}

@Serializable
data class MatchEventKey(val kind: MatchEventKind, val appId: String, val name: String)

@Serializable
data class MatchEventContext(
    val interactive: Boolean,
    val ownAppId: String,
    val ownVisible: Boolean,
    val imeAppId: String,
    val confirmedAppId: String,
    val pageAgeMillis: Long,
    val actionAgeMillis: Long,
)

@Serializable
sealed interface MatchInput {
    @Serializable
    @SerialName("system_surface")
    data class SystemSurface(val covered: Boolean?) : MatchInput

    @Serializable
    @SerialName("foreground")
    data class Foreground(
        val source: ForegroundSource,
        val identity: ForegroundIdentity,
        val windowId: Int? = null,
        // Present only for an active-window root read with task-stack evidence available.
        val activeRootLauncherAppId: String? = null,
    ) : MatchInput

    @Serializable
    @SerialName("accessibility")
    data class Accessibility(
        val key: MatchEventKey,
        val context: MatchEventContext,
        val primaryDisplay: Boolean = true,
        val recordCount: Int = 0,
        val action: Int = 0,
        val fullScreen: Boolean = false,
    ) : MatchInput

    @Serializable @SerialName("service_changed") data object ServiceChanged : MatchInput

    @Serializable
    @SerialName("screen")
    data class Screen(val interactive: Boolean, val forceInvalidate: Boolean = false) : MatchInput
}

@Serializable
data class MatchInputRecord(
    val sequence: Long,
    val receivedAtMillis: Long,
    val sourceTimeMillis: Long?,
    val policy: MatchTimingPolicy,
    val input: MatchInput,
)

@Serializable
data class MatchInputDecision(
    val accepted: Boolean,
    val reason: String,
    val foreground: ForegroundDecision? = null,
    val cancelWork: Boolean = false,
)

@Serializable
data class MatchInputCheckpoint(
    val sequence: Long,
    val receivedAtMillis: Long,
    val foreground: ForegroundCheckpoint,
    val lastContentAt: Long? = null,
    val lastEventSourceTime: Long? = null,
    val lastWindowSourceTime: Long? = null,
)

/** Production input decisions; snapshots describe state but cannot restore execution. */
class MatchInputReducer(initial: ForegroundIdentity) {
    private val foreground = ForegroundTracker(initial)
    private var lastContentAt: Long? = null
    // v2.1.19 功耗治理：最近一次「将被接受扫描」的稳态内容事件时间锚
    //（见 acceptEvent 内 settledContentFloorMillis 闸注释）。v2.1.45
    // 起同时作为地板补偿扫描的到期锚（settledContentFloorExpiry）。
    private var lastSettledContentScanAt: Long? = null
    private var lastEventSourceTime: Long? = null
    private var lastWindowSourceTime: Long? = null

    fun checkpoint(sequence: Long, receivedAtMillis: Long) =
        MatchInputCheckpoint(
            sequence,
            receivedAtMillis,
            foreground.checkpoint(),
            lastContentAt,
            lastEventSourceTime,
            lastWindowSourceTime,
        )

    fun foregroundSnapshot() = foreground.snapshot()

    /**
     * v2.1.45：稳态地板补偿扫描到期时刻（流时钟域）。
     *
     * 被地板吞掉（ContentFloorDeferred）的事件若无后续触发源，稳态页将
     * 永不检出（突发尾部渲入 + 页面静止：尾部渲染事件的补偿是唯一出路）。
     * 宿主（AndroidMatchHost.scheduleFloorCompensation）按本值 arm 延时
     * 扫描；到期时锚点已后移（新接受事件已触发自己的查询）则跳过。
     * 返回 null = 无锚（尚无稳态接受事件/服务重建重置）。
     */
    fun settledContentFloorExpiry(policy: MatchTimingPolicy): Long? =
        lastSettledContentScanAt?.let { anchor -> anchor + policy.settledContentFloorMillis }

    fun accept(
        input: MatchInput,
        policy: MatchTimingPolicy,
        receivedAtMillis: Long,
        sourceTimeMillis: Long?,
    ): MatchInputDecision {
        return when (input) {
            is MatchInput.SystemSurface -> {
                val decision = foreground.observeSurface(input.covered, receivedAtMillis)
                MatchInputDecision(
                    true,
                    decision.reason.wireValue,
                    decision,
                    cancelWork =
                        decision.reason == ForegroundDecisionReason.SystemSurfaceEntered ||
                            (decision.reason == ForegroundDecisionReason.SystemSurfaceExited &&
                                decision.pending != null),
                )
            }
            is MatchInput.Foreground -> {
                val previousPending = foreground.snapshot().pending
                val decision =
                    foreground.observe(
                        input.source,
                        input.identity,
                        policy,
                        receivedAtMillis,
                        input.activeRootLauncherAppId,
                    )
                MatchInputDecision(
                    true,
                    decision.reason.wireValue,
                    decision,
                    cancelWork =
                        decision.changed ||
                            decision.appReentered ||
                            (decision.pending != null && previousPending != decision.pending),
                )
            }
            MatchInput.ServiceChanged -> {
                lastContentAt = null
                lastSettledContentScanAt = null
                lastEventSourceTime = null
                lastWindowSourceTime = null
                MatchInputDecision(true, "service_changed", cancelWork = true)
            }
            is MatchInput.Screen ->
                MatchInputDecision(
                    true,
                    if (input.interactive) "screen_on" else "screen_off",
                    cancelWork = !input.interactive || input.forceInvalidate,
                )
            is MatchInput.Accessibility -> {
                val context = input.context
                val reason =
                    acceptEvent(
                        input.key,
                        context.interactive,
                        context.ownAppId,
                        context.ownVisible,
                        context.imeAppId,
                        context.confirmedAppId,
                        context.pageAgeMillis,
                        context.actionAgeMillis,
                        input.primaryDisplay,
                        input.recordCount,
                        input.action,
                        input.fullScreen,
                        policy,
                        receivedAtMillis,
                        sourceTimeMillis,
                    )
                MatchInputDecision(reason == MatchEventDecision.EventAccepted, reason.wireValue)
            }
        }
    }

    fun acceptEvent(
        key: MatchEventKey,
        interactive: Boolean,
        ownAppId: String,
        ownVisible: Boolean,
        imeAppId: String,
        confirmedAppId: String,
        pageAgeMillis: Long,
        actionAgeMillis: Long,
        primaryDisplay: Boolean,
        recordCount: Int,
        action: Int,
        fullScreen: Boolean,
        policy: MatchTimingPolicy,
        receivedAtMillis: Long,
        sourceTimeMillis: Long?,
    ): MatchEventDecision {
        if (!primaryDisplay) return MatchEventDecision.SecondaryDisplay
        if (key.kind == MatchEventKind.Content && !interactive)
            return MatchEventDecision.ScreenOffContent
        if (
            key.appId == imeAppId &&
                confirmedAppId != imeAppId &&
                recordCount == 0 &&
                action == 0 &&
                !fullScreen
        )
            return MatchEventDecision.InputMethodEvent
        // v8.2.1 自身事件全量闸：此前仅拦 Content/不可见 WindowState——可见状态下
        // 自家 WindowState 事件放行，开屏广告-全局规则会扫描卫士自身 UI 并误点
        // 含「跳过」文案的节点（反馈页类型 chips 等；12h 日志 15 次实锤
        // 「点击后广告疑似仍在（com.zai.adshield）」）。卫士自身界面永远不该
        // 被自己跳过——ownAppId 事件一律短路，任何规则（含全局组）零参与。
        if (key.appId == ownAppId) {
            return MatchEventDecision.OwnAppEvent
        }
        if (key.kind == MatchEventKind.Content) {
            val settled =
                pageAgeMillis > policy.pageSettleMillis &&
                    actionAgeMillis > policy.followUpWindowMillis
            // v2.1.19 功耗治理（用户指令「功耗压一压」）：稳态页内容扫描频率
            // 地板——信息流滚动期间内容事件经 100ms 合并仍可达 10 扫描/s
            //（5h 日志 #2250/#2249 实锤 46%~57% 扫描比），稳态期（页面静置
            // >5s 且 3s 内无动作）规则持续不命中的扫描全程空转。地板窗内
            // 的内容事件并入下一次扫描（延迟 ≤ 地板窗检出）；新窗口
            //（WindowState 事件）与未稳态页/动作后验证窗不设地板——
            // 开屏跳过速度零影响。锚只在本事件将被接受时刷新（被并入的
            // 事件不延长地板窗，滚动洪流按固定节拍放行）。
            //【v2.1.45】被吞事件改返 ContentFloorDeferred（不再混用
            // ContentMerged）：宿主据此 arm 到期补偿扫描（根治稳态页
            // 「永不检出」，见 settledContentFloorExpiry）。
            if (settled &&
                lastSettledContentScanAt?.let {
                    receivedAtMillis - it < policy.settledContentFloorMillis
                } == true
            )
                return MatchEventDecision.ContentFloorDeferred
            //【v2.1.45 回滚 GKD 上游语义】突发合并仅对稳态页生效（与
            // 上游 v1.13.2 MatchInputs.acceptEvent 同式：100ms 合并门与
            // settled 判定同闸）。v2.1.38 曾扩到「页龄>1.5s 即合并」
            //（bursty = settled || pageAge>splashFastWindow）——方向与
            // 上游相反：未稳态页的密集突发（滑动/动画刷新）被静默吞掉
            // ≤100ms，且把开屏后 1.5~5s 页的检出节拍压到合并窗；对照
            // 实测（S3a）证实尾部渲入 + 页面静止在稳态判定失败时永不
            // 检出。回滚后未稳态页逐条接受（与 GKD 上游一致），能耗由
            // 稳态地板（800ms）+ 补偿扫描单独兜底。
            val bursty = settled
            if (
                lastContentAt?.let {
                    receivedAtMillis - it < policy.contentMergeMillis
                } == true && bursty
            )
                return MatchEventDecision.ContentMerged
            lastContentAt = receivedAtMillis
            if (settled) lastSettledContentScanAt = receivedAtMillis
        }
        // Only accessibility source timestamps share this clock domain.
        val sourceTime = sourceTimeMillis
        if (sourceTime != null) {
            // Window-state delivery can lag behind newer content events. Only a newer
            // window-state event supersedes its Activity/window association.
            val previousSourceTime =
                if (key.kind == MatchEventKind.WindowState) lastWindowSourceTime
                else lastEventSourceTime
            if (sourceTime < 0 || previousSourceTime?.let { sourceTime < it } == true)
                return MatchEventDecision.StaleAccessibilityEvent
            if (key.kind == MatchEventKind.WindowState) lastWindowSourceTime = sourceTime
            lastEventSourceTime = maxOf(lastEventSourceTime ?: sourceTime, sourceTime)
        }
        return MatchEventDecision.EventAccepted
    }
}

/** Serializes reception. The optional checkpoint is constructed only during diagnostics. */
class MatchInputStream(
    initial: ForegroundIdentity,
    private val nowMillis: () -> Long = ::monotonicTimeMillis,
    private val capture: () -> Boolean = { false },
    private val record: (MatchInputCheckpoint, MatchInputRecord, MatchInputDecision) -> Unit =
        { _, _, _ ->
        },
) {
    private val reducer = MatchInputReducer(initial)
    private var sequence = 0L
    private var receivedAt = 0L
    private val origin = nowMillis()

    // v2.1.45：最近一次 acceptAccessibility 的决策原因（同一线性化锁内
    // 写入；宿主在 !accepted 分支读取，用于分流地板补偿 arm）。
    private var lastAccessibilityReason: MatchEventDecision? = null

    /** 最近一次 acceptAccessibility 的决策原因；null = 尚未调用过。 */
    fun lastAccessibilityEventReason(): MatchEventDecision? = lastAccessibilityReason

    /**
     * v2.1.45：稳态地板补偿扫描到期时刻（宿主单调钟域）。
     *
     * 流时钟域锚 + origin → 宿主域（生产 nowMillis=monotonicTimeMillis，
     * origin 即建流时刻的 monotonic 值）；返回 null = 无锚。
     * AndroidMatchHost.scheduleFloorCompensation 按本值延时补扫。
     */
    fun settledContentFloorExpiryMillis(policy: MatchTimingPolicy): Long? =
        reducer.settledContentFloorExpiry(policy)?.plus(origin)

    @Synchronized
    fun accept(
        input: MatchInput,
        policy: MatchTimingPolicy,
        sourceTimeMillis: Long? = null,
    ): MatchInputDecision {
        val before = if (capture()) reducer.checkpoint(sequence, receivedAt) else null
        val now = nowMillis() - origin
        val decision = reducer.accept(input, policy, now, sourceTimeMillis)
        sequence++
        receivedAt = now
        if (before != null)
            record(
                before,
                MatchInputRecord(sequence, now, sourceTimeMillis, policy, input),
                decision,
            )
        return decision
    }

    /** High-frequency platform events need their diagnostic wrappers only while capturing. */
    @Synchronized
    fun acceptAccessibility(
        key: MatchEventKey,
        interactive: Boolean,
        ownAppId: String,
        ownVisible: Boolean,
        imeAppId: String,
        confirmedAppId: String,
        pageAgeMillis: Long,
        actionAgeMillis: Long,
        primaryDisplay: Boolean,
        recordCount: Int,
        action: Int,
        fullScreen: Boolean,
        policy: MatchTimingPolicy,
        sourceTimeMillis: Long?,
    ): Boolean {
        val before = if (capture()) reducer.checkpoint(sequence, receivedAt) else null
        val now = nowMillis() - origin
        val reason =
            reducer.acceptEvent(
                key,
                interactive,
                ownAppId,
                ownVisible,
                imeAppId,
                confirmedAppId,
                pageAgeMillis,
                actionAgeMillis,
                primaryDisplay,
                recordCount,
                action,
                fullScreen,
                policy,
                now,
                sourceTimeMillis,
            )
        val accepted = reason == MatchEventDecision.EventAccepted
        lastAccessibilityReason = reason
        sequence++
        receivedAt = now
        if (before != null) {
            val input =
                MatchInput.Accessibility(
                    key,
                    MatchEventContext(
                        interactive,
                        ownAppId,
                        ownVisible,
                        imeAppId,
                        confirmedAppId,
                        pageAgeMillis,
                        actionAgeMillis,
                    ),
                    primaryDisplay,
                    recordCount,
                    action,
                    fullScreen,
                )
            record(
                before,
                MatchInputRecord(sequence, now, sourceTimeMillis, policy, input),
                MatchInputDecision(accepted, reason.wireValue),
            )
        }
        return accepted
    }

    @Synchronized fun foregroundSnapshot() = reducer.foregroundSnapshot()
}
