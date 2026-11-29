# v8.1.2 线上问题专项分析（2026-11-29）

数据源：v8.1.0 / v8.1.1 / v8.1.2 用户真实引擎日志 12 份（GitHub issues #179 #189 #190 #191 #195 #196 #201 #202 #203 #206 #207 #208，正文已存档 `issue-parse-v812/`）+ v8.0.x 历史归档（`issue-parse/`，112 issue / 2470 条记录）。

## 1. 日志问题排名（按影响面 × 严重度）

### P0-1 MatchTimeout 洪流（影响面：全部 v8.1.x 设备）

| 证据 | 数值 |
|---|---|
| #208 (v8.1.2, Xiaomi 2410DPN6CC, Android 17) | com.phoenix.read **21010 轮评估全部 MatchTimeout**，55 个 8s 窗口连续不断（约 7.3 分钟），每窗口 319~495 轮（≈6 次/秒全量规则评估） |
| #206 (v8.1.0, vivo V2502A) | app.mihon **10588** 轮 MatchTimeout；com.twitter.android 2396 轮全 MatchTimeout |
| #191/#179/#190 (v8.1.1/.0) | com.ss.android.ugc.aweme（抖音）8835 / 7512 / 12990 轮全 MatchTimeout |
| #207 (v8.1.1, Redmi 25102RKBEC) | com.taobao.taobao 5118 轮 MatchTimeout；com.xingin.xhs 2964 |
| #189 (v8.1.0) | com.sdu.didi.psnger 11328 轮 MatchTimeout |
| #195 (v8.1.1) | com.sina.weibo 4158 轮 MatchTimeout |
| #203 (v8.1.1) | com.mci.smagazine 928 轮 MatchTimeout + ActionLimitReached×280 |
| v8.0.x 归档（111 issue） | MatchTimeout×3622 单元居原始状态榜首且未被 13 类分类收录 |

受影响 App 特征：**重度动画/持续内容刷新的长驻页面**（阅读、短视频、漫画、社交信息流）——每秒持续产生 CONTENT_CHANGED 事件。

### P1（低频、瞬态或设计内）

- node_unavailable / query_root_unavailable / query_child_unavailable：#179 每应用 177~1272 轮（瞬态，页面切换窗口）
- 重复 action：#201 AView 8s 内 3×clickCenter + 60158ms 取证；#203 ActionLimitReached×280
- 订阅#86 SubscriptionUpdateUrlRequestFailed：#179/#201 各 1 次（网络瞬态）
- 无规则 App：miui.personalassistant / quicksearchbox / systemui / settings（系统页面，正常）
- screen_not_interactive：#203×26 等（安全闸门，行为正确）

## 2. 根因分析（日志 → 调用链 → 代码）

### P0-1 根因确认：全死规则无闸门 → 每事件批次全量查询循环

**调用链（代码证据）**：

```
onA11yEvent (AndroidMatchHost.kt:232)
  → eventDeque → consumeEvent (494)
    → requestRoot(540)  ← root Binder 读（在闸门检查之前！）
    → readNode("Source")(566)  ← source Binder 读（在闸门检查之前！）
    → [638] skipConsumeEvent 检查（全部规则非 alive → 拒绝启动查询）✓闸门在
  但 requestRoot 完成回调 (857-859)
    → startQueryJob (913)
      → [923] currentRules.isEmpty() 检查 —— 规则存在（只是全死）→ 通过！
      → coordinator.request → queryAction (1004)
        → queryRules (RuleQuery.kt:39)
          → [44] skipMatch=true → 逐规则 observed 回传状态
          → EngineMatchMissRecorder.record × N 规则（每事件批次）
        → checkFutureStartJob (959) → follow-up 自调度（3s 窗口内）
```

**MatchTimeout 语义（RuleStatus.kt:40）**：`time - changed > matchTime + matchDelay` —— 组级匹配窗口（订阅233/667 开屏广告-全局 matchTime=10000，订阅86=9000，均 resetMatch:'app'）自应用切换起算，**10 秒后整组死亡，直至下一次应用/活动切换**。

**洪流机理**：阅读类 App 用户停留远超 10s → 全部 7 个组同时死亡 → `skipConsumeEvent=true` 在 638 行拦住了事件路径，**但 requestRoot 完成回调路径（859 行）不经该闸门**，每个事件批次（ContentMerged 合并后仍可达 ~6-10 批/秒）仍执行：2 次 Binder 读（root+source）+ 1 次全量 queryAction（~40 规则状态评估 + miss 记录 + 调度副作用）。持续整个阅读会话（实测 7.3+ 分钟），即「扫描越多 → 超时越多 → CPU 越高」（A8 确认成立）。

**A1~A7 逐项判定**：
- A1 匹配复杂度过高？否——skipMatch=true 时零选择器匹配，纯状态评估。
- A2 节点树不稳定？否——与节点树无关（skipConsumeEvent 后无节点遍历）。
- A3 query root 获取失败？否——root 读成功，只是读了没人用。
- A4 页面频繁变化导致匹配无法完成？否——是窗口过期而非匹配未完成。
- A5 某类 selector 耗时过长？否——无 selector 执行。
- A6 同一事件重复扫描？是（核心确认）——每事件批次经 requestRoot 完成回调重复进入全量查询。
- A7 MatchTimeout 后无有效退避？是——无任何 package 级退避；followUpWindow(3s) 过后仍由事件流驱动，每分钟 ~360 次全量评估。
- A8 扫描越多→超时越多→CPU 越高？是。

### 其余问题根因（简要）

- **B node_unavailable/query_root_unavailable**（RuleQuery.kt:75-79 / A11yQueryContext.kt:297,310）：页面切换/根窗口暂缺的瞬态；已有 ContentMerged(100ms)/followUp(3s) 限流；持续型（同 App 长时间无 root）由事件流自然限制。正常瞬态，非失败。
- **C 重复 action**（#201 AView）：规则容错链 by design——动作成功后 8s 观察窗内同规则再命中 → action_no_effect 链（EngineActionEffectTracker ≥3 轮记录）；引擎已有 actionCd/actionMaximum 闸（订阅233/667 开屏组 actionMaximum:2 已生效，#203 ActionLimitReached 280 轮即其工作证据）。加固定冷却会误杀真连续广告（如 AView 邪门广告需多次点击）。最终状态「目标消失+页面切换」确认跳过成功。
- **D 长时间无效扫描**：与 P0-1 同根因（全死后无闸）。not_matched 型（活规则持续评估）是引擎本职（无 matchTime 组如 86 字节SDK/互动广告SDK/兜底查询必须持续响应），不得加 package 级 backoff。
- **E 订阅#86 更新失败**：updateUrl=cdn.jsdelivr.net/gh/aoguai/...（jsDelivr 国内间歇阻断），12 份日志仅 2 次，内嵌订阅 v89 仍生效（#202 反馈自动附注证明）。单次网络异常。
- **F 无规则 App**：系统页面（负一屏/搜索/系统UI/设置），STATE_CHANGED 事件仍走 root/source 读但查询早已 no_rules 早退 + 10 分钟节流日志。正常状态。
- **G screen_not_interactive**（queryBlocked 940）：息屏不执行动作的安全闸门，正确。

## 3. 决策矩阵

| 问题 | 严重度 | 决策 | 依据 |
|---|---|---|---|
| MatchTimeout 洪流（A6/A7/A8） | **P0** | **FIX** | 引擎缺陷：全死规则无闸门，事件流驱动全量查询循环 |
| 长时间无效扫描（D，同根因） | **P0** | **FIX**（随 A） | 不加 package backoff——活规则必须持续响应；全死规则的查询本就无意义 |
| node_unavailable / query_root_unavailable（B） | P2 | DO NOT FIX | 瞬态正常现象，已有限流 |
| 重复 action（C） | P2 | DO NOT FIX（引擎）；MONITOR（订阅侧 actionCd 可调） | 容错链 by design，状态机工作正常 |
| 订阅#86 更新失败（E） | P2 | MONITOR | 2 次瞬态网络失败，内嵌兜底在岗 |
| 无规则 App（F） | P2 | DO NOT FIX | 正常状态 |
| screen_not_interactive（G） | — | DO NOT FIX | 安全门槛保持 |

## 4. 修复方案（最小改动，两处）

### Fix A：startQueryJob 全死闸（AndroidMatchHost.kt:927-950）

`currentRules.isEmpty()` 检查之后新增 `activityRule.skipConsumeEvent` 闸门：全部规则处于 ActionLimitReached/PrerequisitePending/MatchTimeout（均非 alive、无定时器可自行复活、只能被活动/应用切换或规则快照刷新复活——两者都先发布新快照再进入下一事件，闸门随新快照自动重开）时不再发起查询。附 EngineRateGate 60s/App 节流的一条 query_gated 日志（保持「为什么没跳过」可诊断）。

**安全性论证**：
- 活规则（Ready/MatchDelay/Cooldown/ActionDelay）任一存在 → 闸门开（MatchDelay 的重试经 scheduleRule 直调 queryAction 不经 startQueryJob，闸门不影响）；
- 应用切换 → applyTopActivity 重置全部规则 + 发布新快照（AndroidForegroundState.kt:311-333）→ 闸门开；
- 同 App 活动/应用切换 → onActivityTransition resetState（ResolvedRule.kt:205-212）→ 闸门开；
- 息屏亮屏 → ScreenOn 场景强制 idChanged 重置（AndroidForegroundState.kt:182/268）→ 闸门开；
- HyperOS 回切（STATE_CHANGED 不发）→ requestRoot 的 Nodes 探针保留（Fix B 不触碰 STATE_CHANGED 路径）→ 检测到切换即重置开闸；
- 跳过结果证据链：动作成功后 8s 观察窗远小于组 matchTime（9-10s），窗内规则仍存活、评估照常（证据采集不受影响）。

### Fix B：consumeEvent 内容事件早退扩展（AndroidMatchHost.kt:516-539）

既有早退条件（`enableMatch=false || currentRules.isEmpty()`）扩展 `|| snapshotRules.skipConsumeEvent`——全死 App 的已确认窗口内容事件不再做 root/source 两次 Binder 读。STATE_CHANGED（窗口事件）路径完整保留（窗口/前台追踪与 HyperOS 回切探针依赖）。

### 性能影响（以 #208 phoenix.read 实测口径）

| 指标 | 修复前 | 修复后 |
|---|---|---|
| 每事件批次 Binder 读 | 2（root+source） | 0（内容事件）/1（STATE_CHANGED） |
| 每事件批次全量 queryAction | 1（~40 规则状态评估+miss 记录） | 0 |
| 全死期间 match_miss 落库 | 每 8s 一条 ×整会话 | 0 |
| 开屏窗口内（前 10s） | 全速响应 | 全速响应（不变） |

### 回滚方式

单文件（AndroidMatchHost.kt）两处纯增量闸门，revert 单 commit 即可；无 schema/清单/规则格式任何变更。

## 5. 测试

### 新增测试（2 项全绿）

- `ForegroundRuleSnapshotTest.expiredMatchTimeClosesGateUntilReset`：matchTime 过期 → skipMatch/skipConsumeEvent 同真；连续评估结论不变；resetState（页面/应用切换）后立即恢复。
- `RuleQueryTest.allDeadRulesRecordStatusesWithoutNodeReadsAndRecoverAfterReset`：全死查询零节点读取（root() 计数=0）+逐规则状态回传；重置后同规则恢复真实匹配（not_matched）。

### 回归（本轮环境为重置后重建：Gradle 9.8.2 + Temurin 21.0.12.1 + SDK 37 全新搭建）

| 套件 | 结果 | 说明 |
|---|---|---|
| :gkd-app:jvmTest 全量 | **548 项：543 PASS / 5 FAIL** | 5 项失败全部经基线隔离验证与本轮修改无关（AndroidMatchHost.kt 属 androidMain，不参与 jvmTest 编译）：<br>· UpdateClientResolutionTest.downloadFirstAvailableFallsBackToMirror —— 在未修改 HEAD（78a3a96）上同样失败（预存环境敏感：本机 JVM 异常消息格式差异）<br>· ApplicationIntegrationTest.applicationImportsProfileEditsDataAndRestoresBackup —— 基线单独跑 PASS（全量并发时序波动，两侧一致）<br>· MatchNodeReaderTest×3（并发压力测试）—— 基线与本轮同样失败/挂起（1-worker 低内存受约束环境，两侧一致） |
| :gkd-app:testAndroidHostTest（编译 androidMain=含本轮修复） | **101 项：100 PASS / 1 FAIL** | 唯一失败 A11yWindowReadTest.unavailableWindowsKeepTheFailureDistinctFromAnEmptyResult 在未修改 HEAD 上同样失败（预存宿主失败：Robolectric Application 上下文未初始化） |
| 上一轮功能回归 MirrorRoutePlannerTest | 15/15 PASS | 下载择优功能在本环境全部通过 |
| :gkd-android:assembleGkdRelease | **PASS** | 3,697,371 字节 · versionCode 88400 · V2 签名 SHA-256 `05ada6e3…e6f79` 与历史全部正式版精确一致（签名闸） |

- REAL_DEVICE_TEST = **NOT_AVAILABLE**（本环境无 Android 设备/模拟器；phoenix.read / smagazine / AView / 小米 Android 16/17 实测未执行）
- 中国大陆真实 CDN 实测 = NOT_RUN（本轮不涉及网络层改动）

## 6. 环境

- HEAD=78a3a96（main，v8.1.2 发布后含上轮下载择优 commit）· 工作区干净起步 · v8.1.2 tag=50f94f3
- 本轮不修改版本号（8.1.2/88400 保持）；修改仅 `AndroidMatchHost.kt` 两处增量闸门 + 2 个测试文件
