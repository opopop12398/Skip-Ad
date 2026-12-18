# Skip-Ad Skill 维护说明（MAINTENANCE.md）

> **定位**：`skip-ad-project` 技能自身的维护手册——版本快照核对、上游月检、知识库更新、双体系边界、跨账号交接。凡"维护会话"（非功能开发）与本文件职责匹配时，先读本文件再动手。
> **权威链**：CLAUDE.md（规则唯一权威）→ 本技能 SKILL.md（导航与工作流）→ references/（索引与知识）。上游关系唯一权威：`references/gkd-snapshot/UPSTREAM-METADATA.md`。

---

## 一、技能资产清单（2026-12-18 升级后）

| 资产 | 路径 | 职责 |
|---|---|---|
| 主文件 | `SKILL.md`（14 章） | 触发范围/七模式/诊断系统（含 §三.7 强制上游对照）/架构地图/永久规则/资产总表/剧本库/工作流/兼容/测试/安全/汇报/事实快照 |
| 模块索引 | `references/module-diagnostics.md` | 10 模块诊断索引（模块 2 含 §2.9 gkd-selector 内部结构索引） |
| 诊断剧本 | `references/diagnosis-playbooks.md` | 5 剧本（每个含"上游对照"步骤） |
| 上游映射 | `references/upstream-comparison/module-mapping.md` | 文件级映射 + 差异五源 + 各域逐文件清单 |
| 行为差异 | `references/upstream-comparison/behavior-differences.md` | 行为级差异 20 项 + 决策树 |
| 上游导读 | `references/upstream-comparison/GKD-UPSTREAM-INDEX.md` | 15 问题域上游入口 + 上游文档导读 |
| 上游历史 | `references/upstream-comparison/upstream-change-history.md` | 上游检查日志与同步流程 |
| 上游快照 | `references/gkd-snapshot/`（1196 上游文件 + 3 本地文件） | GKD 301e7e0a 源码真身（GPL-3.0，来源声明见其 README-SOURCE.md） |
| 案例索引 | `references/case-index.md` | 修复案例九字段索引 + 证据等级准入 |
| 审计报告 | `reports/skill/*.md`（5 份，只读） | 2026-12-18 只读审计依据（与本技能冲突时以技能内较新实测为准） |

**变更纪律**：新增文件必须有唯一职责与 SKILL.md §六总表入口；删除/合并文件须确认无其他文件引用（grep 校验）；SKILL.md 规则性修改前先过 §5.11 负向清单与 recurring-problems §0。

## 二、版本快照核对流程（每次维护会话执行，约 3 分钟）

> 目的：根治审计发现的"数字快照无更新机制"结构性弱点（SKILL.md §13.1 曾漂移一个版本无人修）。

| # | 核对项 | 命令/位置 | 期望一致的目标文件 |
|---|---|---|---|
| 1 | 版本号/版本码 | `rg 'gkdVersionName\|gkdVersionCode' skip-ad-v8/build.gradle.kts` | SKILL.md §4.3、§13.1；`update/latest.json` |
| 2 | RULES_VERSION | `rg 'RULES_VERSION\s*=' skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/VendorSplashRules.kt` | SKILL.md §5.2、§13.1 |
| 3 | 核心文件行数 | `wc -l skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/webui/WebUiBridge.kt` 与 `assets/www/app.js`（用 ≈ 值，±5 行内不修） | SKILL.md §4.3、§13.1 |
| 4 | 上游基准与快照健康 | `(cd .agents/skills/skip-ad-project/references/gkd-snapshot && sha256sum -c SHA256SUMS.txt \| grep -cv ': OK$')` 期望 0 | UPSTREAM-METADATA.md §一 |
| 5 | 上游最新状态 | `git ls-remote https://github.com/gkd-kit/gkd.git refs/heads/main` 与基准比对 | UPSTREAM-METADATA.md §一 + upstream-change-history.md 追加条目 |

不一致时的处理：以源码为准 → 修正 SKILL.md 对应快照值 → 在提交说明中记录"快照核对修正"。**禁止**只改文档不核实源码，或反之。

## 三、上游月检与同步（详见 upstream-change-history.md + UPSTREAM-METADATA.md §五）

1. 每次维护会话顺带执行 §二.5（一分钟）；至少每月一次正式检查并追加日志条目。
2. 上游有新提交 → 按 upstream-change-history.md §三流程：拉新版 → diff 报告存 `reports/upstream-diff-<日期>.md` → 模块分类 → 影响评估（判据序：matching 引擎 > 订阅解析 > selector > 其他）→ **人工审查**同步决策。
3. **绝对禁止**：自动覆盖 `skip-ad-v8/` 源码；跳过差异报告；对暂不合并清单（UPSTREAM-METADATA §四，12 文件）直接覆盖。
4. 同步执行后：更新快照全量 + SHA256SUMS + UPSTREAM-METADATA + module-mapping 重跑 diff + case-index/behavior-differences 增量更新 + 跑完整测试面。

## 四、知识库更新与过期检测

| 载体 | 更新时机 | 过期检测 |
|---|---|---|
| `references/case-index.md` | 走完 SKILL.md §三.7 且验证通过的案例 | 每季度巡检"适用版本"字段与引用的 release-evidence 文件存在性；【推断】区条目验证后升级移区 |
| `references/upstream-comparison/behavior-differences.md` | 新发现行为差异（对照流程产出） | 上游快照更新后重跑各域 diff，行为面变化即修订 |
| `references/upstream-comparison/module-mapping.md` | 上游快照更新 / 本地引擎域大改 | "最后核对 commit"以 UPSTREAM-METADATA 为准；新增行必须带实测证据 |
| SKILL.md §13 快照值 | §二核对流程发现漂移 | §二每次维护会话兜底 |
| CLAUDE.md / docs/recurring-problems.md | **不在本技能维护范围**（规则层，由项目维护流程管理） | 本技能只引用不搬运 |

## 五、双 Skill 体系边界（2026-12-18 审计裁定落地）

| | `skip-ad-project`（本技能） | `skip-ad-maintainer`（平台技能） |
|---|---|---|
| 位置 | `.agents/skills/skip-ad-project/`（随仓库，GitHub 可见，换号即得） | 仅 `/home/z/.zai/skills/skip-ad-maintainer/`（平台孤本；其自称的权威源 `.agents/skills/skip-ad-maintainer/` 在本仓库 git 全史中从未存在——断链） |
| 角色 | **仓库内唯一维护对象**（本文件的唯一管辖范围） | 平台侧遗留；**本技能不假装能修改它**，也不 rsync 同步（其同步规约因权威源断链已失效） |
| 冲突处理 | 两者规则冲突时，**以本技能 + CLAUDE.md 原文为准** | — |
| 待裁决 | 其脚本资产（preflight.sh/verify-all.sh 等五个）是否并入本仓库 `scripts/skill/`——**需用户批准，本轮不动** | — |

新会话注意：若平台自动加载了 skip-ad-maintainer，以本技能为工作基准；maintainer 的六模式工作流可作参考，但其记录的绝对路径（`/home/z/Skip-Ad`）在多数环境已漂移，一切以 `git rev-parse --show-toplevel` 实测为准。

## 六、跨账号 / 新会话移植（冷启动清单）

**15 分钟冷启动序列**（详细版：reports/skill/SKILL-ACCOUNT-HANDOFF.md）：

1. 读 `CLAUDE.md`（规则唯一权威，不跳读）→ 2. 读 `docs/recurring-problems.md`（P1–P13，修复前先查档案）→ 3. 读本技能 `SKILL.md` → 4. 按任务域读 references 对应文件（禁止一次全读）→ 5. 环境预检（`git remote -v`、令牌、Android SDK——缺项标 BLOCKED 不伪装）→ 6. 核对版本现状（build.gradle.kts + latest.json）→ 7. 声明工作模式（A–G）后开工。

**换号自检清单**（迁移验证）：

- [ ] `SKILL.md` 可读且 §13.1 版本 = 当前源码版本（不一致先跑 MAINTENANCE §二核对）；
- [ ] `references/gkd-snapshot/UPSTREAM-METADATA.md` 在场且 baseline = `301e7e0a`；
- [ ] `diff -r --exclude=build references/gkd-snapshot/gkd-selector skip-ad-v8/gkd-selector` 零输出（快照健康）；
- [ ] `sha256sum -c SHA256SUMS.txt`（快照目录内）全部 OK；
- [ ] CLAUDE.md / recurring-problems.md 行数 ≥ 1115 / 260（防截断克隆）；
- [ ] `git log --oneline -3` 与 dist/ 最新 APK 版本对应（防旧克隆）。

**环境差异事实**（新沙箱常见）：仓库路径可能非 `/home/z/Skip-Ad`（以 `pwd`/`git rev-parse` 定位）；Android SDK/令牌缺失属环境事实——修复代码先行，推送/发布类动作如实标 BLOCKED（CLAUDE.md §二十一既定规约）。

**Rust 线索产处置**：`rust/core` 分支（41 文件 +7012 行）为历史研究资料——保留不删除、不扩展、不作为实施目标；**新会话不得因该分支存在而恢复 Rust 方向**（用户明令冻结）。

## 七、本技能的修改权限边界（继承用户指令）

允许：修改本技能文件、references、索引、维护文档、GKD-COMPAT.md 类文档的历史标注。
禁止：修改业务源码/Gradle/Manifest/订阅规则/签名/Token/Release/GitHub 设置；删除旧 Skill 与有效诊断剧本；自动合并上游；Git 提交与推送（须用户明令）。
