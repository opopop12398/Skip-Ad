# GKD 上游源码分析报告（GKD-UPSTREAM-SOURCE-ANALYSIS.md）

> 分析日期：2026-12-18 · 方法：浅克隆真实源码逐模块分析（非仅读 README）
> 上游快照：本地 `/tmp/gkd-upstream`（12MB，depth=1，分支 main）
> 本报告是 Skip-Ad 项目 Skill 升级的上游研究依据，也是后续 UPSTREAM-METADATA 的初始数据源。

---

## 一、上游仓库元数据（实测）

| 项 | 值（实测 2026-12-18） |
|---|---|
| 仓库 | https://github.com/gkd-kit/gkd |
| 默认分支 | `main`（GitHub API 实测） |
| 最新 commit | `301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d` |
| 最新 commit 日期 | 2026-11-13T07:35:36Z（commit message: "chore: prepare v1.13.2 release"） |
| 上游最新版本 | **v1.13.2** |
| 上游最后推送时间 | 2026-11-13T07:36:02Z（此后 35 天无新提交） |
| 许可证 | **GPL-3.0**（LICENSE 实读为 GNU GPL Version 3, 29 June 2007 全文） |
| 仓库规模 | git 约 9MB（API size 9034KB），浅克隆后工作区 12MB |
| 上游自带文档 | `AGENTS.md`（91 行工程规范）+ `docs/` 5 份 + 各模块 README |

## 二、基准关系结论（最重要发现）

**Skip-Ad 的上游基准 commit = 上游当前 HEAD = `301e7e0a`（v1.13.2）。**

证据链：
1. README.md 三处明确声明："本项目基线为上游 **1.13.2**"（副标题、对比表、"GKD 基础与重构说明"节）；
2. GKD 上游 HEAD 的 commit message 恰为 "chore: prepare v1.13.2 release"，且 v1.13.2 是上游最后一个 release、此后无提交——**上游版本时间线在基线之后冻结**；
3. docs/CHANGELOG.md v2.1.45 节实证记载了"GKD v1.13.2 逐行对照"的工作方式，与基线声明自洽；
4. 文件级实测（本报告 §四）：gkd-selector/gkd-aidl/gkd-hidden-api/gkd-a11y-fixture 四模块与该 commit **逐字节一致**，gkd-app 88% 文件一致——若基线更早，这四个模块不可能零漂移。

**推论（对 Skill 升级的直接意义）**：
- **D 类差异（上游已改但 Skip-Ad 未同步）当前为零**——上游在基线之后没有任何新提交。此刻建立快照机制是最佳时机：快照即基线，无同步包袱；
- 未来任何"上游有新修复"的判断都以 `301e7e0a` 为分叉点：新 commit 才是 D 类差异候选；
- 版本差异全部来自 Skip-Ad 侧 22 天（2026-11-26 v8.0.7 起 → 2026-12-17 v2.1.46）约 40 个版本的密集产品化迭代。

## 三、上游仓库结构与 Skip-Ad 对应关系

```
gkd-kit/gkd (v1.13.2)                    Skip-Ad/skip-ad-v8/
├─ AGENTS.md            91 行工程规范     → （无对应；规约散于 CLAUDE.md）
├─ docs/                5 份文档          → （部分语义对应 docs/ 与 skill references）
│   ├─ architecture.md                   →   模块地图（skill §4.3 对应物）
│   ├─ matching-engine-debugging.md      →   引擎调试（skill 模块2 对应物）
│   ├─ matching-regression.md            →   引擎回归（matchingRegression 入口的说明书）
│   ├─ rule-expressions.md               →   规则表达式（CLAUDE.md §四十三.1 语义对照物）
│   └─ local-development.md              →   Desktop 开发宿主说明
├─ gkd-app/             KMP 应用核心      → 同名模块（88% 文件未改）
├─ gkd-android/         Android 壳        → 同名模块（品牌化改造 16 文件）
├─ gkd-selector/        选择器引擎        → 逐字节一致
├─ gkd-db/              Room 数据库       → +EngineEventLog 与 schema 20
├─ gkd-aidl/            Binder 协议       → 逐字节一致
├─ gkd-hidden-api/      隐藏 API 桩       → 逐字节一致
├─ gkd-a11y-fixture/    无障碍测试夹具    → 逐字节一致（上游多一个 AGENTS.md 未带入）
├─ buildSrc/ scripts/   构建与工具        → Skip-Ad 自建 scripts/（仓库根，职责不同）
└─ package.json pnpm-*  TS 工具链         → （未采用；Skip-Ad 用根 package.json 承载 Web 辅助面）
```

## 四、模块级 diff 定量（基线 v1.13.2 → Skip-Ad v2.1.46）

### 4.1 逐模块差异统计

| 模块 | 上游文件数 | 逐字节一致 | 修改 | Skip-Ad 新增 | 上游独有(未带) |
|---|---|---|---|---|---|
| gkd-selector | 38 | **38（100%）** | 0 | 0（仅本地 build/） | 0 |
| gkd-aidl | — | 全部 | 0 | 0 | 0 |
| gkd-hidden-api | — | 全部 | 0 | 0 | 0 |
| gkd-a11y-fixture | — | 全部 | 0 | 0 | 1（AGENTS.md） |
| gkd-db | 19+ | 大部分 | 7（ActionLog/AppDb/Db/Db.android/RuntimeRecordStore + 2 测试） | EngineEventLog.kt + schema 20.json + EngineEventLogStoreChecks.kt | 0 |
| gkd-app | 894 | **787（88%）** | 107 | 71 个文件/目录 | 1（SubsLinkDialogState.kt） |
| gkd-android | — | 大部分 | 16（图标/主题/strings/Manifest/a11y_info XML） | assets/（H5 www + 订阅快照）、jniLibs/ | 1（ic_launcher_foreground.xml） |

### 4.2 引擎核心 12 文件差异量化（Skip-Ad 自有改动的实证规模）

| 文件（commonMain/androidMain matching 域） | 上游行数 | 本地行数 | diff 变更行 | 改动性质 |
|---|---|---|---|---|
| matching/MatchScheduleMachine.kt | 385 | 392 | **11** | 微改（决策机保持上游） |
| matching/MatchCoordinator.kt | 731 | 739 | **10** | 微改 |
| matching/query/RuleQuery.kt | 142 | 150 | **8** | 微改 |
| matching/input/MatchInputs.kt | 345 | 414 | **77** | 功耗地板/事件合并/自应用闸（叠加优化主体） |
| matching/input/MatchTimingPolicy.kt | 26 | 63 | **37** | 时序策略大幅扩展（上游仅 26 行基础常数） |
| matching/AndroidMatchHost.kt | 1035 | 1353 | **354** | 最大改动：检出归因/补偿扫描/闸门细化 |
| matching/query/A11yQueryContext.kt | 769 | 794 | **39** | 节点缓存 TTL 回补等 |
| matching/action/ActionPerformer.kt | 339 | 426 | **145** | 特权 tap 三态降级/短手势 ≥150ms 等 |
| service/A11yService.kt | 268 | 294 | **26** | 连接编排细化 |
| subscription/SubscriptionEditor.kt | 311 | 311 | **0（逐字节一致）** | —— |
| subscription/SubscriptionInputParser.kt | 178 | 178 | **0（逐字节一致）** | —— |
| subscription/SubscriptionRepository.kt | 808 | 984 | **178** | 产品化（embedded 种子/removedSeeds/本地订阅） |

**结论**：CLAUDE.md §五十四.3"matching 引擎以 GKD 上游为基准，自有改动是叠加优化"的定性判断获得文件级实证——决策机与调度核心（ScheduleMachine/Coordinator/RuleQuery）与上游几乎一致，改动集中在**输入裁决层（MatchInputs/TimingPolicy）、宿主层（AndroidMatchHost）、动作层（ActionPerformer）**，订阅解析/编辑构件逐字节未动。**未来引擎回退/对齐操作应精确到这 12 个文件，而不是笼统"回退引擎"。**

---

## 五、15 个重点模块的上游定位与结构分析

### 1. AccessibilityService
上游位置：`gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt`（268 行抽象基类）+ `com/google/android/accessibility/selecttospeak/SelectToSpeakService(Privileged).kt`（真实子类）+ `AutomatorServiceSwitching.kt` + `CompanionServiceController.kt`。
关键成员：`onAccessibilityEvent`（事件第一入口）、`onServiceConnected`（连接编排）、`onKeyEvent`（按键过滤）、`onInterrupt/onUnbind/onDestroy`。上游 service/ 目录共 24 个文件（含 TileService 家族：ActivityTile/ButtonTile/EventTile/GkdTile/HttpTile/MatchTile/SnapshotTile——Skip-Ad 只保留了 SnapshotTileService 快设磁贴一支）。Skip-Ad 差异：+26 diff 行（连接日志/flush 钩子），其余语义同源。

### 2. AccessibilityNodeInfo 获取与遍历
上游位置：`matching/query/A11yNodes.kt`（节点读取与缓存）、`matching/query/MatchNodeReader.kt`（读取器工作池）。Skip-Ad 侧同路径，文件级未列入 107 修改清单（即**与上游逐字节一致**），是引擎里最"上游原生"的部分。已知的 MatchNodeReaderTest 沙箱 flaky 基线（并发时序）存在于双方共同的实现上——**该 flaky 可能同样存在于上游环境**，归因时这是一个新证据点。

### 3. 节点查询上下文
上游位置：`matching/query/A11yQueryContext.kt`（769 行：rootInActiveWindow 封装、节点缓存、querySingleSelector/querySelector）。Skip-Ad 差异 39 行（节点缓存 TTL 1.5s/3s → 回滚上游 1s/2s，v2.1.45 检出延迟根治的一部分）。缓存 TTL 常数是**上游对照的第一优先对象**（性能与检出率的双刃剑）。

### 4. gkd-selector（独立模块）
上游位置：`gkd-selector/src/commonMain/kotlin/li/gkd/selector/`（38 文件：`Selector.kt`、`FastQuery.kt`、`syntax/`、`property/`、`relation/`、`engine/SelectorProgram.kt`）。**与 Skip-Ad 逐字节一致（100%）**——选择器语义仲裁时，Skip-Ad 本地源码即上游真身，无需外部对照。上游 JVM 测试：`JvmRegexContractTest.kt`、`SelectorColdStartTest.kt`（Skip-Ad 的 88/88 用例统计口径即含此类）。

### 5. 选择器解析与执行
上游链路：`Selector.compile` → 语法解析（syntax/）→ 属性求值（property/，含 `getChild` 等属性函数）→ 关系算子（relation/：`<`/`>`/`<<n`/`-`/`+`）→ `SelectorProgram` 执行 + `FastQuery` 快路径（`findAccessibilityNodeInfosByText`）。CLAUDE.md §四十三.1 的语义实证（`A < B` 直接子、`A > B` 祖先、`<n` 索引系数、`match(node)` 锚定最右节点）全部来自这套代码。Skip-Ad 未改一行——**规则表达式语义问题可直接引 gkd-selector 源码作答**。

### 6. 规则匹配（matching 引擎 commonMain）
上游位置：`matching/`（MatchScheduleMachine 385 行纯决策机 / MatchCoordinator 731 行命令分发 / MatchingRuntime / MatchExecutionState / ForegroundRuleSnapshot / RuleReconciliation + input/ 7 文件 + query/ 5 文件 + action/ + diagnostics/ 22 文件）。Skip-Ad 差异：决策机与协调器微改（≤11 行），输入层 77 行叠加，诊断目录扩容。**上游 `docs/matching-engine-debugging.md` 是这套引擎的官方调试说明书，值得整体纳入 Skill 参考。**

### 7. 规则查询与调度
上游位置：`matching/query/RuleQuery.kt`（142 行：MatchDelay 调度 → priorityRules 逐条评估）+ `MatchScheduleMachine`（20 种命令的调度状态机）+ `input/MatchEventQueue`。Skip-Ad 差异 8 行。时序常数全表见 Skip-Ad 侧 `MatchTimingPolicy`（上游 26 行版只有 contentMerge/foregroundWait/rootWait/followUp/pageSettle 五常数；Skip-Ad 63 行版增加 settledContentFloor/settledFollowUp/splashFastWindow 三个自有时序面——**这三项是"上游没有、我方叠加"的完整清单，回退它们之前无需对照上游，因为上游不存在对应物**）。

### 8. ActionPerformer 与动作执行
上游位置：`matching/action/ActionPerformer.kt`（339 行）+ `action/A11yGestures.kt`（手势回调）+ `model/GkdAction.kt`（动作模型：clickNode/clickCenter/click/longClick×2/back/none/swipe）。Skip-Ad 差异 145 行：特权 tap 三态降级（privilege.tap → a11y 手势补发，v2.1.43 #2870 根治）、短手势 ≥150ms 注册下限（#2921）、动作结果 outcomReason 细化。**上游的特权执行入口在 priv/（Shizuku 通道），Skip-Ad 的降级链是纯叠加**。

### 9. 订阅解析
上游位置：`subscription/SubscriptionInputParser.kt`（178 行：JSON5 解析 + 选择器编译 + 键填充）+ `RawSubscriptionParser.kt` + `SubscriptionJson.kt` + `SubscriptionParseException.kt`。**SubscriptionInputParser 与 Skip-Ad 逐字节一致**；RawSubscriptionParser 有小改。用户规则"只走 GKD 构件"纪律（CLAUDE.md §二十八.2）的物理基础就是这两个文件未动。

### 10. 订阅合并与更新
上游位置：`subscription/SubscriptionEditor.kt`（311 行：`mergeApp`/`appendAppGroups`/`appendGlobalGroup`/`updateCategory`/`updateApp`/`replaceAppGroup` 等 DSL）——**与 Skip-Ad 逐字节一致**；`SubscriptionRepository.kt`（808 行）Skip-Ad 改 178 行（内嵌种子 667/removedSeeds 迁移/本地订阅 #−2 保障/VendorSplashRules 批次挂载点）。上游无"内嵌订阅""本地订阅"概念——这两块是 Skip-Ad 的纯产品层。

### 11. 规则管理
上游位置：`rule/` 27 文件（AppRule/GlobalRule/ResolvedGroup/ResolvedRule/RuleGroupConfigService/RuleGroupPolicy/RuleGroupSources/RuleGroupSummaryBuilder/RuleExecutionParameters/RuleStatus/RuleTransition/TopActivity...）。Skip-Ad 修改 3 个（GlobalRule——自身界面不生效闸、RuleGroupConfigService——批量应用闸）、新增 GlobalSelfExclusionTest；其余 24 文件原样。**规则开关三态语义（on/off/follow 作者默认）与覆写优先级链完全继承上游**——CLAUDE.md §三十六.2 的语义陷阱结论（分类覆写遮蔽组级默认）在上游源码同样成立。

### 12. 数据库
上游位置：`gkd-db/`：schema 1.json–19.json（上游迁移史）、`AppDb.kt`、`Db.kt/android`、`ActionLog.kt`、`RuntimeRecordStore.kt`。Skip-Ad：schema **20.json**（新增 engine_event_log 表——触发记录页数据源）、EngineEventLog.kt 新文件、ActionLog/AppDb/Db/RuntimeRecordStore 小改（保留 1200 条环形日志等）。**schema 19→20 是 Skip-Ad 对上游数据库契约的唯一扩展，迁移测试 AppDbMigrationTest 已覆盖**。

### 13. 日志与诊断
上游位置：`logging/`（FileLogWriter/LogFields/LogPlatform/LogUtils——TAG=文件名约定即来自这里）+ `matching/diagnostics/` 22 文件 + `service/MatchDiagnosticService.kt` + `docs/matching-engine-debugging.md`。Skip-Ad 大幅扩展：新增 record/ 家族 8 文件（EngineSkipOutcomeTracker 结果状态机/EngineActionEffectTracker/action_no_effect 语义/EngineMatchMissRecorder 节流/EngineEventLogWriter 落库/MatchLatencyStats p50/p95）+ diagnostics 目录扩容 + 检出归因（detectChannel 10 通道）。**上游只有"执行了动作"的日志，Skip-Ad 建立了完整的"动作→结果"证据链体系——这是产品层最有价值的自研部分之一**。

### 14. 性能优化
上游位置：`MatchTimingPolicy.kt`（26 行基础时序）+ 节点缓存（A11yQueryContext）+ `FastQuery` 快路径 + `docs/matching-regression.md`（虚拟时钟场景回归说明书——Skip-Ad matchingRegression 入口的源头）。**上游没有稳态地板/补偿扫描/检出归因**（Skip-Ad v2.1.38/45 的三阶功耗治理与延迟根治全部自研）。上游对"无规则应用早退 + 组级懒编译"的原始设计（README 声称继承的核心能力）位于 RuleGroupSources 与 RuleQuery。

### 15. 对应测试
上游位置：`gkd-app/src/jvmTest/.../matching/`（ForegroundRuleSnapshotTest/MatchCoordinatorTest/MatchDeadlinesTest/MatchDiagnosticLifetimeTest/RuleReconciliationTest/RuleRuntimeTest + action/diagnostics/input/query/scenarios 子目录）+ gkd-selector 测试 + gkd-db 迁移测试 + `androidHostTest`（Robolectric 面）。Skip-Ad 在此基础上扩到 119+ 测试类、744 用例；**上游的 scenarios 虚拟时钟场景（matching-scenarios/*.json，WE001-3/WI001-2）与 Skip-Ad 同源**——时序回归的场景基线继承上游。

---

## 六、上游 AGENTS.md 工程规范要点（91 行，值得借鉴）

上游自己的仓库规范，与 Skip-Ad CLAUDE.md 形成互补视角：

1. **模块依赖方向铁律**：`gkd-android → gkd-app → gkd-db/gkd-selector` 禁止反向依赖；gkd-app 承载完整应用；gkd-android 仅负责 Manifest/res/渠道/签名/打包——**Skip-Ad 的模块结构严格遵守了这条**（assets/www 放 gkd-android 是符合上游划分的）；
2. **expect/actual 纪律**：平台差异用函数级 expect/actual（`.android.kt`/`.jvm.kt`），禁止整份 ViewModel/Repository actual 化；
3. **最小实现与防御边界**："不为假设中的异常新增状态/缓存/抽象层；添加防御代码前先核对依赖 API 契约"——与 Skip-Ad 的"最小修改"规约同源但更精炼；
4. **资源纪律**：禁止新增 XML（例外仅平台配置）；页面图标必须 ImageVector；
5. **`SelectToSpeakService` 包名/路径/注册不变**的硬约束（继承自上游对组件名的冻结）。

**借鉴建议**：Skip-Ad 无 AGENTS.md；上述 1/2/3/5 条已被实践遵守但未成文。Skill 升级时可在架构索引中引用上游 AGENTS.md 作为"基线工程约束"参考（纳入快照后离线可读）。

## 七、上游演进观察与同步策略

1. **上游活跃度**：最后提交 2026-11-13（v1.13.2），此后 35 天无推送。GKD 是成熟期项目（1.13.x 维护节奏），非高频演进上游；
2. **更新检测成本**：上游低频 → 每月一次人工检查 `GET /repos/gkd-kit/gkd/commits/main` SHA 是否 ≠ `301e7e0a` 即可（一分钟操作，无自动化必要——且 CLAUDE.md §七"禁止定时任务"，检测必须会话内手动）；
3. **值得同步的信号判据**（上游一旦有新 commit）：matching/ 引擎域修复 > 订阅解析兼容性修复 > selector 修复 > 其他。**任何同步都必须先过 diff 仲裁**（该文件 Skip-Ad 是否已改？改过则三方合并评审，未改则可直接引入）；
4. **防覆盖**：Skip-Ad 已改的 107 + 71 个文件中，matching 域 12 文件是"叠加优化"载体（CLAUDE.md §五十四.3 红线），上游同文件更新时**禁止直接覆盖**，必须人工合并。

## 八、GPL-3.0 合规状态（本轮只研究不做法律结论）

| 检查项 | 实测状态 |
|---|---|
| skip-ad-v8/LICENSE 保留 | 在场，且与上游 LICENSE **逐字节一致**（GPL-3.0 全文） |
| 来源声明 | README 三处基线声明 + "GPL-3.0 原样保留" + 开源协议及致谢节 |
| 上游仓库地址记录 | README 有 |
| 基线 commit 记录 | **缺**（只写"1.13.2"版本号，无 commit SHA——UPSTREAM-METADATA 待补） |
| 根目录 LICENSE | **缺**（GitHub 许可证识别可能失效；README 已声明 GPL-3.0 缓解，但根 LICENSE 缺失是可见性弱点） |
| 分发合规 | Skip-Ad 整仓公开于 GitHub（含 skip-ad-v8/ 全部源码），满足 GPL-3.0 源码随分发要求；APK 分发对应源码在仓库同一 tag 树内 |
| 待研究 | 将上游源码快照纳入 Skill 目录后的分发合规（快照属于"仓库内再分发上游源码"，GPL-3.0 允许且要求保留许可声明——快照须带原 LICENSE 与来源标注，详见路线图 §九） |

## 九、给 Skill 升级的输入结论

1. 基准唯一且零滞后——**快照机制现在建立成本最低**；
2. 12 个引擎文件的差异量化表（§4.2）直接成为映射表与"回退先对齐上游"操作的精确作业面；
3. 上游 5 份 docs（尤其 matching-engine-debugging / matching-regression / rule-expressions）是 Skill 参考资料的首选纳入对象——它们是引擎的"官方说明书"，体积小、价值密度最高；
4. 上游 AGENTS.md 可作为基线工程约束参考一并纳入；
5. 上游低频演进——维护机制按"每月人工检查 SHA"设计即可，无需任何自动化。
