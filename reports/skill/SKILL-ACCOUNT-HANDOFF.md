# Skip-Ad Skill 账号交接与移植指南（SKILL-ACCOUNT-HANDOFF.md）

> ---
> **【状态更新标注（2026-12-18 第二轮验收时追加，原文未改动）】**
>
> 本报告写于第一轮**只读审计**阶段。其中 §五描述的"当前（P0 未落地）：上游源码在 `/tmp/gkd-upstream`"**已过时**：第一轮实施（P0/P1/P2）已于 2026-12-18 全部落地——
>
> - GKD 固定快照现位于 `.agents/skills/skip-ad-project/references/gkd-snapshot/`（离线可用、换号即得，`/tmp/gkd-upstream` 不再需要且通常不存在）；
> - §五"对照三件套建议 P1 迁入 references"已执行：文件级映射 = `references/upstream-comparison/module-mapping.md`（`reports/skill/PROJECT-GKD-SOURCE-MAPPING.md` 保留为审计依据）；
> - §四"账号迁移验证清单"的三个"P0 落地后"项均已成现实，验收记录见同目录 `SKILL-FINAL-ACCEPTANCE.md`。
>
> **跨账号交接请以 `MAINTENANCE.md` §六 + 仓库内 Skill 现状为准**；本报告其余内容（冷启动清单、环境差异备忘、双体系裁定、Rust 线处置）仍有效。
> ---

> 生成日期：2026-12-18 · 场景：换新账号 / 新会话 / 新 Agent 接手 Skip-Ad 维护
> 目标：**只要加载 skip-ad-project Skill，就能迅速理解 Skip-Ad 并按统一工程规范开展工作**（本次升级战略的验收标准）。

---

## 一、新会话冷启动清单（按序执行，约 15 分钟达工作状态）

| 步 | 动作 | 说明 |
|---|---|---|
| 1 | 读 `CLAUDE.md`（1115 行，56 节） | 规则唯一权威，不许跳读——所有"永久记住"的规约都在这 |
| 2 | 读 `docs/recurring-problems.md`（P1–P13） | 复发问题档案；修复任何问题前先查档案，禁止重复已证伪修法 |
| 3 | 读 `.agents/skills/skip-ad-project/SKILL.md` | 架构地图 + 工作模式 + 证据链流程（升级后含上游对照章节） |
| 4 | 按任务域读 references：`module-diagnostics.md` 对应模块 / `diagnosis-playbooks.md` 对应剧本 / `PROJECT-GKD-SOURCE-MAPPING.md`（上游对照） | 禁止一次全读 |
| 5 | 环境预检三件（CLAUDE.md §二十一）：`git remote -v`、`~/.config/skip-ad/gh-token`、Android SDK `/home/z/android-sdk` | 缺项如实标 BLOCKED，不伪装完成 |
| 6 | 确认版本现状：`rg gkdVersion skip-ad-v8/build.gradle.kts` + `update/latest.json` | 一切版本比较 versionCode 优先 |
| 7 | 声明工作模式（A–G 之一）后开工 | 修复类任务先交五件套等批准 |

**当前项目事实快照（2026-12-18，供冷启动对表，以源码复核为准）**：v2.1.46 / versionCode 97800；分支 main（另有 rust/core 为已停止的 Rust 实验线，**不再推进**）；包名 com.zai.adshield（v7/v8 同名，覆盖升级生命线）；上游基线 GKD v1.13.2 = 301e7e0a；GPL-3.0。

---

## 二、环境差异备忘（不同机器/沙箱的真实差异）

| 项 | 标准环境（用户本地/其他沙箱） | 本审计沙箱 | 影响 |
|---|---|---|---|
| 仓库路径 | `/home/z/Skip-Ad`（skip-ad-maintainer 技能记录的路径） | `/home/z/my-project/Skip-Ad` | **路径漂移**：maintainer 技能内所有绝对路径引用失效；新会话以 `pwd`/`git rev-parse --show-toplevel` 定位仓库 |
| skip-ad-maintainer 权威源 | 期望 `.agents/skills/skip-ad-maintainer/`（随仓库） | **不存在**（git 历史从未有） | 双副本同步机制不可执行（见 §三） |
| 平台副本 | `/home/z/.zai/skills/skip-ad-maintainer/` | 在场（孤本） | ZChat/Z.ai 平台加载用它 |
| Android SDK | `/home/z/android-sdk` | 缺失（ENV-BLOCKED） | jvmTest 可跑、APK 构建不可（CLAUDE.md §八 配方可重建） |
| 运维令牌 | `~/.config/skip-ad/gh-token`（0600） | 缺失 | push/Release/Issue 答复 BLOCKED；修复代码可先行 |
| 磁盘 | — | 9.9GB 总量 / 1.9GB 可用（81%，接近 85% 阈值） | 克隆类操作须浅克隆；大文件操作前 `df -h` |
| Gitee 令牌 | `~/.gitee-token` | 缺失 | Gitee 镜像操作 BLOCKED |

> **新账号/新沙箱的通用铁律**：环境缺失是事实不是障碍——修复代码先行（本地提交），发布/推送类动作如实标 BLOCKED 并给出解锁条件（CLAUDE.md §二十一既定规约，多环境实测有效）。

---

## 三、双 Skill 体系与权威链（交接时必须知道的事实）

**现状**：两套体系并行——

| | `skip-ad-project` | `skip-ad-maintainer` |
|---|---|---|
| 位置 | `.agents/skills/skip-ad-project/`（随仓库，GitHub 可见） | 仅 `/home/z/.zai/skills/`（平台孤本） |
| 内容 | 开发规范 + 诊断工作台（449+648+270 行，2026-12-17 生成） | 六模式维护工作流 + 5 脚本 + 3 模板（187 行主文件） |
| 权威链 | 仓库即权威 | 自称权威源在 `/home/z/Skip-Ad/.agents/skills/skip-ad-maintainer/`——**该路径在任何已知环境都不存在** |
| 重叠 | 工作模式/预检/BLOCKED 语义/发布纪律（约 40% 重叠） | 同左 |

**交接裁定（本次审计结论，待用户最终批准）**：
1. `skip-ad-project` 是**事实上的仓库权威 Skill**（随仓库走 = 换号即得，符合战略目标）；
2. `skip-ad-maintainer` 的**脚本资产**（preflight.sh / verify-all.sh / issue-triage.mjs / issue-gardener 相关）有独立价值，但其平台副本形态无法随仓库迁移——**建议**：获批后将脚本与可复用流程并入 `.agents/skills/skip-ad-project/scripts/`（或仓库 scripts/skill/），平台副本退役；**在本裁定落地前，新会话遇到两者规则冲突时，以 skip-ad-project + CLAUDE.md 原文为准**；
3. 严禁手工 rsync 两个体系（maintainer 技能 §8 自身的同步规约已因权威源断链而失效）。

---

## 四、Skill 加载方式（按 Agent 平台）

| 平台 | 加载方式 |
|---|---|
| Z.ai / ZChat（本环境） | 平台自动发现 `/home/z/.zai/skills/`；仓库内 skill 由 Agent 按路径 Read `.agents/skills/skip-ad-project/SKILL.md` |
| Claude Code / Codex / 其他 CLI Agent | `.agents/skills/` 是通用约定目录——SKILL.md frontmatter（name/description）即触发描述；直接 Read 即加载 |
| 任何 Agent（兜底） | 冷启动清单（§一）前 3 步手动 Read 三个文件即可等效加载——**Skill 的本质是随仓库走的三份 markdown + 快照，无平台锁定** |

**账号迁移验证清单**（换号后自检）：
- [ ] 能读到 `.agents/skills/skip-ad-project/SKILL.md` 且版本节 = 最新（对照 `update/latest.json`）；
- [ ] （P0 落地后）`references/gkd-snapshot/UPSTREAM-METADATA.md` 在场且 baseline = 301e7e0a；
- [ ] （P0 落地后）`diff -r references/gkd-snapshot/gkd-selector skip-ad-v8/gkd-selector` 输出为空（快照健康自检）；
- [ ] CLAUDE.md / recurring-problems.md 可读且行数 ≥ 1115 / 260（防截断克隆）；
- [ ] `git log --oneline -3` 与 dist/ 最新 APK 版本对应（防旧克隆）。

---

## 五、上游对照资产交接（P0 落地前后的差异）

**当前（P0 未落地）**：上游源码在 `/tmp/gkd-upstream`（12MB，301e7e0a）——**临时目录，随沙箱回收消失**。新会话需要对照时按 GKD-UPSTREAM-SOURCE-ANALYSIS.md §一元数据重新浅克隆（1 分钟）：
```bash
git clone --depth 1 --single-branch https://github.com/gkd-kit/gkd.git /tmp/gkd-upstream
# 核对：git -C /tmp/gkd-upstream log -1 --format=%H  == 301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d
```
**P0 落地后**：快照随仓库（`.agents/skills/skip-ad-project/references/gkd-snapshot/`），离线可用、换号即得——届时 `/tmp` 克隆仅用于上游更新检查。

**对照三件套交接**（无论 P0 是否落地都随 reports/skill/ 存在，建议 P1 迁入 references/）：
1. `PROJECT-GKD-SOURCE-MAPPING.md`——11 域映射 + 五源差异分类；
2. `GKD-UPSTREAM-SOURCE-ANALYSIS.md`——上游元数据/基准结论/15 模块分析；
3. （P0）`UPSTREAM-METADATA.md`——基准 commit 唯一权威。

## 六、Rust 线索产处置（交接须知）

`rust/core` 分支（41 文件 +7012 行：rust workspace、RustBridge/RustNative 桥接、差分对拍 13,739 用例）为**历史研究资料**：保留不删除、不继续扩展、不作为实施目标；生产调用链（main）从未接入 Rust。新会话**不得**因该分支存在而恢复 Rust 方向；如需了解其内容，读分支提交信息即可（a84d40e/15d0105）。相关历史报告在 `download/`（本地交付物）与 reports/ 中，同样只读保留。

## 七、交接验收标准（Skill 升级战略的最终判据）

新账号 + 新会话 + 只依赖仓库内资产（无平台副本、无历史会话记忆）：
1. 15 分钟内完成冷启动清单并正确陈述当前版本/架构/红线（§一）；
2. 给定一个用户反馈（如"某应用广告不跳"），能按证据链走到源码定位，并**主动执行上游对照**且给出五源判定（升级后）；
3. 修复方案自动过七问 + 十条铁律，测试结论无谎报（NOT_RUN/BLOCKED 语义）；
4. 上游问题（"GKD 有没有相关修复"）能基于快照 + 映射表回答，而不是现场猜。

满足 1/3/4（2 依赖 P1 落地）即视为 Skill 达到"专业开发助手"交接标准。

## 八、本轮交接资产的完整性声明

本报告与同批四份（SKILL-CURRENT-AUDIT / GKD-UPSTREAM-SOURCE-ANALYSIS / SKILL-UPGRADE-ROADMAP / PROJECT-GKD-SOURCE-MAPPING）共同构成 Skill 升级第一轮（只读审计+方案设计）的完整交付：
- 全部结论基于实测（逐文件读取 + git/网络/diff 实操），无凭记忆断言；
- 五份报告写入前均已确认目标不存在（零覆盖）；
- 未修改任何 Skill 文件、业务源码与配置（执行边界合规）；
- 快照与流程的**实施**待用户批准 SKILL-UPGRADE-ROADMAP.md §八 P0–P2 计划后执行。
