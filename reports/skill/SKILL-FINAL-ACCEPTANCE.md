# Skip-Ad Skill 第二轮最终验收报告（SKILL-FINAL-ACCEPTANCE.md）

> 验收日期：2026-12-18 · 性质：独立复核审计（不信任第一轮总结，全部结论重新实测）+ 必要修正（P1×3 / P2×3 / 知识回写×1）
> 验收对象：第一轮 Skill 升级全部交付 + 本轮修正后的最终形态
> 执行边界：只修改 Skill 与维护资料；未动业务源码；未提交、未推送、未合并、未切换分支（全程只读 Git 元数据）

---

## 一、第一轮交付核验（逐文件独立复检）

| 交付物 | 核验方式 | 结果 |
|---|---|---|
| `SKILL.md`（518 行，14 章） | 全文通读 + §13.1 快照值逐项对源码（版本 2.1.46/97800、RULES_VERSION 13、WebUiBridge 2541、app.js 7094、UpdateDownloader 1377、CLAUDE.md 1115、recurring-problems 260） | **全部吻合** |
| `MAINTENANCE.md` | 全文通读；§二核对流程 5 项全部可执行 | ✓ |
| `references/case-index.md` | 全文通读；5 案例九字段齐全，推断区空置（准入纪律生效） | ✓ |
| `references/upstream-comparison/module-mapping.md` | 全文通读 + 全部关键断言实测（见 §五） | ✓（1 处口径错误已修） |
| `references/upstream-comparison/behavior-differences.md` | 全文通读；20 项差异 + 决策树 | ✓ |
| `references/upstream-comparison/GKD-UPSTREAM-INDEX.md` | 全文通读；15 问题域 + 5 份上游文档导读 | ✓ |
| `references/upstream-comparison/upstream-change-history.md` | 全文通读；检查日志 + 同步流程 | ✓ |
| `references/gkd-snapshot/UPSTREAM-METADATA.md` + `README-SOURCE.md` | 全文通读 + 声明与实物比对 | ✓ |
| `docs/GKD-COMPAT.md` 历史标注（+16 行） | diff 复读；标注内容准确（v5.4.0 旧路线 vs v8 现实） | ✓ |
| `.gitignore`（+5 行） | diff 复读；放行快照内 2 文件（local-* 命中），合理 | ✓ |
| `diagnosis-playbooks.md`（+66 行） | diff 复读；5 剧本各含"上游对照"步 | ✓ |
| `module-diagnostics.md`（+21 行） | diff 复读；§2.9 selector 结构索引 | ✓ |
| 五份审计报告（reports/skill/） | 全文通读（第一轮依据，保留未覆盖） | ✓（1 份已加过时标注） |

**交叉引用完整性**：自建脚本提取 66 处 references/docs/scripts 类路径引用逐一验证——**0 真实断链**（4 处告警均为误报：`scripts/skill/` 为待裁决提案指涉、`references/CONFIGURATION.md` 属 r8-analyzer 官方 skill 且实际存在、2 处为文件标题自引用）。

## 二、Git 分支与成果归属（只读检查结果）

| 检查项 | 结论 |
|---|---|
| 当前分支 | `rust/core`（HEAD `a84d40e`，工作区含第一轮 Skill 修改 + 本轮修正，均未提交） |
| main | `9748d56`（= 两分支共同祖先；本地领先 origin/main 1 个提交待推送） |
| rust/core 领先 main | 2 个提交（`15d0105`、`a84d40e`），41 文件 +7012 行，**全部为 Rust 实验内容**（`skip-ad-v8/rust/`、`gkd-app/…/rust`、`reports/rust/`、`scripts`）——**无任何 Skill 成果在提交中** |
| 第一轮 Skill 成果归属 | **全部处于工作区未提交状态**（5 modified + 5 untracked）；rust/core 提交历史与 main 在 Skill 相关 5 文件上**零差异**（实测 `git diff main rust/core -- <Skill文件>` 为空） |
| main 是否已含部分成果 | main 含第一轮**升级前**的旧版 SKILL.md/references/GKD-COMPAT（`git ls-tree main` 确认）；**不含任何升级内容**（因从未提交） |
| Rust 内容是否混入 Skill 交付 | 未混入。全 Skill 交付内容中仅一处背景性提及 rust/core（"已停止的 Rust 实验线"），属事实陈述；`.gitignore` 修改与 Rust 无关 |
| 合并冲突/覆盖风险 | **零冲突可能**：Skill 修改的 5 个文件在两分支间逐字节一致（main 与 rust/core 同源于 9748d56 且均未再改动这些文件）；untracked 文件与分支无关 |

## 三、main 分支迁移评估（等待用户批准，本轮未执行任何迁移）

**核心事实**：第一轮成果 = 工作区补丁（未提交）；它既不属于 rust/core 的提交历史，也与 rust/core 的 Rust 提交无任何交织。Skill 文件在两分支间零差异 → 补丁可无损落到任一分支。

**最安全路径（推荐）——补丁法**：

```bash
# 1. 先固化当前成果为补丁（双重保险，可回滚）
cd /home/z/my-project/Skip-Ad
git diff > /tmp/skill-round1.patch                      # 5 个 modified 文件
# untracked 目录无需补丁（工作区文件与分支无关，切分支不丢失）

# 2. 切到 main（唯一一次分支切换，需用户批准）
git stash push -u -m "skill-round1+round2"              # 含 untracked
git checkout main
git stash pop                                            # 预期零冲突（两分支 Skill 文件一致）

# 3. 在 main 上审查 + 提交（提交信息建议 docs(skill): …；需用户批准）
git add .agents/skills/skip-ad-project reports/skill docs/GKD-COMPAT.md .gitignore
git diff --cached --stat                                  # 审查：应只有 Skill/报告/标注/放行行
git commit -m "docs(skill): 第一轮升级+第二轮验收修正（GKD 快照/映射/对照流程/维护机制）"

# 4. 推送（需用户批准；注意 main 本就领先 origin/main 1 个提交，将一并推送）
git push origin main
```

**为什么不在 rust/core 上提交**：rust/core 是已冻结的 Rust 实验线；Skill 成果提交到它会因"分支不推进"被永久搁置，且与 main 的合并在 41 个 Rust 文件上引入无关噪声。**Skill 成果与 Rust 实验零依赖，应直接进 main。**

**不迁移的文件**：无——第一轮+第二轮改动全部属于 Skill/维护资料，无一需要留在 rust/core。

**风险与对冲**：切分支前必须 `git stash push -u`（保护 untracked 的 gkd-snapshot/ 等 10MB 资产）；stash pop 前确认 main 树中 `.agents/skills/skip-ad-project/` 与 rust/core 一致（已实测）；若 pop 报冲突（理论上不会），中止并回报用户，不强行覆盖。**全部动作待用户明令后执行；本报告只做评估。**

## 四、GKD 快照核验（第二轮实测）

| 检查项 | 结果 |
|---|---|
| commit 准确性 | UPSTREAM-METADATA 声明 `301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d`；**本轮真实网络复核 `git ls-remote` 返回同值**（上游至今零提交，"零滞后"声明继续成立） |
| SHA256SUMS | `sha256sum -c` 1196/1196 全部 OK（0 失败） |
| 文件数 | 清单 1196 行 = 实际 1199 - 3 本地文件（UPSTREAM-METADATA/README-SOURCE/SHA256SUMS）**精确吻合** |
| LICENSE | 673 行 GPL-3.0 全文；与 `skip-ad-v8/LICENSE` 逐字节一致（md5 `e49f4652534af377a713df3d9dec60cb` 双侧相同） |
| README-SOURCE.md | 声明与实物一致（来源/commit/获取方式/零修改/三个本地文件清单） |
| 无关文件 | 无 build/.git/node_modules/.gradle；唯一二进制 `gradle/wrapper/gradle-wrapper.jar` 为上游仓库自带标准文件（随上游原样分发，非误复制） |
| 误修改上游文件 | 无（diff -r 与上游逐字节一致 + SHA 校验双保险） |
| 离线独立检索 | ✓（目录同构 skip-ad-v8，`diff -r` 直出；5 份官方文档离线可读） |

**未来上游更新的维护机制核验**：检测（ls-remote 一分钟）→ 差异报告（reports/upstream-diff-<日期>.md）→ 模块分类 → 影响评估（判据序 matching > subscription > selector > 其他）→ **人工决策**（暂不合并清单 12 文件强制三方评审）→ 保留旧基准与差异记录——全部条款在场（upstream-change-history.md §三 + UPSTREAM-METADATA §五），**无任何自动更新路径**（§五明文禁止）。✓

## 五、核心源码映射复核（10 源码点 + 5 特殊断言，全部实测）

| 源码点 | 上游存在 | 本地存在 | 类/方法 | 行数（上游→本地） | 映射正确性 |
|---|---|---|---|---|---|
| AndroidMatchHost | ✓ | ✓ | :89 class / :217 onA11yEvent（上游） | 1035→1353 | ✓ B 类（diff 354） |
| MatchScheduleMachine | ✓ | ✓ | :110 class / :114 apply | 385→392 | ✓ B-微（diff 11） |
| MatchCoordinator | ✓ | ✓ | :36 class / :262 request | 731→739 | ✓ B-微（diff 10） |
| RuleQuery | ✓ | ✓ | 顶层 queryRules（:26 区域实读命中） | 142→150 | ✓ B-微（diff 8） |
| MatchTimingPolicy | ✓ | ✓ | 8 常数 require 校验 | 26→63 | ✓（8 常数逐一实读：100/100/3000/500/300/3000/5000/1000） |
| SubscriptionInputParser | ✓ | ✓ | :15/:23/:34/:43 parse 族 | 178→178 | ✓ md5 逐字节一致 `235863b8…` |
| SubscriptionEditor | ✓ | ✓ | :44 mergeApp 等 | 311→311 | ✓ md5 逐字节一致 `d724e680…` |
| gkd-selector | ✓ | ✓ | :13 class / :89 compile | 38→38 文件 | ✓ diff -r 零输出 |
| A11yService | ✓ | ✓ | 上游 :99/:213；本地 :112 onKeyEvent | 268→294 | ✓（详见下表） |
| gkd-db | ✓ | ✓ | schema 1–19→20 | — | ✓ 7 修改 5/5 实测 + 3 新增在场 |

**第一轮 5 条特殊结论复检（以实际源码为准）**：

| 断言 | 复检结果 |
|---|---|
| 上游 A11yService 无 onKeyEvent，本地存在 | **成立**：上游 rg 计数 0；本地 :112 `override fun onKeyEvent` 在场 |
| 上游 MatchTimingPolicy 是 8 个常数 | **成立**：26 行文件实读，8 常数 + 8 require 全部命中（非"五常数"旧说） |
| service/ 24 文件双方一致 | **成立**：两侧清单 diff 为空、数量 24=24；19 文件 md5 一致（A）+ 5 文件差异（B：A11yService/DebugService/EventService/OverlayWindowService/TrackService）精确复现 |
| gkd-selector 与上游逐字节一致 | **成立**：diff -r 零输出（退出码 0） |
| 订阅两构件逐字节一致 | **成立**：SubscriptionEditor 与 SubscriptionInputParser md5 双侧相同 |

**补充验证**：MatchInputs 345→414、A11yQueryContext 769→794、ActionPerformer 339→426（perform 上游 :32/本地 :94）、SubscriptionRepository 808→984、Selector 子结构（syntax 9 / property 9 / relation 3）、上游 docs 5 份、gkd-app 全景 108 修改 + 上游独有 1——全部吻合。

## 六、五个诊断场景实战推演（按升级后 SKILL.md 实际执行；无真机环境处一律标注桌面推演）

### 场景 A：AccessibilityService 无法触发规则 —— **Skill 支持：充分**

- 诊断入口：SKILL §一.9 触发 → 剧本 1 + 模块 1 索引 → §三.7 流程。
- 真实路径全部在场：Manifest 3 个 service 声明（L164/179/193）→ `a11y_info_{standard,privileged,companion}.xml` → `A11yService.onAccessibilityEvent :102`（connected 闸，`if (connected) matchHost.onA11yEvent(event)`）→ `AndroidMatchHost.onA11yEvent :234` → `MatchInputs.acceptAccessibility :346` → MatchCoordinator/MatchScheduleMachine → RuleQuery → ActionPerformer。
- 所需证据：`service_connected`（4 处源码在场）/`service_disconnected`/`a11y_enable_failed`（4 处）日志 + 无障碍开关状态 + `a11yEnabledInSettings`（BridgeBoolCache TTL 2s）。**不编造根因**：服务未连 vs 事件被拒收（`event_not_useful`）vs 规则未命中由日志区分，剧本 1 根因判断表逐行可执行。
- 可执行命令：`rg 'service_connected' …`（实测成功）；上游对照：剧本 1.5 步（上游 268 行无 onKeyEvent——E 类保护已写入剧本）。
- 桌面推演可达"根因候选 + 置信度 + NEED_MORE_EVIDENCE 清单"；真机事件流验证标 PLAYBOOK-ONLY。

### 场景 B：选择器在 GKD 正常、在 Skip-Ad 异常 —— **Skill 支持：充分（本场景是对照体系的最大受益者）**

- 第一步即 `diff -r 快照/gkd-selector skip-ad-v8/gkd-selector`——**实测零输出**（引擎同构成立）。
- 推演结论链：引擎 A 类逐字节一致 → 异常必在**输入侧或宿主侧**：①订阅内容（667.json5 / `已停用组[` 过滤）②节点读取（A11yQueryContext——B 类 diff 39，本地唯一可能引入行为差异的 selector 相邻面）③运行环境（ROM 节点树时序）。Skill 明文"代码一致时不得认定选择器引擎有 Bug"（剧本 4 对照步 + behavior-differences 决策树 A 分支），**正确导向已固化**。
- FastQuery 归属（系统 API 在 A11yQueryContext :228）本轮已修正入索引——按图索骥不再迷路。

### 场景 C：规则匹配成功，但动作执行失败 —— **Skill 支持：充分**

- 两阶段语义在场：匹配成功（queryRules 命中）与动作成功（`splash_dismissed` vs `action_no_effect`/`action_no_effect_fn`/`result_unknown`）由 `EngineActionEffectTracker` 分阶段记录（源码 :80/:106 实读命中）。
- 动作链：`ActionPerformer.perform`（上游 :32/本地 :94）→ 特权 tap 三态降级 `privilegedTapOrGesture`（:62，IOException 不判负 v2.1.43）→ 短手势 ≥150ms（:32 注释块）→ `A11yGestures` 10s 兜底；系统 API 面（`canRequestPackageInstalls`/`dispatchGesture`）在 WebUiBridge/A11yGestures 命中。
- 根因分类表可执行：特权通道 IO（降级链失效）/ 系统 API 拒绝（权限页）/ 坐标失效（节点陈旧）。CASE-001 已归档同型。

### 场景 D：Android 升级后规则行为变化 —— **Skill 支持：充分（方法论明确）**

- 系统行为 vs 代码回归的区分机制在场：五源判定（先查差异分类）+ 版本切片纪律（§5.7：≥80% 集中旧版本 → 升级引导不进排期）+ BLOCKED 清单（真机矩阵标 BLOCKED 不谎报）。
- 系统侧处理代码实测在场：`verifyApkSignature` API 28+/26-27 双分支（PackageInstall.android.kt）、`onRenderProcessGone`（MainActivity:288）、`canRequestFilterKeyEvents`（a11y_info_standard.xml:14）、静默重入复位（AndroidForegroundState.kt）。
- 上游对照步（剧本 3.4）：三条已知 ROM 差异（D5/D8/D9）标注"历史修复保持，非 Bug"，防止误回退。

### 场景 E：GKD 上游修复某问题（同步推演） —— **Skill 支持：充分；且做了真实检测**

- **真实网络检查**（非模拟）：`git ls-remote` 实测上游 HEAD = `301e7e0a` = 基准 → 当前零 D 类差异，UPSTREAM-METADATA 声明至今有效。
- 桌面推演（假设上游修复 A11yQueryContext 节点缓存 bug）：流程五步全部可检索——检测 SHA（一分钟）→ 克隆 /tmp/gkd-snap-new → diff 报告存 `reports/upstream-diff-<日期>.md` → 模块分类（matching/query 域）→ **查暂不合并清单：A11yQueryContext 在第 7 位 → 强制人工三方评审，禁止直接覆盖**；本地 TTL 已回滚上游值（v2.1.45），冲突面高 → 逐 hunk 评审 + matchingRegression 场景锚点。同步建议输出格式与禁止条款（无人工审查不得同步、不得自动覆盖）均在 upstream-change-history.md §三 + UPSTREAM-METADATA §五。

### 推演总评

五场景全部走通；每场景的"诊断入口/真实路径/关键类方法/所需证据/可执行命令/根因分类/验证方法"齐备；无真机处如实标注桌面推演。**对照流程在真实诊断链路上可用，不是纸面机制。**

## 七、Skill 可用性评价（新 AI 视角十问）

| # | 判据 | 评价 | 依据 |
|---|---|---|---|
| 1 | 仅凭 Skill 理解项目 | **达标** | 架构地图 + 四调用链 + 版本体系；冷启动 15 分钟序列（MAINTENANCE §六） |
| 2 | 准确定位源码 | **达标** | 10 模块索引 + 文件:行 抽验 20+ 处全吻合（本轮实测） |
| 3 | 找到 GKD 基准源码 | **达标** | 快照离线在场 + INDEX 15 问题域 + 对照命令速查（3 处入口冗余，导航设计使然） |
| 4 | 区分项目定制与上游实现 | **达标** | 五源分类 + 20 项行为差异 + 决策树；五条关键断言（onKeyEvent E 类/8 常数/service 24 文件/selector 逐字节/订阅 md5）本轮全部实测成立 |
| 5 | 执行故障诊断流程 | **达标** | 五场景推演全通（§六） |
| 6 | 安全提出修改建议 | **达标** | 影响分析（七问 + §九）先于修改；E 类保护明文"禁止对齐上游删除"；最小 diff 纪律 |
| 7 | 设计测试与回归 | **达标** | §十矩阵 + matchingRegression 场景锚点 + NOT_RUN/BLOCKED 诚实标注 |
| 8 | 上游升级时发现过期映射 | **达标** | UPSTREAM-METADATA 单一权威 + 月检流程 + 快照更新后强制重跑各域 diff 并更新映射表 |
| 9 | 经验沉淀知识库 | **达标** | case-index 九字段 + 证据等级三档 + 推断区隔离（准入纪律防污染） |
| 10 | 另一账号独立使用 | **达标** | 快照/映射随仓库分发；冷启动清单 + 换号自检 6 项；环境差异备忘（BLOCKED 语义） |

**文档数量纪律**（不过度增殖）：第一轮共 8 份新文件 + 5 份修改，每份有唯一职责与 §六总表入口；未发现需合并的重复载体（SKILL §三.7 与 §六属"流程视角/索引视角"分工，非冗余）。**本轮零新增文件**（只修正 + 一份验收报告），符合"不为能力堆文档"原则。

## 八、发现的问题（共 8 项：P1×3 + P2×3 + 声明式边界×2）

| # | 级别 | 问题 | 位置 |
|---|---|---|---|
| 1 | P1 | **"71 项新增（排除 rust）"统计口径错误**：实测 `diff -rq` 行级 71 = 产品面 66 + rust 目录 5 行；"排除 rust 后 71"声明与实数不符，复现者将得到 66 对不上文档 | module-mapping.md §3.9/§一；UPSTREAM-METADATA.md §三 |
| 2 | P1 | **SKILL §13.1 仓库状态描述失实**："main 分支干净"与"origin = github.com/xiaobaiba999/Skip-Ad.git"均与实测不符（本 clone origin=Gitee；工作区含未提交修改；main 领先 origin/main 1 个提交未记录）；该节自称"全部经当前源码核验" | SKILL.md §13.1 首行 |
| 3 | P1 | **SKILL-ACCOUNT-HANDOFF.md §五"P0 未落地/上游源码在 /tmp/gkd-upstream"过时状态**：P0 已落地、/tmp 克隆不存在；该文件被 MAINTENANCE §六引用为交接"详细版"，会误导冷启动 | reports/skill/SKILL-ACCOUNT-HANDOFF.md |
| 4 | P2 | **FastQuery 系统归属混淆**：`findAccessibilityNodeInfosByText`（Android API）三处文档被系于 gkd-selector/FastQuery.kt 名下；实际调用点在 gkd-app `A11yQueryContext.getFastQueryNodes`（:228→getA11ByText），FastQuery.kt 是快查询值模型（Id/Vid/Text） | module-diagnostics §2.9；module-mapping M1；GKD-UPSTREAM-INDEX #4/#5 |
| 5 | P2 | **ActionPerformer ":32" 行号侧别歧义**：上游 :32 / 本地 :94，M17 未标侧别，与 module-diagnostics §2.2 的本地 :94 表面冲突 | module-mapping.md M17 |
| 6 | P2 | **SKILL L9 引用悬空 commit `93441311`**：灾难恢复重写历史后不可 `git show`，新 AI 无法核对该基准 | SKILL.md 第 9 行 |
| 7 | 边界 | SubsLinkDialogState.kt 未带入的删除意图未考据（声明式 NEED_MORE_EVIDENCE，非遗漏） | module-mapping §四/§六 |
| 8 | 边界 | B 类非引擎文件 diff 行数未逐文件量化（声明"诊断时现场取"，按需设计） | module-mapping §六 |

另：`SKILL.md §4.2` 曾提"`mini-services/`"目录（第一轮审计已发现，实测仓库无此目录）——复核原文，第一轮升级时未再出现于 §4.2（该行已随 §4.2 重写消失），**无需处理**。

## 九、已修复的问题（6 项修正 + 1 项知识回写，全部记录修改前/后）

| # | 修改前问题 | 修改内容 | 验证依据 |
|---|---|---|---|
| 1 | §八.1（71 口径） | module-mapping §一总表改"C 66（产品面净新增…合计 71 行）"；§3.9 重写为"71 = 66 + rust 5 行"并附口径修正说明与复现命令；UPSTREAM-METADATA §三同步 | `diff -rq` + `grep -v rust` 实测 66；修正后文本与命令输出一致 |
| 2 | §八.2（仓库状态） | SKILL §13.1 首行重写：主仓=GitHub/镜像=Gitee、origin 因克隆而异（不得当主仓判据）、main 基线 9748d56、领先 origin/main 1 提交、工作区常态说明 | `git remote -v`/`git log`/`git status` 实测 |
| 3 | §八.3（HANDOFF 过时） | 文件头**追加**状态更新标注（原文未动，符合审计报告保留原则）：P0 已落地、三件套已迁入、交接以 MAINTENANCE §六为准 | 追加块与仓库现状逐项对账 |
| 4 | §八.4（FastQuery 归属） | 三处统一补注"系统 API 调用点在 A11yQueryContext.getFastQueryNodes（:228），FastQuery.kt 为值模型" | `rg findAccessibilityNodeInfosByText` 全局检索 + A11yQueryContext :225-240 实读 |
| 5 | §八.5（:32 侧别） | M17 改"上游 :32 / 本地 :94（diff 致行号漂移）"，与 module-diagnostics §2.2 显式互指 | 两侧 `rg -n 'suspend fun perform'` 实测 |
| 6 | §八.6（93441311 悬空） | SKILL L9 补注：灾难恢复前历史 commit，树等价 9748d56，以当前源码为准 | `git cat-file -t 93441311` 实测（不存在） |
| 7 | 知识回写 | module-mapping §六第 3 行 NEED_MORE_EVIDENCE"rust/core 与 main 一致性"→ 二轮已复核销项（41 文件全 Rust 侧 + Skill 5 文件零差异，证据闭合） | `git diff main rust/core` 全量实测 |

## 十、未解决的问题（不阻塞验收）

1. **Skill 成果纳入 main**：迁移评估已给出（§三），等待用户批准执行——按设计这是用户决策点，非 Skill 缺陷。
2. **maintainer 脚本资产并入 `scripts/skill/`**：第一轮已声明待裁决，本轮维持（MAINTENANCE §五"本轮不动"表述继续有效）。
3. **SubsLinkDialogState.kt 删除意图考据**（§八.7）：补证方式已注明（查 v8.0.7 首次导入提交）；不阻塞任何诊断路径。
4. **B 类非引擎文件逐行计数**（§八.8）：按"诊断时现场取"设计运行，无需预量化。
5. **真机矩阵 / 令牌现状**：沿 SKILL §13.3 既有 BLOCKED（与 Skill 质量无关，属环境事实）。

## 十一、P0 / P1 / P2 验收结果

| 级别 | 判定标准 | 发现 | 已修 | 残留 | 结果 |
|---|---|---|---|---|---|
| P0 | 错误源码路径/错误映射/错误核心架构/危险指令/破坏兼容性规则 | **0** | — | 0 | **通过** |
| P1 | 诊断断链/知识缺失/引用失效/版本快照错误/迁移不完整 | 3 | 3 | 0 | **通过** |
| P2 | 重复/结构/索引/表述 | 3 | 3 | 0 | **通过** |

（P2 层面另有 2 项声明式证据边界与 1 项审计遗留小项已确认无需处理，见 §八。）

## 十二、验收结论

# **通过**

依据：

1. P0 零发现——10 个映射点、5 条特殊断言、快照完整性、调用链行号（20+ 处抽验）全部与实际源码吻合，无任何危险指令或兼容性破坏规则；
2. P1 3 项全部当场修复并以实测闭环（含真实网络复核上游基准仍零滞后）；
3. P2 3 项全部修复；
4. 五个诊断场景按升级后 SKILL.md 实际走通，对照流程在真实链路上可用；
5. 新 AI 十问全部达标；引用完整性 66 处零真实断链；
6. Git 边界全程合规（只读元数据；未提交/未推送/未合并/未切分支）。

**通过的含义**：Skill 升级第一轮 + 第二轮修正的成果达到正式使用标准，可以支撑新账号、新 AI 的诊断、修复、对照、维护全流程。**成果真正"换号即得"的最后一步是纳入 main（§三迁移评估）——该动作需用户批准，是本验收报告之后唯一待办。**

## 十三、后续维护建议

1. **优先**：批准并执行 §三补丁法迁移（stash → main → 审查 → 提交 → 推送）；提交前跑 `bash scripts/secret-scan.sh`（Skill 内容虽经本轮检查无敏感值，发布纪律照走）。
2. 迁移完成后在维护会话执行 MAINTENANCE §二核对流程（5 项，约 3 分钟）作为 main 上的首次快照核对，并更新 §13.1"工作区常态"表述的时点。
3. 维持月度上游检查（下次 2027-01 中旬；一分钟命令在 upstream-change-history.md §二）；上游若出现新 commit，严格走 §三流程，暂不合并清单 12 文件人工评审。
4. case-index 每季度巡检（适用版本 + release-evidence 链接存在性）；下一批案例从 v2.1.46 之后的修复中按九字段准入。
5. `SubsLinkDialogState.kt` 考据可安排在任意维护会话顺带完成（一条 git 命令的量级）。
6. 本报告（SKILL-FINAL-ACCEPTANCE.md）与五份审计报告同级保留于 reports/skill/，后续轮次引用时以本报告为最新状态基准。

---

> 修改文件总账（本轮）：SKILL.md（2 处）、module-mapping.md（4 处）、UPSTREAM-METADATA.md（1 处）、module-diagnostics.md（1 处）、GKD-UPSTREAM-INDEX.md（1 处）、SKILL-ACCOUNT-HANDOFF.md（追加标注）、本报告（新建）。未触碰：业务源码 / Gradle / Manifest / 订阅规则 / 签名 / Token / Release / Rulesets；未执行：Git 提交 / 推送 / 合并 / 变基 / cherry-pick / 分支切换。
