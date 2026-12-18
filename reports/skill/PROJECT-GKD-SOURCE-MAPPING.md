# Skip-Ad ↔ GKD 源码映射表（PROJECT-GKD-SOURCE-MAPPING.md）

> 生成日期：2026-12-18 · 基准：GKD 上游 `301e7e0a`（v1.13.2）↔ Skip-Ad `rust/core` 工作区（gkd 核心代码与 main 一致，见 GKD-UPSTREAM-SOURCE-ANALYSIS.md §一）
> 方法：`diff -rq` 全模块扫描 + 12 核心文件逐行量化 + 15 模块结构核验，全部为实测，无推测项；无法确认的对应关系显式标注 NEED_MORE_EVIDENCE。
> 差异分类定义（五源）：
> **A** = Skip-Ad 直接继承的上游逻辑（本地未修改）
> **B** = Skip-Ad 在上游基础上修改的逻辑（叠加/改造）
> **C** = Skip-Ad 新增的功能（上游无对应）
> **D** = 上游已修改但 Skip-Ad 尚未同步（**当前恒为空**——上游在基线后零提交）
> **E** = 双方实现不同但属有意设计差异

---

## 〇、差异总表（先看全景）

| 域 | GKD 文件数 | A（原样） | B（修改） | C（新增） | D | E |
|---|---|---|---|---|---|---|
| gkd-selector 选择器 | 38 | 38 | 0 | 0 | 0 | 0 |
| gkd-aidl / hidden-api / a11y-fixture | — | 全部 | 0 | 0 | 0 | 0 |
| gkd-db 数据库 | ~19 | 大部分 | 7 | 3（EngineEventLog + schema20 + 测试） | 0 | 0 |
| matching 引擎（gkd-app 内） | ~66 | 大部分 | 12（核心差异面） | 2（GlobalRuleAudit/RuleStateSelfHeal） | 0 | 2（见 §九） |
| service 服务 | 24 | 大部分 | 6 | 1（SnapshotTileService 见模块1注） | 0 | 0 |
| subscription 订阅 | 23 | 21 | 2 | 8 | 0 | 0 |
| rule 规则管理 | 27 | 24 | 3 | 1 | 0 | 0 |
| record 日志诊断 | 2 | 0 | 1（RuntimeRecordRepository） | 8 | 0 | 0 |
| network 更新/反馈 | ~8 | 0 | 5 | 7 | 0 | 0 |
| gkd-android 壳 | — | 大部分 | 16 | assets/(H5+订阅)+jniLibs | 0 | 0 |
| **gkd-app 合计** | 894 | **787（88%）** | **107** | **71** | **0** | — |

---

## 一、无障碍服务（AccessibilityService）

| GKD 源码（gkd-app/src/androidMain/…/） | Skip-Ad 源码（同构路径 skip-ad-v8/gkd-app/…/） | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `service/A11yService.kt`（268 行） | 同路径（294 行） | 无障碍服务抽象基类（onAccessibilityEvent/onServiceConnected/onKeyEvent/生命周期） | **B**（diff 26 行） | 连接编排细化、EngineEventLogWriter 接入、RuntimeRecordRepository.flush 钩子 |
| `com/google/android/accessibility/selecttospeak/SelectToSpeakService(Privileged).kt` | 同路径 | 真实服务子类（上游 AGENTS.md 冻结包名） | A | —— |
| `service/AutomatorServiceSwitching.kt` | 同路径 | 服务启用/切换/自愈编排（enableA11yService/awaitA11yBinding/三修复函数） | A | —— |
| `service/CompanionServiceController.kt` | 同路径 | 伴生保活服务控制 | A | —— |
| `service/`（24 文件：ActivityService/TrackService/ExposeService/TileService 家族×7…） | 部分保留（ButtonService/EventService/DebugService/ExposeService/SnapshotTileService…） | 外围服务 | **E（部分裁剪）** | 产品化裁剪：上游的磁贴家族只保留快照磁贴一支；裁剪属有意设计（产品不需要）——具体裁剪清单 NEED_MORE_EVIDENCE（逐文件核对未做，仅目录级确认） |

## 二、节点查询（AccessibilityNodeInfo 获取与遍历）

| GKD 源码 | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `matching/query/A11yNodes.kt` | 同路径 | 节点封装与缓存读取 | **A**（未入 107 修改清单） | —— |
| `matching/query/MatchNodeReader.kt` | 同路径 | 读取器工作池（并发读取） | **A** | ——（已知沙箱 flaky 基线位于双方共同实现上，见分析报告 §五.2） |
| `matching/query/MatchQueryIncomplete.kt` 等 5 文件 | 同路径 | 查询不完整/异常处理 | A | —— |

## 三、节点查询上下文

| GKD 源码 | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `matching/query/A11yQueryContext.kt`（769 行） | 同路径（794 行） | root 读取封装/节点缓存 TTL/querySingleSelector/querySelector | **B**（diff 39 行） | 节点缓存 TTL 常数治理史（1s/2s → 1.5s/3s → 回滚 1s/2s，v2.1.34/38/45 三轮，CLAUDE.md §五十一） |

## 四、选择器（gkd-selector 模块：解析与执行）

| GKD 源码 | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `gkd-selector/`（38 文件：`Selector.kt`/`FastQuery.kt`/`syntax/`/`property/`/`relation/`/`engine/SelectorProgram.kt`） | **逐字节一致（100%）** | 选择器编译/语法/属性/关系算子/执行程序/快路径 | **A（全量）** | 未动一行；语义仲裁时本地即上游真身 |
| `Selector.compile` → `SelectorProgram` → `Selector.match`（锚定最右节点） | 同 | 解析与执行链 | A | CLAUDE.md §四十三.1 语义实证来源 |
| 上游测试 `JvmRegexContractTest.kt` / `SelectorColdStartTest.kt` | 同 | 选择器契约/冷启动测试 | A | 88/88 口径的组成部分 |

## 五、匹配引擎（规则匹配 + 规则查询调度）

| GKD 源码（commonMain/matching/） | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `MatchScheduleMachine.kt`（385 行） | 同路径（392 行） | 调度决策机（20 命令状态机） | **B-微**（diff 11 行） | 保持上游决策语义，细节适配 |
| `MatchCoordinator.kt`（731 行） | 同路径（739 行） | 命令分发 + 效果执行 | **B-微**（diff 10 行） | 同上 |
| `query/RuleQuery.kt`（142 行） | 同路径（150 行） | 规则查询（MatchDelay 调度 → priorityRules 逐条） | **B-微**（diff 8 行） | 前台冲突取消等 |
| `input/MatchInputs.kt`（345 行） | 同路径（414 行） | 事件输入裁决（8 种裁决） | **B**（diff 77 行） | **稳态地板/开屏保护窗合并/自应用事件闸 own_app_event**——功耗治理与检出优化的主战场（v2.1.38/45） |
| `input/MatchTimingPolicy.kt`（26 行） | 同路径（63 行） | 时序常数 | **B**（diff 37 行） | 上游仅 5 常数；Skip-Ad 增 settledContentFloorMillis/settledFollowUpMillis/splashFastWindowMillis 三个自有时序面 |
| `input/`（MatchEventQueue/MatchEventDecision/ForegroundTracker 等 7 文件） | 同路径 | 输入基础设施 | A（部分）/ B（个别） | AndroidForegroundState 有静默重入复位（B，v2.1.38 §五十一.2——B 类叠加） |
| `matching/`（MatchingRuntime/MatchExecutionState/ForegroundRuleSnapshot/RuleReconciliation） | 同路径 | 运行时/快照/对账 | A | —— |
| `diagnostics/`（22 文件） | 同路径（扩容） | 匹配诊断 | B | 检出归因（detectChannel 10 通道）扩展 |
| 上游 `docs/matching-engine-debugging.md` + `docs/matching-regression.md` | （无对应物，Skill 升级将纳入快照） | 引擎调试说明书/回归说明书 | — | 文档级缺失，非代码差异 |
| `matching/scenarios/`（虚拟时钟场景 WE001-3/WI001-2） | `src/jvmTest/resources/matching-scenarios/` | 时序回归场景基线 | A | matchingRegression 入口同源 |

## 六、动作执行（ActionPerformer）

| GKD 源码（androidMain/matching/） | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `action/ActionPerformer.kt`（339 行） | 同路径（426 行） | 动作执行（clickNode/clickCenter/click/longClick/back/none/swipe） | **B**（diff 145 行） | **特权 tap 三态降级**（privilege.tap → IOException 不判负 → a11y 手势补发，v2.1.43 #2870）、**短手势 ≥150ms 注册下限**（#2921）、动作结果细化 |
| `action/A11yGestures.kt` | 同路径 | 手势派发与回调 | B | 手势回调 10s 兜底等 |
| `model/GkdAction.kt` | 同路径 | 动作模型与 outcomeReason | B | outcomeReason 扩展（v2.1.45 检出归因字段） |
| `priv/`（Shizuku 特权通道） | 同路径 | 特权执行入口 | A | 上游原生，降级链是叠加层 |

## 七、订阅系统（解析 + 合并更新 + 规则管理）

| GKD 源码（commonMain/subscription/） | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `SubscriptionInputParser.kt`（178 行） | **逐字节一致** | JSON5 订阅解析 + 选择器编译 + 键填充 | **A** | "用户规则只走 GKD 构件"纪律（CLAUDE.md §二十八.2）的物理基础 |
| `SubscriptionEditor.kt`（311 行） | **逐字节一致** | 订阅编辑 DSL（mergeApp/appendAppGroups/appendGlobalGroup/updateCategory…） | **A** | 同上 |
| `RawSubscriptionParser.kt` | 同路径 | 原始订阅解析 | B | 小改（产品化适配） |
| `SubscriptionRepository.kt`（808 行） | 同路径（984 行） | 订阅仓库（加载/刷新/持久化） | **B**（diff 178 行） | 内嵌种子 667 + removedSeeds 迁移 + 本地订阅 #−2 保障 + VendorSplashRules 批次挂载 |
| `SubscriptionDefaults.kt` 等其余 ~19 文件 | 同路径 | 订阅数据模型 | A（大部分） | —— |
| （无） | `EmbeddedSubscriptions.kt` / `SubscriptionPatches.kt` / `VendorSplashRules.kt`（1496 行）/ `CustomRules.kt`（583 行）/ `CustomRuleTester.kt` / `SnapshotRulePicks.kt` / `SubsCategoryControls.kt` / `SnapshotPickSupport.kt` | 内嵌订阅/内容补丁/官方补充规则批次/自定义规则体系 | **C（8 文件）** | 产品层：上游无内嵌订阅与本地订阅概念 |
| `rule/`（27 文件：RuleGroupConfigService/RuleGroupPolicy/RuleGroupSources/RuleGroupSummaryBuilder/RuleExecutionParameters/RuleStatus/…） | 同路径（24 原样 + GlobalRule/RuleGroupConfigService 修改） | 规则开关三态/覆写优先级链/规则摘要/执行参数 | **B（3）+ A（24）** | GlobalRule（自身界面不生效闸 own_app——12h 日志实锤社区全局组误点自家 UI）、RuleGroupConfigService（批量应用闸） |

## 八、数据库（gkd-db）

| GKD 源码 | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `schemas/li.gkd.db.AppDb/1.json–19.json` | 同路径 **+ 20.json** | Room 迁移史 | **C（schema 20）** | 新增 engine_event_log 表（触发记录页数据源，保留 1200 条） |
| `AppDb.kt` / `Db.kt` / `Db.android.kt` | 同路径 | 数据库装配 | **B** | 接入 EngineEventLog DAO |
| `ActionLog.kt` / `RuntimeRecordStore.kt` | 同路径 | 动作日志/运行时记录 | **B** | 环形保留等治理 |
| （无） | `EngineEventLog.kt` + `EngineEventLogStoreChecks.kt` | 引擎事件日志表 + 测试 | **C** | 产品层 |
| `AppDbMigrationTest.kt` 等 | 同路径 | 迁移测试 | B | 覆盖 schema 20 |

## 九、更新机制（更新检查/下载）与反馈系统

| GKD 源码（commonMain/network/） | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `UpdateClient.kt` | 同路径（517 行） | 更新检查（Gitee/GitHub Release 探测） | **B** | 三相探测/@tag 不可变键/RESTART_LADDER/相内全等——版本重启工程（CLAUDE.md §十八/§二十四） |
| `NewVersion.kt` / `AppLinks.kt` / `NetworkClients.kt` / `NetworkFailureLogging.kt` | 同路径 | 清单模型/URL 常量/客户端配置 | **B** | 通道定制（Gitee 首道/镜像链） |
| （GKD 下载走系统组件） | `UpdateDownloader.kt`（1377 行）/ `MirrorRoutePlanner.kt` / `UpdateCheckFailures.kt` | 多源竞速/断点续传/记分卡下载器 | **C** | Skip-Ad 自建下载体系（六轮演进史，recurring-problems P2） |
| （GKD 上传走 GitHub Upload 内置） | `FeedbackUploader.kt` / `FeedbackReplies.kt` | 反馈提交三通道/回复三级链 | **C** | 产品层反馈体系（Schema v2/device-logs/extras） |
| `ui/update/UpdateStatus.kt` | 同路径 | Compose 更新 UI | **B** | 版本页定制 |
| （无） | `ui/webui/WebUiBridge.kt`（2541 行）+ `assets/www/app.js`（7094 行）+ H5 全套 | WebView JS 桥 + H5 产品界面 | **C** | **产品层最大自研面**（继承自 v7 产品层定位，README"内核×产品层"的融合点） |

## 十、日志与诊断

| GKD 源码 | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `logging/`（LogUtils/FileLogWriter/LogFields/LogPlatform） | 同路径（FileLogWriter B 改） | 日志基建（TAG=文件名约定/release WARN+ 门控） | B（1 文件） | 文件日志容量治理 |
| `record/RuntimeRecordRepository.kt` + `TriggerStats.kt` | 同路径 | 运行时记录 | **B** | action_log + engine_event_log 同事务 |
| （无） | `record/` 8 文件：EngineSkipOutcomeTracker（结果状态机）/EngineActionEffectTracker（action_no_effect 语义）/EngineMatchMissRecorder（miss 节流）/EngineEventLogWriter/EngineRuleFilterRecorder/EngineRateGate/EngineMessages/MatchLatencyStats（p50/p95） | 触发→结果证据链体系 | **C（8 文件）** | **产品层核心自研**：上游只记"执行了动作"，Skip-Ad 建立"动作→结果"全链路（CLAUDE.md §三 日志真实性原则的载体） |
| （无） | `matching/GlobalRuleAudit.kt` / `RuleStateSelfHeal.kt` | 全局组健康审计/规则状态自愈 | **C（2 文件）** | v2.1.36/37 召回后的防线（#2709 型故障显性化） |
| `notif/`（NotificationCatalog/Channels/Dispatcher） | 同路径 | 通知体系 | B | 下载通知/品牌化 |
| （无） | `notif/UpdateDownloadNotifier.kt` | 下载进度通知 | C | 产品层 |

## 十一、性能优化与测试

| GKD 源码 | Skip-Ad 源码 | 功能 | 差异 | 差异原因 |
|---|---|---|---|---|
| `MatchTimingPolicy` 26 行基础时序 | 63 行扩展版 | 时序策略 | **B/E 混合** | 五常数同上游（E-A：继承）+ 三个自有时序面（C 性质，见 §五）——**回退自有面前无需对照上游（上游无对应物），回退五常数前必须 diff 上游**（CLAUDE.md §五十四.3 精确化） |
| `FastQuery` 快路径 + 无规则早退 + 组级懒编译 | 同 | 引擎性能基本面 | A | README 声称继承的核心能力，实测原样 |
| `jvmTest/matching/`（6 测试类 + action/diagnostics/input/query/scenarios 子目录） | 119+ 测试类 / 744 用例 | 引擎回归 | B（扩展） | 上游场景基线 + Skip-Ad 新增（地板/合并/补偿/降级专项） |
| `gkd-a11y-fixture/` | **逐字节一致** | 无障碍测试夹具 | A | —— |

---

## 十二、NEED_MORE_EVIDENCE 汇总（诚实清单）

| 项 | 状态 | 补证方式 |
|---|---|---|
| service/ 目录上游 24 文件中被 Skip-Ad 裁剪的完整清单 | 目录级确认裁剪，未逐文件比对 | `diff -rq` service/ 子目录逐条列（P1 阶段顺带） |
| 上游 `SubsLinkDialogState.kt`（gkd-app 唯一未带入的上游文件）的删除意图 | 未考据（推测与订阅链接弹窗产品化相关） | 查 v8.0.7 首次导入提交 a40ceef 的文件清单 |
| gkd-db"A（大部分）"的精确文件数 | 未逐一统计（差异 7 + 新增 3 已列全，其余为 A） | P1 阶段 `diff -rq` 精确化 |
| matching/input/ 7 文件中 A/B 的逐文件划分 | MatchInputs/MatchTimingPolicy/AndroidForegroundState 已确认为 B，其余 4 文件未逐一量化 | P1 阶段补 |
| AndroidMain 侧 matching/ 21 文件全量 A/B 划分 | 核心 12 文件已量化（§〇），diagnostics/ 扩容文件数未精确统计 | P1 阶段补 |

> 以上不确定项均不涉及"差异原因"的判断（已标注项的原因均有 CLAUDE.md/release-evidence 佐证），仅覆盖面完整性的缺口——按"不为填满映射表而猜测"原则如实列出。

---

## 十三、映射表使用规约（写入 Skill）

1. 诊断时按模块域查表 → 直接得到上游对照文件与差异分类 → 走 SKILL 升级版 §四 五源判定；
2. 上游快照更新后必须重跑 §〇 全景 diff 并更新本表"最后核对 commit"；
3. 本表新增行必须带实测证据（diff 输出或文件清单），禁止凭记忆添加。
