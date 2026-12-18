# Skip-Ad 模块诊断索引（references/module-diagnostics.md）

> 本文件是 `skip-ad-project` SKILL.md 的模块级诊断资料。所有路径、方法名、日志字面量、行号基于 2026-12-17 HEAD `93441311` 源码逐条核实。
> **日志系统约定**：`LogUtils`（`logging/LogUtils.kt`）TAG 默认 = 发生日志的文件名去掉 `.kt`；release 构建仅 WARN/ERROR 进 logcat，文件日志（`appStorage().log`）全量——**用户导出的文件日志通常比 logcat 完整**；引擎事件另经 `EngineEventLogWriter` 落 `engine_event_log` 表（保留最近 1200 条），随反馈上传。
> 使用方式：诊断对应模块前先读本文对应小节的"排查步骤"，照单 grep 日志关键词，再深入源码。行号是快照，以当前源码为准。

## 模块 1：AccessibilityService 生命周期与事件处理

### 1.1 改前必读（源码路径）

| 文件 | 行数 | 职责 |
|---|---|---|
| `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt` | 295 | 无障碍服务抽象基类 |
| `…/com/google/android/accessibility/selecttospeak/SelectToSpeakService.kt` | 5 | 标准无障碍服务（`: A11yService()`） |
| `…/SelectToSpeakServicePrivileged.kt` | 5 | 特权无障碍服务 |
| `…/SelectToSpeakServiceCompanion.kt` | — | 保活伴生服务（直继承系统 `AccessibilityService`，非 A11yService 子类） |
| `…/li/gkd/app/service/AutomatorServiceSwitching.kt` | 253 | 服务启用/切换/修复编排（文件级函数） |
| `…/li/gkd/app/service/CompanionServiceController.kt` | — | 伴生服务开关控制器 |
| `…/li/gkd/app/snapshot/A11ySnapshotTriggers.kt` | — | `VolumeKeySnapshotTrigger`（onKeyEvent 唯一消费者）+ 音量广播兜底 |
| `gkd-android/src/main/res/xml/a11y_info_standard.xml` / `a11y_info_privileged.xml` / `a11y_info_companion.xml` | — | 服务能力声明 |
| `gkd-android/src/main/AndroidManifest.xml` L157-198 | — | 三个无障碍 service 声明 |

**事实修正**：`service/` 目录下的 `ButtonService.kt`/`EventService.kt`/`DebugService.kt`/`ExposeService.kt` 等**不是** A11yService 子类（ButtonService/EventService 继承 `OverlayWindowService`，DebugService/ExposeService 继承 `LifecycleHookService`）——它们是独立的普通前台/调试服务。A11yService 的真实子类只有 SelectToSpeakService 系（另 UiAutomation 特权通道见 `priv/AutomationService.kt`）。

### 1.2 关键类与方法

| 方法 | 位置 | 职责 |
|---|---|---|
| `A11yService.onAccessibilityEvent(event)` | A11yService.kt:102 | 事件第一入口；`connected==true` 才转发 `matchHost.onA11yEvent` —— **事件不被消费的第一道闸** |
| `A11yService.onKeyEvent(event): Boolean` | A11yService.kt:112-115 | 物理按键入口，委托 `VolumeKeySnapshotTrigger.handleKeyEvent`；**唯一消费者是音量下键拍快照链**（非广告跳过——广告动作走节点 click/gesture） |
| `A11yService.onServiceConnected()` | A11yService.kt:232-261 | 连接编排：模式校验 → shutdownForReplacement / instanceFlow → GlobalRuleAudit → keepAlive overlay → `service_connected` 日志 |
| `A11yService.onDestroy/onUnbind/onCreate` | A11yService.kt:263-274/227-230 | 生命周期；onDestroy 时 `RuntimeRecordRepository.flush()`（失败 LogUtils.e "Runtime record flush failed"） |
| `enableA11yService(component, restartIfEnabled, automatic)` | AutomatorServiceSwitching.kt:73-108 | 写 `Settings.Secure` ENABLED + enabled_a11y_services 列表 |
| `startA11yService()` | :110-122 | `awaitA11yBinding` 2s 超时 → 失败 Toast + `showAccessRestrictedSettingsDialog()` |
| `fixA11yService()` / `fixRestartAutomatorService()` / `switchA11yServiceForPrivilegeChange()` | :146-159/167-178/180-191 | 三个自愈修复函数 |
| `A11ySettingsWriteFailure` | :57-61 | 写安全设置失败异常（`errorCode = "a11y_settings_write_failed"`） |
| `WebUiBridge.a11yEnabledInSettings()` | WebUiBridge.kt:375 → BridgeBoolCache.kt:119-124 | H5 无障碍开关显示数据源（TTL 2s；cold=`A11yService.isRunning`；read=解析 Secure 设置精确比对组件） |
| `VolumeKeySnapshotTrigger.handleKeyEvent(event)` | A11ySnapshotTriggers.kt:158-174 | ACTION_DOWN(repeatCount==0)/ACTION_UP → true 消费；其余 false 放行；五项放行闸（开关关/锁屏/通话/本应用前台→放行） |

### 1.3 调用关系

```
系统绑定 SelectToSpeakService(Privileged)
 ├─ onCreate → 3s 超时计时（到时未连接 → Toast a11y_start_timeout）
 ├─ onServiceConnected → 校验 useA11y/preferredComponent（不符 → shutdownForReplacement → disableSelf）
 │    └─ AndroidAutomationSessions.onA11yConnected → MatchingRuntime.coordinator.attach
 │         → EngineEventLogWriter.log("service_connected") → gkd-db 落库
 ├─ onAccessibilityEvent → [connected?] → AndroidMatchHost.onA11yEvent（模块2）
 ├─ onKeyEvent → VolumeKeySnapshotTrigger.handleKeyEvent → 快照拍摄/放行
 └─ onDestroy → dispatchDestroyed → "service_disconnected" + RuntimeRecordRepository.flush
启动链：H5 开关 → switchAutomatorService → startA11yService → enableA11yService
  → putSecureA11yServices → awaitA11yBinding(2s) → 失败 → a11y_enable_failed Toast
```

### 1.4 日志关键词（真实字面量）

| 字面量 | 位置 | 级别/通道 |
|---|---|---|
| `"onA11yConnected -> ${类名}"` | A11yService.kt:234 | LogUtils.i |
| `"🔌 无障碍服务已连接（${simpleName}）· 引擎开始监听"`（kind=service_connected） | A11yService.kt:256-260 | engine_event_log |
| `"⚠️ 无障碍服务已断开（切换自动化模式）"` / `"⚠️ 无障碍服务已断开（系统回收/手动关闭）"`（kind=service_disconnected） | A11yService.kt:165-169 | engine_event_log |
| `"Runtime record flush failed"` | A11yService.kt:209 | LogUtils.e |
| `"快照触发成功（$source）"` / `"快照触发失败（$source）"` | A11ySnapshotTriggers.kt:183/200 | i / e |
| `"$source keep-alive overlay failed: …"` | KeepAliveOverlayCoordinator.kt:104-107 | w |
| `"Companion disable requested: reason=$stopReason…"` | CompanionServiceController.kt:80,95 | i |
| Toast 文案（strings.xml 值域键）：`a11y_start_timeout`（无障碍启动超时请尝试关闭重启）、`a11y_enable_failed`（开启无障碍失败）、`a11y_keep_alive_failed`（添加无障碍保活失败） | `gkd-app/src/commonMain/composeResources/values-zh/strings.xml`:24-42（注意：在 composeResources，不在 gkd-android/src/main/res/） | 用户可见 |

### 1.5 常见故障 → 源码位置

| 故障表现 | 源码位置 |
|---|---|
| 服务连不上（系统拒绝绑定） | `awaitA11yBinding` 2s 超时（AutomatorServiceSwitching.kt:37,43-48,118-121） |
| 创建 3s 后未连接（组件注册但无回调） | A11yService.kt:153-159 |
| 写安全设置被拒（无 WRITE_SECURE_SETTINGS/ROM 限制） | A11ySettingsWriteFailure（AutomatorServiceSwitching.kt:57-71） |
| 连接后立即被换（模式/组件不符） | A11yService.kt:236-243 |
| 服务被系统回收/用户手关 | A11yService.kt:161-188（"系统回收/手动关闭"分支 + updateEnableAutomator(false)） |
| 事件不被消费 | A11yService.kt:102-104（connected=false 静默）；AndroidMatchHost.kt:262-268（`service_not_effective`/`event_not_useful`） |
| 音量下键拍屏失效（按键过滤被 ROM 撤） | a11y_info_standard.xml:14（`canRequestFilterKeyEvents="true"` 静态声明，**无 setServiceInfo 运行时覆写**）；Android 14+ 广播兜底 A11ySnapshotTriggers.kt:327-360 |
| H5 开关显示与系统不一致 | BridgeBoolCache TTL 2s 陈旧窗口（WebUiBridge.kt:119-124） |

### 1.6 排查步骤

1. 用户现象 → 先问卫士版本页"无障碍开关"显示状态与系统设置实际状态（不一致 = BridgeBoolCache 链问题）。
2. grep 日志（用户导出）：`service_connected` / `service_disconnected` —— 建立服务连接时间线；有 `disconnected` 无后续 `connected` = 服务被杀未复活。
3. grep：`a11y_start_timeout` / `a11y_enable_failed` / `a11y_settings_write_failed` —— 启动失败三信号。
4. 区分"服务在跑但不匹配"与"服务没跑"：`service_connected` 在场但用户说"没跳过" → 转模块2/4（引擎或规则面）；`service_connected` 缺席 → 本模块 + ROM 省电策略。
5. OEM 面：省电策略杀服务是常态（KeepAlive/伴生服务在场的证据：`Companion connected`、`keep-alive overlay attached`）。
6. 涉及按键拍屏：确认 a11y_info XML 标志未被重构删除（CLAUDE.md §5.6 同类教训：权限/标志被瘦身删除，用户侧无报错存活以月计）。

### 1.7 测试入口

- `gkd-app/src/jvmTest/kotlin/li/gkd/app/DesktopServiceSimulationTest.kt`（桌面服务生命周期模拟）
- `gkd-app/src/jvmTest/kotlin/li/gkd/app/matching/MatchDiagnosticLifetimeTest.kt`、`matching/diagnostics/AccessibilitySettingRecordTest.kt`
- A11yService 本体无专属 JVM 单测（androidMain 类）——真机行为靠 E2E/真机；标志在场的静态声明可 grep a11y_info XML 断言。

### 1.8 相关历史问题

- 无障碍标志被重构瘦身删除（CLAUDE.md §5.6，用户侧无报错存活以月计）→ 静态 XML 声明 + VendorSplashRulesTest 型静态断言防线。
- `#1227`：REQUEST_INSTALL_PACKAGES v8 重写丢失（同型"声明丢失无报错"事故，见模块7）。
- 服务重绑期桥方法无界阻塞（§5.8 JavaBridge 纪律的由来）。

## 模块 2：控件识别、规则匹配和动作执行

### 2.1 改前必读

- commonMain `matching/`（45 文件）：根包 `MatchScheduleMachine.kt`（纯决策机）、`MatchCoordinator.kt`（命令分发+效果执行）、`MatchingRuntime.kt`、`MatchExecutionState.kt`、`ForegroundRuleSnapshot.kt`、`RuleReconciliation.kt`；`input/`（`MatchInputs.kt`、`MatchTimingPolicy.kt`、`MatchEventQueue.kt`、`MatchEventDecision.kt`、`ForegroundTracker.kt` 等 7）；`query/`（`RuleQuery.kt`、`RuleSelectorMatcher.kt`、`MatchNodeReader.kt`、`MatchQueryIncomplete.kt` 等 5）；`action/`（`ContinuousSwipe.kt`）；`diagnostics/`（22 文件：`MatchDiagnostics.kt`、`MatchDiagnosticFiles.kt`、`RuleSelectorDiagnostics.kt` 等）。
- androidMain `matching/`（21 文件）：`AndroidMatchHost.kt`（1353 行，宿主核心）、`AndroidAutomationSession(s).kt`、`GlobalRuleAudit.kt`、`RuleStateSelfHeal.kt`、`input/AndroidForegroundState.kt`、`action/ActionPerformer.kt`、`action/A11yGestures.kt`、`query/A11yQueryContext.kt`、`query/A11yNodes.kt` 等。
- `gkd-selector/src/commonMain/kotlin/li/gkd/selector/`（38 文件）：`Selector.kt`、`SelectorException.kt`、`FastQuery.kt`、`syntax/`、`property/`、`relation/`、`engine/SelectorProgram.kt`（内部结构索引见本模块 §2.9）。
- 上游对照纪律：引擎以 `gkd-kit/gkd` 为基准（固定快照 `gkd-snapshot/`，commit 301e7e0a；映射与差异分类见 `upstream-comparison/module-mapping.md`；强制流程见 SKILL.md §三.7），改时序常数前先 diff 上游。

### 2.2 关键方法与调用链

```
AccessibilityEvent → A11yService.onAccessibilityEvent [A11yService.kt:102]
 → AndroidMatchHost.onA11yEvent [AndroidMatchHost.kt:234]
   ├→ MatchInputStream.acceptAccessibility [MatchInputs.kt:346]（@Synchronized）
   │    └→ MatchInputReducer.acceptEvent [MatchInputs.kt:200]（8 种裁决：稳态地板/100ms 合并/自应用事件闸 own_app_event）
   ├→ [ContentFloorDeferred] → scheduleFloorCompensation [AndroidMatchHost.kt:979]（v2.1.45 地板补偿扫描）
   └→ [接受] → eventDeque(容量64) → consumeEvent [:507]
        ├→ requestRoot [:785]（root Binder 读，超时 rootWaitMillis=500）
        ├→ 无规则闸 source_read/no_rules_for_app [:589]（app_no_rules 日志）
        └→ startQueryJob [:1002] → MatchCoordinator.request [MatchCoordinator.kt:262]
             → MatchScheduleMachine.apply [MatchScheduleMachine.kt:114]（20 种命令）
             → [Start] queryAction(work) [AndroidMatchHost.kt:1137]
                  → RuleQuery.queryRules [RuleQuery.kt:26]（MatchDelay 调度→priorityRules 逐条）
                       ├→ matchRuleSelectors [RuleSelectorMatcher.kt:27]（anyMatches 任一/matches 全需/excludeMatches 任一命中即排除）
                       │    → Selector.match → SelectorProgram（A11yNodeAdapter + FastQuery 缓存）
                       └→ [命中] performAction [MatchCoordinator.kt:669] → ActionPerformer.perform [ActionPerformer.kt:94]
                            （九种动作：ClickNode/ClickCenter/Click/LongClick*/Back/None/Swipe；特权 tap 三态降级手势）
             → finally checkFutureStartJob [AndroidMatchHost.kt:1074]（settled 时 settledFollowUpMillis=500 节拍续扫）
```

### 2.3 时序常数（MatchTimingPolicy.kt:6-49，仅调试 HTTP `POST /debug/policy` 可临时改）

`contentMergeMillis=100`（稳态合并窗）｜`foregroundWaitMillis=3000`｜`rootWaitMillis=500`｜`followUpMillis=300`（非稳态续扫）｜`followUpWindowMillis=3000`（动作后验证窗）｜`pageSettleMillis=5000`（稳态判定）｜`settledContentFloorMillis=800`（稳态内容地板）｜`settledFollowUpMillis=500`（稳态 forced/verify 节拍 → 稳态页 ≤2/s）｜节点缓存 TTL 1s/2s（A11yQueryContext.kt:69）｜`splashFastWindowMillis=1500`（仅序列化兼容保留）。
**功耗三红线的源码锚点**：`MatchInputs.kt:236-272`——地板与合并均在 `key.kind == Content` 且 `settled` 分支（`bursty = settled`）；动作后 3s 验证窗（`actionAgeMillis > followUpWindowMillis` 才 settled）。

### 2.4 日志关键词

| 字面量 | 位置 | 说明 |
|---|---|---|
| `"⚠️ 无障碍服务已断开…"` / `"🔌 无障碍服务已连接…"` | A11yService.kt:168/258 | 服务面（模块1） |
| `"consume event failed: ${类名}"` | AndroidMatchHost.kt:388 | 事件消费循环兜底（LogUtils.e） |
| `"❌ 事件处理异常（${类名}）：${消息} —— 已跳过该事件继续"`（kind=event_consume_failed） | AndroidMatchHost.kt:392 | |
| `"⏸️ 扫描未执行（rules_not_alive · $appId）——全部规则已超时/限次…"` | EngineMessages.kt:52 | 全部规则死透 |
| `"⏸️ 扫描未执行（$reason）——引擎闸门拦截"`（reason ∈ service_not_effective/screen_not_interactive/matching_disabled） | AndroidMatchHost.kt:1066 | |
| `"🧭 应用暂无规则（$appId）：引擎不对其执行扫描…"` | EngineMessages.kt:44 | |
| `"特权 tap 失败（Shizuku 通道 IO 异常）——回退无障碍手势补发"` | ActionPerformer.kt:76 | 特权降级路径 |
| `"⚠️ 全局规则组审计：启用组 0 / 全局规则 0 条——全局组整体缺席…（#2709 型）"` | GlobalRuleAudit.kt:64 | 全局规则缺席审计 |
| `"⚠️ 规则摘要就绪但规则数为 0（引擎将对全部应用记「应用暂无规则」…）"` / `"🔧 设置归一：匹配开关与总闸错位态已自动拉齐"`（kind=rule_state_self_heal） | RuleStateSelfHeal.kt:161-200/:128 | 自愈哨兵（5s 轮询，破态 ≥20s 自动 refresh） |
| `"特权长按失败…"` / `"特权滑动失败…"` | ActionPerformer.kt:259/355 | |
| `"screenStateReceiver->${action}"` | AndroidMatchObservers.kt:25 | 熄屏支线 |

**诊断导出码（matching 诊断会话 / diagnostic.json 的检索面）**：事件裁决 `event_accepted`/`content_merged`/`content_floor_deferred`/`stale_accessibility_event`/`own_app_event`/`screen_off_content`；入口 reason `service_not_effective`/`event_not_useful`/`no_rules_for_app`/`root_unavailable`/`foreground_pending`/`rules_not_alive`；取消语义 `execution_context_changed`/`action_window_changed`/`query_cancelled`；读失败 `node_reader_closed`/`node_read_capacity`/`node_read_timeout`；规则状态 `Ready/ActionLimitReached/PrerequisitePending/MatchDelay/MatchTimeout/Cooldown/ActionDelay`；检出通道 detectChannel `event/forced/recheck/verify/compensation/rules/screen/root/foreground`。

### 2.5 常见故障 → 源码位置

| 故障表现 | 机理与位置 |
|---|---|
| 匹配完全不触发 | ① `own_app_event` 自身事件闸（MatchInputs.kt:233）② 无规则 `no_rules_for_app`（AndroidMatchHost.kt:583-604）③ 全死闸 `rules_not_alive`（ForegroundRuleSnapshot.kt:62-65）④ 全局组缺席 #2709 型（GlobalRuleAudit + RuleStateSelfHeal）⑤ 引擎闸门（AndroidMatchHost.kt:1051-1072） |
| 稳态页"永不检出" | 地板吞掉事件（ContentFloorDeferred）→ v2.1.45 已加补偿扫描兜底（AndroidMatchHost.kt:301-309/979-1000） |
| 扫描频率异常/耗电 | 稳态地板 800ms + 稳态节拍 500ms 被改；历史事故注释 MatchTimingPolicy.kt:15-29（#2250/#2249/#2889） |
| 开屏跳过慢 | 地板抬高（v2.1.38 事故，已回滚 800+补偿）；后台切回不重置 → 静默 10s 复位（AndroidForegroundState.kt:133-224/328-340） |
| 动作执行失败 | `node_invisible`/`node_action_rejected`/`gesture_unavailable`/`coordinate_calculation_failed`（ActionPerformer.kt:148-426）；手势回调丢失 10s 兜底（A11yGestures.kt:52-57）；短手势不注册 #2921 → ≥150ms（ActionPerformer.kt:32-45） |
| 误触 | ①"关闭"裸匹配红线（VendorSplashRulesTest.kt:604-627 静态断言）② 自身 UI 被全局规则误点 → own_app_event 闸 ③ 陈旧窗口护栏（AndroidMatchHost.kt:621-666）④ 动作前 `isActionContextCurrent` + `node.isVisibleToUser` ⑤ 前台冲突 `foreground_conflict` 取消（RuleQuery.kt:96-99） |
| 选择器语法错 | `SelectorSyntaxException`（消息格式 `Expected X, got Y at index N`，SelectorException.kt:11-36）——编译失败**不外抛**，组被静默剔除（RuleGroupSummaryBuilder）→ 表现为"规则不生效"而非报错 |

### 2.6 排查步骤（"广告没跳过"标准路线）

1. grep `rule_filtered` → 命中 `"已停用组["` / `"不兼容组["` → 转模块4（订阅面：组被停用或编译失败）。
2. grep `match_miss`（`"❓ 规则未命中（$appId）"`）→ 引擎在扫但不命中 → 规则内容/选择器问题，取快照核对控件结构。
3. grep `app_no_rules` → 该应用无规则 → 规则覆盖盲区（厂商预装应用走 VendorSplashRules 批次）。
4. grep `rules_not_alive` / `"扫描未执行"` → 全部规则超时/限次（页面切换后自动恢复）。
5. grep `event_consume_failed` / `consume event failed` → 引擎异常。
6. 引擎侧仍可疑才查时序（对照 §2.3 常数 diff 上游）——**"跳过太慢"根因几乎都在订阅规则内容**。
7. 升级/状态异常后全不拦截 → grep `rule_state_self_heal`（自愈是否介入）+ `GlobalRuleAudit`。

### 2.7 测试入口

- **统一入口**：`./gradlew :gkd-app:matchingRegression`（跑 `li.gkd.app.matching.*` 全部 JVM 测试，虚拟时钟驱动场景回归 `src/jvmTest/resources/matching-scenarios/*.json`，WE001-3/WI001-2）。
- 关键类：`MatchInputsTest`（v2.1.45 地板/合并/补偿专项）、`MatchCoordinatorTest`、`MatchDeadlinesTest`、`RuleQueryTest`、`MatchNodeReaderTest`、`ContinuousSwipeTest`、`MatchDiagnosticsTest`、`ForegroundRuleSnapshotTest`；androidHostTest：`A11yGesturesTest`、`A11yWindowReadTest` 等 4 个。
- 时序敏感用例以干净基线树同参复现归因后放行，禁止无限重试也禁止静默忽略。

### 2.8 相关历史问题

- #2250/#2249/#2889 信息流扫描功耗事故（MatchTimingPolicy 头注释）；v2.1.35/36 召回（升级后全不拦截，前置闸门回退）；v2.1.38 地板 1600ms 开屏慢（回滚 800+补偿）；v2.1.45 检出延迟根治（896→468ms）。

### 2.9 gkd-selector 内部结构索引（选择器专项诊断入口，2026-12-18 补）

> `gkd-selector/` 与上游**逐字节一致**（差异分类 A 全量）——本索引同样适用于上游语义仲裁；官方语义说明书：`gkd-snapshot/docs/rule-expressions.md`（离线可读）。语义实证（`A < B` 直接子、`A > B` 祖先、`<<n` 索引系数、`@` 目标、`*` 通配）见 CLAUDE.md §四十三.1。

| 子域 | 文件 | 职责（诊断时查什么） |
|---|---|---|
| 入口 | `Selector.kt`（:13 类，:89 `compile(source)`） | 选择器编译入口（`SelectorCompileResult`）；语法错的异常类型与位置信息 |
| 词法/语法 | `syntax/SelectorTokenizer.kt`、`syntax/SelectorParser.kt`、`syntax/PropertySyntaxParser.kt`、`syntax/RelationSyntaxParser.kt`、`syntax/ParserContext.kt`、`syntax/ParserCursor.kt`、`syntax/PositionRecorder.kt`、`syntax/StringScanner.kt`、`syntax/SelectorPrinter.kt` | 语法解析：`SelectorSyntaxException`（消息格式 `Expected X, got Y at index N`）从这里抛出——"不兼容组["静默剔除问题的源头 |
| 属性求值 | `property/PropertySelector.kt`、`property/PropertyExpression.kt`、`property/ExpressionEvaluator.kt`、`property/ExpressionTypeChecker.kt`、`property/BuiltinMembers.kt`、`property/CompareOperator.kt`、`property/ValueEvaluator.kt`、`property/ValueExpression.kt`、`property/RegexCompiler.kt` | `[attr="v"]` 六种比较算子、节点属性（vid/id/name/text/desc/clickable/index/depth 等）、正则 `~=` 的 find 语义——属性不匹配/未知属性类问题 |
| 关系算子 | `relation/RelationSelector.kt`、`relation/RelationExpression.kt`、`relation/RelationOperator.kt` | `<`（父）/`>`（子）/`<<n`（第 n 代祖先）/`-`（下一兄弟）/`+`（上一兄弟）——关系链匹配失败类问题 |
| 执行程序 | `engine/SelectorProgram.kt`、`engine/SelectorExpression.kt`、`engine/CompiledUnitSelector.kt` | 编译后执行：段序、目标标记 `@` 锚定最右节点、匹配预算 |
| 快路径 | `FastQuery.kt` | 快查询值模型（`Id`/`Vid`/`Text` 密封类 + 比较器，编译后供 SelectorProgram 做快路径遍历）；**系统 API `findAccessibilityNodeInfosByText` 的实际调用点在 gkd-app 侧 `A11yQueryContext.getFastQueryNodes`（:228 → `getA11ByText`，gkd-app 不在 gkd-selector 内）**——文本命中直接取节点免全树遍历 |
| 求值上下文 | `MatchContext.kt`、`MatchOptions.kt`、`NodeAdapter.kt`、`SelectorMatch.kt`、`SelectorObserver.kt`、`SelectorPosition.kt`、`SelectorResults.kt`、`SelectorToken.kt`、`SelectorTypeModel.kt`、`DefaultSelectorTypeModel.kt`、`LogicalOperator.kt` | 节点适配（A11yNodeAdapter）、逻辑组合 &&/\|\|、结果集与位置 |
| 测试 | `commonTest/…/SelectorSyntaxTest.kt`、`SelectorQueryTest.kt`、`SelectorOptimizationTest.kt`、`RegexOptimizationTest.kt`、`SelectorExplanationTest.kt`、`SelectorPositionTest.kt` | 选择器行为基准；改选择器（理论上不应发生，A 类红线）必跑 |

**纪律**：gkd-selector 是 A 类全量继承（与上游逐字节一致）——**任何对它的修改都违反"用户规则只走 GKD 构件"纪律（CLAUDE.md §二十八.2），除非用户明令且经三方评审**；`diff -r --exclude=build .agents/skills/skip-ad-project/references/gkd-snapshot/gkd-selector skip-ad-v8/gkd-selector` 应永远零输出（快照自检命令）。

## 模块 3：跳过结果记录

### 3.1 改前必读

`record/`（commonMain 10 文件 + androidMain 桥 1 文件）：`EngineSkipOutcomeTracker.kt`（294 行，结果状态机）、`EngineActionEffectTracker.kt`、`EngineEventLogWriter.kt`、`EngineMatchMissRecorder.kt`、`EngineRateGate.kt`、`EngineRuleFilterRecorder.kt`、`EngineMessages.kt`、`MatchLatencyStats.kt`、`RuntimeRecordRepository.kt`、`TriggerStats.kt`；androidMain `record/AndroidActionRecord.kt`（action_performed/action_failed 消息构建）。落库：`gkd-db/.../EngineEventLog.kt`（表 `engine_event_log` + DAO，保留最近 1200 条）。

### 3.2 关键方法与语义

| 方法 | 位置 | 职责 |
|---|---|---|
| `EngineEventIds.next()` | EngineSkipOutcomeTracker.kt:18-22 | 关联 ID `E<seq36>-<ts36>`（DAO 按其关联触发行与结果行） |
| `EngineSkipOutcomeTracker.onActionSuccess/onRuleEvaluated` | :84-109/:122-148 | 动作成功锚点（≠跳过成功）与证据采集（not_matched→targetGone / matched→rematched / 跨 Activity→pageSwitched） |
| `suppressMiss(appId, now)` | :154-157 | **12s miss 抑制闸**（"已跳过却记为未命中"根治） |
| `emitLocked` | :215-272 | 结果落库：8s 观察窗内取得证据 → `splash_dismissed`；无证据 → `result_unknown`（诚实落库） |
| `EngineActionEffectTracker.onObserved` | EngineActionEffectTracker.kt:83-123 | 8s 窗内同(规则,Activity) 评估 ≥3 轮 → `action_no_effect`（60s 节流）；功能类动作（非 click 系）→ `action_no_effect_fn` |
| `EngineEventLogWriter.log/start/drain` | EngineEventLogWriter.kt:65-93/33-62/100-107 | Channel(256) 批 16 落库；上传前 `drain(2s)` 屏障；溢出丢最旧 info |
| `EngineMatchMissRecorder.record/emitWindow` | EngineMatchMissRecorder.kt:136-188/248-302 | miss 跨窗口节流：前 3 窗逐条，之后 10min 1 条汇总 |
| `EngineRuleFilterRecorder.onSnapshot` | EngineRuleFilterRecorder.kt:42-114 | `rule_filtered`（已停用/不兼容/版本/Activity 过滤段） |
| `RuntimeRecordRepository.recordAction/flush` | RuntimeRecordRepository.kt:121-152/155 | action_log + engine_event_log 同事务 |

### 3.3 日志关键词（kind 全集）

| 字面量 | kind | 位置 |
|---|---|---|
| `"⚡ 执行动作（$appName · $groupName · $rule）：$actionType · 成功"`（可带归因后缀 `· 检出:event/settled/52ms`） | action_performed | AndroidActionRecord.kt:148 |
| `"❌ 动作失败（…）：$actionType · ${outcomeReason}"` | action_failed | AndroidActionRecord.kt:150 |
| `"✅ 跳过结果确认（…）：目标消失+页面切换 · Nms 内取得证据"` / `"❔ 跳过结果未确认（…）"` | splash_dismissed / result_unknown | EngineSkipOutcomeTracker.kt:228-231/250-252 |
| `"🔁 点击后广告疑似仍在（…）：成功点击后 Ns 内规则仍持续命中评估 N 轮"` | action_no_effect | EngineActionEffectTracker.kt:111 |
| `"🔁 执行后目标仍在（…）——功能类规则常属正常"` | action_no_effect_fn | EngineActionEffectTracker.kt:109 |
| `"❓ 规则未命中（$appId）：N 轮评估未命中 · 组[…] · status×count…"`（可带节流汇总后缀） | match_miss | EngineMatchMissRecorder.kt:253-256/283-285 |
| `"🧱 规则未参与评估（$appId）：不兼容组[…] / 已停用组[…] / N 条规则因App版本不满足而跳过…"` | rule_filtered | EngineRuleFilterRecorder.kt:84-101 |
| `"🧭 应用暂无规则（$appId）…"` | app_no_rules | EngineMessages.kt:44 |
| `"⏸️ 扫描未执行（rules_not_alive · $appId）…"` | rules_not_alive | EngineMessages.kt:52 |
| `"⚙️ $label → 开/关"` | config_changed | WebUiBridge.kt:353,426 |
| `"匹配性能窗口(最近样本)…（p50/p95, ms）"` / `"检出通道窗口: 命中 n=…〔event · forced〕…"` | —（LogUtils 直写） | MatchLatencyStats.kt:117-155 |

**outcomeReason 全集**（GkdAction.kt:35-42）：`action_succeeded`/`node_invisible`/`node_action_rejected`/`gesture_unavailable`/`swipe_arg_missing`/`coordinate_calculation_failed`/`action_failed`。
**其他 kind**：`service_connected`/`service_disconnected`/`event_consume_failed`/`global_rule_audit`/`subscription_state`/`subscription_seeded`/`subscription_reenabled`/`subscription_local_enabled`/`subscription_removed`/`subscription_update_url_migrated`/`subscription_update_failed`/`rule_state_self_heal`/`vendor_rules_merged`/`update_found`/`config_changed`。

### 3.4 常见故障 → 源码位置

| 故障 | 位置 |
|---|---|
| "已跳过却记为未命中"（上传报告同现 action_performed + match_miss） | suppressMiss 12s 窗（EngineMatchMissRecorder.kt:160 联动） |
| result_unknown 刷屏 | 观察窗 8s 无证据的诚实落库（emitLocked L250-252）——非 bug；要看证据链是否真缺（页面切换无规则活动） |
| 上传报告缺最新记录 | 三段屏障 flushAll→settleAll→drain(2s)（FeedbackReport.kt:80-85）；v8.0.8 竞态修复在此 |
| 失败行风暴 | 同 (appId,outcomeReason) 10s 熔断（AndroidActionRecord.kt:91-97，v8.2.1） |
| 服务断开时活动记录丢失 | A11yService.kt:202-211 flush（失败 e 级日志） |

### 3.5 排查步骤

1. 用户说"跳了但还在"/"没跳" → 先看上传报告/触发记录页的**结果徽标**，不是动作行。
2. `action_performed` + `splash_dismissed` = 真正跳过；`action_performed` + `action_no_effect` = 点了没关掉（规则/控件问题）；`result_unknown` = 证据窗无后续。
3. 修复"结果记录"类问题必须先读 §5.3 触发≠跳过红线；能耗系数断言 `FeedbackReportChecks`（事件×0.22 + 扫描×0.72 µWh 两处同式）。

### 3.6 测试入口

`record/EngineSkipOutcomeTrackerTest.kt`（12 项回归）、`record/EngineActionEffectTrackerTest.kt`、`record/EngineRuleFilterRecorderTest.kt`、`record/EngineMessagesTest.kt`、`record/RuntimeRecordChecks.kt`、`upload/FeedbackReportChecks.kt`；gkd-db 侧 `EngineEventLogStoreChecks.kt`、`AppDbMigrationTest.kt`。

### 3.7 相关历史问题

v8.0.8 上传竞态；v2.1.1 功能类动作误判"点击没关"（action_no_effect_fn 修复）；v8.2.1 失败行风暴熔断；"已跳过却记为未命中"12s 抑制闸。

## 模块 4：规则订阅与规则加载

### 4.1 改前必读

`subscription/`（29 文件）：`EmbeddedSubscriptions.kt`（127 行）、`SubscriptionRepository.kt`（984 行）、`SubscriptionInputParser.kt`、`SubscriptionEditor.kt`、`SubscriptionPatches.kt`、`VendorSplashRules.kt`（1496 行）、`CustomRules.kt`（583 行，**头注释为契约权威**）、`CustomRuleTester.kt`、`SubsCategoryControls.kt`、`RawSubscriptionParser.kt` 等；资产 `gkd-android/src/main/assets/subscriptions/667.json5`（1.4MB 单行）；消费侧 `rule/RuleGroupSources.kt`（`usedSubscriptions` 过滤 `item.enable && hasRule`）。

### 4.2 关键机制（当前形态）

- **种子面**：`EmbeddedSubscriptions.seeds` 仅 667（Lin-arm GKD 订阅 jsDelivr；legacy pages.dev）；`removedSeeds`：233（ganlin）、86（aoguai）——按 `knownUpdateUrls` 精确命中移除，用户自定义 URL 永不动（`shouldRemoveLegacySeed` 纯函数）；通道迁移 `migratedUpdateUrl`（pages.dev → gcore.jsdelivr.net）。上限 2 测试钉死（`EmbeddedSubscriptionsTest`）。
- **加载链**：`App.kt:478 readEmbeddedSubscriptionContents` → `SubscriptionRepository.initialize` → `refreshRawSubscriptions`（`RawSubscriptionParser.parse` + `SubscriptionPatches.applyTo` 补丁层）→ `ensureLocalSubscription`（`SubscriptionIds.LOCAL=-2` 恒 enable=true）→ `ensureEmbeddedSubscriptions`（补行/补文件/enable=true 拉回）。
- **远端刷新**：`LauncherSubscriptionRefresh.refreshSubscriptionsOnLauncher`（间隔 = updateSubsInterval，失败 5min 重试）→ `fetchUpdate`（先 checkUpdateUrl 版本探测再拉全文；版本不前进静默放弃）。
- **VendorSplashRules 批次**：`RULES_VERSION = 11`（:143），14 条目/13 应用（荣耀三件、豆瓣、微信朋友圈 v6 + 小程序 v7 双条目、拼多多、支付宝等）；一次性守卫 `prefs("vendor_rules").merged_v{N}`；四动作 mergeIntoLocalSubscription / 上游一次性停用（豆瓣/朋友圈/PDD）/ 精确升级（键保号替换）/ logOutcome（kind=vendor_rules_merged）；全拒时不落标记（下次启动重试）。
- **自定义规则保险丝**：组级 actionCd 默认 2000ms 钳制 [500ms,60s]、actionMaximum 默认 6 钳制 [1,50]、H5 表单选择器带 `visibleToUser=true`；只走 GKD 原生构件（mergeApp/appendGlobalGroup/replaceAppGroup/replaceGlobalGroup）。
- **合入语义**：`mergeApp` 目标应用不存在 → 整条新增；已存在 → 追加组；**组名重复 → RuleNameDuplicate 整应用拒绝**（`SubscriptionEditor.validateGroupNames`）；对已合入组升级必须按组名定位 + 键保号替换。

### 4.3 日志关键词

| 字面量 | 位置 |
|---|---|
| `"Embedded subscription parse failed: ${seed.id}"` / `"id mismatch"` / `"seeding failed"` | SubscriptionRepository.kt:234/238/277 |
| `"Embedded subscription removed: id=…"` / `"kept (custom updateUrl)"` / `"updateUrl migrated"` | :193/170/226 |
| `"⚠️ 订阅更新失败（id=…）：…"`（kind=subscription_update_failed） | :718 |
| `"⚠️ 规则源为空：无启用订阅（引擎不会执行任何规则…）"` / `"🧩 规则源就绪…"`（kind=subscription_state） | :84 |
| `"Subscription update failed subsId=…"` / `"version check failed"` / `"version did not advance"` | :723/898/924-926 |
| `"Vendor splash rules merge failed"` / 微信/豆瓣升级失败系列 | App.kt:473/399-465 |
| `"已停用组[组名…]"` / `"不兼容组[…]"`（kind=rule_filtered） | EngineRuleFilterRecorder.kt:84-90 |
| `"Cannot execute an invalid rule group: $error"`（编译失败红线） | RuleGroupCompilation.kt:15 |
| 自定义规则保存错误串：`"规则内容不能为空"`/`"订阅库未就绪，请过几秒再试"`/`"组名不能为空"`/`"应用组必须提供包名"` | CustomRules.kt:193-206/parseAndClamp :104-109 |

### 4.4 排查步骤（"某应用广告没跳"订阅面）

1. grep `rule_filtered` → `"已停用组["` 命中 → 查用户订阅开关：作者默认只启用"开屏广告"分类（SubsCategoryControls 头注释：多台设备已停用 59/36/30/20/10 组不等——**这是"突然失效"的最常见根因**）。
2. grep `不兼容组[` → 组编译失败被静默剔除（选择器语法错/版本模式不匹配）→ 取该组选择器做编译验证。
3. grep `subscription_update_failed` / `"版本不前进"` → 远端刷新失败（通道/解析）。
4. grep `app_no_rules` → 该应用在所有启用订阅中无规则 → 规则覆盖盲区。
5. 升级/换机后零规则 → grep `subscription_state`"规则源为空" + `rule_state_self_heal`（自愈 5s 轮询是否介入）。
6. 自定义规则问题 → `CustomRuleTester`（"试一试"验证闭环——保存链与执行链之间的试金石）。

### 4.5 测试入口

subscription 域 24 测试类：`EmbeddedSubscriptionsTest`、`VendorSplashRulesTest`（934 行，含微信小程序契约静态断言 :604-627："关闭"必须广告锚定 + 胶囊排除闸 + width<=130 尺寸闸）、`VendorSplashRulesWechatMomentsMatchTest`、`VendorSplashRulesDoubanMatchTest`、`CustomRulesTest`、`CustomRuleTesterTest`、`SubscriptionEditorTest`、`BundledSubscriptionAssetsTest`（钉死 667.json5 截断回归）、`RuleExpressionCompatibilityTest`、`SubsCategoryControlsTest` 等。命令：`./gradlew :gkd-app:jvmTest --tests "li.gkd.app.subscription.*"`。

### 4.6 相关历史问题

v2.1.1 官方补充规则从未生效（载体订阅 enable=false——五步链核查的由来）；微信小程序组升级覆盖用户同名组（键保号替换修复）；667.json5 曾被截断 954KB（BundledSubscriptionAssetsTest 回归）；`upgradeWechatMiniProgramGroupsToV9` 组名冲突整应用拒绝。

## 模块 5：更新检查和更新清单解析

### 5.1 改前必读

`network/AppLinks.kt`（90 行，全部 URL 常量）、`network/UpdateClient.kt`（517 行）、`network/NewVersion.kt`（42 行，`validated()` 防毒闸）、`network/UpdateCheckFailures.kt`（8 种 errorKind + 中文 label）、`network/NetworkClients.kt`（Ktor 超时配置）、`androidMain/.../MainActivity.kt:220-229`（prewarm 预热线）。

### 5.2 关键方法

| 方法 | 位置 | 职责 |
|---|---|---|
| `UpdateResolution.candidateTags(versionName)` | UpdateClient.kt:109-127 | 下一补丁+下两 minor；旧系列（`onNewSeries = major==2 && minor>=1`）追加重启阶梯 |
| `RESTART_LADDER` | :134 | `v2.1.0/1/2/3/4/5/8/12、v2.2.0`（召回版 2.1.6/2.1.7 跳过）——**永久保留** |
| `probePhase(channels, fetch, logFailure)` | :148-195 | 单相实现：全部通道并行、select 轮收、**等全部完成**取 versionCode 最高 |
| `resolveLatest(...)` | :198-233 | 三相全跑（tag→main→api）、相间合流取最大、全败抛 lastError（**绝不伪装"已是最新"**） |
| `manifestSources` | :244-257 | @main 相 9 源（cdn→gcore→fastly→testingcf→gh-proxy→Gitee→kilo-cdn→raw→kilo-raw） |
| `parseGithubRelease(text)` | :353-387 | API 兜底：versionCode 只认正文行首 `(?m)^\s*versionCode:\s*(\d+)\s*$`；无此行 → 通道不可用 |
| `NewVersion.validated(packageName)` | NewVersion.kt:33-41 | versionCode>0 / versionName 非空 / apkUrl 必须 https / 包名一致 |
| `UpdateCheckFailures.classify(e)` | UpdateCheckFailures.kt:47-59 | 沿 cause 链 ≤6 层分类 |
| `InFlightShare.start` | UpdateClient.kt:78-96 | 在途共享（完成即出清，绝不缓存结果） |
| `prewarm(scope)` / `fetchUpdateShared` | :282-284/287-288 | 冷启动预热（幂等）/ JS 首问加入在途 |

**码优先比较的当前形态**：原生合流全程 `versionCode >` 内联比较（probePhase :189 / resolveLatest :226）；JS 侧 `updCodeOf`/`updNewerThanApp`/`updNewerManifest`（app.js:4895-4909），无码清单才回落 `cmpVer`（app.js:5315）。

### 5.3 日志关键词

| 字面量 | 位置 | 场景 |
|---|---|---|
| `"Update channel failed: ${channel.id}"` | UpdateClient.kt:316 | 单通道探测失败（**检查不到更新首查**） |
| `"Update check failed (${kind})"` / `"Update check failed"` | WebUiBridge.kt:1978 / UpdateStatus.kt:123 | H5 / Compose 全败终报 |
| `"release body lacks the explicit versionCode line"` | UpdateClient.kt:344 | API 正文缺显式码行 |
| `"invalid versionCode: …"` / `"missing versionName"` / `"apkUrl is not https: …"` / `"manifest package mismatch: …"` | NewVersion.kt:34-38 | 清单解析失败（validated 闸） |
| `"no update source configured"` | UpdateClient.kt:232 | 无通道配置（异常态） |
| 检查失败中文 label | UpdateCheckFailures.kt:85-97 | `DNS 解析失败（当前网络无法解析更新源域名）`、`连接超时（更新源连接建立过慢）`、`响应超时（更新源响应过慢）`、`连接被重置（网络链路中断）`、`TLS 安全连接失败`、`HTTP ${n}（更新源返回异常状态）`、`清单解析失败（更新源返回了无法识别的内容）`、`网络异常（${Class}）` |
| `"🔔 发现新版本 v$ver（顶部横幅已提示，下载见「版本」页）"`（kind=update_found） | WebUiBridge.kt:1996 | 每版本每安装一次（kv updLogVer 防重） |

### 5.4 排查步骤（"检查不到新版本"）

1. grep `Update channel failed` → 确定哪些通道失败；全部失败看 `Update check failed (${kind})` 的 kind（DNS_FAILURE/HTTP/…）。
2. 通道失败但 @tag 相成功 → 正常（相间合流）；三相全败 → 抛异常 → H5 显示 errorKind。
3. **先排除"步长锁死"**：很旧版本直接升（多步跳版）→ 已根治（三相全跑取最大 + RESTART_LADDER），若复现先对照 `candidateTags` 测试；版本名重启线（8.x ↔ 2.x）用码优先。
4. `清单解析失败` → 清单内容异常 → 检查发布链（update_manifest.py 九重闸）是否产出坏清单。
5. 陈旧缓存掩盖（历史病灶 v8.0.7"取首个成功源"）→ 已根治（相内全等）；现行请求一律 `CacheControl: no-cache`（:329/:339）。
6. v7 存量用户说"没有更新" → 大概率是 v7 cmpVer 名字闸（见模块10），不是本模块。

### 5.5 测试入口

`UpdateClientResolutionTest.kt`（12 用例：陈旧首源必须发现更新、慢源携带更高版必须等到、通道级超时不炸相、candidateTags 阶梯、重启阶梯覆盖、Release 正文显式码行强制、日志脱敏断言）、`UpdateCheckFailuresTest.kt`、`InFlightShareTest.kt`。

### 5.6 相关历史问题

v8.0.7 取首个成功源（陈旧源锁死）；v2.1.13"发现即返回"快路径步长锁死（召回级事故，废除）；v8.3.0 candidateTags 漏补（`onNewSeries` 判定修复）；kilo 仓漏同步（v8.0.x 存量探不到新版，人工义务）。

## 模块 6：多镜像下载、断点续传和下载恢复

### 6.1 改前必读

`network/UpdateDownloader.kt`（1377 行）、`network/MirrorRoutePlanner.kt`（200 行）、`WebUiBridge.kt` 内私有 `UpdateDownload` 对象（:2239-2491，含 30s 看门狗与状态机）、`notif/UpdateDownloadNotifier.kt`。

### 6.2 关键方法与常数

| 方法/常数 | 位置 | 职责 |
|---|---|---|
| `UpdateDownloader.download(...)` | :339-537 | 总入口：多源会话循环（重试 ≤2）→ verify → 原子落位；否则顺序单流兜底 |
| `probeRace` | :907-1006 | 探测竞速：全线路并发 `bytes=0-0`，5s 预算，206+总长进池（`MULTI_SOURCE_MAX=3`）；200 全量健康源不降权 |
| `runMultiSourceSession` | :1012-1209 | 段队列 + 每源 4 工人、段失败转投、2 连败退场、段位图持久化 |
| `MULTI_SESSION_RETRY_MAX = 2`（退避 1.2s） | :877/:881 | 会话失败自动重开 ≤2 → 顺序单流兜底（`download_parallel_fallback`） |
| `downloadOne` / `downloadOneParallel` | :540-623/:636-826 | 单流续传（Range + ETag 三闸）/ 单线并行分段 |
| `streamToPart` | :1244-1313 | 停滞闸（15s 窗 <64KB）+ 慢速道（30s 窗 <64KB/s，`MAX_SLOW_SWITCHES=2`）+ 250ms 节流 |
| `verify(part, expectedSha256, expectedSize)` | :1316-1349 | 完整性闸：**大小闸仅 `expectedSize>0` 生效**；**SHA 闸 `expectedSha256` 空/blank 直接 return（CONFIRMED 风险，无告警）**；失败删 .part |
| `PartMeta`（fingerprint/etag/offset/segTotal/segDone） | :307-317 | 断点元数据 `.part.meta`；取消/中断 `preserveFrontier` 保留断点 |
| `MirrorRoutePlanner.order` | MirrorRoutePlanner.kt:62-79 | 零探测即时排序（EMA 降序 + 冷却殿后 + 静态先验）；key=host |
| `onCompleted/onFailed` | :99-110/:116-132 | EMA α=3/10、失败 ×2/10、连 2 败 24h 冷却；记分卡损坏回静态序 |
| `CONNECT_ADVANCE_BUDGET_MS = 30_000`（看门狗） | WebUiBridge.kt:2266 | connecting 30s 无进度 → `cancelReason="watchdog"` 取消（断点保留） |
| `UpdateDownload.cancel()` | :2464-2472 | 用户取消：`cancelReason="user"` → CancellationException 如实上抛 |
| `label(url)` | :1362-1363 | host 提取（**日志绝不落完整 URL**） |

### 6.3 日志关键词

| 字面量 | 位置 | 场景 |
|---|---|---|
| `"download_route_order: A > B > C"` | MirrorRoutePlanner.kt:77 | 每次下载的线路排序 |
| `"download_route_switched: A -> B (reason)"` | UpdateDownloader.kt:516 | 换源 |
| `"download_route_completed: …"` | :449/:498 | 会话/单流完成 |
| `"download_session_retry: 第${attempt}次自动重试（…断点续传）"` | :409 | 会话重开 |
| `"download_parallel_fallback: 顺序单流兜底（…）"` | :435 | 兜底降级 |
| `"download_probe_rangeless: ${label} (200 全量应答——健康但忽略有界 Range…)"` | :970 | Gitee 200 形态 |
| `"download_route_dropped: ${label} (200 全长与清单不符——字节不可信)"` / `"(探测总长与清单不符…)"` | :981/:992 | 镜像字节不可信丢弃 |
| `"download_route_remembered: ${label} ($kbps KB/s)"` / `"download_route_demoted: ${label}"` | UpdateClient.kt:506/:510、WebUiBridge.kt:2372/:2376 | 记分卡回写/降权 |
| `"Multi-source probe failed: ${label}"` / `"Update download source failed: ${label}"` | :942/:511 | 探测/单流失败 |
| `"Update download watchdog: connecting stalled >30s, cancelled"` | WebUiBridge.kt:2424 | **看门狗咬下（下载卡住首查）** |
| `"Update download round 1 failed (auto retry in 6s)"` | :2391 | H5 外层重试 |
| `"下载速度过慢（…）已切换下载源"` / `"下载速度不理想（…已自动切换更优线路）"` | UpdateDownloader.kt:33/:49 | 停滞/慢速道 |
| `"文件大小不符（期望 X KB，实收 Y KB）"` / `"SHA-256 校验失败（期望 X…，实收 Y…）"` | :1328/:1347 | 完整性闸 |
| `"源文件大小与更新清单不符（源 X KB · 清单 Y KB）——该线路字节不可信"` / `"全部应答线路的文件大小均与更新清单不符…"` | :674/:996 | 镜像投毒检测 |
| `"多源下载未完成（N 段缺失）"` / `"段 ETag 与探测不一致"` 系 | :1176/:724-727/:1090-1096 | 段级一致性 |
| `"已取消下载（断点已保留，再点「重新下载」从断点继续）"` / `"连接下载源超时（所有通道均无响应，已保留断点）…"` | WebUiBridge.kt:2418/:2420 | 用户取消/看门狗 UI 文案 |
| H5 状态文案 `"下载中断，6 秒后自动重试（断点已保留，无需手动点）…"` | :2396 | |
| 下载失败中文 label（DownloadFailures） | UpdateDownloader.kt:81-89 | `下载源返回异常（HTTP…）`、`连接失败（下载源拒绝连接）`、`连接/读取超时…`、`传输中断（服务器提前断开…）`、`传输校验失败（链路数据损坏）` |

### 6.4 排查步骤（"下载一直卡住/失败"）

1. grep `watchdog` / `connecting stalled` → 看门狗取消（30s 无连接进度）→ 网络或死道问题。
2. grep `download_route_order` → 本次线路序；`download_route_demoted`/`dropped` → 线路质量历史；`remembered` → 成功速度记录。
3. grep `download_session_retry`（≤2 次正常）/ `download_parallel_fallback`（兜底启动）→ 多源是否已尽力。
4. grep `SHA-256 校验失败` / `文件大小不符` / `字节不可信` → 完整性/镜像投毒面——**注意 CONFIRMED 风险：清单无 digest 时 SHA 闸静默跳过**（SKILL.md §13.2，属已批准整改对象）。
5. `CancellationException` 纪律：下载全线如实上抛（:397/430/502/613/821/1151/1171）；`TimeoutCancellationException` 在 probePhase 用 `isActive` 判别（通道级超时不炸整相，v8.2.5 加固 :162-169）。
6. 记分卡回写失败绝不冒充下载失败（runCatching 面 :500/:509/:1194/:1196）。

### 6.5 测试入口

`UpdateDownloaderTest.kt`（22 用例：续传/ETag/停滞/慢速/取消保留断点/shaMismatchRejectedAndNextSourceUsed）、`UpdateDownloaderParallelTest.kt`（13）、`UpdateDownloaderMultiSourceTest.kt`（12：探测竞速/段转投/会话重试/rangelessHealthy 不降权）、`MirrorRoutePlannerTest.kt`（18：EMA/冷却/host键/日志脱敏）。命令：`./gradlew :gkd-app:jvmTest --tests "li.gkd.app.network.*"`（6-8 批串行）。

### 6.6 相关历史问题

v2.1.13 会话内中毒段循环失败（会话自动重开解毒）；v2.1.23 Gitee 200-无Range 误判降权（rangelessHealthy 修正）；v2.1.24 召回（预置清单缺 apkMirrors = 零下载通道）；死道 ghfast.top/gh.ddlc.top v2.1.44 剪除。

## 模块 7：SHA 校验、APK 签名和安装流程

### 7.1 改前必读

`network/UpdateDownloader.kt` 的 `verify()`（:1316-1349）、`androidMain/.../platform/PackageInstall.android.kt`（293 行：`verifyApkSignature` :249-292、`installPackagePrivileged` :88-246）、`platform/PackageInstall.kt`（expect 契约）、`SystemActions.android.kt`、`priv/InstallRestartReceiver.kt`（Binder 端，**不在 Manifest**）、`WebUiBridge.kt` `installUpdate()`（:2020-2040）/`openInstallPerm()`（:2042-2066）、`ui/update/UpdateStatus.kt`（`install()` :225-288）、`gkd-android/build.gradle.kts` 签名铁闸（:62-98）、`AndroidManifest.xml` `REQUEST_INSTALL_PACKAGES`（:28-31，注释注明 **v7 原有、v8 重写丢失——#1227 根因，不得再删**）。

### 7.2 三条安装路径（关键差异）

| 路径 | 入口 | 签名预检 | 权限预检 | 文件名 |
|---|---|---|---|---|
| **A. WebView 页内直装（用户主路径）** | app.js `#page-dl-btn` phase=install → `AndroidApp.installUpdate()` → `WebUiBridge.installUpdate()` :2020 | **无** | `canRequestPackageInstalls()` :2029 → 缺权限返回 `{"reason":"needPerm"}` → H5 调 `openInstallPerm()` 引导 | `adshield-update.apk`（UpdateDownload.targetFile :2275） |
| **A′. 通知栏点击安装** | `UpdateDownloadNotifier.done` → `NotificationCatalog.updateDone` → PendingIntent（ACTION_VIEW + FileProvider） | **无** | **无 needPerm 引导** | 同上 |
| **B. Compose 弹窗（特权+系统两按钮统一）** | `UpdateStatus.install()` :225-288 → `verifyApkSignature(file)` :236（**分支之前，两条子路径都过**；失败 SecurityException → 删坏档）→ `installPackagePrivileged` 或 `requestPackageInstall` | **有**（PackageInstall.android.kt:249-292；语义 = 目标 APK 证书集 vs **当前运行包**证书集一致——非官方基线常量比对） | 特权路径 Binder `getPackageArchiveInfo` 校验包名+versionCode | `adshield-v${versionCode}.apk`（UpdateStatus.kt:144） |

**注意**：A 与 B 下载文件名不同（`adshield-update.apk` vs `adshield-v${code}.apk`）——跨路径互不可见，"安装包不存在，请重新下载"（:2023）的诊断要点之一。

### 7.3 关键方法

| 方法 | 位置 | 职责 |
|---|---|---|
| `WebUiBridge.installUpdate()` | :2020-2040 | 文件存在检查 → API26+ `canRequestPackageInstalls()` 预检 → FileProvider URI + `ACTION_VIEW` + `application/vnd.android.package-archive` → `tryStartActivitySafe`（失败静默 false） |
| `WebUiBridge.openInstallPerm()` | :2042-2066 | `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`（package: URI）→ 失败回落 `ACTION_SECURITY_SETTINGS`（个别 ROM 无专属开关页） |
| `verifyApkSignature(file)` | PackageInstall.android.kt:249-292 | API 28+ `signingInfo.apkContentsSigners` / API 26-27 deprecated `signatures` 双分支；证书集 Set 相等校验；不符抛 `SecurityException(update_signature_mismatch)` |
| `installPackagePrivileged` | :88-246 | Binder 包装 IPackageInstaller（`MODE_FULL_INSTALL`+`INSTALL_REPLACE_EXISTING`）；包名/码校验；`STATUS_PENDING_USER_ACTION` 回拉 UiHost；成功后 `InstallRestartReceiver` 自动重开 App |
| `verify()` 完整性闸 | UpdateDownloader.kt:1316-1349 | 大小闸（仅 `expectedSize>0`）→ SHA-256 闸（**`expectedSha256` 空/blank 直接 return**）→ 失败删 .part 抛 `DownloadIntegrityException` |

### 7.4 日志关键词

| 字面量 | 位置 |
|---|---|
| `"安装包不存在，请重新下载"` | WebUiBridge.kt:2023 |
| `"缺少「安装未知应用」授权：点下方按钮去授权（一步返回即可安装）"` + `needPerm` | :2030 |
| `"无法拉起安装（请允许安装未知应用）"` | :2039 |
| `"拉起安装失败"` / `"请到 系统设置→应用→开屏卫士→安装未知应用 中允许"` / `"需要「安装未知应用」授权（系统安全设计）…"` | app.js:5382/:5379/:5374 |
| `"更新包签名与当前版本不一致，已删除该文件，请重新检查更新"`（`update_signature_mismatch`） | strings.xml（zh :983） |
| `"Installation failed, status code: %1$s"`（`update_install_failed`） | strings.xml |
| `"Privilege service is not connected"` / `"Privilege service lacks INSTALL_PACKAGES permission"` | PackageInstall.android.kt:98/:103 |
| TAG `GkdInstall`：`"Unable to reopen app after installation"` / `"Unable to deliver installation result"`（仅特权路径输出） | InstallRestartReceiver.kt:73/:82 |
| `"无法拉起安装"` → `tryStartActivitySafe` 吞异常返回 false（:698-705） | WebUiBridge.kt |

### 7.5 排查步骤（"点击安装没反应/失败"）

1. grep `needPerm` → 授权缺失路径：用户没给"安装未知应用"权限 → openInstallPerm 引导是否成功（`fallback:true` = ROM 无专属页）。
2. 检查 Manifest：`REQUEST_INSTALL_PACKAGES` 在场吗（v8 重写丢失事故 #1227——**在场时设置页才有本应用开关；不在场 = canRequestPackageInstalls 恒 false 且引导必失败**，用户无从自救）。
3. grep `update_signature_mismatch` → Compose 路径签名预检拒装（用户当前包被非官方签名或下载包坏档——注意 CONFIRMED 风险：WebView 路径无此预检，签名面靠系统安装器 INSTALL_FAILED_UPDATE_INCOMPATIBLE 兜底）。
4. grep TAG `GkdInstall` → 特权安装收尾（无输出 = 特权服务未连接，正常用户不走此路径）。
5. `INSTALL_FAILED_UPDATE_INCOMPATIBLE(-7)` → 签名不一致 → 检查发布链四闸是否被绕过（v8.1.8/v2.1.31 错签事故）。
6. "下载完成但点安装说包不存在" → 检查是否跨路径（H5 下载 + Compose 安装文件名不同）或 sharedCache 被系统清理。

### 7.6 测试入口

`UpdateDownloaderTest.kt`（sizeMismatchFailsIntegrity :356 / shaMismatchRejectedAndNextSourceUsed :380 / cancellationKeepsPartForResume :406 / verifyingStateEmittedOnSuccess :476）；发布链 `scripts/release-build.sh` 四闸 + `scripts/apk_cert.py`（APK Signing Block v2/v3/v3.1 直解）；`LogPlatformTest.kt`（Robolectric SkipGuard TAG）。

### 7.7 相关历史问题

#1227 REQUEST_INSTALL_PACKAGES 丢失（页内直装全灭，无报错存活以月计）；v8.1.8 / v2.1.31 debug 错签事故（-7 全量召回）；签名铁闸 v2.1.32（afterEvaluate GradleException）；v8.0.9 安装前签名预校验引入。

## 模块 8：WebView 与 Compose 更新入口

### 8.1 改前必读

`gkd-android/src/main/assets/www/app.js`（7093 行，更新相关段 5094-5400 / 5900-6300 / 6960-7000）、`index.html`（版本页 DOM :209-231）、`WebUiBridge.kt` 的 `UpdateDownload` 对象（:2239-2491）与 `netGetUpdateAsync`（:1911）、`ui/update/UpdateStatus.kt`（343 行）、`notif/UpdateDownloadNotifier.kt`、`MainActivity.kt`（WebView 宿主：`onRenderProcessGone` :274-301、`addJavascriptInterface(..., "AndroidApp")` :262）。

### 8.2 H5 更新状态机（app.js）

| 类别 | 符号 | 位置 |
|---|---|---|
| 版本记录 | `CURRENT_RELEASE`（version/versionCode/date/title/features） | app.js:982-1006 |
| 清单获取 | `fetchLatest()`（APK→`netCall("netGetUpdateAsync")`；浏览器→fetch） | :5094-5099 |
| 下载启动 | `startPageDownload(d)` → `dl = {channels,idx,fileName,digest,size,…}` → `beginChannel()` | :5166-5181/:5101-5152 |
| 进度轮询 | `startProgressPoll()`（800ms setInterval → `AndroidApp.updateProgress()`） | :5183-5284 |
| **下载按钮三态**（`#page-dl-btn.dataset.phase`） | `download` → `cancel`（下载/连接/校验中）→ `install`（done） | :5345-5388 |
| 校验/完成文案 | `"正在校验文件（大小 + SHA-256）…"` / `"下载完成（已验 SHA-256），点击安装即覆盖升级"` | :5255/:5262 |
| 更新弹窗 | `showUpdateBanner`（`#upd-dialog` 居中卡片，双按钮 `#ud-go`/`#ud-later`）/ `dismissUpdateBanner` | :6214-6289 |
| 自动弹四闸 | `updAutoAllowed(d)`：在场/下载中/版本页前台/处置钉（kv `updActedCode`/`updActedVer` 双写码优先） | :5969-5990 |
| 统一入口 | `updNotifyFound(d,latest)`（版本页前台就地渲染；下载中排队） | :6063-6092 |
| 开屏互斥排队 | `updShowOrDefer` / `splashTipOccupying` | :6027-6053 |
| 静默检查 | `silentUpdateCheck()`（600ms）+ `updRetryKick()`（12s/30s 两轮） | :6139-6191 |
| 缓存直弹 | `updCacheRead/Write/Clear`（kv `updFound`） | :6115-6134 |
| 启动接续 | 在途接续必须先于零层直弹（:6973-6976 时序铁律；`updateProgress` state∈connecting/running/verifying → 复位取消按钮 + 重启轮询） | :6977-6997 |
| 版本判定 | `updCodeOf`/`updNewerThanApp`/`updNewerManifest`（码优先）；`app.js:5315` 无码才 `cmpVer` | :4895-4909/:5315 |

### 8.3 原生侧状态机（WebUiBridge.UpdateDownload）

- `state ∈ idle/connecting/running/verifying/done/failed`（@Volatile）；`cancelReason ∈ ""/"user"/"watchdog"`。
- `start(urlsJson,digest,size)`（:2278-2460，@Synchronized）：参数校验瞬时返回（**JavaBridge 零 IO**）→ `Dispatchers.IO` 两轮全链重试（完整性失败不重试 :2388）→ `MirrorRoutePlanner.order` → `UpdateDownloader.download` → 进度回调置态 → done；看门狗协程每秒巡检（:2444-2457）。
- `progressJson()`（:2474-2490）：state/bytes/total/percent/speed/source/sourceIndex/sourceCount/resuming/switching/err。
- 桥纪律：`@JavascriptInterface` 跑在唯一 JavaBridge 线程——同步方法只准内存读+TTL 缓存（`runBridge` 3s 上界）；`netCb` UI 线程 evaluateJavascript 回调（`window.__netCb`）。

### 8.4 日志关键词

| 字面量 | 位置 |
|---|---|
| `"🔔 发现新版本 v$ver（顶部横幅已提示，下载见「版本」页）"`（kind=update_found） | WebUiBridge.kt:1996 |
| `"已有下载任务进行中"` / `"下载链接为空"` / `"当前没有进行中的下载"` | :2280/:2003/:2014 |
| `"WebView renderer gone (crashed=…, resumed=…) → recreate now/defer to next resume"`（TAG=AdShield，**渲染器死亡权威信号**） | MainActivity.kt:282-287 |
| `"Update check failed (${kind})"` / `"Update download failed"` / `"Update download watchdog: connecting stalled >30s, cancelled"` | WebUiBridge.kt:1978/:2434/:2424 |
| `"⚙️ $label → 开/关"`（kind=config_changed） | :353 |
| app.js 无 console.* 调用（H5 用户可见日志全走 toast） | — |

### 8.5 排查步骤（"更新弹窗/按钮异常"）

1. 弹窗不弹 → 检查四闸 `updAutoAllowed` + 处置钉（用户已点过"以后再说"则本版本不再自动弹——不是 bug）+ 开屏互斥排队 + 启动接续时序（:6973-6976）。
2. 版本页数据空 → `CURRENT_RELEASE` 被未闭合注释吞掉（v7.6.1 死因，`scripts/check-appjs.sh` 关键符号断言防线）。
3. "?"冻结/点击全无响应 → `onRenderProcessGone`（MainActivity.kt:274，在场则自动重建；僵尸页 = 该钩子被移除）或 JavaBridge 阻塞（§5.8）。
4. 按钮状态与实际下载不符 → `updateProgress` 轮询链（800ms）与启动接续（:6977-6997）。
5. 官方 Skill 参与面：H5 侧无官方 Skill 覆盖（靠本模块 + check-appjs.sh + e2e-www）；Compose 侧性能问题可引 `jetpack-compose-performance`。

### 8.6 测试入口

`scripts/check-appjs.sh`（四层闸：语法解析 / catch-all stub 顶层执行 / 关键符号断言 NEED 14 项 / window.confirm 禁令）；E2E：`skip-ad-v8/scripts/e2e-www/server.mjs`（bun 3099 端口注入 `stub-bridge.js`，控制面 `window.__e2e`：manifest/failUpdate/respondDelayMs/progressOverride…）；真机验证（表单/弹窗/键盘类必做）。

### 8.7 相关历史问题

v7.6.1 版本记录空（未闭合注释吞 CURRENT_RELEASE）；启动接续时序铁律（updDlActive 闸被架空事故）；开关回弹三层修复（setStateBool 写后强刷 + 无条件 __stateCb）；v2.1.45 真机形态回归（stub 绿 ≠ 真机绿）。

## 模块 9：用户反馈、设备日志和 Issue 流程

### 9.1 改前必读

`upload/FeedbackRecord.kt`（126 行，记录头 schema v2）、`upload/FeedbackReport.kt`（368 行，§1-6 报告构建）、`upload/FeedbackLogs.kt`（372 行，72h 自动上传决策）、`upload/UserFeedback.kt`、**`network/FeedbackUploader.kt`（506 行，注意在 network/ 包）**、`network/FeedbackReplies.kt`（416 行）；脚本（仓库根）`scripts/issue-gardener.mjs`、`scripts/parse-feedback-reports.mjs`、`scripts/gen-replies-json.mjs`、`scripts/push-extras-branch.sh`；`docs/ISSUE-SCHEMA.md`（89 行）。

### 9.2 反馈三通道与 72h 触发链

- **三通道**（`FeedbackUploader.kt`）：① `createIssue(rawTitle, rawBody, checkRateGate)`（:158，15s 客户端频控；自动通道传 false）② `updateIssue(number,...)`（:227，先 lookupIssue GET；**Closed 原地 PATCH 归档不转新建**；404/410 → Gone 转新建）③ `putDeviceLogFile(shortId, title, rawBody)`（:324，`PUT {RepoApi}/contents/logs/<短设备号>.md`，`branch="device-logs"`；409/422 重取 sha 重试一次）。
- **通道选择**（`FeedbackLogs.autoUploadOnce` :222-326）：内容签名相同 → Skipped；**首选 device-logs 文件通道**（不受 issue 创建限流约束）→ Failed 回退 PATCH → Gone/CreateNew；403/429 → 6h 限流退避地板。
- **72h 触发**：`App.kt:351-360` 每 30 分钟巡检（亮屏门 + `enableAutoLogUpload` + 距上次 ≥72h + 服务在跑）→ `claimAutoUploadAttempt`（预占防重传风暴）→ `FeedbackReport.buildWithStats` → 三通道。
- **记录头**（`FeedbackRecord.kt`）：`<!-- skip-ad-record:{"schema":2,"type":"engine-log|feedback","device":"8位hex","model":…,"android":…,"sdk":…,"ver":…,"code":…,"ch":"72小时自动|手动上传|意见反馈","at":"ISO"} -->`——键序恒定、追加字段只能追加不可改序；`HISTORY_CAP=12`。
- **回复三级链**（`FeedbackReplies.kt:85-115`）：① Gitee extras 分支 `replies/<device>.json`（国内直连）→ ② GitHub raw extras 分支 → ③ GitHub Search（`q="$device in:body repo:... is:issue"`）→ 官方答复判定 `author_association ∈ {OWNER,COLLABORATOR,MEMBER}`（:415）；404 = 无记录正常态；5min memo。
- **回复排序键三级归一**（app.js:6743-6749 `fbrNormAt`）：`atMs`（epoch 毫秒）> 数字 at > `Date.parse(ISO)`——旧版 ISO 字符串直接做减法 = NaN 乱序（修复后必须保持）。

### 9.3 日志关键词

| 字面量 | 位置 |
|---|---|
| `"内置令牌不可用"` / `"内置令牌无效（401）"` / `"提交过于频繁，请稍候重试"` | FeedbackUploader.kt:167/196/172 |
| `"触发 GitHub 二级限流或权限不足（403）"` / `"GitHub 限流（429）"`（rateLimited=true） | :200/:204 |
| `"Issue 编号无效: $number"` / `"Issue #$number 不存在或已删除"` / `"存量 Issue 状态异常（${reason}）"` | :239/:248/:251 |
| `"文件版本冲突（$status）"` / `"设备号异常: $shortId"` | :371/:332 |
| `"无新内容,跳过自动上传"` / `"auto feedback saved to device-log: …"` / `"device-log channel failed: …，回退 Issue 通道"` / `"归并 Issue 不可用，转新建"` | FeedbackLogs.kt:230/249/253/284 |
| `"设备号不可用，无法归并你的反馈"` / `"源返回 $status"` / `"GitHub 限流（$status）…"` / `"GitHub 认证不可用"` | FeedbackReplies.kt:88/156/232/236 |

### 9.4 排查步骤（"点击反馈没反应"/"回复看不到"）

1. grep `"内置令牌不可用"`/`"401"` → 内置提交令牌失效（轮换窗口期）→ BLOCKED 待 `rotate-app-token`。
2. grep `403/429` → 二级限流 → 6h 退避 + 检查是否有机制推高创建量（§5.7 天花板纪律）。
3. grep `"device-log channel failed"` → 文件通道失败回退 Issue 通道（用户侧仍会成功，属正常降级）。
4. 回复不刷新 → ① 答复后是否重跑 `gen-replies-json.mjs` + `push-extras-branch.sh`（**发布铁律**）② `fbrNormAt` 排序键回归 ③ 5min memo（force 强拉）④ Gitee 404 = 该设备无回复正常态。
5. 诊断 Issue 内容 → 先解析记录头（schema/type/device/ver/code/ch），**标题方括号版本 ≠ 客户端版本，必须交叉验证正文记录头**；按版本切片统计（≥80% 集中旧版 → 升级引导策略）。

### 9.5 测试入口

`upload/FeedbackUploadE2eTest`（E2E_UPLOAD=on 才真实建 Issue；**脱敏断言常跑**：手机/身份证18/邮箱/IPv4）、`upload/FeedbackConsolidationTest`、`upload/FeedbackReportChecks`、`upload/DeviceLogFileChannelTest`（logs/<短设备号>.md 契约）、`network/FeedbackRepliesTest`（filterIssues/pickOfficialReplies/okJson）。

### 9.6 相关历史问题

v8.2.7 [新版本通知] Issue 洪水（100 条垃圾）；833 触线实测（限流天花板定案）；v2.1.5 device-logs 文件通道引入（根治 issue 限流）；回复排序 NaN 乱序（fbrNormAt 修复）；v2.1.10 第四次令牌轮换。

## 模块 10：v7 Java 与 v8 Kotlin 升级兼容

### 10.1 改前必读

v7：`android-app/src/com/zai/adshield/`（根 10 文件 + core/ 22 文件；升级链相关 `UpdateManifest.java`（400 行）、`Downloader.java`（359 行）、`Net.java`（455 行）、`KeepAliveReceiver.java`、`core/UpdateHosts.java`（155 行）、`MainActivity.java` Bridge（37 桥方法）+ `android-app/assets/www/app.js`（v7 独立 H5）。
v8 侧兼容件：`network/UpdateClient.kt` 的 `RESTART_LADDER`（:134）与 `candidateTags`（:109-127）；救援 tag `v7.16.0`/`v6.0.1`（指向 v8.3.0 发布提交 9303572，树内清单 8.3.0/89400——CLAUDE.md §十八.4，**永久保留**）；`docs/release-evidence-v210.md`/`v830.md`。

### 10.2 升级兼容矩阵（各代客户端 × 通道）

| 客户端代 | versionCode 段 | 检查更新通道 | 附加机制/缺陷 |
|---|---|---|---|
| v7.15.x Java（存量） | ≤86400 | ① raw@main ② jsDelivr 四域 @main（UpdateHosts.orderedMainHosts）③ @tag 探测（候选 = 步长内 4 tag，**救援 tag v7.16.0/v6.0.1 落点**）④ GitHub API 兜底 | **cmpVer 名字闸缺陷**（app.js:924）：合流正确取 max code，但 JS 显示闸对 "2.1.45 vs 7.15.14" 判"已是最新"——**探得到说不出**，最终升级依赖救援 tag 树（名字 8.3.0 > 7.15.x 过闸）或 @main 不可达窗口；`codeFromTag` 公式（:342-347，`p0*10000+p1*1000+p2*100`）对 8.0.7+/v2.1.x 全盲（API 兜底形同瞎掉）；下载白名单 isReleaseHost 仍含死道（UpdateHosts.java:134/136）；安装前 SHA-256 全量闸（Downloader.verifyDownloadedFile :295-333，失败删档拒装） |
| v8.0.x Kotlin（存量） | 87100-88100 | v8 架构全通道 + **kilo 仓兜底**（AppLinks.kt:31-34 StableUpdateLegacy/Raw） | 发布时 kilo/update/latest.json 手动同步（scripts/sync-kilo-manifest-*.mjs，**无 CI 强制**）——漏同步 = 探不到新版 |
| v2.1.x（现行） | 89xxx-97700 | v8 全通道 + RESTART_LADDER @tag 补位 + 死道剪除 | 码优先双轨制（原生 versionCode 内联比较 + JS updCodeOf）；相内全等 + 相间合流 |

### 10.3 v7 更新链调用关系

```
[H5] #btn-check-update → fetchLatest() → netCall("netGetUpdateAsync")
 → MainActivity.Bridge.netGetUpdateAsync (MainActivity.java:960)
  → UpdateManifest.fetchLatestUpdate (UpdateManifest.java:69，synchronized 单飞 + 10min 缓存)
      ├─① fetchManifest(RAW_MAIN :173) ② fetchJsdelivrMain(:242) ③ @tag (:258, candidateTags :350) ④ Net.latestRelease(:264)
      └─ 取 versionCode 最大 → pageJson(:273) → 镜像拼装（apkMirrors 优先；否则 cdnApkUrl 根 dist/ 合成 + ghfast/gh-proxy :303-316）
 → JS manifestToPage (app.js:719) → isNewer = cmpVer(...) (app.js:924 ← **显示闸缺陷**)
 → startUpdateDownload → Downloader.start(:53)（hostAllowed 白名单 → DownloadManager）
 → phase=install → installUpdate (MainActivity.java:1025) → Downloader.install(:190)
      SHA-256 闸(:295) → AdSkipService.preserveStateForUpdate(:729，安装前 commit 落盘 + 预排 +25s 闹钟)
      → ACTION_VIEW 拉起安装器(:230-234)
 → MY_PACKAGE_REPLACED → KeepAliveReceiver(:61) → "📦 覆盖安装完成" → SmartRevive 踢链
```

### 10.4 排查步骤（"老版本用户收不到更新"）

1. 确定用户客户端代与 versionCode（记录头 code 字段或让用户看版本页）。
2. v7 用户"已是最新" → **先查根清单最新版名**：≥v2.1.0 时这是 cmpVer 缺陷的确定表现（非网络问题）→ 处置：引导用户到 Releases 手动下载 / 依赖救援 tag；修复方向属 v7 冻结线治理（不动 v7 则只做引导）。
3. v8.0.x 用户探不到 → **查 kilo 仓清单是否同步**（发布时漏推是已知复发面）。
4. v2.1.x 用户步长问题 → 对照 `candidateTags`/RESTART_LADDER 测试（`UpdateClientResolutionTest` :324-363）。
5. 检查清单产物链：`update/latest.json`（根，权威）与 `skip-ad-v8/update/latest.json`、`dist/latest.json` 副本是否分歧（**当前副本停更于 97500，无消费代码，P3**）。
6. 版本发布六通道抽检 + `scripts/check-version-record.py`（注意：该闸只看 v8 线与根清单，**v7 的 CURRENT_RELEASE 滞后一版不在检查面**——v7 侧 7.15.13 vs 清单 7.15.14 即此表现）。

### 10.5 日志关键词

| 字面量 | 位置 |
|---|---|
| `"📦 覆盖安装完成（v…）"` | KeepAliveReceiver.java:142 |
| `"🔌 服务被系统解绑（非手动关闭）→ 保留实例等待重绑…"` | AdSkipService.java:1377 |
| `"⚠️ 无障碍登记被移除（清理后台/覆盖安装/厂商省电管控或手动关闭所致）…"` | AdSkipService.java:1654 |
| `"多源均不可达（…）——请稍后重试，也可到 GitHub Releases 页手动查看"` | UpdateManifest.java:138 |
| `"下载链接不在允许的发布通道内"` / `"下载链接必须为 https"` | Downloader.java:65/:64 |
| `"安装包校验失败（…）已删除，请重新下载"` / `"SHA-256 不符"` / `"大小不符（实际 … ≠ 发布 … 字节）"` | Downloader.java:214/:322/:310 |
| `"已是最新版本 · "`（v7 cmpVer 缺陷的显示产物——**v7 存量卡死信号**） | android-app/assets/www/app.js:937 |
| v8 升级链字面量 | 见模块5/6 表 |

### 10.6 测试入口

v7：`android-app/run-tests.sh`（test-host 桩 + 28 测试类；升级链相关 `UpdateHostsTest`）；`scripts/device-tests/` 真机侧。
v8：`UpdateClientResolutionTest.kt`（候选 tag 阶梯 :324-345、重启阶梯覆盖 :347-363、Release 正文显式码行 :365-387）；`scripts/check-version-record.py`（三方一致硬闸）。

### 10.7 相关历史问题

v2.1.13 步长锁死召回（快路径废除）；救援 tag 保留定案（CDN 陈旧字节回放不可控 → 已删 tag 名不可复用）；kilo 漏同步复发；v7.15.1 三面全崩（GitHub API 401 历史）；清理脚本误删 v2.1.0/v6.0.1 tag 事故（CLAUDE.md §十八）。

---

## 附：诊断工具速查

| 需求 | 命令 |
|---|---|
| 用户日志全文检索 | 在用户导出日志/Issue 正文/设备日志文件里 `grep -n "<关键词>"`（关键词见各模块表） |
| 引擎事件批量归因 | `scripts/parse-feedback-reports.mjs`（ETL 记录头 + §1-6 报告段） |
| Issue 批量扫描切片 | `scripts/release-tmp/scan-12h-*.mjs` 系（历史模板，按版本切片统计） |
| 清单一致性 | `python3 scripts/test_update_manifest.py` + `python3 scripts/check-version-record.py` |
| APK 验签 | `python3 scripts/apk_cert.py <apk>` / `apksigner verify --print-certs` |
| H5 语义闸 | `bash scripts/check-appjs.sh` |
| 引擎回归 | `./gradlew :gkd-app:matchingRegression` |
| 网络域回归 | `./gradlew :gkd-app:jvmTest --tests "li.gkd.app.network.*"`（分批） |
| 订阅域回归 | `./gradlew :gkd-app:jvmTest --tests "li.gkd.app.subscription.*"` |
| 官方 Skills 更新 | `android skills update --project=.` |
