package li.gkd.app.matching.input

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import li.gkd.app.matching.diagnostics.MatchDiagnostics

class MatchInputsTest {
    @Test
    fun repeatedTaskObservationsKeepPendingDeadlineAndConfirmedPage() {
        val app = ForegroundIdentity("app", "Main")
        val reducer = MatchInputReducer(ForegroundIdentity("launcher", "Home"))
        val policy = MatchTimingPolicy()
        fun task(time: Long) =
            reducer.accept(
                MatchInput.Foreground(ForegroundSource.TaskStack, app),
                policy,
                time,
                null,
            )
        assertTrue(task(100).cancelWork)
        assertFalse(task(110).cancelWork)
        assertFalse(task(500).cancelWork)
        assertEquals(100L, reducer.checkpoint(0, 500).foreground.pendingSince)
        val confirmed =
            reducer.accept(
                MatchInput.Foreground(ForegroundSource.Nodes, ForegroundIdentity("app")),
                policy,
                510,
                null,
            )
        assertTrue(checkNotNull(confirmed.foreground).changed)
        val repeated = task(520)
        assertFalse(repeated.cancelWork)
        assertFalse(checkNotNull(repeated.foreground).changed)
        assertEquals(null, repeated.foreground.pending)
        assertEquals(app, repeated.foreground.confirmed)
    }

    @Test
    fun returningToSearchAfterVideoAcceptsPreviouslyObservedTask() {
        val search = ForegroundIdentity("bili", "Search")
        val video = ForegroundIdentity("bili", "Video")
        val reducer = MatchInputReducer(search)
        val policy = MatchTimingPolicy()
        fun observe(source: ForegroundSource, value: ForegroundIdentity, time: Long) =
            reducer.accept(MatchInput.Foreground(source, value), policy, time, null)
        assertFalse(observe(ForegroundSource.TaskStack, search, 100).cancelWork)
        observe(ForegroundSource.Accessibility, video, 200)
        observe(ForegroundSource.Nodes, ForegroundIdentity("bili"), 210)
        // The remembered task still says Search, but the confirmed page is now Video.
        val returning = observe(ForegroundSource.TaskStack, search, 13000)
        assertTrue(returning.cancelWork)
        assertEquals(video, checkNotNull(returning.foreground).confirmed)
        assertEquals(search, returning.foreground.pending)
        assertFalse(observe(ForegroundSource.TaskStack, search, 13010).cancelWork)
        val confirmed = observe(ForegroundSource.Nodes, ForegroundIdentity("bili"), 13020)
        assertEquals(search, checkNotNull(confirmed.foreground).confirmed)
        assertTrue(confirmed.foreground.changed)
        assertFalse(confirmed.foreground.appReentered)
    }

    private fun MatchInputReducer.acceptRecord(record: MatchInputRecord) =
        accept(record.input, record.policy, record.receivedAtMillis, record.sourceTimeMillis)

    @Test
    fun activeRootDiscardsLateLauncherEventBeforeTimeout() {
        val launcher = ForegroundIdentity("launcher", "Home")
        val app = ForegroundIdentity("app.a", "Main")
        val policy = MatchTimingPolicy()
        val root = MatchInput.Foreground(ForegroundSource.Nodes, app, windowId = 20)
        val records =
            listOf(
                MatchInputRecord(
                    1,
                    100,
                    null,
                    policy,
                    MatchInput.Foreground(ForegroundSource.TaskStack, app),
                ),
                MatchInputRecord(2, 110, null, policy, root),
                MatchInputRecord(
                    3,
                    200,
                    200,
                    policy,
                    MatchInput.Foreground(ForegroundSource.Accessibility, launcher, windowId = 12),
                ),
                MatchInputRecord(4, 201, null, policy, root),
                MatchInputRecord(
                    5,
                    202,
                    null,
                    policy,
                    root.copy(activeRootLauncherAppId = launcher.appId),
                ),
            )
        val replay = Json.decodeFromString<List<MatchInputRecord>>(Json.encodeToString(records))
        assertEquals(records, replay)
        val reducer = MatchInputReducer(launcher)
        val decisions = replay.map { reducer.acceptRecord(it) }
        assertEquals(app, decisions[1].foreground?.confirmed)
        assertEquals(launcher, decisions[2].foreground?.pending)
        assertTrue(decisions[2].cancelWork)
        // A legacy observation has no active-root evidence and must leave the candidate pending.
        assertEquals(launcher, decisions[3].foreground?.pending)
        val recovered = decisions.last()
        assertEquals("stale_observation_discarded", recovered.reason)
        assertEquals(app, checkNotNull(recovered.foreground).confirmed)
        assertEquals(null, recovered.foreground.pending)
        assertFalse(recovered.foreground.appReentered)
        assertFalse(recovered.cancelWork)
    }

    @Test
    fun returningToLauncherWaitsForItsRootWhenTaskAlsoChanges() {
        val launcher = ForegroundIdentity("launcher", "Home")
        val app = ForegroundIdentity("app.a", "Main")
        val policy = MatchTimingPolicy()
        val reducer = MatchInputReducer(app)
        fun observe(source: ForegroundSource, identity: ForegroundIdentity, time: Long) =
            reducer.accept(MatchInput.Foreground(source, identity), policy, time, null)

        observe(ForegroundSource.TaskStack, app, 100)
        observe(ForegroundSource.Accessibility, launcher, 200)
        observe(ForegroundSource.TaskStack, launcher, 201)
        val oldRoot =
            reducer.accept(
                MatchInput.Foreground(ForegroundSource.Nodes, app, 20, launcher.appId),
                policy,
                202,
                null,
            )
        assertEquals(launcher, oldRoot.foreground?.pending)
        assertEquals(app, oldRoot.foreground?.confirmed)

        val launcherRoot =
            reducer.accept(
                MatchInput.Foreground(ForegroundSource.Nodes, launcher, 12, launcher.appId),
                policy,
                203,
                null,
            )
        assertEquals(launcher, checkNotNull(launcherRoot.foreground).confirmed)
        assertEquals(null, launcherRoot.foreground.pending)
        assertTrue(launcherRoot.cancelWork)
    }

    @Test
    fun taskMatchingConfirmedActivityStillReplacesConflictingPendingActivity() {
        val search = ForegroundIdentity("bili", "Search")
        val reducer = MatchInputReducer(search)
        val policy = MatchTimingPolicy()
        reducer.accept(
            MatchInput.Foreground(ForegroundSource.TaskStack, ForegroundIdentity("bili", "Video")),
            policy,
            100,
            null,
        )
        val returning =
            reducer.accept(
                MatchInput.Foreground(ForegroundSource.TaskStack, search),
                policy,
                200,
                null,
            )
        assertTrue(returning.cancelWork)
        assertEquals(search, checkNotNull(returning.foreground).pending)
        assertEquals(200L, reducer.checkpoint(0, 200).foreground.pendingSince)
        val confirmed =
            reducer.accept(
                MatchInput.Foreground(ForegroundSource.Nodes, ForegroundIdentity("bili")),
                policy,
                210,
                null,
            )
        assertEquals(null, checkNotNull(confirmed.foreground).pending)
        assertFalse(confirmed.foreground.changed)
        assertFalse(confirmed.foreground.appReentered)
    }

    @Test
    fun returningToTheSameActivityInvalidatesOldReadsBeforeNodeConfirmation() {
        for (source in listOf(ForegroundSource.Accessibility, ForegroundSource.TaskStack)) {
            val app = ForegroundIdentity("video", "Splash")
            val reducer = MatchInputReducer(app)
            val policy = MatchTimingPolicy()
            fun observe(sequence: Long, from: ForegroundSource, identity: ForegroundIdentity) =
                reducer.acceptRecord(
                    MatchInputRecord(
                        sequence,
                        sequence * 100,
                        null,
                        policy,
                        MatchInput.Foreground(from, identity),
                    ),
                )
            assertTrue(observe(1, source, ForegroundIdentity("launcher", "Home")).cancelWork)
            assertTrue(observe(2, source, app).cancelWork)
            assertFalse(observe(3, source, app).cancelWork)
            val confirmed = observe(4, ForegroundSource.Nodes, ForegroundIdentity("video"))
            assertTrue(confirmed.cancelWork)
            assertTrue(checkNotNull(confirmed.foreground).appReentered)
        }
    }

    @Test
    fun sameAppActivityTransitionAndLateTaskTimeout() {
        val initial = ForegroundIdentity("app.a", "First")
        val reducer = MatchInputReducer(initial)
        val policy = MatchTimingPolicy(foregroundRetryMillis = 10, foregroundWaitMillis = 100)
        fun record(
            sequence: Long,
            time: Long,
            source: ForegroundSource,
            app: String,
            activity: String? = null,
        ) =
            MatchInputRecord(
                sequence,
                time,
                null,
                policy,
                MatchInput.Foreground(source, ForegroundIdentity(app, activity)),
            )
        val records =
            listOf(
                record(1, 10, ForegroundSource.Accessibility, "app.a", "Second"),
                record(2, 20, ForegroundSource.Nodes, "app.a"),
                record(3, 30, ForegroundSource.TaskStack, "old.app", "Old"),
                record(4, 140, ForegroundSource.Nodes, "app.a"),
            )
        val results = records.map { reducer.acceptRecord(it) }
        assertEquals(ForegroundIdentity("app.a", "Second"), results[1].foreground?.confirmed)
        assertEquals("stale_observation_discarded", results.last().reason)
        assertEquals(ForegroundIdentity("app.a", "Second"), results.last().foreground?.confirmed)
    }

    @Test
    fun diagnosticsCaptureCheckpointOnlyWhenEnabledAndMarkTruncation() {
        var clock = 0L
        val diagnostics = MatchDiagnostics()
        val stream =
            MatchInputStream(
                ForegroundIdentity("app.a"),
                { clock++ },
                { diagnostics.enabled },
                diagnostics::recordInput,
            )
        stream.accept(MatchInput.ServiceChanged, MatchTimingPolicy())
        assertEquals(null, diagnostics.state.value)
        val session = diagnostics.start(MatchTimingPolicy(), capacity = 10)
        repeat(12) { stream.accept(MatchInput.Screen(true), MatchTimingPolicy()) }
        val (state, events) = diagnostics.export(session.id)
        assertEquals(1L, state.inputCheckpoint?.sequence)
        assertEquals(2L, state.dropped)
        assertEquals(10, events.size)
        diagnostics.stop(session.id)
        stream.accept(MatchInput.Screen(false), MatchTimingPolicy())
        assertEquals(events, diagnostics.export(session.id).events)
    }

    private val context = MatchEventContext(true, "self", true, "ime", "app.a", 10000, 10000)

    @Test
    fun delayedWindowStateSurvivesNewerContentButNotNewerWindowState() {
        val reducer = MatchInputReducer(ForegroundIdentity("app.a"))
        val policy = MatchTimingPolicy()
        val window =
            event().copy(key = MatchEventKey(MatchEventKind.WindowState, "app.a", "Search"))
        assertTrue(reducer.accept(event(), policy, 100, 300).accepted)
        assertTrue(reducer.accept(window, policy, 200, 200).accepted)
        assertEquals(300L, reducer.checkpoint(0, 200).lastEventSourceTime)
        assertEquals(200L, reducer.checkpoint(0, 200).lastWindowSourceTime)
        assertFalse(reducer.accept(window, policy, 300, 190).accepted)
        assertFalse(reducer.accept(event(), policy, 400, 290).accepted)
        assertTrue(reducer.accept(window, policy, 500, 400).accepted)
        reducer.accept(MatchInput.ServiceChanged, policy, 600, null)
        assertTrue(reducer.accept(window, policy, 700, 10).accepted)
    }

    @Test
    fun platformEventPathPreservesDecisionsAndCaptureAcrossDiagnosticToggles() {
        var now = 1000L
        var capturing = false
        val expected =
            mutableListOf<Triple<MatchInputCheckpoint, MatchInputRecord, MatchInputDecision>>()
        val actual =
            mutableListOf<Triple<MatchInputCheckpoint, MatchInputRecord, MatchInputDecision>>()
        val reference =
            MatchInputStream(
                ForegroundIdentity("app.a"),
                { now },
                { true },
                { before, input, decision ->
                    expected += Triple(before, input, decision)
                },
            )
        val platform =
            MatchInputStream(
                ForegroundIdentity("app.a"),
                { now },
                { capturing },
                { before, input, decision ->
                    assertTrue(capturing, "Disabled diagnostics must not emit records")
                    actual += Triple(before, input, decision)
                },
            )
        val inputs =
            listOf(
                event("self") to 1L,
                event("ime") to 2L,
                event().copy(primaryDisplay = false) to 3L,
                event(context = context.copy(interactive = false)) to 4L,
                event() to 100L,
                event() to 110L,
                event().copy(key = MatchEventKey(MatchEventKind.WindowState, "app.a", "Window")) to
                    90L,
                event().copy(key = MatchEventKey(MatchEventKind.WindowState, "app.a", "Window")) to
                    120L,
                MatchInput.ServiceChanged to null,
                event() to 1L,
                MatchInput.Foreground(
                    ForegroundSource.TaskStack,
                    ForegroundIdentity("app.b", "B"),
                ) to null,
                MatchInput.Screen(false) to null,
            )
        val policy = MatchTimingPolicy()
        inputs.forEachIndexed { index, (input, sourceTime) ->
            now += 10
            capturing = index in 4..6 || index >= 9
            val decision = reference.accept(input, policy, sourceTime)
            if (input is MatchInput.Accessibility) {
                val c = input.context
                assertEquals(
                    decision.accepted,
                    platform.acceptAccessibility(
                        input.key,
                        c.interactive,
                        c.ownAppId,
                        c.ownVisible,
                        c.imeAppId,
                        c.confirmedAppId,
                        c.pageAgeMillis,
                        c.actionAgeMillis,
                        input.primaryDisplay,
                        input.recordCount,
                        input.action,
                        input.fullScreen,
                        policy,
                        sourceTime,
                    ),
                )
            } else assertEquals(decision, platform.accept(input, policy, sourceTime))
            assertEquals(reference.foregroundSnapshot(), platform.foregroundSnapshot())
            if (capturing) assertEquals(expected.last(), actual.last())
        }
        assertEquals(
            listOf(
                "own_app_event",
                "input_method_event",
                "secondary_display",
                "screen_off_content",
                "event_accepted",
                "content_floor_deferred",
                "event_accepted",
                "event_accepted",
                "service_changed",
                "event_accepted",
                "awaiting_nodes",
                "screen_off",
            ),
            expected.map { it.third.reason },
        )
        assertEquals(listOf(5L, 6L, 7L, 10L, 11L, 12L), actual.map { it.second.sequence })
        val records = actual.map { it.second }
        assertEquals(
            records,
            Json.decodeFromString<List<MatchInputRecord>>(Json.encodeToString(records)),
        )
    }

    private fun event(app: String = "app.a", context: MatchEventContext = this.context) =
        MatchInput.Accessibility(MatchEventKey(MatchEventKind.Content, app, "Window"), context)

    // ══ v2.1.19 功耗治理：稳态页内容扫描频率地板（settledContentFloorMillis）══
    // 5h 日志实证（#2250 OPPO 34454 事件/16000 扫描 · #2249 一加 57% 扫描比）：
    // 信息流滚动的内容事件稳态期经 100ms 合并仍可达 10 扫描/s。地板语义：
    // · 稳态页（pageAge>pageSettle 且 actionAge>followUpWindow）内容事件在
    //   地板窗内延迟并返 ContentFloorDeferred（v2.1.45 前混用 content_merged）——
    //   宿主据此 arm 到期补偿扫描，稳态检出上限钉在地板值；
    // · 未稳态页（开屏/新窗口）/动作后验证窗/窗口状态事件永不设地板——
    //   跳过速度红线不动；
    // · 被延迟的事件不刷新锚（滚动洪流按固定节拍放行，不连锁延期）。
    // v2.1.38 功耗三阶曾抬到 1600ms；【v2.1.45 回滚 800ms】（v2.1.34 发布值，
    // 零召回）——#2889 延迟画像 p95=2028ms 实锤秒级检出感。
    @Test
    fun settledContentFloorThrottlesScrollingBurstsButNotFreshPagesOrPostAction() {
        val reducer = MatchInputReducer(ForegroundIdentity("app.a"))
        val policy = MatchTimingPolicy()
        val fresh = context.copy(pageAgeMillis = 1000)
        val postAction = context.copy(actionAgeMillis = 1000)
        // 稳态滚动洪流：首个事件接受（锚定，无锚→有锚），800ms 地板窗内的
        // 后续事件全部延迟并返 content_floor_deferred（v2.1.45 与 100ms 合并
        // 分流）；补偿到期时刻恒 = 锚 + 地板，延迟事件不刷新锚
        assertEquals(null, reducer.settledContentFloorExpiry(policy))
        assertTrue(reducer.accept(event(), policy, 1000, 1000).accepted)
        assertEquals(1800L, reducer.settledContentFloorExpiry(policy))
        for (t in longArrayOf(1050, 1100, 1150, 1400, 1700)) {
            val decision = reducer.accept(event(), policy, t, t)
            assertFalse(decision.accepted, "t=$t")
            assertEquals("content_floor_deferred", decision.reason, "t=$t")
            assertEquals(1800L, reducer.settledContentFloorExpiry(policy), "t=$t")
        }
        // 地板窗过期（≥800ms）→ 重新接受并刷新锚（到期时刻随之前移）
        assertTrue(reducer.accept(event(), policy, 1850, 1850).accepted)
        assertEquals(2650L, reducer.settledContentFloorExpiry(policy))
        assertEquals(
            "content_floor_deferred",
            reducer.accept(event(), policy, 2200, 2200).reason,
        )
        assertTrue(reducer.accept(event(), policy, 2700, 2700).accepted)
        assertEquals(
            "content_floor_deferred",
            reducer.accept(event(), policy, 2750, 2750).reason,
        )
        // 未稳态页（pageAge<5s，开屏/新窗口场景）不设地板；v2.1.45 回滚
        // GKD 上游语义后未稳态突发也不合并（bursty=settled）——20ms 间隔
        // 洪流逐条接受（开屏速度红线）
        assertTrue(reducer.accept(event(context = fresh), policy, 2730, 2730).accepted)
        assertTrue(reducer.accept(event(context = fresh), policy, 2750, 2750).accepted)
        // 动作后验证窗（actionAge<3s，页面已确立>5s）不设地板不合并——
        // 20ms 间隔照常逐条接受
        assertTrue(reducer.accept(event(context = postAction), policy, 2950, 2950).accepted)
        assertTrue(reducer.accept(event(context = postAction), policy, 2970, 2970).accepted)
        // 窗口状态事件永不设地板不合并
        val window = event().copy(key = MatchEventKey(MatchEventKind.WindowState, "app.a", "W"))
        assertTrue(reducer.accept(window, policy, 3200, 3200).accepted)
        assertTrue(reducer.accept(window, policy, 3210, 3210).accepted)
        // 服务重建重置锚（补偿到期时刻归 null——宿主跳过补扫）
        reducer.accept(MatchInput.ServiceChanged, policy, 3250, null)
        assertEquals(null, reducer.settledContentFloorExpiry(policy))
    }

    @Test
    fun settledContentFloorZeroRestoresLegacyBehavior() {
        val reducer = MatchInputReducer(ForegroundIdentity("app.a"))
        val policy = MatchTimingPolicy(settledContentFloorMillis = 0)
        assertTrue(reducer.accept(event(), policy, 1000, 1000).accepted)
        // 旧行为：仅 100ms 合并窗生效（稳态页，bursty=settled）
        assertFalse(reducer.accept(event(), policy, 1050, 1050).accepted)
        assertEquals("content_merged", reducer.accept(event(), policy, 1060, 1060).reason)
        assertTrue(reducer.accept(event(), policy, 1150, 1150).accepted)
    }

    // ══ v2.1.45：补偿扫描到期时刻与平台桥 ══
    // settledContentFloorExpiryMillis（宿主单调钟域 = 流域锚 + origin）与
    // lastAccessibilityEventReason（ContentFloorDeferred/ContentMerged 分流
    // 依据）——AndroidMatchHost.scheduleFloorCompensation 的全部输入面。
    @Test
    fun settledContentFloorExpiryFeedsCompensationDeadlineInHostClockDomain() {
        var now = 100_000L
        val stream =
            MatchInputStream(
                ForegroundIdentity("app.a"),
                { now },
            )
        val policy = MatchTimingPolicy()
        // 尚无稳态接受事件：无锚，宿主不 arm
        assertEquals(null, stream.settledContentFloorExpiryMillis(policy))
        assertEquals(null, stream.lastAccessibilityEventReason())
        // 稳态首事件接受（流域锚 = now-origin = 0）→ 到期 = origin + 0 + 800
        stream.acceptAccessibility(
            MatchEventKey(MatchEventKind.Content, "app.a", "Window"),
            true,
            "self",
            true,
            "ime",
            "app.a",
            10_000,
            10_000,
            true,
            0,
            0,
            false,
            policy,
            500,
        )
        assertEquals(MatchEventDecision.EventAccepted, stream.lastAccessibilityEventReason())
        assertEquals(100_800L, stream.settledContentFloorExpiryMillis(policy))
        // 地板窗内第二事件 → ContentFloorDeferred（宿主 arm 补偿的信号）
        now += 50
        val deferred =
            stream.acceptAccessibility(
                MatchEventKey(MatchEventKind.Content, "app.a", "Window"),
                true,
                "self",
                true,
                "ime",
                "app.a",
                10_000,
                10_000,
                true,
                0,
                0,
                false,
                policy,
                510,
            )
        assertFalse(deferred)
        assertEquals(MatchEventDecision.ContentFloorDeferred, stream.lastAccessibilityEventReason())
        assertEquals(100_800L, stream.settledContentFloorExpiryMillis(policy))
        // 窗外重接受 → 锚前移，到期随之前移
        now += 800
        stream.acceptAccessibility(
            MatchEventKey(MatchEventKind.Content, "app.a", "Window"),
            true,
            "self",
            true,
            "ime",
            "app.a",
            10_000,
            10_000,
            true,
            0,
            0,
            false,
            policy,
            1310,
        )
        assertEquals(MatchEventDecision.EventAccepted, stream.lastAccessibilityEventReason())
        assertEquals(101_650L, stream.settledContentFloorExpiryMillis(policy))
        // 服务重建 → 锚归 null（宿主跳过补扫）
        stream.accept(MatchInput.ServiceChanged, policy)
        assertEquals(null, stream.settledContentFloorExpiryMillis(policy))
    }

    // ══ v2.1.45 回滚 GKD 上游合并语义：突发合并仅对稳态页生效 ══
    // v2.1.38 曾扩到「页龄>1.5s 即合并」（bursty = settled || pageAge>
    // splashFastWindow）——与 GKD v1.13.2 方向相反：上游 100ms 合并门与
    // settled 判定同闸（仅稳态页）。回滚后：
    // · 未稳态页（含动作后验证窗、开屏后任意页龄）零合并——逐条接受
    //   （开屏速度红线；滑动/动画突发与 GKD 上游同拍）；
    // · 稳态页 800ms 地板（≥100ms 合并窗）主导——延迟返
    //   content_floor_deferred（补偿扫描入口）；地板=0 时 100ms 合并窗
    //   单独生效（见 settledContentFloorZeroRestoresLegacyBehavior）。
    @Test
    fun burstMergeAppliesOnlyToSettledPagesUpstreamSemantics() {
        val reducer = MatchInputReducer(ForegroundIdentity("app.a"))
        val policy = MatchTimingPolicy()
        // 开屏保护窗内（pageAge=1000 ≤ 1500，未稳态）：零合并—20ms 间隔洪流逐条接受
        val splash = context.copy(pageAgeMillis = 1000, actionAgeMillis = 1000)
        assertTrue(reducer.accept(event(context = splash), policy, 1000, 1000).accepted)
        assertTrue(reducer.accept(event(context = splash), policy, 1020, 1020).accepted)
        assertTrue(reducer.accept(event(context = splash), policy, 1040, 1040).accepted)
        // 窗外未稳态（pageAge=6000 > 1500，但 actionAge < 3s 属动作后验证窗）：
        // 【v2.1.45】不再合并（bursty=settled）——30/50ms 间隔逐条接受
        val postSplash = context.copy(pageAgeMillis = 6000, actionAgeMillis = 1000)
        assertTrue(reducer.accept(event(context = postSplash), policy, 2000, 2000).accepted)
        assertTrue(reducer.accept(event(context = postSplash), policy, 2030, 2030).accepted)
        assertTrue(reducer.accept(event(context = postSplash), policy, 2080, 2080).accepted)
        // 稳态页（默认 context：pageAge=10s actionAge=10s）：800ms 地板主导
        // （地板 ≥ 100ms 合并窗，合并门被覆盖）——窗内延迟，窗过期重接受
        assertTrue(reducer.accept(event(), policy, 3000, 3000).accepted)
        assertEquals(
            "content_floor_deferred",
            reducer.accept(event(), policy, 3030, 3030).reason,
        )
        assertTrue(reducer.accept(event(), policy, 3900, 3900).accepted)
    }

    @Test
    fun diagnosticSnapshotKeepsPreCaptureTimingAndPendingForegroundWithoutRestoringExecution() {
        var now = 1000L
        val diagnostics = MatchDiagnostics()
        val stream =
            MatchInputStream(
                ForegroundIdentity("app.a"),
                { now },
                { diagnostics.enabled },
                diagnostics::recordInput,
            )
        val policy = MatchTimingPolicy()
        now += 10
        stream.accept(event(), policy, 500)
        now += 10
        stream.accept(
            MatchInput.Foreground(ForegroundSource.TaskStack, ForegroundIdentity("app.b", "B")),
            policy,
        )
        val session = diagnostics.start(policy)
        now += 10
        stream.accept(MatchInput.Screen(true), policy)
        val before = checkNotNull(diagnostics.export(session.id).session.inputCheckpoint)
        assertEquals(2L, before.sequence)
        assertEquals(20L, before.receivedAtMillis)
        assertEquals(10L, before.lastContentAt)
        assertEquals(500L, before.lastEventSourceTime)
        assertEquals(ForegroundIdentity("app.b", "B"), before.foreground.pending)
        assertEquals(
            before,
            Json.decodeFromString<MatchInputCheckpoint>(Json.encodeToString(before)),
        )
        now += 10
        stream.accept(
            MatchInput.Foreground(ForegroundSource.Nodes, ForegroundIdentity("app.b")),
            policy,
        )
        assertEquals("app.b", stream.foregroundSnapshot().confirmed.appId)
        assertEquals(before, diagnostics.export(session.id).session.inputCheckpoint)
        assertEquals("app.a", before.foreground.confirmed.appId)
    }

    @Test
    fun diagnosticsPreserveTimingChangesAndClockDomains() {
        var now = 1000L
        val records = mutableListOf<MatchInputRecord>()
        val expected = mutableListOf<MatchInputDecision>()
        val stream =
            MatchInputStream(
                ForegroundIdentity("app.a"),
                { now },
                { true },
                { _, record, result ->
                    records += record
                    expected += result
                },
            )
        var policy = MatchTimingPolicy()
        fun send(input: MatchInput, time: Long? = null) {
            stream.accept(input, policy, time)
        }
        send(event(), 100)
        now += 20
        send(event(), 110)
        // v2.1.19：本用例验证 contentMergeMillis 策略变化的即时响应——
        // 显式关闭新引入的稳态内容地板（settledContentFloorMillis=0，
        // 地板行为由 settledContentFloor* 专项用例覆盖），保持原断言语义。
        policy = policy.copy(contentMergeMillis = 10, settledContentFloorMillis = 0)
        send(event(), 120)
        now += 20
        send(event(), 90)
        send(
            MatchInput.Foreground(ForegroundSource.TaskStack, ForegroundIdentity("app.b", "B")),
            999999,
        )
        send(MatchInput.Foreground(ForegroundSource.Nodes, ForegroundIdentity("app.b")), -50)
        send(MatchInput.Screen(false))
        send(event(context = context.copy(interactive = false)), 130)
        send(MatchInput.ServiceChanged)
        send(event(), 1)
        assertEquals(
            records,
            Json.decodeFromString<List<MatchInputRecord>>(Json.encodeToString(records)),
        )
        assertEquals(
            listOf(
                "event_accepted",
                "content_floor_deferred",
                "event_accepted",
                "stale_accessibility_event",
                "awaiting_nodes",
                "nodes_confirmed",
                "screen_off",
                "screen_off_content",
                "service_changed",
                "event_accepted",
            ),
            expected.map { it.reason },
        )
        assertTrue(expected[6].cancelWork)
        assertTrue(expected[4].cancelWork)
    }

    @Test
    fun pendingForegroundAndOverlayConfirmationSurviveFurtherInputs() {
        val reducer = MatchInputReducer(ForegroundIdentity("app.a"))
        val policy = MatchTimingPolicy()
        reducer.acceptRecord(
            MatchInputRecord(
                1,
                10,
                null,
                policy,
                MatchInput.Foreground(ForegroundSource.TaskStack, ForegroundIdentity("app.a", "A")),
            ),
        )
        reducer.acceptRecord(
            MatchInputRecord(
                2,
                20,
                null,
                policy,
                MatchInput.Foreground(ForegroundSource.Nodes, ForegroundIdentity("overlay")),
            ),
        )
        val remaining =
            listOf(
                MatchInputRecord(
                    3,
                    120,
                    null,
                    policy,
                    MatchInput.Foreground(ForegroundSource.Nodes, ForegroundIdentity("overlay")),
                ),
                MatchInputRecord(
                    4,
                    130,
                    null,
                    policy,
                    MatchInput.Foreground(
                        ForegroundSource.TaskStack,
                        ForegroundIdentity("app.a", "A"),
                    ),
                ),
            )
        val decisions = remaining.map { reducer.acceptRecord(it) }
        assertEquals("overlay", reducer.foregroundSnapshot().confirmed.appId)
        assertEquals(
            ForegroundDecisionReason.TaskBelowConfirmedSurface,
            reducer.foregroundSnapshot().reason,
        )
        assertFalse(decisions.last().cancelWork)
    }

    @Test
    fun platformFiltersAndBoundedBatchingUseTheSameCommonInputs() {
        val reducer = MatchInputReducer(ForegroundIdentity("app.a"))
        val inputs = listOf(event("self"), event("ime"), event().copy(primaryDisplay = false))
        val results = inputs.mapIndexed { i, input ->
            reducer.acceptRecord(
                MatchInputRecord(i + 1L, i.toLong(), null, MatchTimingPolicy(), input),
            )
        }
        assertEquals(
            listOf("own_app_event", "input_method_event", "secondary_display"),
            results.map { it.reason },
        )
        assertTrue(results.none { it.accepted })
        val dropped = mutableListOf<MatchInput.Accessibility>()
        val overflow = mutableListOf<Pair<MatchInput.Accessibility, Int>>()
        val queue =
            MatchEventQueue<MatchInput.Accessibility>(3, { it.key }, dropped::add) { event, capacity
                ->
                overflow += event to capacity
            }
        val a = event()
        val b = event()
        val c = event()
        val d = event("app.b")
        listOf(a, b, c, d).forEach(queue::offer)
        assertEquals(listOf(a), dropped)
        assertTrue(queue.takeBatch(a).isEmpty())
        assertEquals(listOf(b, c), queue.takeBatch(b))
        queue.clear()
        assertEquals(listOf(a, d), dropped)
        assertEquals(
            listOf(a to 3),
            overflow,
            "Cleanup is not an overflow; dropped references must be released once",
        )
        assertFalse(queue.isNotEmpty())
    }
}
