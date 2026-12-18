# Skip-Ad ↔ GKD 源码映射表（module-mapping.md）

> **定位**：诊断与修改 Skip-Ad 引擎域代码时，查本表得到"Skip-Ad 文件 X 对应上游哪个文件、差异是什么、差异为什么存在"，是强制源码对照流程（SKILL.md §三.7）第三步的作业面。
> **基准**：GKD 上游 `301e7e0a`（v1.13.2）↔ Skip-Ad `rust/core` 工作区（gkd 核心代码与 main 一致；差异全部实测于 2026-12-18，方法 `diff -rq` 逐目录 + 关键文件逐行）。
> **路径约定**：上游快照位于 `references/gkd-snapshot/`，本地工程位于 `skip-ad-v8/`，两者**目录同构**。下表 `CM:` = `gkd-app/src/commonMain/kotlin/li/gkd/app/`，`AM:` = `gkd-app/src/androidMain/kotlin/li/gkd/app/`，两侧相同。"同路径"= 快照内该相对路径原样存在于 skip-ad-v8 下。
> **差异五源分类**：**A** 直接继承（本地未改）｜**B** 在上游基础上修改（叠加/改造）｜**C** Skip-Ad 新增（上游无对应）｜**D** 上游已改未同步（**当前恒为零**——上游在基线 2026-11-13 后零提交）｜**E** 有意设计差异（不是 Bug）。
> **纪律**：新增行必须带实测证据（diff 输出或文件清单），禁止凭记忆添加；无法确认的标 `NEED_MORE_EVIDENCE`。上游快照更新后必须重跑 §三 各域 diff 并更新本表。

---

## 一、模块级总表（先看全景）

| 域 | 上游位置（快照内） | Skip-Ad 位置 | 分类概况 | 实测差异（2026-12-18） |
|---|---|---|---|---|
| gkd-selector 选择器引擎 | `gkd-selector/`（38 文件） | 同路径 | **A（全量）** | **逐字节一致（100%）**，选择器语义仲裁时本地源码即上游真身 |
| gkd-aidl Binder 协议 | `gkd-aidl/` | 同路径 | A（全量） | 逐字节一致 |
| gkd-hidden-api 隐藏 API 桩 | `gkd-hidden-api/` | 同路径 | A（全量） | 逐字节一致 |
| gkd-a11y-fixture 测试夹具 | `gkd-a11y-fixture/` | 同路径 | A（全量） | 逐字节一致（上游 `AGENTS.md` 未带入，无代码影响） |
| gkd-db 数据库 | `gkd-db/`（schema 1–19） | 同路径 | A 大部分 + B 7 文件 + C 3 项 | 修改：`AppDb.kt`/`Db.kt`/`Db.android.kt`/`ActionLog.kt`/`RuntimeRecordStore.kt` + 2 测试；新增：**schema 20.json**、`EngineEventLog.kt`、`EngineEventLogStoreChecks.kt` |
| matching 引擎（gkd-app 内） | `CM: matching/` + `AM: matching/` | 同路径 | A 大部分 + **B 10 文件** + C 2 文件 | commonMain 修改 6 + androidMain 修改 4 + 新增 `GlobalRuleAudit.kt`/`RuleStateSelfHeal.kt` |
| service 服务 | `AM: service/`（24 文件） | 同路径（**24 文件全保留，无裁剪**） | A 19 + B 5 | 修改：`A11yService.kt`/`DebugService.kt`/`EventService.kt`/`OverlayWindowService.kt`/`TrackService.kt`；Manifest 注册两侧一致（Skip-Ad 另增产品组件 `PrivilegeServiceActivity`） |
| subscription 订阅 | `CM: subscription/` | 同路径 | A 大部分 + B 3 + **C 7 文件** | 修改：`RawSubscriptionParser.kt`/`SubscriptionDefaults.kt`/`SubscriptionRepository.kt`；新增 7 文件见 §三.7 |
| rule 规则管理 | `CM: rule/`（27 文件） | 同路径 | A 25 + B 2 | 修改：`GlobalRule.kt`（own_app 自身界面不生效闸）、`RuleGroupConfigService.kt`（批量应用闸）；新增测试 `GlobalSelfExclusionTest.kt` |
| record/结果记录与诊断 | `CM: record/` 等 | 同路径 | **C 为主** | 新增 `record/` 8 文件（触发→结果证据链体系，上游只有动作日志） |
| network 更新/反馈 | `CM: network/` | 同路径 | **C 为主 + B 5** | 新增 `UpdateDownloader.kt`/`MirrorRoutePlanner.kt`/`FeedbackUploader.kt`/`FeedbackReplies.kt`/`UpdateCheckFailures.kt`；修改 `UpdateClient.kt` 等 6 文件 |
| gkd-android 壳 | `gkd-android/` | 同路径 | A 大部分 + B 18 + C 9 项 | 品牌化（图标/主题/strings/Manifest/a11y_info XML）+ 新增 `assets/`（H5 www + 内嵌订阅）、`jniLibs/`、mipmap 密度目录 |
| **gkd-app 合计** | 894 文件 | — | A 785（88%）+ **B 108** + **C 66**（产品面净新增；`diff -rq` 行级另含 5 行 rust/ 实验目录行，合计 71 行，2026-12-18 二轮复核修正口径） | 上游独有未带入仅 1 文件：`ui/subscription/SubsLinkDialogState.kt` |

> rust/ 目录（commonMain/androidMain/jvmTest/androidHostTest 各 source set 下的 `li/gkd/app/rust/`）属**已停止的 Rust 实验线**（分支 rust/core），不属于 v8 产品线（main）与上游的差异面，映射与对照时**排除**。

---

## 二、重点文件级映射（14 项必查 + 引擎核心补充）

> 每项十要素：上游位置/本地位置/关键方法/分类/当前差异/差异原因/项目独有行为/证据来源。"上游位置"省略 `references/gkd-snapshot/` 前缀，"本地位置"省略 `skip-ad-v8/` 前缀。

### M1. gkd-selector（选择器引擎，用户重点 1）

- **上游**：`gkd-selector/src/commonMain/kotlin/li/gkd/selector/`——`Selector.kt`（:13 类声明，:89 `compile(source)`）、`FastQuery.kt`、`syntax/`（语法解析）、`property/`（属性求值，含 `getChild`）、`relation/`（`<`/`>`/`<<n`/`-`/`+` 关系算子）、`engine/SelectorProgram.kt`（执行程序）
- **本地**：同路径，**逐字节一致**（`diff -r` 零输出，2026-12-18 实测）
- **关键方法**：`Selector.compile(source: String): SelectorCompileResult` → 语法解析 → `SelectorProgram` 执行 + `FastQuery` 快路径值模型（Id/Vid/Text；**系统 API `findAccessibilityNodeInfosByText` 的调用点在 gkd-app 的 `A11yQueryContext.getFastQueryNodes`（B 类文件，:228），不在 gkd-selector 内**）；`match(node)` 锚定链中最右节点
- **分类**：**A（全量 38 文件）**
- **当前差异**：无
- **差异原因**：选择器语义是规则兼容性的根基，纪律性不改动（CLAUDE.md §二十八.2"用户规则只走 GKD 构件"）
- **项目独有行为**：无；语义问题可直接引本地 gkd-selector 源码作答（即上游真身），CLAUDE.md §四十三.1 的语义实证（`A < B` 直接子、`A > B` 祖先、`<n` 索引系数、`@` 目标标记、`*` 通配段）全部出自这套代码
- **证据**：`diff -r` 实测；reports/skill/PROJECT-GKD-SOURCE-MAPPING.md §四

### M2. gkd-aidl（用户重点 2）

- **上游**：`gkd-aidl/`；**本地**：同路径逐字节一致；**分类 A**。Binder 协议（无障碍服务与客户端进程间通信契约）。**项目独有行为**：无。**证据**：diff 实测。

### M3. gkd-hidden-api（用户重点 3）

- **上游**：`gkd-hidden-api/`；**本地**：同路径逐字节一致；**分类 A**。隐藏 API 桩（`createVirtualDisplay` 等系统 API 的编译期声明）。**项目独有行为**：无。**证据**：diff 实测。

### M4. gkd-a11y-fixture（用户重点 4）

- **上游**：`gkd-a11y-fixture/`；**本地**：同路径逐字节一致（上游目录内 `AGENTS.md` 一份说明文件未带入，无代码影响）；**分类 A**。无障碍测试夹具（虚拟节点树/虚拟无障碍环境，jvmTest 依赖）。**项目独有行为**：无。**证据**：diff 实测。

### M5. gkd-db（用户重点 5）

- **上游**：`gkd-db/`——`src/commonMain/kotlin/li/gkd/db/`（`AppDb.kt`、`Db.kt`、`ActionLog.kt`、`RuntimeRecordStore.kt`）、`src/androidMain/kotlin/li/gkd/db/Db.android.kt`、`schemas/li.gkd.db.AppDb/1.json–19.json`
- **本地**：同路径 + `schemas/…/20.json` + `EngineEventLog.kt` + `EngineEventLogStoreChecks.kt`（测试）
- **关键方法**：Room 装配（`AppDb`）、迁移链（schema 1→…→20）、`RuntimeRecordStore` 运行时记录读写
- **分类**：A 大部分 + **B 7 文件**（`AppDb.kt`/`Db.kt`/`Db.android.kt`/`ActionLog.kt`/`RuntimeRecordStore.kt`/`AppDbMigrationTest.kt`/`DatabaseStoreIntegrationTest.kt`）+ **C 3 项**（schema 20、`EngineEventLog.kt`、`EngineEventLogStoreChecks.kt`）
- **当前差异**：schema 19→20 新增 `engine_event_log` 表（触发记录页数据源，环形保留 1200 条）；B 文件接入 EngineEventLog DAO 与环形日志治理
- **差异原因**：产品层需要"触发→结果"证据链的持久化（上游只有 action_log）
- **项目独有行为**：`engine_event_log` 表与 `EngineEventLogWriter`；迁移测试 `AppDbMigrationTest` 已覆盖 19→20
- **证据**：`diff -rq gkd-db` 实测（2026-12-18）；CLAUDE.md §三十六.3

### M6. gkd-app（用户重点 6，模块级）

- **上游**：`gkd-app/`（KMP 应用核心，894 文件）；**本地**：同路径
- **分类**：A 785（88%）+ **B 108** + **C 71**（产品线；另有 rust/ 实验目录）；上游独有未带入 1 文件（`CM: ui/subscription/SubsLinkDialogState.kt`，删除意图未考据，NEED_MORE_EVIDENCE）
- **当前差异/原因**：B/C 分布见 §三 各域清单；核心差异面集中在 matching 引擎 10 文件、订阅仓库、network 产品层、record 证据链、ui/webui H5 桥
- **项目独有行为**：内嵌订阅体系（`EmbeddedSubscriptions`/`VendorSplashRules`/`CustomRules`）、H5 产品界面（`WebUiBridge.kt` + `assets/www/app.js`）、自建更新下载器、反馈三通道、检出归因体系——全部为 C 类产品层
- **证据**：`diff -rq gkd-app` 全量实测；reports/skill/GKD-UPSTREAM-SOURCE-ANALYSIS.md §四

### M7. gkd-android（用户重点 7，模块级）

- **上游**：`gkd-android/`（Android 壳：Manifest/res/渠道）；**本地**：同路径
- **分类**：A 大部分 + **B 18 文件** + **C 9 项** + 上游独有 1（`res/drawable/ic_launcher_foreground.xml`，被品牌图标替代）
- **当前差异**：B = 品牌化（`AndroidManifest.xml`、`proguard-rules.pro`、图标 `ic_launcher*`、`gkd_black/white.png`、主题 `themes.xml`/`colors.xml`、`strings.xml`（中英）、`a11y_info_privileged/standard.xml` 无障碍服务描述）；C = `assets/`（H5 www + `subscriptions/667.json5` 内嵌订阅快照）、`jniLibs/`、`mipmap-*hdpi…` 密度图标、`splash_mascot.png`
- **差异原因**：上游 AGENTS.md 模块分工铁律（gkd-android 只管 Manifest/res/渠道/签名/打包），Skip-Ad 遵守该分工，把产品 H5 与订阅资产放在 assets 符合上游划分
- **项目独有行为**：`applicationId = com.zai.adshield`（与 v7 同包名，覆盖升级生命线）；`REQUEST_INSTALL_PACKAGES` 永久保留
- **证据**：`diff -rq gkd-android` 实测；SKILL.md §4.3

### M8. MatchScheduleMachine（调度决策机，用户重点 8）

- **上游**：`CM: matching/MatchScheduleMachine.kt`（385 行；:110 `class MatchScheduleMachine`，:114 `fun apply(command: MatchScheduleCommand, now: Long): List<MatchScheduleEffect>`——20 种命令的调度状态机）
- **本地**：同路径（392 行）
- **分类**：**B-微**（diff 11 行）
- **当前差异**：细节适配（决策语义与上游保持一致）
- **差异原因**：为 Skip-Ad 检出归因/补偿扫描等叠加层提供决策机挂点，不改决策逻辑本身
- **项目独有行为**：无独立行为面（改动服务于 AndroidMatchHost 叠加层）
- **证据**：diff 逐行量化（reports/skill/GKD-UPSTREAM-SOURCE-ANALYSIS.md §4.2）；上游行号本表实测

### M9. MatchCoordinator（命令分发，用户重点 9）

- **上游**：`CM: matching/MatchCoordinator.kt`（731 行；:36 `class MatchCoordinator`，:262 `fun request(key, block: suspend MatchWork.() -> Unit)`）
- **本地**：同路径（739 行）；**分类 B-微**（diff 10 行）
- **当前差异**：命令分发与效果执行的细节适配
- **项目独有行为**：无独立行为面
- **证据**：同上

### M10. RuleQuery（规则查询，用户重点 10）

- **上游**：`CM: matching/query/RuleQuery.kt`（142 行；注意：**不是类**，是 `interface RuleQueryNodes<N>` + 顶层 `suspend fun <N : Any> queryRules(work, activity, nodes, source, forced, isCurrent, schedule, correctApp, completed, execute, observed)`——MatchDelay 调度 → `activity.currentRules` 逐条评估）
- **本地**：同路径（150 行）；**分类 B-微**（diff 8 行）
- **当前差异**：前台冲突取消（`foreground_conflict`）等
- **项目独有行为**：前台冲突取消语义（本地扩展）
- **证据**：diff 实测；module-diagnostics.md 模块 2 调用链（本地 `RuleQuery.kt:26` 即 `queryRules`）

### M11. AndroidMatchHost（宿主核心，用户重点 11）

- **上游**：`AM: matching/AndroidMatchHost.kt`（1035 行；:89 `class AndroidMatchHost(service: AndroidAutomationSession)`，:217 `fun onA11yEvent(event: AccessibilityEvent?)`）
- **本地**：同路径（1353 行）；**分类 B（最大单文件改动面，diff 354 行）**
- **当前差异**：检出归因（detectChannel 10 通道）、补偿扫描（`scheduleFloorCompensation`，v2.1.45 地板补偿）、闸门细化、无规则早退
- **差异原因**：功耗治理（v2.1.38 三阶）与检出延迟根治（v2.1.45，896→468ms）的主战场；**任何"回退引擎"操作禁止笼统进行，须精确到本文件 diff 清单**
- **项目独有行为**：检出通道归因、稳态补偿扫描、陈旧窗口护栏（:621-666）
- **证据**：diff 实测；CLAUDE.md §五十一/§五十四；module-diagnostics 模块 2

### M12. MatchTimingPolicy（时序策略，用户重点 12）

- **上游**：`CM: matching/input/MatchTimingPolicy.kt`（**26 行，8 个常数**：`contentMergeMillis=100`/`foregroundRetryMillis=100`/`foregroundWaitMillis=3000`/`rootWaitMillis=500`/`followUpMillis=300`/`followUpWindowMillis=3000`/`pageSettleMillis=5000`/`serviceHandoffMillis=1000`，附 require 范围校验）
- **本地**：同路径（63 行）；**分类 B（叠加）**
- **当前差异**：**上游 8 常数全部保留且默认值一致**；本地追加 3 个自有时序面——`settledContentFloorMillis=800`（稳态内容地板）、`settledFollowUpMillis=500`（稳态节拍 → 稳态页 ≤2/s）、`splashFastWindowMillis=1500`（仅序列化兼容保留）
- **差异原因**：功耗三红线的载体（SKILL.md §5.9）；**上游没有这 3 个时序面——回退它们之前无需对照上游（上游无对应物）；改 8 个继承常数前必须 diff 上游**（CLAUDE.md §五十四.3 精确化）
- **项目独有行为**：稳态地板/稳态节拍/开屏快窗三面
- **证据**：两侧文件全文对照实测（2026-12-18）；module-diagnostics §2.3

### M13. SubscriptionEditor（订阅编辑 DSL，用户重点 13）

- **上游**：`CM: subscription/SubscriptionEditor.kt`（311 行；:44 `mergeApp`、:60 `appendAppGroups`、:80 `updateCategory`、:138 `appendGlobalGroup`、:181 `replaceAppGroup`，另有 `validateGroupNames` → `RuleNameDuplicate` 拒绝重复组名）
- **本地**：同路径，**逐字节一致**（md5 `d724e680001068957717cf1399e4976a` 两侧相同，2026-12-18 实测）；**分类 A**
- **当前差异**：无
- **差异原因**：订阅合并/编辑语义必须与 GKD 生态完全一致（社区订阅可直接消费）
- **项目独有行为**：无
- **证据**：md5 实测；CLAUDE.md §二十八.2

### M14. SubscriptionInputParser（订阅解析，用户重点 14）

- **上游**：`CM: subscription/SubscriptionInputParser.kt`（178 行；:11 `class SubscriptionInputParser`，:15 `parseApp()`、:23 `parseAppGroups`、:34 `parseAppGroup(expectedAppId)`、:43 `parseGlobalGroup()`）
- **本地**：同路径，**逐字节一致**（md5 `235863b8d4a25deef2baf2c5cd356a4e` 两侧相同）；**分类 A**
- **当前差异**：无；**项目独有行为**：无
- **证据**：md5 实测；"用户规则只走 GKD 构件"纪律的物理基础

### M15–M22. 引擎核心补充（12 文件差异面的其余部分）

| # | 文件 | 上游→本地行数 | 分类 | 差异与项目独有行为 | 证据 |
|---|---|---|---|---|---|
| M15 | `CM: matching/input/MatchInputs.kt` | 345→414 | **B（diff 77）** | 事件输入裁决 8 种：稳态地板/开屏保护窗合并/自应用事件闸 `own_app_event`——功耗治理与检出优化主战场；`MatchInputStream.acceptAccessibility` + `MatchInputReducer.acceptEvent` | diff 实测；module-diagnostics 模块 2 |
| M16 | `AM: matching/query/A11yQueryContext.kt` | 769→794 | **B（diff 39）** | 节点缓存 TTL 治理史（1s/2s→1.5s/3s→回滚 1s/2s，v2.1.34/38/45 三轮）；节点读取/缓存/清理由 `clearNodeCache`/`clearOldAppNodeCache`/`getA11Root`/`getFastQueryNodes` 等承载——**缓存 TTL 常数是上游对照第一优先对象** | diff 实测；CLAUDE.md §五十一 |
| M17 | `AM: matching/action/ActionPerformer.kt` | 339→426 | **B（diff 145）** | 特权 tap 三态降级（privilege.tap→IOException 不判负→a11y 手势补发，v2.1.43 #2870）、短手势 ≥150ms 注册下限（#2921）、动作结果 outcomeReason 细化；`suspend fun perform` **上游 :32 / 本地 :94**（B 类 diff 致行号漂移，module-diagnostics §2.2 用本地 :94） | diff 实测；module-diagnostics 模块 2 |
| M18 | `AM: service/A11yService.kt` | 268→294 | **B（diff 26）+ 局部 E** | 连接编排细化、EngineEventLogWriter/flush 钩子；**本地独有 `override fun onKeyEvent`（本地 :112，上游无此方法）——按键消费制是 Skip-Ad 有意设计（v2.1.7 定案，超越上游广播方案），E 类**；上游 :99 `onAccessibilityEvent`/:213 `onServiceConnected` 两侧同构 | 两侧 rg 实测（2026-12-18）；SKILL.md §5.9 |
| M19 | `CM: matching/input/MatchEventDecision.kt` | — | **B** | 事件裁决决策结构微调（本次实测补入，审计报告未逐一划分） | diff 实测 |
| M20 | `AM: matching/input/AndroidForegroundState.kt` | — | **B** | 静默重入复位（`REENTRY_RESET_SILENCE_MILLIS=10s`，v2.1.38）——前台语义改动先画触发矩阵 | diff 实测；SKILL.md §九.7 |
| M21 | `CM: subscription/SubscriptionRepository.kt` | 808→984 | **B（diff 178）** | 内嵌种子 667/`removedSeeds` 迁移/本地订阅 `#−2` 保障/VendorSplashRules 批次挂载点——产品层订阅仓库 | diff 实测 |
| M22 | `CM: matching/action/A11yGestures.kt` + `CM: model/GkdAction.kt` | — | **B** | 手势回调 10s 兜底；GkdAction.outcomeReason 扩展（v2.1.45 检出归因字段） | diff 实测 |

---

## 三、各域逐文件差异清单（实测精确版，2026-12-18）

> 本节填补审计报告（reports/skill/PROJECT-GKD-SOURCE-MAPPING.md §十二）遗留的 NEED_MORE_EVIDENCE 项。全部为 `diff -rq` 实测输出，排除 `build/` 产物目录。

### 3.1 gkd-selector / gkd-aidl / gkd-hidden-api / gkd-a11y-fixture

零差异（逐字节一致）。

### 3.2 gkd-app commonMain matching/（6 修改，其余 A）

`MatchCoordinator.kt`｜`MatchScheduleMachine.kt`｜`input/MatchEventDecision.kt`｜`input/MatchInputs.kt`｜`input/MatchTimingPolicy.kt`｜`query/RuleQuery.kt`
（`input/` 其余文件 `MatchEventQueue.kt`/`ForegroundTracker.kt` 等与上游一致 = A；`query/` 其余 `RuleSelectorMatcher.kt`/`MatchNodeReader.kt`/`MatchQueryIncomplete*.kt` = A——节点获取遍历是引擎里最"上游原生"的部分，已知 MatchNodeReaderTest 沙箱 flaky 基线位于双方共同实现上）

### 3.3 gkd-app androidMain matching/（4 修改 + 2 新增，其余 A）

修改：`AndroidMatchHost.kt`｜`action/A11yGestures.kt`｜`action/ActionPerformer.kt`｜`query/A11yQueryContext.kt`
新增（C）：`GlobalRuleAudit.kt`（全局组健康审计，#2709 型显性化）｜`RuleStateSelfHeal.kt`（规则状态自愈，5s 轮询）
（`AndroidAutomationSession(s).kt`、`query/A11yNodes.kt`、`query/MatchNodeReader.kt` 等 = A）

### 3.4 gkd-app androidMain service/（5 修改，24 文件全保留，无裁剪）

修改：`A11yService.kt`｜`DebugService.kt`｜`EventService.kt`｜`OverlayWindowService.kt`｜`TrackService.kt`
**修正审计结论**：上游 service/ 24 文件（含 TileService 家族 7 个）全部保留，Manifest 服务注册两侧一致；Skip-Ad 仅新增产品组件 `ui/PrivilegeServiceActivity`。"磁贴家族只保留一支"的说法不成立。

### 3.5 gkd-app commonMain subscription/（3 修改 + 7 新增，其余 A）

修改：`RawSubscriptionParser.kt`｜`SubscriptionDefaults.kt`｜`SubscriptionRepository.kt`
新增（C，产品层订阅体系）：`CustomRuleTester.kt`｜`CustomRules.kt`（583 行）｜`EmbeddedSubscriptions.kt`｜`SnapshotRulePicks.kt`｜`SubsCategoryControls.kt`｜`SubscriptionPatches.kt`｜`VendorSplashRules.kt`（1496 行）
**修正审计结论**：`SnapshotPickSupport.kt` 位于 `snapshot/` 目录（与 `SnapshotTreeRender.kt` 同域），不在 subscription/。

### 3.6 gkd-app commonMain rule/（2 修改，其余 A）

`GlobalRule.kt`（own_app 自身界面不生效闸——12h 日志实锤社区全局组误点自家 UI）｜`RuleGroupConfigService.kt`（批量应用闸）
新增测试（C）：`GlobalSelfExclusionTest.kt`

### 3.7 gkd-app 其他域（概要，产品层 C 为主）

- `record/`：新增 8 文件（`EngineSkipOutcomeTracker`/`EngineActionEffectTracker`/`EngineMatchMissRecorder`/`EngineEventLogWriter`/`EngineRuleFilterRecorder`/`EngineRateGate`/`EngineMessages`/`MatchLatencyStats`）——"动作→结果"证据链体系，上游只有"执行了动作"的日志
- `network/`：修改 6（`UpdateClient.kt` 517 行三相探测、`NewVersion.kt`、`NetworkClients.kt` 等）+ 新增 5（`UpdateDownloader.kt` 1377 行、`MirrorRoutePlanner.kt`、`FeedbackUploader.kt`、`FeedbackReplies.kt`、`UpdateCheckFailures.kt`）
- `snapshot/`：新增 `SnapshotPickSupport.kt`/`SnapshotTreeRender.kt`；`state/`：新增 `EngineRuntimeCounters.kt`
- `upload/`（整目录）、`ui/webui/WebUiBridge.kt`（2541 行）、`font/`、`data/`：C 类产品层（H5 桥 + 反馈组装 + 字体等）
- 测试面：jvmTest 新增 40+ 测试文件（network/record/subscription/snapshot 各域，详见 §3.8 统计口径）

### 3.8 gkd-db / gkd-android

- gkd-db：修改 7（`AppDb.kt`/`Db.kt`/`Db.android.kt`/`ActionLog.kt`/`RuntimeRecordStore.kt`/`AppDbMigrationTest.kt`/`DatabaseStoreIntegrationTest.kt`）+ 新增 3（`schemas/…/20.json`、`EngineEventLog.kt`、`EngineEventLogStoreChecks.kt`）
- gkd-android：修改 18（Manifest、proguard-rules.pro、图标/主题/strings（中英+debug）、`gkd_black/white.png`、`a11y_info_privileged/standard.xml`）+ 新增 9 项（`assets/`、`jniLibs/`、`mipmap-{m,h,xh,xxh,xxxh}dpi/`×5、`splash_mascot.png`）+ 上游独有 1（`ic_launcher_foreground.xml`）

### 3.9 gkd-app 全景统计口径

修改 **108** 文件｜本地新增 **71** 项 = **产品面 66 项**（文件/目录）+ **rust/ 实验目录 5 行**（`diff -rq` 目录级报告：androidHostTest/androidMain(development)/androidMain/commonMain/commonTest 各 1 行；排除 `build/`）｜上游独有 **1**（`CM: ui/subscription/SubsLinkDialogState.kt`）。

> **口径修正（2026-12-18 二轮复核）**：本表与审计报告原记"71 项（排除 rust）"，实测复现（`diff -rq --exclude=build` 后 `grep '^Only in skip-ad-v8' | grep -v rust | wc -l` = **66**）——原"71"实为含 rust 行级的总数，"排除 rust"声明与实数不符。复现方法：排除 rust 后应为 66；含 rust 应为 71。与审计报告（107/71/1）的 ±1 差异源于修改文件的计数口径（本次含 `androidHostTest` 1 个测试文件），不影响结论。

---

## 四、上游独有（未带入）清单

| 文件 | 状态 | 说明 |
|---|---|---|
| `gkd-app/src/commonMain/kotlin/li/gkd/app/ui/subscription/SubsLinkDialogState.kt` | gkd-app 唯一未带入 | 删除意图未考据（推测与订阅链接弹窗产品化相关）——NEED_MORE_EVIDENCE；补证方式：查 v8.0.7 首次导入提交的文件清单 |
| `gkd-android/src/main/res/drawable/ic_launcher_foreground.xml` | gkd-android 唯一未带入 | 被品牌图标方案替代（有意，非遗漏） |
| `gkd-a11y-fixture/AGENTS.md` | 说明文件未带入 | 无代码影响 |

---

## 五、本次实测对审计报告的修正记录（2026-12-18）

| # | 审计报告原结论 | 本次实测修正 | 依据 |
|---|---|---|---|
| 1 | service/ "部分裁剪，磁贴家族只保留 SnapshotTileService 一支"（原标 NEED_MORE_EVIDENCE） | **无裁剪**：24 文件全部保留，Manifest 注册一致，仅 5 文件有修改 | §3.4 diff 实测 |
| 2 | 上游 MatchTimingPolicy "仅 26 行基础常数/五常数" | 26 行正确，但为 **8 个常数**（含 `foregroundRetryMillis`/`serviceHandoffMillis`） | 快照文件全文实读 |
| 3 | A11yService 生命周期含 onKeyEvent（未区分归属） | **onKeyEvent 为本地独有 override**（上游 A11yService 无此方法）——E 类有意设计（v2.1.7 定案） | 两侧 rg 实测 |
| 4 | SnapshotPickSupport.kt 列于 subscription/ 新增 8 文件 | 实位于 `snapshot/` 目录；subscription/ 新增为 **7** 文件 | §3.5 |
| 5 | matching/input/ 7 文件 A/B 未逐一划分（NEED_MORE_EVIDENCE） | commonMain input/ 修改 4（MatchInputs/MatchTimingPolicy/MatchEventDecision + A 的 MatchEventQueue 等）；androidMain input/ 修改 1（AndroidForegroundState） | §3.2/§3.3 |
| 6 | gkd-db "A 大部分"未精确化 | 精确清单：修改 7 + 新增 3，其余 A | §3.8 |
| 7 | gkd-app 107 修改 / gkd-android 16 修改 | 108 / 18（计数口径差异，见 §3.9） | 全量 diff |

> 审计报告五份（reports/skill/）按用户指令保留为审计依据不修改；本表为**后续维护的作业版本**，两者冲突时以本表（ newer 实测）为准。

---

## 六、NEED_MORE_EVIDENCE 残留清单（诚实边界）

| 项 | 状态 | 补证方式 |
|---|---|---|
| `SubsLinkDialogState.kt` 未带入的删除意图 | 未考据 | 查 v8.0.7 首次导入提交（a40ceef 附近）文件清单 |
| B 类文件 diff 行数未逐文件量化的（service/ 的 DebugService/EventService/OverlayWindowService/TrackService、subscription 的 RawSubscriptionParser/SubscriptionDefaults、network 6 文件、ui 域若干） | 已确认"有差异"（diff -rq 非零），未逐行计数 | 诊断对应文件时用 `diff <快照路径> <本地路径>` 现场取，无需预先量化 |
| rust/core 分支 gkd 核心代码与 main 完全一致的论断 | **二轮已复核（2026-12-18）**：`git diff main rust/core` 全量输出 41 文件 +7012 行全部位于 `skip-ad-v8/rust/`、`gkd-app/…/rust`、`reports/rust/`、`scripts`（Rust 实验线）；Skill 5 文件（SKILL.md/references×2/GKD-COMPAT/.gitignore）两分支间零差异——审计论断成立，证据闭合 | `git diff main rust/core --stat` + `git diff main rust/core -- <Skill 文件>` 实测 |

---

## 七、使用规约

1. **诊断时**：按模块域查 §一/§二 → 得到上游对照文件与差异分类 → 走 SKILL.md §三.7 五源判定。
2. **上游快照更新后**：必须重跑 §三 各域 `diff -rq` 并更新本表 + UPSTREAM-METADATA.md §三概要。
3. **对照命令**：
   ```bash
   # 全模块对照（快照与 skip-ad-v8 同构；排除本地 build 产物）
   diff -r .agents/skills/skip-ad-project/references/gkd-snapshot/gkd-app \
           --exclude=build skip-ad-v8/gkd-app
   # 单文件对照（诊断时）
   diff .agents/skills/skip-ad-project/references/gkd-snapshot/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt \
           skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt
   ```
4. **新增行**必须带实测证据；**禁止**把上游实现直接当作 Skip-Ad 当前实现（先查本地再对照）；**禁止**因上游存在某实现就认定 Skip-Ad 必须照搬（差异可能是 E 类有意设计）。
