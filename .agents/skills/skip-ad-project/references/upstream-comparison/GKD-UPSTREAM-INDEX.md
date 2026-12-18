# GKD 上游源码导读索引（GKD-UPSTREAM-INDEX.md）

> **定位**：上游快照（`../gkd-snapshot/`，commit `301e7e0a` = v1.13.2）的**导航层**——按问题域给出"上游实现入口在哪、官方说明书是哪份"。诊断引擎域问题时：先查本地源码 → 再按本索引进快照对照 → 差异分类查 `module-mapping.md`。
> **上游文档全套已随快照离线可用**：`../gkd-snapshot/docs/`（5 份）+ `../gkd-snapshot/AGENTS.md`（工程规范）。**优先读快照内的，不要临时上网找。**

---

## 一、15 个问题域的上游入口（问题 → 上游文件）

| # | 问题域 | 上游入口（快照内路径，省略 `gkd-snapshot/`） | 官方说明书 |
|---|---|---|---|
| 1 | AccessibilityService 生命周期/事件 | `gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt`（268 行抽象基类：:99 `onAccessibilityEvent`、:213 `onServiceConnected`、:124 `shutdown`、:237 `onDestroy`）；真实子类 `src/…/com/google/android/accessibility/selecttospeak/SelectToSpeakService(Privileged).kt`（包名冻结，上游 AGENTS.md 硬约束） | `docs/architecture.md` |
| 2 | AccessibilityNodeInfo 获取与遍历 | `gkd-app/…/matching/query/A11yNodes.kt`（节点封装与缓存读取）、`MatchNodeReader.kt`（读取器工作池） | `docs/matching-engine-debugging.md` |
| 3 | 节点查询上下文（root/缓存/快路径） | `gkd-app/…/matching/query/A11yQueryContext.kt`（769 行：`getA11Root`/`getA11Child`/`getA11Parent`/`getA11ByText`/`getA11ById`/`getFastQueryNodes`/`clearNodeCache`/`clearOldAppNodeCache`） | 同上 |
| 4 | gkd-selector 选择器（独立模块） | `gkd-selector/src/commonMain/kotlin/li/gkd/selector/`（38 文件：`Selector.kt` :13/:89 `compile`、`FastQuery.kt`、`syntax/`、`property/`、`relation/`、`engine/SelectorProgram.kt`）——**与 Skip-Ad 逐字节一致，本地即真身** | **`docs/rule-expressions.md`（规则表达式官方语义）** |
| 5 | 选择器解析与执行链 | `Selector.compile` → `syntax/` 语法解析 → `property/` 属性求值（含 `getChild`）→ `relation/` 关系算子（`<`/`>`/`<<n`/`-`/`+`）→ `SelectorProgram` 执行 + `FastQuery` 快路径值模型（系统 API `findAccessibilityNodeInfosByText` 的调用点在本表 #3 `A11yQueryContext.getFastQueryNodes`，gkd-app 侧） | `docs/rule-expressions.md` |
| 6 | 规则匹配引擎（commonMain） | `gkd-app/…/matching/`：`MatchScheduleMachine.kt`（385 行纯决策机，:114 `apply`）、`MatchCoordinator.kt`（731 行，:262 `request`）、`MatchingRuntime`/`MatchExecutionState`/`ForegroundRuleSnapshot`/`RuleReconciliation`、`diagnostics/`（22 文件） | **`docs/matching-engine-debugging.md`（引擎调试官方说明书，整体值得读）** |
| 7 | 规则查询与调度 | `matching/query/RuleQuery.kt`（142 行：`interface RuleQueryNodes` + 顶层 `queryRules()`——MatchDelay 调度 → priorityRules 逐条）、`input/MatchEventQueue.kt`、`input/MatchTimingPolicy.kt`（26 行 8 常数） | `docs/matching-engine-debugging.md` |
| 8 | ActionPerformer 动作执行 | `gkd-app/src/androidMain/…/matching/action/ActionPerformer.kt`（339 行：:32 `perform`、:66 `performAction`）、`A11yGestures.kt`（手势派发回调）、`model/GkdAction.kt`（clickNode/clickCenter/click/longClick×2/back/none/swipe）；特权执行入口 `priv/`（Shizuku 通道） | `docs/matching-engine-debugging.md` |
| 9 | 订阅解析 | `gkd-app/…/subscription/SubscriptionInputParser.kt`（178 行：:15 `parseApp`/:23 `parseAppGroups`/:34 `parseAppGroup`/:43 `parseGlobalGroup`）、`RawSubscriptionParser.kt`、`SubscriptionJson.kt`、`SubscriptionParseException.kt`——**前两者中 Parser 与本地逐字节一致** | — |
| 10 | 订阅合并与更新 | `subscription/SubscriptionEditor.kt`（311 行：:44 `mergeApp`/:60 `appendAppGroups`/:80 `updateCategory`/:138 `appendGlobalGroup`/:181 `replaceAppGroup`）——**与本地逐字节一致**；`SubscriptionRepository.kt`（808 行，本地改 178 行） | — |
| 11 | 规则管理（开关三态/覆写） | `gkd-app/…/rule/`（27 文件：`AppRule`/`GlobalRule`/`ResolvedGroup`/`ResolvedRule`/`RuleGroupConfigService`/`RuleGroupPolicy`/`RuleGroupSources`/`RuleGroupSummaryBuilder`/`RuleExecutionParameters`/`RuleStatus`/`RuleTransition`…） | — |
| 12 | 数据库 | `gkd-db/`：`schemas/li.gkd.db.AppDb/1.json–19.json`（迁移史）、`AppDb.kt`、`Db.kt`/`Db.android.kt`、`ActionLog.kt`、`RuntimeRecordStore.kt` | — |
| 13 | 日志与诊断 | `gkd-app/…/logging/`（`LogUtils`/`FileLogWriter`/`LogFields`/`LogPlatform`——**TAG=文件名约定来源**）、`matching/diagnostics/`（22 文件）、`service/MatchDiagnosticService.kt` | `docs/matching-engine-debugging.md` |
| 14 | 性能设计（上游视角） | `MatchTimingPolicy.kt`（8 常数）、`A11yQueryContext` 节点缓存、`FastQuery` 快路径、无规则应用早退 + 组级懒编译（`RuleGroupSources`/`RuleQuery`） | **`docs/matching-regression.md`（虚拟时钟场景回归说明书——Skip-Ad matchingRegression 入口的源头）** |
| 15 | 引擎测试 | `gkd-app/src/jvmTest/…/matching/`（`ForegroundRuleSnapshotTest`/`MatchCoordinatorTest`/`MatchDeadlinesTest`/`MatchDiagnosticLifetimeTest`/`RuleReconciliationTest`/`RuleRuntimeTest` + action/diagnostics/input/query/scenarios 子目录）+ `src/jvmTest/resources/matching-scenarios/`（WE001-3/WI001-2——**与 Skip-Ad 场景基线同源**）+ gkd-selector JVM 测试 + gkd-db 迁移测试 | `docs/matching-regression.md` |

> 路径缩写：`gkd-app/…/` = `gkd-app/src/{commonMain|androidMain}/kotlin/li/gkd/app/`（commonMain 为默认；androidMain 会显式写出）。

## 二、上游文档导读（快照 `gkd-snapshot/docs/`，全部离线可读）

| 文档 | 内容 | 什么时候读 |
|---|---|---|
| `docs/architecture.md` | 上游模块地图与依赖方向铁律（gkd-android → gkd-app → gkd-db/gkd-selector，禁止反向） | 初次接手 / 模块结构类问题 |
| `docs/matching-engine-debugging.md` | 匹配引擎调试说明书（事件→调度→查询→动作全链 + 诊断文件） | **引擎行为类诊断必读**（剧本 1/4/5 上游对照步） |
| `docs/matching-regression.md` | 虚拟时钟场景回归说明书（matchingRegression 的设计语义） | 改时序/调度/引擎语义后的回归设计 |
| `docs/rule-expressions.md` | 规则表达式官方语义（选择器语法权威说明） | 选择器语义仲裁 / 写规则 / 解析失败类问题 |
| `docs/local-development.md` | Desktop 开发宿主说明（JVM 侧调试） | 本地跑 jvmTest / Desktop 宿主问题时 |
| `AGENTS.md`（快照根） | 上游 91 行工程规范：模块依赖方向、expect/actual 纪律、最小实现与防御边界、资源纪律、SelectToSpeakService 包名冻结 | 评估"上游会怎么设计"时作基线参考 |

## 三、快照使用三件套

1. **元数据与同步状态**：`../gkd-snapshot/UPSTREAM-METADATA.md`（基准 commit / 检查日期 / 暂不合并清单 / 更新规约）
2. **文件级映射**：`module-mapping.md`（同目录；差异五源分类 + 14 项重点映射）
3. **行为级差异**：`behavior-differences.md`（同目录；20 项行为差异 + 处理决策树）

## 四、对照操作速查

```bash
# 在仓库根执行；SNAP=快照，LO=本地工程
SNAP=.agents/skills/skip-ad-project/references/gkd-snapshot
# 单文件对照（最常用）
diff $SNAP/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt \
    skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt
# 目录对照（排除本地 build 产物）
diff -r --exclude=build $SNAP/gkd-app skip-ad-v8/gkd-app
# 模块级（selector 应永远零输出——它是 A 类全量）
diff -r --exclude=build $SNAP/gkd-selector skip-ad-v8/gkd-selector
# 快照完整性自检
(cd $SNAP && sha256sum -c SHA256SUMS.txt | grep -cv ': OK$')   # 期望输出 0
```
