# Skip-Ad Skill 升级路线图（SKILL-UPGRADE-ROADMAP.md）

> 设计日期：2026-12-18 · 性质：方案设计与实施计划（本轮只读审计，未实施）
> 输入：SKILL-CURRENT-AUDIT.md（缺口诊断）+ GKD-UPSTREAM-SOURCE-ANALYSIS.md（上游事实）+ PROJECT-GKD-SOURCE-MAPPING.md（映射表）
> 战略目标：使 Skill 成为"理解项目、分析源码、诊断故障、对照 GKD、制定修复、验证修改、积累经验"的专业开发助手——换号换会话即达工作状态。

---

## 一、升级原则（继承既有设计，不推翻）

1. **CLAUDE.md 是规则唯一权威**，Skill 只做导航与工作流（skip-ad-maintainer 已确立的原则，继续有效）；
2. **保留现有骨架**：SKILL.md 七模式 + 10 模块索引 + 5 剧本全部保留，新能力以**增量章节与新增 references 文件**进入；
3. **规则持久、数字易腐**：所有版本号/行号类快照集中到一个可机械核对的元数据文件，其余文本引用元数据；
4. 不为文档数量而重写；每份新文档必须有唯一职责与明确入口。

## 二、目标能力与现状缺口对照

| 目标能力（用户十条） | 现状 | 升级动作 |
|---|---|---|
| 1-3 理解架构/功能实现/定位源码 | **已具备**（架构地图+模块索引） | 维持 |
| 4 对照 GKD 官方上游源码 | **缺口**（无快照无映射） | P0：快照纳入+映射表 |
| 5 分析 Skip-Ad 与 GKD 差异 | 定性结论存在，无文件级证据 | P0：映射表（已产出）+ 差异分类 |
| 6 判断问题来自上游还是自身修改 | **缺口** | P1：强制对照诊断流程 |
| 7 分析修改的上下游影响 | 部分（七问） | P1：对照流程第八步强化 |
| 8 制定安全最小修复方案 | **已具备**（最小修改纪律） | 维持 |
| 9 设计执行针对性测试 | **已具备**（测试矩阵） | P1：补对照类回归口径 |
| 10 经验沉淀进 Skill | 弱（无结构无流程） | P2：知识库结构+更新流程 |

---

## 三、GKD 源码进入 Skill 的方式（方案对比与推荐）

### 3.1 四方案十维度评估

| 维度 | 方案 A：必要文件纳入 references | 方案 B：完整源码独立目录 | 方案 C：固定 commit 快照+更新机制 | 方案 D：Git 子模块/版本化引用 |
|---|---|---|---|---|
| AI 检索容易度 | **高**（精选高价值文件，随 skill 按需 Read） | 高（可 grep 但噪声大：894 文件中 88% 与本地重复） | 高（同 B，且目录名/结构稳定可索引） | 低（submodule 需 init 才有内容；平台副本/浅克隆场景易成空目录） |
| 源码对照容易度 | 中（只覆盖"必要"清单，对照面不全） | 高 | **最高**（快照与本地 skip-ad-v8 同构，`diff -r` 直出） | 高（内容完整时） |
| Skill 上下文开销 | **最低**（不读不占） | 同 C（按需读取，不进系统提示） | 同 B（按需读取） | 同 C |
| 磁盘占用 | ~1MB | ~12MB | ~12MB（可裁剪到 ~6MB，见 3.3） | 12MB（.git 内双份存储历史） |
| 更新成本 | 低但**易漂移**（手工挑文件，清单会烂） | 中（重新同步整目录） | **低且可控**（一条命令重新克隆固定 commit） | 低（submodule update） |
| 版本追踪能力 | 弱 | 中（靠目录内 METADATA） | **强**（commit SHA 钉死 + UPSTREAM-METADATA） | 强（git 机制原生） |
| 账号迁移后可用性 | 高（文件随仓库走） | 高 | **高**（随仓库走，无需任何网络操作） | **低**（新克隆默认不含 submodule 内容，需额外 init + 网络） |
| 离线可用 | 高 | 高 | **高** | **低**（首次必须联网） |
| 许可证合规 | 需随附 LICENSE | 需随附 | 需随附（GPL-3.0 允许，保留声明即可） | 原仓库自带 |
| 长期维护成本 | 低但质量风险高 | 低 | **低**（上游低频：月检即可） | 中（submodule ref 漂移、平台工具链兼容问题） |

### 3.2 推荐方案：**C 为主、A 为辅的混合方案**

**主体（方案 C）**：在 `.agents/skills/skip-ad-project/references/gkd-snapshot/` 建立**固定 commit `301e7e0a`（v1.13.2）的上游源码快照**，随仓库分发，配 UPSTREAM-METADATA.md 维护更新。

**辅助（方案 A）**：在快照之上建一层**精选导读索引**（`GKD-UPSTREAM-INDEX.md`）——15 模块的上游文件入口 + 上游 5 份 docs 的全文收录（matching-engine-debugging / matching-regression / rule-expressions 等，它们本身就是"必要文件"的最高价值子集）。

**否决理由记录**：
- 否决纯 A：精选清单在 894 文件里手工挑，必然漏（本次审计即发现对照需求会随时扩展到任意文件），且"对照"要求全量同构目录可 `diff -r`；
- 否决 B：与 C 的区别只在"有无 commit 钉死与更新机制"，B 是 C 的退化形态；
- 否决 D：**账号迁移后 submodule 内容默认缺失**（`git clone` 不带 `--recurse-submodules`），直接违背"换号即用"的核心目标；且本仓库已有"平台副本 vs 仓库"双位置复杂度，再引入 submodule ref 是自找麻烦。

### 3.3 快照目录设计（含体积控制）

```
.agents/skills/skip-ad-project/references/gkd-snapshot/
├─ UPSTREAM-METADATA.md          ← 唯一权威元数据（见 §七设计）
├─ LICENSE                       ← 上游 GPL-3.0 原文（逐字节，合规必需）
├─ README-SOURCE.md              ← 来源声明：仓库地址/commit/获取日期/本地修改标识(无)/再分发说明
├─ AGENTS.md                     ← 上游工程规范（91 行，工程约束参考）
├─ docs/                         ← 上游 5 份文档全文（architecture/matching-engine-debugging/
│                                    matching-regression/rule-expressions/local-development）
├─ gkd-app/                      ← 上游 gkd-app 源码（剔除 .git）
├─ gkd-android/                  ← 上游 gkd-android 源码
├─ gkd-selector/  gkd-db/  gkd-aidl/  gkd-hidden-api/  gkd-a11y-fixture/
└─ （体积控制：剔除上游 build.gradle 类无关物可后置；首版全量 ~12MB，
     若需压缩可选 --filter=blob:meta 或剔除 gkd-app/src/jvmTest——
     但对照测试文件有价值，建议保留全量，12MB 相对仓库 1.1GB 占比 1.1%，可接受）
```

**对照操作规约**（写入 SKILL.md 新章节）：
```bash
# 全模块对照（快照与 skip-ad-v8 同构）
diff -r .agents/skills/skip-ad-project/references/gkd-snapshot/gkd-app \
        skip-ad-v8/gkd-app
# 单文件对照（诊断时）
diff .agents/skills/skip-ad-project/references/gkd-snapshot/gkd-app/src/.../MatchInputs.kt \
        skip-ad-v8/gkd-app/src/.../MatchInputs.kt
```

### 3.4 快照获取与更新的标准命令（一次性成本 ~1 分钟）

```bash
# 获取/更新（在仓库根执行；目标目录已存在时先人工审查——禁止自动覆盖）
SNAP=.agents/skills/skip-ad-project/references/gkd-snapshot
[ -d "$SNAP" ] && { echo "快照已存在，更新须先人工审查 UPSTREAM-METADATA"; exit 1; }
git clone --depth 1 --single-branch https://github.com/gkd-kit/gkd.git /tmp/gkd-snap-new
rm -rf /tmp/gkd-snap-new/.git
mv /tmp/gkd-snap-new "$SNAP"
# 然后人工更新 UPSTREAM-METADATA.md 的 baseline/latest checked commit 与日期
```

---

## 四、强制源码对照诊断流程（设计稿，写入 SKILL.md + 各剧本）

### 4.1 触发场景（15 类，出现即必须执行对照）

广告无法跳过 / 错误点击 / 误触 / 选择器匹配失败 / AccessibilityNodeInfo 获取异常 / 节点树结构变化 / 订阅规则失效 / 规则更新异常 / 页面卡顿 / CPU 占用异常 / 内存异常 / 无障碍服务异常 / Android 版本兼容问题 / OEM 系统兼容问题 / 新版本修改引发回归。

### 4.2 十二步标准流程

| 步 | 动作 | 产出物 | 既有衔接 |
|---|---|---|---|
| 1 | 收集错误日志与复现条件 | 现象转译 + 日志时间线 | 现有 §三.1 证据链前两步 |
| 2 | 定位 Skip-Ad 实际执行路径 | 文件:行 | 现有 10 模块索引 |
| 3 | 定位对应 GKD 上游实现 | 快照内同构路径 | **新增**：映射表（PROJECT-GKD-SOURCE-MAPPING.md） |
| 4 | 确认上游基准 commit | UPSTREAM-METADATA 核对 | **新增** |
| 5 | 比较双方代码与调用链 | `diff` 输出 + 差异逐条归类（A/B/C/D/E，见映射表分类） | **新增** |
| 6 | 查阅相关历史修改与测试 | `git log -p` + 剧本历史事故节 | 现有 §三.6 第 1 步 |
| 7 | 确定问题来源 | **五源判定**：上游继承缺陷 / 自有修改引入 / 自有新增缺陷 / 上游已改未同步（当前恒空，见分析报告 §二）/ 有意设计差异 | **新增**（核心判定步骤） |
| 8 | 制定最小修改方案 | 修改设计 + "回退 vs 叠加 vs 新增"路线选择 | 现有 §八 九步 |
| 9 | 分析其他模块影响 | 影响面清单（对照映射表上下游） | 现有七问 1-3 |
| 10 | 制定回归测试 | 测试清单（引擎语义类必须含 matchingRegression 场景锚点） | 现有 §十 |
| 11 | 验证修复 | 测试真实执行记录 | 现有 §十（NOT_RUN/BLOCKED 纪律） |
| 12 | 有价值诊断经验更新进 Skill | 知识库条目（九字段，见 §五） | **新增** |

### 4.3 五源判定的仲裁规则（写入 SKILL.md）

1. **先查映射表**该文件的差异分类：
   - 分类 A（直接继承，本地未改）→ 问题若在本地复现，大概率上游同病 → 可查上游 GitHub issues 佐证；修复时"对齐上游"不可行（上游同病），走自有修复；
   - 分类 B（自有修改）→ diff 逐条对照修改意图（CLAUDE.md 对应章节），判断修改是否引入问题；修复**必须保住既有叠加优化的意图**（禁止无脑回退到上游——功耗三红线/检出延迟根治是 22 天换来的）；
   - 分类 C（Skip-Ad 新增）→ 问题在新增逻辑，上游无参考；
   - 分类 D（上游已改未同步）→ 当前为零；未来出现时按分析报告 §七.3 判据决定是否同步；
   - 分类 E（有意设计差异）→ 不是 Bug（如 onKeyEvent 消费制超越上游广播方案——v2.1.7 定案）；
2. **GKD 源码是参考依据，不是绝对正确答案**——判定为"Skip-Ad 与 GKD 不同"本身不构成 Bug 结论，必须回到用户业务需求与历史改动证据（本条为用户明令原则，置顶写入流程）；
3. **判定置信度制度**：每步结论标高/中/低置信度，低置信度必须标 NEED_MORE_EVIDENCE 并列缺失清单——禁止为填表而猜（用户红线）。

### 4.4 现有 5 剧本的改造方式（最小增量）

每剧本在"源码定位"与"根因判断"之间插入一步：**"上游对照（本剧本域映射：GKD 文件 X ↔ 本地文件 Y，diff 结论 + 差异分类）"**，其余步骤不动。剧本 1（无障碍）、剧本 4（规则匹配）、剧本 5（ANR）的对照价值最高；剧本 2（更新下载）上游无对应自建下载器（分类 C 域），标注"对照不适用，走自有体系"即可。

---

## 五、项目专属知识库设计（结构化经验沉淀）

### 5.1 知识分层与载体（不新建大杂烩，职责分置）

| 层 | 载体（既有或新增） | 内容 |
|---|---|---|
| 规约层（怎么做） | `CLAUDE.md`（唯一权威） | 永久规则、事故定案 |
| 病程层（曾怎么错的） | `docs/recurring-problems.md`（既有 P1–P13） | 复发问题档案 |
| **案例层（曾怎么修的）【新增】** | `.agents/skills/skip-ad-project/references/case-index.md` | 修复案例索引（九字段，见 5.2） |
| **上游层（和 GKD 什么关系）【新增】** | `references/gkd-snapshot/UPSTREAM-METADATA.md` + `PROJECT-GKD-SOURCE-MAPPING.md` | 基准/差异/同步状态 |
| 模块层（东西在哪） | `references/module-diagnostics.md`（既有） | 10 模块索引 |

> 设计理由：CLAUDE.md 与 recurring-problems 已是高质量知识库，**不搬运不重复**；新增层只补两块空白——可检索的修复案例索引（现在散落在 40+ 份 release-evidence 里，无人能检索）与上游关系记录。

### 5.2 案例条目九字段模板（用户要求的九要素全对应）

```markdown
### CASE-<序号>：<一句话标题>
- 问题现象：（用户可感知的表现）
- 根本原因：（机理一句话 + 证据锚点）
- 涉及文件：（本地 文件:行 清单）
- 相关上游源码：（快照路径 or "无对应（分类 C）" + 差异分类 A–E）
- 修复方式：（最小 diff 描述 + commit/版本号）
- 验证方式：（实际执行的测试 + 真实结果）
- 副作用与边界：（已知副作用 / 无副作用则写"未发现"并注明验证面）
- 适用版本：（引入版本–修复版本，如 v2.1.19–v2.1.45）
- 证据等级：【实测确证】（日志/复现/测试三证）/【强证据】（两证）/【推断】（一证，须列待验证项）
```

**准入纪律**：只有走完 §四流程并验证通过的案例才入 case-index；`【推断】`级条目**必须**与【实测确证】分区存放，防止未验证推测混入已确认知识（用户红线）。

### 5.3 初始数据源（第一批案例的迁移来源）

docs/release-evidence-v2*.md 中的根因闭环案例（v2.1.20 豆瓣、v2.1.34 P12、v2.1.38 能耗三阶、v2.1.43 特权降级、v2.1.44 死道剪除、v2.1.45 检出延迟、v2.1.46 豆瓣 v12/P13 等）按九字段重录——**重录不是复制**，是索引化（每条 ≤15 行，详情链回 release-evidence 原文）。

---

## 六、Skill 工作规范（十条铁律 + 修改八问，写入 SKILL.md 头部）

**十条铁律**（用户原文，逐条入 Skill）：
1. 先读取真实源码，再下结论；2. 不根据文件名猜测功能；3. 不把历史报告当作当前事实；4. 不跳过上游源码对照（触发 §四.1 场景时）；5. 不忽略项目特有差异（差异分类 E 优先排除）；6. 不为修复一个问题破坏其他功能；7. 不进行无必要的大规模重构；8. 不删除旧用户兼容逻辑；9. 不将测试通过等同于所有场景无问题；10. 不把推测写成实测结论（证据等级制度兜底）。

**每次修改必答八问**（对应用户八问，与既有七问合并去重后为八问）：
当前影响是什么 / 会影响哪些模块 / 是否影响旧用户 / 是否影响未来版本升级 / 是否有不可逆操作 / 如何验证 / 如何回滚 / 成功判据是什么。
（既有 §12.1 七问已含 1/2/3/4/5/6/7；第 8 问"成功判据"已存在，实为同构——**保留现有七问编号，补一行"成功判据必须给出可观测指标与阈值"即可，不另起炉灶**。）

---

## 七、UPSTREAM-METADATA.md 设计（长期维护核心）

```markdown
# 上游版本记录（UPSTREAM-METADATA.md）——上游关系唯一权威
- upstream URL: https://github.com/gkd-kit/gkd
- baseline commit: 301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d (v1.13.2, 2026-11-13)
- latest checked commit: 301e7e0a…（= baseline，零滞后）
- 检查日期: 2026-12-18（检查方式：GET /repos/gkd-kit/gkd/commits/main）
- 快照位置: references/gkd-snapshot/（获取日期 2026-12-18，本地零修改）
- 核心模块映射: 见 ../../../../reports/skill/PROJECT-GKD-SOURCE-MAPPING.md（P1 迁入 skill references）
- 已知差异: 映射表 §差异总表（107 修改 + 71 新增 + gkd-db schema 20）
- 待同步修复: 无（上游自 baseline 起零提交）
- 暂不合并的修改: matching 域 12 文件叠加优化清单（分析报告 §4.2）——上游更新时须人工三方评审
- 上游更新操作: §3.4 标准命令 + 人工审查（禁止自动覆盖 Skip-Ad 源码）
```

### 维护机制设计（对应用户九问）

| 维护问题 | 机制 |
|---|---|
| 如何检测上游更新 | 每次维护会话顺带（或每月一次）比对 API SHA ≠ baseline → 触发审查 |
| 如何发现核心文件变化 | `diff -r 快照 skip-ad-v8/gkd-app`（同构目录直出，一分钟） |
| 如何生成上游差异报告 | 更新快照前先 `diff -r 旧快照 新克隆` 存 reports/upstream-diff-<日期>.md |
| 如何识别值得同步的修复 | 判据序：matching 引擎修复 > 订阅解析兼容 > selector > 其他（分析报告 §七.3） |
| 如何防止上游覆盖自定义功能 | 暂不合并清单（12 文件）+ 禁止自动覆盖 + 三方人工评审 |
| 如何保留项目特有修改 | 同上；同步只做"引入上游新修复"，不做"恢复上游原样" |
| 如何更新源码索引 | 快照更新后重跑映射表核对（映射表带"最后核对 commit"字段） |
| 如何检查知识库过期 | case-index 每条"适用版本"字段 + 快照值集中在 UPSTREAM-METADATA（一处核对全库生效） |
| 如何防止 Skill 规则互相冲突 | 新规则入 CLAUDE.md 前查 skip-ad-project §5.11 负向清单 + recurring-problems §0 检查清单；Skill 文件改动时 diff 双体系（见交接文档 §三） |

---

## 八、分阶段实施计划（待用户批准后执行）

| 阶段 | 内容 | 预估工作量 | 交付物 |
|---|---|---|---|
| **P0（基础，一次会话）** | ① 建快照（含 LICENSE/METADATA/README-SOURCE/上游 docs）② PROJECT-GKD-SOURCE-MAPPING.md 迁入 references/ ③ SKILL.md 插入"GKD 上游对照"章节（触发表+五步判定+对照命令）④ UPSTREAM-METADATA.md | 1 会话（快照克隆 1 分钟 + 文档整理） | 快照 12MB + 3 份文档 |
| **P1（流程，一次会话）** | ⑤ 5 剧本插入"上游对照"步骤 ⑥ case-index.md 建立 + 首批 10 个高价值案例迁移 ⑦ gkd-selector 内部结构索引补入 module-diagnostics 模块 2 ⑧ 快照漂移值（版本/RULES_VERSION 等）修正 | 1 会话 | 更新 2 份 references + 新增 case-index |
| **P2（治理，半会话）** | ⑨ 双 Skill 体系权威链落地（按用户裁决）⑩ docs/GKD-COMPAT.md 历史归档标注 ⑪ SKILL.md §13 快照值改为引用 UPSTREAM-METADATA（根治漂移） | 0.5 会话 | 治理收尾 |
| 持续 | 每次维护会话：更新检查（SHA 一分钟）+ 案例沉淀 + 快照值核对 | 分钟级/会话 | — |

**风险与回滚**：全部动作只增文件/增章节，不改业务源码；快照目录可整体删除回滚；SKILL.md 修改走 git 提交可逐行回退。

## 九、许可证与来源要求（本轮只研究）

快照纳入仓库 = 对 GPL-3.0 源码的再分发：须**原样保留上游 LICENSE**（快照根）、**标注来源（仓库地址 + commit + 获取日期）**、**明示本地零修改**（README-SOURCE.md）；不得改变许可证、不得伪装原创。Skip-Ad 本身已是 GPL-3.0 项目且整体公开源码，再分发上游源码在同一许可证下不引入新义务冲突（详细法律结论留待专项研究，本 Skill 侧只保证来源可追溯性要件齐备）。

## 十、本轮明确不做的事（执行边界重申）

未修改任何 Skill 文件 / 业务源码 / Gradle / Manifest / 订阅规则 / 签名 / Token / Release / GitHub 设置；未删除旧 Skill 与旧文档；未清理 Git 工作区；未自动合并任何 GKD 上游代码；Rust 研究报告保留为历史资料（未删未扩展）。以上全部动作仅在获批后的 P0–P2 阶段执行。
