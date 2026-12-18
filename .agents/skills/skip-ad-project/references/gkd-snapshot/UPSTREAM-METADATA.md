# 上游版本记录（UPSTREAM-METADATA.md）——Skip-Ad ↔ GKD 上游关系的唯一权威

> 本文件是 Skill 内所有"上游版本/基准/同步状态"类信息的**唯一权威源**（Single Source of Truth）。
> SKILL.md、module-mapping.md、behavior-differences.md 中的版本类数字一律引用本文件，不另行维护副本。
> 维护流程见 `../../MAINTENANCE.md`；每次维护会话核对一次，上游检查至少每月一次。

## 一、基准与快照（当前状态）

| 项 | 值 |
|---|---|
| 上游仓库 | https://github.com/gkd-kit/gkd |
| 上游默认分支 | `main` |
| **基准 commit（baseline）** | `301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d`（tag v1.13.2，commit message "chore: prepare v1.13.2 release"，日期 2026-11-13T07:35:36Z） |
| 基准 git tree hash | `19739a90b616f1fa37ab7662953238c3fa506fbc` |
| **最近检查 commit（latest checked）** | `301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d`（= baseline，**零滞后**） |
| 最近检查日期 | 2026-12-18 |
| 检查方式 | GitHub API `GET /repos/gkd-kit/gkd/commits/main` 返回 SHA 与本地浅克隆 `git log -1` 双确认 |
| 快照位置 | 本目录（`references/gkd-snapshot/`），获取日期 2026-12-18 |
| 快照获取方式 | `git clone --depth 1 --single-branch` 后复制工作区（排除 `.git`），**本地零修改** |
| 快照完整性 | `SHA256SUMS.txt`（1196 文件全量校验通过，2026-12-18）；与上游工作区 `diff -r` 零差异 |
| 上游许可证 | GPL-3.0（`LICENSE` 原样保留，与 Skip-Ad `skip-ad-v8/LICENSE` 逐字节一致，md5 `e49f4652534af377a713df3d9dec60cb`） |
| 本快照本地新增文件（非上游内容） | `UPSTREAM-METADATA.md`（本文件）、`README-SOURCE.md`、`SHA256SUMS.txt` |

## 二、版本关系结论（依据 reports/skill/GKD-UPSTREAM-SOURCE-ANALYSIS.md）

1. **Skip-Ad v8 的上游基准 commit = 上游当前 HEAD = `301e7e0a`（v1.13.2）**——上游在基线之后（2026-11-13 起）零新提交，**D 类差异（上游已改未同步）当前为零**。
2. 依据：README 三处基线声明（"本项目基线为上游 1.13.2"）+ docs/CHANGELOG v2.1.45 "GKD v1.13.2 逐行对照"记载 + 文件级实测（gkd-selector/gkd-aidl/gkd-hidden-api/gkd-a11y-fixture 与该 commit 逐字节一致）。
3. 未来任何"上游有新修复"的判断都以 `301e7e0a` 为分叉点：其后新 commit 才是 D 类差异候选。

## 三、差异全景（详见 upstream-comparison/）

- 修改文件清单与五源分类（A 直接继承 / B 自行修改 / C 新增 / D 上游已改未同步 / E 有意设计差异）：`../upstream-comparison/module-mapping.md`
- 行为级差异与原因：`../upstream-comparison/behavior-differences.md`
- 概要（2026-12-18 实测，二轮复核修正口径）：gkd-app 108 文件修改 + 71 新增（**产品面净新增 66 + rust/ 实验目录 5 行**，见 module-mapping.md §3.9 口径修正）+ 1 上游文件未带入（`SubsLinkDialogState.kt`）；gkd-android 18 修改 + 9 新增 + 1 未带入；gkd-db 7 修改 + 3 新增（schema 20）；gkd-selector / gkd-aidl / gkd-hidden-api / gkd-a11y-fixture **逐字节一致**。

## 四、暂不合并清单（上游更新时禁止直接覆盖，必须人工三方评审）

matching 引擎域 12 文件（Skip-Ad 叠加优化载体，CLAUDE.md §五十四.3 红线）：

| # | 文件（gkd-app，src/commonMain 或 androidMain 下 …/li/gkd/app/） | 上游行数 → 本地行数 | 叠加内容 |
|---|---|---|---|
| 1 | `matching/MatchScheduleMachine.kt` | 385 → 392 | 决策机细节适配（diff 11 行） |
| 2 | `matching/MatchCoordinator.kt` | 731 → 739 | 命令分发适配（diff 10 行） |
| 3 | `matching/query/RuleQuery.kt` | 142 → 150 | 前台冲突取消等（diff 8 行） |
| 4 | `matching/input/MatchInputs.kt` | 345 → 414 | 稳态地板/开屏保护窗合并/自应用事件闸（diff 77 行） |
| 5 | `matching/input/MatchTimingPolicy.kt` | 26 → 63 | 三个自有时序面 settledContentFloor/settledFollowUp/splashFastWindow |
| 6 | `matching/AndroidMatchHost.kt` | 1035 → 1353 | 检出归因/补偿扫描/闸门细化（diff 354 行） |
| 7 | `matching/query/A11yQueryContext.kt` | 769 → 794 | 节点缓存 TTL 回补等（diff 39 行） |
| 8 | `matching/action/ActionPerformer.kt` | 339 → 426 | 特权 tap 三态降级/短手势 ≥150ms（diff 145 行） |
| 9 | `service/A11yService.kt` | 268 → 294 | 连接编排细化（diff 26 行） |
| 10 | `subscription/SubscriptionRepository.kt` | 808 → 984 | 内嵌种子/removedSeeds/本地订阅（diff 178 行） |
| 11 | `matching/action/A11yGestures.kt` | — | 手势回调 10s 兜底 |
| 12 | `model/GkdAction.kt` | — | outcomeReason 扩展 |

另：`matching/input/MatchEventDecision.kt`、`matching/input/AndroidForegroundState.kt`（静默重入复位）同为 B 类修改，随上表一并评审。

## 五、上游更新操作规约（人工执行，禁止自动化覆盖）

1. **检测**：比对 `GET /repos/gkd-kit/gkd/commits/main` 的 SHA 是否 ≠ `301e7e0a…`（一分钟；CLAUDE.md §七禁止定时任务，须会话内手动）。
2. **有新提交时**：先浅克隆新版到 `/tmp/gkd-snap-new`，`diff -r 旧快照 新克隆` 生成差异报告存 `reports/upstream-diff-<日期>.md`；按判据序评估（matching 引擎修复 > 订阅解析兼容 > selector > 其他）。
3. **同步决策**：该文件若在 §四暂不合并清单 → 人工三方合并评审；未在清单 → 可直接引入，但必须过完整测试面（SKILL.md §十）。
4. **更新快照**：确认引入决策后，以新版全量替换本目录上游内容（保留三个本地文件），重新生成 `SHA256SUMS.txt`，更新本文件第一/二节与 `../upstream-comparison/upstream-change-history.md`。
5. **禁止**：任何脚本/会话未经人工审查直接用上游内容覆盖 `skip-ad-v8/` 源码；跳过差异报告直接同步。
