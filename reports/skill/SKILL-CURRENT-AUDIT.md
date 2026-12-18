# 现有 Skill 审计报告（SKILL-CURRENT-AUDIT.md）

> 审计日期：2026-12-18 · 审计性质：只读审计（未修改任何 Skill 文件与业务源码）
> 审计人：AI Agent（skip-ad-maintainer 技能加载后按模式 A + 模式 E 执行）
> 审计对象：`.agents/skills/skip-ad-project/`（仓库内项目专属 Skill）及其关联文档体系

---

## 一、审计范围与实际读取清单

本次审计**实际逐行读取**了以下文件（非文件名推断）：

| 文件 | 行数 | 性质 |
|---|---|---|
| `.agents/skills/skip-ad-project/SKILL.md` | 449 | 项目专属 Skill 主文件 |
| `.agents/skills/skip-ad-project/references/module-diagnostics.md` | 648 | 10 模块诊断索引 |
| `.agents/skills/skip-ad-project/references/diagnosis-playbooks.md` | 270 | 5 个诊断剧本 |
| `CLAUDE.md` | 1115 | 仓库永久工作记忆（55+1 节） |
| `docs/recurring-problems.md` | 260 | 永久问题档案 P1–P13 |
| `docs/GKD-COMPAT.md` | 156 | GKD 订阅兼容说明（v7 时代） |
| `README.md`（GKD 声明段） | — | 基线声明来源 |
| `docs/CHANGELOG.md`（v8.0.7 / v2.1.45 / v8.2.7 节） | — | 版本史核验 |
| 平台副本 `/home/z/.zai/skills/skip-ad-maintainer/SKILL.md` | 187 | 双体系对照 |

另执行了源码级核验：`skip-ad-v8/build.gradle.kts`、`VendorSplashRules.kt`（RULES_VERSION）、`app.js`/`WebUiBridge.kt` 行数、`skip-ad-v8/LICENSE` 与上游 LICENSE 逐字节比对、GKD 上游 v1.13.2 全仓 diff（见 GKD-UPSTREAM-SOURCE-ANALYSIS.md）。

**审计时仓库状态**：分支 `rust/core`（工作区干净，与 main 差异全部为 Rust 新增文件，gkd 核心代码与 main 一致）；当前版本 **v2.1.46 / versionCode 97800**；`reports/skill/` 目录此前不存在（本报告为首建）。

---

## 二、现有 Skill 资产全景

### 2.1 仓库内项目专属 Skill：`skip-ad-project`（随仓库走，GitHub 可见）

- **SKILL.md**（449 行）：触发范围与七种工作模式（A–G）→ 启动协议 → 智能诊断系统（证据链九步、现象转译、日志规范、根因输出格式、官方 Skills 路由表、修复纪律）→ 项目架构地图（多仓关系、目录布局、v8/v7 工程详解、版本体系、四条核心调用链、构建发布管道）→ 永久开发规则 11 组（§5.1–5.11，含负向清单）→ 模块索引摘要 → 剧本库摘要 → 强制九步工作流 → 长期兼容 13 条 → 测试面 → 安全边界 → 七问汇报 → 已验证事实/CONFIRMED 风险/BLOCKED 清单 → 时效警告。
- **references/module-diagnostics.md**（648 行）：10 大模块（无障碍服务 / 匹配引擎 / 结果记录 / 订阅 / 更新检查 / 多镜像下载 / 签名安装 / WebView·Compose 入口 / 反馈 Issue / v7-v8 兼容）每个模块 8 节：改前必读（文件+行数）、关键方法（文件:行）、调用关系图、日志关键词（真实字面量）、常见故障→源码位置、排查步骤、测试入口、相关历史问题。
- **references/diagnosis-playbooks.md**（270 行）：5 个剧本（无障碍失效 / 更新下载安装失败 / Android 版本兼容 / 规则匹配异常 / ANR 崩溃），每剧本 8 步（转译→采集→日志清单→源码定位→官方 Skill 参与→根因判断表→修复设计→验证），附验证记录。

生成于 2026-12-17，基于当时 main HEAD `93441311` 六路源码调查逐项核实。**质量评价：这是本项目目前成熟度最高的知识载体，结构、证据密度、可执行性均达到生产级。**

### 2.2 平台维护技能：`skip-ad-maintainer`（仅平台副本，权威源断链）

- 现存于 `/home/z/.zai/skills/skip-ad-maintainer/`（SKILL.md 187 行 + references/ + templates/ + scripts/，含 preflight.sh、verify-all.sh、sync-to-platform.sh 等五个脚本）。
- 其自述"权威源：`/home/z/Skip-Ad/.agents/skills/skip-ad-maintainer/`（随仓库走，GitHub 版本唯一权威）"——**实测该路径不存在，且本仓库全部 git 历史（--all）中从未出现过该目录**。即：权威源在当前环境（无论沙箱还是 GitHub 仓库）都不存在，双副本同步机制（§8）在当前环境无法执行，平台副本成为孤本。
- 两者关系：`skip-ad-maintainer` 是六模式维护工作流（A 审计/B Issue 分诊/C 修复/D 性能/E GKD 对照/F 回归），`skip-ad-project` 是开发+诊断规范（七模式）。**功能面重叠约 40%**（工作模式、预检、BLOCKED 语义、发布纪律、GKD 对照纪律各说一遍），但侧重点不同：maintainer 带可执行脚本与模板，project 带更深的源码索引与剧本。

### 2.3 官方 Android Skills（8 个，`.agents/skills/`）

android-cli、android-intent-security、android-permissions-security、android-profiler、anr-audit-and-fix、r8-analyzer、testing-setup、jetpack-compose-performance——由 SKILL.md §三.5 路由表统一调度，安装与更新机制已在 SKILL.md 记载。这部分**状态健康，无需改动**。

---

## 三、十项重点评价（逐条回答）

### 1. SKILL.md 是否足够清晰？ —— **合格，优良**

结构分层合理（先定位→再流程→再规则→再索引→再边界）；"工作模式 A–G 按输入形态对号入座"的设计让新会话能快速入场；§13.4 时效警告与"规则是持久的，数字是易腐的"原则正确。可改进点：SKILL.md 与两个 references 的交叉引用编号（§N）混用两套体系（CLAUDE.md 章节 vs SKILL 自身章节），偶有歧义（如 §5.9 指 SKILL 自身第五章第 9 节，而 §5.6 指 CLAUDE.md §5.6）。

### 2. 是否准确描述当前架构？ —— **总体准确，快照数字已开始漂移**

架构描述（4.1–4.7 多仓关系/目录/v8 工程/版本体系/调用链/管道）与当前源码核验一致。但生成于 v2.1.45（2026-12-17），当前已是 v2.1.46——实测漂移：

| 快照项 | SKILL.md 记载 | 当前实测（2026-12-18） | 漂移原因 |
|---|---|---|---|
| 版本 | v2.1.45 / 97700 | **v2.1.46 / 97800** | v2.1.46 发布 |
| RULES_VERSION | 11（14 条目/13 应用） | **13**（含豆瓣 v12 + 朋友圈 v13 批次） | §五十六两批次 |
| app.js | ≈7093 行 | **7094** 行 | 每版自然漂移 |
| WebUiBridge.kt | ≈2542 行 | **2541** 行 | 同上 |

漂移幅度小且 SKILL 自带"以源码为准"的对冲条款，**不构成错误，但证明"数字快照无更新机制"是结构性弱点**（见评价 10）。

### 3. 是否存在过时信息？ —— **Skill 本体轻微；关联文档严重**

- Skill 本体：仅上表快照漂移，无方向性错误。
- **`docs/GKD-COMPAT.md` 严重过时**：它是 v5.4.0（v7 时代 Web 端）文档，描述"自研 RuleDslParser 100% 语法兼容、不嵌入 GKD 原生引擎"的旧路线——与 v8 现实（直接 fork GKD 基座，gkd-selector 逐字节继承）**方向完全相反**。它不在 Skill 索引内，但按文件名极易被新会话误读为现行架构文档。**建议在升级时将其标注为历史文档或迁移到 docs/history/**。
- SKILL.md §4.2 提到"`mini-services/`"目录，实测仓库根无此目录（轻微）。

### 4. 是否存在重复内容？ —— **存在，三层重复 + 双体系并行**

同一规约在三个载体各写一遍：CLAUDE.md（案例法原文）、skip-ad-project SKILL.md §五（提炼版）、skip-ad-maintainer SKILL.md（工作流版）。三份的口径目前一致（都提炼自 CLAUDE.md），但**双 Skill 体系并行是真实的漂移风险**：skip-ad-maintainer 无权威源，任何一侧更新都无从同步。重复本身有设计意图（导航图 vs 案例法 vs 工作流），不建议合并删除，但需要**明确唯一权威链**（见路线图）。

### 5. 是否缺少核心模块索引？ —— **基本不缺，缺两个层次**

10 模块索引已覆盖全部业务域且定位到文件:行。缺：
1. **上游文件级索引**——SKILL 只有"引擎以 gkd-kit/gkd 为基准"的纪律句，没有"Skip-Ad 文件 X 对应上游文件 Y"的映射（本次已补，见 PROJECT-GKD-SOURCE-MAPPING.md）；
2. **gkd-selector 内部结构索引**——选择器引擎 38 文件（syntax/property/relation/engine）在 module-diagnostics 模块 2 中只有目录级一句线，选择器语义散落在 CLAUDE.md §四十三.1。诊断选择器类问题时缺入口。

### 6. 是否缺少故障诊断流程？ —— **流程已有，缺"强制源码对照"环节**

证据链九步 + 5 剧本 + 每模块排查步骤已形成完整体系。缺口：**所有流程都以"读本项目源码"为终点，没有强制"对照 GKD 上游实现"的步骤**。CLAUDE.md §五十四.3 与 SKILL §5.9 只有一句纪律（"改任何时序常数前先 diff 上游"），但没有：哪个问题类型必须对照、对照什么文件、上游代码在哪（当前依赖临时克隆 /tmp，沙箱回收即失）、对照结论如何记录。这正是本次升级要补的主干（见路线图 §四）。

### 7. 是否缺少 GKD 源码对照能力？ —— **是，当前最大能力缺口**

现状盘点：
- 无本地持久化上游快照（CLAUDE.md §五十四.3 记录的 `/tmp/gkd-upstream` 是临时目录，随沙箱回收消失）；
- 无基准 commit 的结构化记录（基线 v1.13.2 声明散落在 README 三处，Skill 内无记录）；
- 无文件映射表、无差异清单、无上游更新检测机制；
- 实测结论（好消息）：**当前上游 HEAD（301e7e0a，v1.13.2，2026-11-13）就是 Skip-Ad 的基线 commit，上游零滞后**——现在建立快照机制成本最低、无同步包袱（详见 GKD-UPSTREAM-SOURCE-ANALYSIS.md）。

### 8. 是否缺少回归测试要求？ —— **不缺，且质量高**

§十按修改类型对号入座的测试矩阵 + "未执行必须标 NOT_RUN/BLOCKED"纪律 + 每模块测试入口 + 已知 flaky 基线归因规约（§三十六.3/§四十三.3）齐备。可补强项：上游对照类改动（时序常数/引擎语义）的专项回归口径（matchingRegression 场景如何对上游行为锚定）尚无明文。

### 9. 是否缺少版本兼容性分析？ —— **不缺**

§九 13 条长期兼容清单（v7/v8/2.1 三代客户端升级矩阵、包名/签名/versionCode 红线、API Level 与 OEM 差异、清单 additive-only、召回纪律）是全项目最有价值的章节之一，与 CLAUDE.md §十八/§十九 联动完整。

### 10. 是否缺少长期知识更新机制？ —— **缺，第二大切面**

现状只有"时效警告"（提醒读者以源码为准）与"发现不一致时回头修正本技能"的**义务性条款，无流程与机制**：
- 无 Skill 快照值的定期核对/更新流程（本次实测已漂移一个版本无人修）；
- 无 UPSTREAM-METADATA（上游版本记录）；
- 无知识库条目（Bug 案例/修复方案）的"证据等级"与过期标注机制——CLAUDE.md 与 recurring-problems.md 事实上承担了此职能但无过期声明字段；
- 无 Skill 自身规则冲突的检查机制（双体系并行加剧此风险）。

---

## 四、已验证的能力清单（现有 Skill 真实能力评价）

**能做的（实测有效）**：
1. 新会话冷启动恢复项目理解（架构地图 + 版本体系 + 四条调用链，一小时内可达工作状态）；
2. 按日志关键词定位源码（10 模块 grep 表 + 文件:行 索引，实测字面量准确）；
3. 按规约约束修复行为（11 组永久规则 + 负向清单 + 七问，历史上多轮会话证明有效）；
4. 路由官方 Android Skills（8 个已接入，缺口已声明）；
5. 回归与发布门禁执行（测试矩阵 + BLOCKED 语义诚实标注）。

**不能做的（真实边界）**：
1. **GKD 上游源码对照**——无本地快照、无映射、无基准记录，每次对照都依赖临时克隆，且克隆哪个 commit 无约束（可能拿到与基线不同的版本导致错误结论）；
2. **上游演进追踪**——无法回答"上游有没有新修复值得同步"；
3. **差异来源仲裁**——发现 Skip-Ad 与 GKD 行为不同时，无法系统性判断是"自有叠加优化"还是"偏离上游的意外"（CLAUDE.md §五十四.3 有定性结论，但无文件级证据支撑）；
4. Skill 自维护——快照漂移无机制发现。

---

## 五、审计结论

### 5.1 总体判定

现有 `skip-ad-project` Skill **基础扎实、结构成熟，审计结论为"保留骨架、精准补强"，不需要重写**。它已解决了"理解项目、定位源码、按规约修复、测试验证"四个目标；本次战略要补的是第五到第十个目标中的缺口，其中：

- **第一优先（P0）**：GKD 上游源码进入 Skill（方案设计见路线图 §三）+ 文件级映射表（已随本次审计产出）；
- **第二优先（P1）**：强制源码对照诊断流程（15 类问题触发）+ UPSTREAM-METADATA 长期维护机制；
- **第三优先（P2）**：知识库结构化（九字段 + 证据等级）+ Skill 快照核对流程 + 双体系权威链澄清。

### 5.2 保留决策（明确不动的部分）

1. SKILL.md 的章节骨架与七种工作模式——不动，只插入新章节；
2. module-diagnostics.md 的 10 模块索引——不动（快照行号按既有"以源码为准"原则运行）；
3. diagnosis-playbooks.md 的 5 剧本——不动，仅在每剧本中追加"上游对照"步骤引用；
4. 官方 Android Skills 接入与路由表——不动；
5. CLAUDE.md 权威地位——不动（Skill 只做导航，规则正文唯一权威源仍是 CLAUDE.md，这是 skip-ad-maintainer 技能已确立的正确原则）。

### 5.3 需要用户裁决的事项

1. **双 Skill 体系处置**：`skip-ad-maintainer`（平台孤本）与 `skip-ad-project`（仓库权威）的长期关系——建议方案见 SKILL-ACCOUNT-HANDOFF.md §三，涉及"是否将 maintainer 的脚本资产并入仓库"需用户批准（本轮不动）；
2. **docs/GKD-COMPAT.md 归档**：属文档移动，超出本轮只读边界，待批准。

### 5.4 本轮受阻事项（BLOCKED）

| 事项 | 阻塞原因 | 解锁条件 |
|---|---|---|
| skip-ad-maintainer 双副本一致性校验 | 权威源目录不存在（断链） | 用户确认 maintainer 权威源的实际位置（可能在另一台机器），或决定其命运 |
| 官方 Skills last-updated 再核验 | 未跑 `android skills list`（CLI 在本沙箱未安装，SKILL §二.4 降级条款适用） | 安装 android CLI 后执行 |
| 真机矩阵、令牌现状 | 与既有 BLOCKED 清单一致（SKILL §13.3） | 沿既有解锁条件 |

---

## 六、给第二轮审计的重点检查清单

1. 快照漂移表（本报告 §三.2）是否已通过升级收敛（RULES_VERSION/版本号入 UPSTREAM-METADATA 后自动核对）；
2. 双体系（maintainer/project）权威链是否已裁决并落地；
3. docs/GKD-COMPAT.md 是否已归档标注；
4. GKD 快照纳入 Skill 后，磁盘占用与检索路径是否如设计预期（路线图 §三.7）；
5. 强制对照流程在 1–2 个真实诊断中的实跑效果（剧本是否可照单执行）；
6. gkd-selector 内部结构索引是否补齐（syntax/property/relation 语义入口）。
