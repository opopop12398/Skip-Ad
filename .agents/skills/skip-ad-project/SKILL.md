---
name: skip-ad-project
description: Skip-Ad（开屏卫士 / adshield）项目专属开发与智能诊断技能——AI 项目诊断与修复入口。适用仓库 xiaobaiba999/Skip-Ad。覆盖三类任务：① 本项目功能开发、Bug 修复、重构、性能功耗优化、测试、版本升级与发布，以及更新链、下载通道、规则订阅、无障碍服务、反馈日志、签名与清单的任何改动；② 用户问题诊断——接收用户描述、截图、设备日志、logcat、崩溃堆栈、ANR、Issue 反馈，分析日志、定位源码、确认根因、实施修复、测试验证并反馈结果；③ 调度 Google 官方 Android Skills（android-cli、anr-audit-and-fix、android-profiler、android-intent-security、android-permissions-security、r8-analyzer、testing-setup、jetpack-compose-performance，安装于 .agents/skills/）；④ GKD 上游源码对照——内置固定基准快照（references/gkd-snapshot/，commit 301e7e0a = v1.13.2）与源码映射表，引擎域问题强制执行上游对照诊断流程（§三.7）。凡涉及本仓库的诊断、修复、开发、审查、回归或发布，必须先加载本技能，遵循永久规则、证据链纪律、长期兼容红线与安全边界。
---

# Skip-Ad（开屏卫士）项目开发与智能诊断技能

> **定位**：本技能是 Skip-Ad 的**唯一自建 Skill 入口**，兼做两件事——项目开发规范载体 + 用户问题诊断修复工作台。它不替代对当前源码的直接阅读，而是给出"查什么、在哪查、怎么修、修完怎么验证"的完整地图。
> **快照与来源**：生成于 2026-12-17，基于仓库 `main` 分支 HEAD `93441311` 的实际源码逐项核实（六路源码调查 + 人工抽查），并完整提炼根目录 `CLAUDE.md`（1097 行 / 55 节）中仍然有效的永久规则。文中所有文件路径、类名、方法名、日志字面量均经源码存在性核验。（注：`93441311` 为灾难恢复**前**的历史 commit，沙箱历史重写后已不可 `git show`，树内容等价于恢复提交 `9748d56`——引用时以当前源码为准。）
> **与 CLAUDE.md 的关系**：CLAUDE.md 是"案例法"（事故归档 + 逐轮定案），本技能是"导航图 + 诊断工作流"。两者内容冲突时，以当前源码为准，并回头修正本技能。
> **时效警告**：本项目迭代极快（常态 ≥24h 一版）。版本号、行号、通道排序、订阅源、官方 Skills 版本都只是生成时刻的快照，使用前必须以当前源码复核（见 §13.4）。

## 一、触发范围与工作模式

**以下任一场景，必须在动手前完整加载本技能：**

1. Skip-Ad / 开屏卫士 / adshield 仓库的任何代码改动（新功能、Bug 修复、重构、优化）。
2. 用户提供问题（一句话描述、截图、设备日志、logcat、崩溃/ANR 堆栈、Issue 链接）要求排查。
3. 代码审查、回归分析、日志与反馈扫描归因。
4. 性能、功耗、内存、后台稳定性类需求（有专门红线，见 §5.9 与 §九）。
5. 测试编写与执行（单元 / 更新链 / E2E / 真机）。
6. 版本升级、versionCode/versionName 变更、发布、灰度、召回、救援。
7. 更新链（清单 / 下载 / 镜像 / 安装）、规则订阅、自定义规则、无障碍服务、反馈日志、Issue 处理相关的任何改动。
8. 涉及签名、令牌、GitHub 权限、Rulesets、Release、CDN、工作流的操作（先读 §11 安全边界）。
9. 涉及 GKD 引擎域（选择器 / 规则匹配 / 调度 / 动作执行 / 无障碍服务 / 订阅解析）的问题诊断与代码修改——**必须执行 §三.7 强制源码对照流程**。

**七种工作模式（按用户提供的信息形态对号入座）：**

| 模式 | 输入形态 | 行动要求 |
|---|---|---|
| A | 只描述问题（如"更新后无法跳过广告"） | 先把描述翻译成可调查的技术现象（§三.2），引导收集最少但必要的信息，**同时立即开始源码调查**，不等用户回复 |
| B | 提供日志/堆栈 | 直接分析日志并定位源码（§三.3），**不让用户重复提供已有信息** |
| C | 提供 Issue | 结合历史讨论、记录头字段、源码和日志进行诊断（记录头解析见 references/module-diagnostics.md 模块9） |
| D | 要求修复 | 确认根因后按 §三.6 与 §八实施最小修改并测试 |
| E | 反馈"修复后仍存在问题" | **重新检查证据和修复效果，不重复之前失败的方案**（先查 CLAUDE.md 是否已归档该修法为已证伪） |
| F | 提供新日志（老问题追踪） | 结合之前的修复记录继续追踪，从上次的证据链继续，**不从零开始** |
| G | 无法复现 | 给出缺失证据清单和下一步最小采集方案，**不声称修复成功**；标注 NEED_MORE_EVIDENCE 或 BLOCKED |

## 二、启动协议（每次会话加载本技能后必做）

1. **读案例法**：读 `CLAUDE.md` 中与本次任务相关的章节（章节号在本文用 `§N` 引用），复发类问题先读 `docs/recurring-problems.md` 对应条目——复发问题禁止重复已证伪修法。
2. **核对源码现状**：用 `git status` / 当前源码核对本技能引用的路径、类名、版本号是否仍然成立。
3. **会话预检**（按 CLAUDE.md §二十一）：运维令牌（`~/.config/skip-ad/gh-token`）、Android SDK（`/home/z/android-sdk`）、`git remote -v`——缺项属环境事实，如实标注 BLOCKED，不伪装完成。
4. **官方 Android Skills 接入检查**（见 §三.5 路由表）：
   - `android --version` → CLI 是否可用（安装方式见 `.agents/skills/android-cli/SKILL.md`，官方安装脚本 `curl -fsSL https://dl.google.com/android/cli/latest/linux_x86_64/install.sh | bash`）；
   - `android skills list` → 官方目录是否可达（CLI 首次运行会从 GitHub 下载 skills 包，离线时用安装时缓存的副本）；
   - 本仓库 8 个官方 Skills 位于 `.agents/skills/`（与自建技能同入口），直接 Read 其 `SKILL.md` 即可加载，**不需要复制改写它们，也不要破坏 `android skills update` 的更新机制**（更新命令：`android skills update --project=.`；注意 CLI 检测到项目内已有 `data/` 目录时会同时装到 `data/skills/`——本仓库只保留 `.agents/skills/` 这一份，删除 `data/skills/` 不影响更新）。
   - 官方 Skill 缺失或 CLI 不可用时：**降级继续**——直接查 Android 官方文档（`android docs search` 或 developer.android.com）+ 项目源码 + 本技能 references 索引，如实标注"官方 Skill 未参与"。
5. **上游快照在场检查（引擎域任务必做）**：确认 `references/gkd-snapshot/UPSTREAM-METADATA.md` 存在且 baseline = `301e7e0a`（离线对照可用）；快照缺失或不符时按该文件 §五规约重建/审查（浅克隆约 1 分钟），**不得因快照缺失而跳过上游对照**。

**本技能不授权任何高风险操作**（签名密钥、Token、GitHub 权限、Rulesets、Release、CDN、用户数据迁移、不可逆操作——一律等待用户明确批准，见 §11）。

## 三、智能诊断系统

### 3.1 诊断总流程与证据链

任何问题必须走完这条证据链，**不允许跳步**：

```
用户现象（描述/截图/日志）
  → 技术现象转译（"无法跳过"是哪种失败：不扫描？扫描不命中？动作失败？动作成功但广告仍在？）
  → 日志证据（grep 关键词表见 references/module-diagnostics.md 各模块）
  → 异常调用链（从日志最早异常点向上追）
  → 项目源码位置（真实文件/方法，逐个核实）
  → 相关代码逻辑（读上下文 + 调用方 + 最近提交）
  → 根因判断（候选原因 + 证据 + 反证 + 置信度）
  → 修复方案（最小修改 + 测试 + 回滚路径）
  → 修复验证（§十 测试面 + 七问汇报）
```

**禁止**：仅凭错误信息直接猜根因就动手改代码；只修改日志表面对应的代码而不查调用链；通过屏蔽异常、吞掉错误、降低日志等级来"解决"问题。

### 3.2 用户描述理解（不要求用户懂 Android）

把用户的一句话翻译成技术现象，再决定查什么。七个典型映射（详细版见各模块索引）：

| 用户描述 | 首查技术现象 | 首查日志关键词 |
|---|---|---|
| "更新后无法正常跳过广告" | 服务未连接 / 订阅未生效 / 规则被停用 / 时序回退 | `service_connected`、`规则源为空`、`已停用组[`、`rules_not_alive` |
| "某个视频应用突然失效" | 该应用规则未命中或被过滤 | `match_miss`、`rule_filtered`、`app_no_rules` |
| "开启无障碍后还是无法识别控件" | 服务连接失败 / 事件被拒收 | `a11y_enable_failed`、`service_not_effective`、`event_not_useful` |
| "更新下载一直卡住" | 看门狗 / 停滞闸 / 死道 | `watchdog`、`connecting stalled`、`download_route_demoted` |
| "某些手机能用，某些手机不能用" | OEM 差异（省电策略杀服务 / 安装器 / 权限页差异） | `service_disconnected`、`无障碍登记被移除`（v7） |
| "点击反馈后没有反应" | 反馈上传失败 / 限流 | `内置令牌不可用`、`触发 GitHub 二级限流`、`device-log channel failed` |
| "升级之后旧用户数据丢失" | 迁移/守卫逻辑（removedSeeds / 通道迁移 / 批次守卫） | `Embedded subscription removed`、`updateUrl migrated`、`vendor_rules_merged` |

信息不足时，向用户请求的**最少必要信息**（一次问全，不来回追问）：① 手机品牌与 Android 版本；② 卫士版本号（版本页可见）；③ 问题发生的时间点与是否可复现；④ 如有——卫士内"日志"页截图（触发记录）或导出的设备日志。用户已经给过的信息不再问。

### 3.3 日志分析规范

**支持分析的日志类型**：Android logcat、Java/Kotlin Exception（`Fatal Exception` / `AndroidRuntime` 崩溃堆栈）、ANR trace（`/data/anr/` 或 `adb pull`）、卫士文件日志（`LogUtils` 全量写入 appStorage 日志文件，release 构建仅 WARN+ 进 logcat——**用户"导出的日志"通常比 logcat 全**）、EngineEventLog（触发记录页数据源，经 72h 上传进 GitHub Issue / device-logs 分支）、无障碍事件日志（a11y_event_log 表）、网络与下载日志（`download_route_*` 家族）、更新清单解析日志、APK 安装日志、规则匹配与执行日志（match_miss / rule_filtered / action_* 家族）、设备诊断日志（Issue 附件与记录头 `<!-- skip-ad-record:{...} -->`）。

**分析时必须：**

1. 提取每条关键记录的时间、进程、线程、级别、TAG（本项目 TAG = 发生日志的文件名去掉 `.kt`，如 `UpdateDownloader`、`MatchInputs`）。
2. 找到异常**最早**出现的位置（不是最响的那条）。
3. 区分**直接报错位置**（堆栈顶）与**真正根因**（堆栈中项目代码帧 + 状态机前置状态）。
4. 根据堆栈中的类名/方法名检索本项目源码（模块索引给出了文件全路径）。
5. 结合设备 Android 版本、ROM（MIUI/ColorOS/OriginOS 等）、应用版本（记录头 `ver`/`code` 字段）分析系统差异；版本切片纪律——某信号 ≥80% 集中在旧版本且现行版已修复 → 处置策略是"回复 + 升级引导"，不进修复排期（§5.7）。
6. 检查是否与最近代码提交、版本更新或配置变化相关（`git log --since` 对照日志时间戳）。
7. 判断问题性质：偶发 / 稳定复现 / 环境相关（单设备/单 ROM/单网络）。
8. **日志中缺失的信息明确说明，不得凭空补全**；堆栈被 R8 混淆时先用 r8-analyzer（Release mapping.txt 在构建产物中，若已丢失如实标注）。

**脱敏纪律**：日志可能含用户隐私（手机号、IP、设备号、账号）、Token、URL 凭据参数。分析时：① 摘录进报告/提交记录的日志片段先脱敏（手机号/身份证 18 位/邮箱/IPv4 用 `***` 遮蔽——本项目 `FeedbackUploader.maskSensitive` 同款口径）；② 令牌/密钥只记位置不记值；③ 日志脱敏断言已有测试盯防（`FeedbackUploadE2eTest`），修复提交同样适用。

### 3.4 根因定位与证据链输出格式

- 证据不足时输出 `NEED_MORE_EVIDENCE` + 缺什么证据 + 最小采集方案，**不得直接声称已定位**。
- 存在多个候选原因时，逐一列出：候选原因 → 支持证据（日志行/代码行）→ 反证 → 置信度（高/中/低）。修复只针对置信度最高且被反证排除的候选。
- 历史事故优先匹配：CLAUDE.md 55 节与 `docs/recurring-problems.md` 中的已归档事故（本技能 §五 各条"违反后果"即事故索引）——同一形态的问题在历史上几乎都有先例。
- 诊断报告模板见 §12.2。

### 3.5 官方 Android Skills 路由表

本技能是**唯一自建调度入口**：按问题类型决定调用哪些官方 Skill。官方 Skills 位于 `.agents/skills/`（不复制、不改写、用 `android skills update --project=.` 更新）。

| 问题类型 | 官方 Skill | 用法 | 不适用判据 |
|---|---|---|---|
| ANR（应用无响应、主线程阻塞、ANR trace） | `anr-audit-and-fix` | 读其 SKILL.md + `references/`（trace 分析指南/风险扫描指南），扫描 `runBlocking`、主线程 IO、广播超时 | 非主线程阻塞的普通卡顿、纯网络慢 |
| 权限异常（安装授权、运行时权限、组件暴露） | `android-permissions-security` | 审计 AndroidManifest 权限声明、Service/Receiver/Provider 导出面 | 纯业务逻辑错误 |
| Intent / 组件导出 / 跨应用安全 | `android-intent-security` | 审计 manifest 组件配置与 `getIntent` 处理链 | 网络/TLS 配置问题 |
| R8 / 混淆 / Release 崩溃堆栈反混淆 | `r8-analyzer` | 分析 keep 规则冗余、Release 堆栈还原（需 mapping.txt） | debug 构建崩溃 |
| 测试策略与回归测试设计 | `testing-setup` | 为修复设计最小回归测试面 | — |
| 内存、性能、耗电、启动延迟 | `android-profiler` | Perfetto/heap 分析工作流（需真机或模拟器） | 纯逻辑 bug |
| 设备/模拟器/构建/安装/SDK 操作 | `android-cli` | `android build/run/install/screen capture/docs search` 等命令 | 沙箱无设备时降级为文档查询 |
| Compose UI 性能（UpdateStatus 等 Compose 面） | `jetpack-compose-performance` | 重组/线程/动画性能审计 | 非 Compose 的 H5 面（H5 问题走 §5.8 + app.js 索引） |

**缺口声明（官方未覆盖的领域，必须靠本仓库知识 + AOSP 文档，不要等待官方）**：
- **AccessibilityService / 无障碍引擎**：官方 Skills 目录（44 个）无专门 skill。诊断靠 references/module-diagnostics.md 模块1/2 + CLAUDE.md §5.6/§四十三 + AOSP 文档（developer.android.com/reference/android/accessibilityservice）+ **上游快照内的 A11yService.kt 同源实现与 service/ 24 文件**（入口见 references/upstream-comparison/GKD-UPSTREAM-INDEX.md §一.1）。
- **应用内更新链 / 自建下载器 / 多镜像路由**：官方无对应 skill；靠模块5/6/7 索引（自建体系，上游无对应物，对照不适用——差异分类 C）。
- **GitHub Issue / device-logs 工单体系**：官方无对应 skill；靠模块9 索引 + `docs/ISSUE-SCHEMA.md`。
- **GKD 选择器语义**：官方无对应 skill；靠 `gkd-selector` 源码（**与上游逐字节一致，本地即上游真身**）+ CLAUDE.md §四十三.1 实证语义 + 上游官方说明书 `references/gkd-snapshot/docs/rule-expressions.md`（离线可读）。

**纪律**：不为了调用而调用（问题与 Skill 语义不符就不用）；官方 Skill 与项目规则冲突时**项目规则优先**（如本项目禁止把下载器换成官方模板方案）；官方 Skill 全部不适用时继续用官方文档 + 源码调查，它们不是唯一知识来源。

### 3.6 自动修复执行纪律

根因确认后，按以下顺序执行（获得用户必要授权后实际动手，不只给建议）：

1. **先查相关源码与完整调用链**（模块索引"改前必读"），再查历史版本与最近提交（`git log -p <file>`），确认问题引入点。
2. **分析修复影响范围**：过 §九兼容性清单 + §12 七问（草稿级）；涉及多文件联动的（通道三方对齐、开关三件套）一次改齐。
3. **最小修改**：最小 diff；禁止顺手重构无关代码；禁止引入新的依赖或架构。
4. **补充对应测试**：先在模块索引"测试入口"上对号补用例，再跑（分批串行，低内存配方见 §十）。
5. **检查异常处理与边界**：新代码的异常不得吞 CancellationException（纪律见模块5/6 索引"异常处理模式"）。
6. **检查旧用户升级兼容**：清单 additive-only、设置键追加型、versionCode 单调、覆盖安装签名一致（§九）。
7. **执行相关测试与构建**（能跑则跑；跑不了的如实标 NOT_RUN/BLOCKED）。
8. **审查完整 diff**：`git diff` 逐行过——不含 build 产物/token/keystore/无关文件。
9. **修复后的反馈闭环**：每轮修复后必须在对应反馈 Issue 答复（根因 + 修复说明 + 获取方式）；答复脚本与实现同批提交（§5.7）。

### 3.7 强制源码对照诊断流程（GKD 上游，引擎域问题必走）

**触发场景（15 类，出现任一即必须执行本流程，不得直接下结论）**：广告无法跳过 / 错误点击（误点其他按钮）/ 误触 / 选择器匹配失败 / AccessibilityNodeInfo 获取异常 / 节点树结构变化 / 订阅规则失效 / 规则更新异常 / 页面卡顿 / CPU 占用异常 / 内存异常 / 无障碍服务异常 / Android 版本兼容问题 / OEM 系统兼容问题 / 新版本修改引发回归。

**对照资产（全部随仓库离线可用，换账号即得）**：

| 资产 | 路径 | 用途 |
|---|---|---|
| 上游固定快照 | `references/gkd-snapshot/`（commit `301e7e0a` = v1.13.2，与 skip-ad-v8 目录同构，1196 文件 SHA-256 可校验） | 上游实现真身 |
| 文件级映射 | `references/upstream-comparison/module-mapping.md`（差异五源 A/B/C/D/E + 14 项重点映射 + 各域逐文件清单） | 查"本地 X 对应上游哪个文件、差异是什么" |
| 行为级差异 | `references/upstream-comparison/behavior-differences.md`（20 项行为差异 + 处理决策树） | 查"为什么行为不同、是不是 Bug" |
| 上游导读索引 | `references/upstream-comparison/GKD-UPSTREAM-INDEX.md`（15 问题域上游入口 + 上游官方文档 5 份导读） | 进快照找上游实现 |
| 版本权威 | `references/gkd-snapshot/UPSTREAM-METADATA.md`（基准 commit / 检查记录 / 暂不合并清单 / 更新规约） | 确认对照的是哪个版本 |

**七步标准流程**：

| 步 | 动作 | 产出与衔接 |
|---|---|---|
| 1 | 收集问题证据：用户描述、复现步骤、日志/堆栈、Android 版本、设备与 ROM、相关配置与规则、当前项目版本 | 现象转译（§3.2）+ 日志时间线（§3.3） |
| 2 | 定位 Skip-Ad 源码：模块索引（§六）查入口 → 沿调用链定位关键类与方法 → 确认实际执行路径——**不允许只看类名下结论** | 文件:行 + 调用链 |
| 3 | 定位 GKD 基准源码：按 module-mapping.md 查对应上游文件（快照内同构路径）；对照方法、参数、状态流转与异常处理 | 上游 文件:行 |
| 4 | 检查上游变化：查 UPSTREAM-METADATA.md 最近检查记录——上游在基准后是否有相关修复/行为变化/测试（当前零滞后；有新提交时按 upstream-change-history.md 流程） | 上游状态结论 |
| 5 | 判断问题来源（五源判定，见下） | 来源判定 + 置信度 |
| 6 | 形成诊断结论（§12.2 模板），必须明确：现象 / 根因 / 源码证据 / 基准版本行为 / 当前实现行为 / 差异原因 / 推荐处理方案 / 可能影响 / 验证方法 | 诊断报告 |
| 7 | 若获授权实施修改：先分析影响范围（§九 + §12.1 七问），再做最小化修改与回归测试（§十）——引擎语义类改动必须含 matchingRegression 场景锚点 | 修复 + 验证记录 |

**五源判定仲裁规则**：

1. 先查 module-mapping.md 该文件的差异分类：
   - **A（直接继承，本地未改）**→ 问题若在本地复现，大概率上游同病——可查上游 GitHub issues 佐证；修复走自有方案（"对齐上游"不可行，上游同病）；
   - **B（自有修改）**→ diff 逐条对照修改意图（behavior-differences.md + CLAUDE.md 对应章节）判断修改是否引入问题；修复**必须保住既有叠加优化的意图**——功耗三红线/检出延迟根治是 22 天密集迭代换来的，**禁止无脑回退到上游**；
   - **C（Skip-Ad 新增）**→ 问题在新增逻辑内，上游无参考，走自有体系（如更新下载器、反馈体系、H5 桥）；
   - **D（上游已改未同步）**→ **当前恒为零**（上游在基线 2026-11-13 后零提交）；未来出现时按 UPSTREAM-METADATA §五判据评估是否同步；
   - **E（有意设计差异）**→ 不是 Bug（如 onKeyEvent 消费制 v2.1.7 定案、包名 com.zai.adshield 覆盖升级生命线、服务编排产品化）；"对齐上游"提案直接否决，除非用户明令重新裁决。
2. **GKD 源码是参考依据，不是绝对正确答案**——"与 GKD 不同"本身不构成 Bug 结论，必须回到用户业务需求与历史改动证据（behavior-differences.md 决策树）；
3. 每步结论标注置信度（高/中/低）；低置信必须输出 `NEED_MORE_EVIDENCE` + 缺失证据清单 + 最小采集方案，**禁止为填表而猜**。

**源码工作十条铁律**（本流程及一切源码工作的底线）：① 先读真实源码再下结论；② 不根据文件名猜测功能；③ 不把历史报告当作当前事实（以源码为准）；④ 触发上述 15 类场景时不跳过上游对照；⑤ 不忽略项目特有差异（E 类优先排除）；⑥ 不为修一个问题破坏其他功能；⑦ 不做无必要的大规模重构；⑧ 不删除旧用户兼容逻辑；⑨ 不把"测试通过"等同"所有场景无问题"；⑩ 不把推测写成实测结论（证据等级制度兜底，见 case-index.md 准入纪律）。

**对照命令速查**：

```bash
SNAP=.agents/skills/skip-ad-project/references/gkd-snapshot
diff $SNAP/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt \
    skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt   # 单文件
diff -r --exclude=build $SNAP/gkd-app skip-ad-v8/gkd-app                                     # 全模块
diff -r --exclude=build $SNAP/gkd-selector skip-ad-v8/gkd-selector                          # 应永远零输出（A 类全量）
```

**经验沉淀**：走完本流程且验证通过的有价值案例 → 按九字段模板录入 `references/case-index.md`（准入纪律见该文件，未验证推测不得入确认区）；新发现的行为差异 → 补入 `behavior-differences.md`。

## 四、项目架构地图

### 4.1 仓库身份与多仓关系

| 仓库 | 角色 |
|---|---|
| `github.com/xiaobaiba999/Skip-Ad` | 主仓（本仓）：双版本线源码、更新清单、发布管道 |
| `gitee.com/zhao-zhao-lu123/skid-ad` | Gitee 官方镜像（main + cdn 孤儿分支），大陆免 VPN 下载主通道；`extras` 分支承载卫士内回复数据（`replies/<device>.json`） |
| `github.com/xiaobaiba999/kilo` | 历史仓：v8.0.x 旧客户端的清单兜底源，发布时 `kilo/update/latest.json` 需手动同步（`scripts/sync-kilo-manifest-*.mjs`，无 CI 强制） |
| Skip-Ad-Logs（私有） | 历史日志仓（凭据恢复用，见 CLAUDE.md §二十一） |

### 4.2 顶层目录布局

| 路径 | 职责 |
|---|---|
| `CLAUDE.md` | 仓库永久工作记忆（55 节事故档案与定案）——每次会话必读 |
| `skip-ad-v8/` | **现役 Android 工程**（Kotlin，GKD 血统），见 4.3 |
| `android-app/` | **v7 Java 线**（7.15.x 冻结遗留），见 4.4 |
| `update/latest.json` | 更新清单主源（服务端管道产物，客户端三相探测的目标） |
| `dist/` | APK 发布归档（根 dist/ 是 v7 CDN 合成通道源；`android-app/dist/` 是 v2.1.26 前的旧通道，已停更） |
| `scripts/` | 发布 / 运维 / 分析脚本（约百个） |
| `.github/workflows/` | 三个已激活工作流（update-manifest / jsdelivr-purge / issue-gardener） |
| `docs/` | `ISSUE-SCHEMA.md`、`CHANGELOG.md`、`recurring-problems.md`、`SECURITY.md`、`GKD-COMPAT.md`、`TEST-PLAN.md`、发布证据 `release-evidence-*.md` |
| `.agents/skills/` | 自建 Skill（本技能）+ 8 个 Google 官方 Android Skills |
| `src/` + `public/` + `prisma/` + `package.json` | 根 Web 站点（Next.js 辅助面，与 APK 构建无关） |
| `reports/`、`compatibility/`、`db/`、`data/`、`examples/` | 本地分析工件与兼容性矩阵（不进发布链；`data/` 目录注意：android CLI 会把它当 agent 目录，见 §二；`reports/skill/` 为 Skill 升级审计报告，只读保留） |

### 4.3 v8 现役工程（`skip-ad-v8/`，Kotlin Multiplatform）

- `build.gradle.kts`：版本权威源（快照：`gkdVersionName = "2.1.46"`、`gkdVersionCode = 97800`；快照值核对机制见 `MAINTENANCE.md`）。
- **`gkd-app/`** 核心逻辑模块（包 `li.gkd.app`）：`network/`（更新链 + 反馈链：`AppLinks.kt`、`UpdateClient.kt`、`UpdateDownloader.kt`、`MirrorRoutePlanner.kt`、`NewVersion.kt`、`FeedbackUploader.kt`、`FeedbackReplies.kt` 等）、`matching/`（引擎，commonMain 45 文件 + androidMain 21 文件）、`record/`（结果记录 10 文件）、`subscription/`（29 文件）、`service/`（无障碍服务）、`upload/`（反馈报告组装）、`ui/webui/WebUiBridge.kt`（约 2541 行 JS 桥）、`ui/update/UpdateStatus.kt`（Compose 更新 UI）、`logging/LogUtils.kt`。
- **`gkd-android/`** Android 应用壳：`applicationId = "com.zai.adshield"`（**与 v7 同包名，覆盖升级的生命线**）、`AndroidManifest.xml`（`REQUEST_INSTALL_PACKAGES` 永久保留，L28-31 注释记录 #1227 事故）、`res/xml/a11y_info_*.xml`（三个无障碍服务配置）、`assets/www/`（H5：`app.js` 约 7094 行）、`assets/subscriptions/667.json5`（唯一内嵌订阅快照，1.4MB 单行）。
- **`gkd-selector/`**（选择器引擎，38 文件）、**`gkd-db/`**（Room：`EngineEventLog` 等）、**`gkd-hidden-api/`**（隐藏 API 桩）、**`gkd-a11y-fixture/`**（无障碍测试夹具）、**`gkd-aidl/`**。
- minSdk 26（Android 8.0）/ compileSdk 37；签名：release 变体构建期铁闸强制官方 keystore（`gkd-android/build.gradle.kts` afterEvaluate），签名方案演进（v3 lineage 等）全部未经 PoC 验证、禁止擅动。

### 4.4 v7 Java 线（`android-app/`，7.15.x 冻结）

- 包名 `com.zai.adshield`（`AndroidManifest.xml` L3；versionCode 86400 / versionName 7.15.14）。源码 `src/com/zai/adshield/`：`MainActivity.java`（WebView 宿主 + 37 方法 JS 桥）、`AdSkipService.java`（6254 行无障碍服务）、`Net.java`、`Downloader.java`（系统 DownloadManager + 安装前 SHA-256 全量闸）、`UpdateManifest.java`（多源合流）、`SubscriptionManager.java`、`KeepAliveReceiver.java`、`CrashCapture.java`；`core/` 22 文件（`RuleEngine`、`GkdSelector`、`AdDecisionCore`、`UpdateHosts`、`PowerGovernor` 等）。
- v7 已冻结但仍承担**存量用户升级通道**：v7.15.x 客户端经 raw@main → jsDelivr 四域 @main → @tag 探测（候选含救援 tag v7.16.0）→ GitHub API 兜底四源合流取 versionCode 最大；下载白名单 `UpdateHosts.isReleaseHost`。
- 已知 v7 缺陷（CONFIRMED，改动相关面时知情）：JS 侧 `cmpVer` 版本名比较导致对 v2.1.x 显示"已是最新"（app.js:924，"探得到说不出"——Java 合流已取到 97700 但被 JS 名字闸否决）；`UpdateManifest.codeFromTag` 公式对 8.0.7+ 版本全盲（GitHub API 兜底失效）；`UpdateHosts.java` 白名单仍含死道 ghfast.top/gh.ddlc.top（L134/136）。

### 4.5 版本演进与版本号体系（必须先懂再动手）

- 演进线：v1.x → … → v7.15.x（Java 线）→ v8.0.x–v8.3.0（Kotlin 重写）→ **v2.1.0 起版本名重启**（`8.2.10 → 2.1.0` 是升级不是降级）。
- **versionName 自 v2.1.0 重启；versionCode 永不重启也永不回收复用**（89000 → … → 97700 单调递增，Android 只认码）。
- **码优先比较双轨制**：任何"是否更新"判定一律 versionCode 优先（JS 侧 `updCodeOf`/`updNewerThanApp` app.js:4895+；原生合流全程 `versionCode >` 比较；无码清单才回落 `cmpVer`）——禁止新代码直接用 versionName 字符串/元组比较。
- **重启阶梯 `RESTART_LADDER`**（`UpdateClient.kt:134`：v2.1.0/1/2/3/4/5/8/12/v2.2.0）与**救援 tag `v7.16.0` / `v6.0.1`**（指向 v8.3.0 发布提交，树内清单 8.3.0/89400）：跨线升级桥接件，**永久保留，不得删除/移动**。
- GitHub Releases 历史只保留 v7.15.0 起；**已删 tag 名不可复用**（CDN 陈旧字节回放不可控）；Release 正文必须含行首 `versionCode: N` 独立元数据行（v8 API 兜底解析依赖它）。

### 4.6 核心调用链（四条主链，详细版见模块索引）

1. **无障碍匹配链**：系统事件 → `A11yService.onAccessibilityEvent`（L102，connected 闸）→ `AndroidMatchHost.onA11yEvent` → `MatchInputStream.acceptAccessibility`（稳态地板/合并裁决）→ `MatchCoordinator`/`MatchScheduleMachine` → `RuleQuery.queryRules` → gkd-selector 匹配 → `ActionPerformer` 动作执行 → `record/` 结果落库 → H5 触发记录页 / 72h 上传。
2. **更新链**：`MainActivity` 预热线 → `UpdateClient.prewarm` → 三相探测（@tag 不可变键 / @main 9 源 / GitHub Releases API 正文显式码）→ `resolveLatest` 相间合流取 versionCode 最大 → H5（`WebUiBridge.UpdateDownload` 状态机）→ `UpdateDownloader.download`（多源竞速 + 并行分段 + 断点续传 + 会话重试≤2）→ 完整性闸 `verify()`（SHA-256 + 大小）→ `installUpdate()`（canRequestPackageInstalls 预检 → ACTION_VIEW）。
3. **反馈链**：H5 表单 / 72h 自动日志 → `FeedbackUploader` 三通道（`createIssue` 手动 / `updateIssue` 设备归并 PATCH / `putDeviceLogFile` device-logs 分支 PUT，首选文件通道）→ GitHub Issues（Schema v2 记录头）→ `scripts/issue-gardener.mjs` 每日归并 → `FeedbackReplies.kt` 三级拉取（Gitee extras → GitHub raw → GitHub Search）→ H5 回复页红点。
4. **规则订阅链**：`EmbeddedSubscriptions`（唯一远端源 667）+ 本地订阅 `#−2`（VendorSplashRules + CustomRules 载体）→ `RawSubscriptionParser`/`SubscriptionInputParser`（JSON5）→ `SubscriptionEditor`（mergeApp 等原生 DSL）→ `RuleGroupSources`（`item.enable && hasRule` 过滤）→ 引擎消费。

### 4.7 构建 / 发布 / CI 管道

- **唯一发布构建入口：`scripts/release-build.sh <ver>`**——四闸：干净树 / HEAD 精确命中 tag / GKD_* 签名属性注入 / 产物验证（apksigner 证书 == 官方基线 + versionName 无后缀 + versionCode > dist 历史）。**禁止手敲 `./gradlew` 构建发布物**（v8.1.8 与 v2.1.31 两次错签事故）。
- 日常 JVM 测试：`./gradlew :gkd-app:jvmTest --tests "li.gkd.app.network.*"` 等，分批串行（内存配方见 §十）；v8 有专门入口 `./gradlew :gkd-app:matchingRegression`。
- 清单生成：`.github/workflows/update-manifest.yml` 调 `scripts/update_manifest.py`（九重闸）；定时任务 `jsdelivr-purge.yml`（每 3h）+ `issue-gardener.yml`（每日 UTC 02:00）。
- 发布顺序铁律：cdn 孤儿分支先推 → Gitee 镜像 → GitHub Release → 工作流生成清单 → 三清单核验；发布前本地预检 §5.3 零例外。
- 令牌注入：运维令牌 `~/.config/skip-ad/gh-token`（仓库外）与 APK 内置提交令牌（`FeedbackUploader.kt` L2/keyB 混淆常量，仅位置——**本技能不重复敏感值**）物理分离；轮换走 `scripts/rotate-app-token.mjs`。

## 五、永久开发规则

> 提取自 CLAUDE.md 中仍然有效且已机制化的条款。每条：要求 → 涉及文件 → 违反后果。章节号（§N）指向 CLAUDE.md。

### 5.1 下载与更新通道（§一/§三十/§三十七/§三十八）

- **静态优先 + 记分卡，零探测永久定案**：禁止把"下载前测速/并行轻量探测/按完整 URL 缓存"以任何理由加回；线路质量认知只来自真实下载结果（`MirrorRoutePlanner` 按 host 键记分：EMA α=0.3、失败 ×0.2、连续 2 败 24h 冷却、损坏回静态序）。涉及：`network/MirrorRoutePlanner.kt`、`network/UpdateDownloader.kt`、`network/UpdateClient.kt`、`ui/update/UpdateStatus.kt`。违反后果：回到"老是检测通道"的用户实锤投诉。
- **通道定序（快照，v2.1.44 剪除死道 ghfast.top/gh.ddlc.top）**：Gitee Release 直链 → Gitee raw @cdn → gh-proxy.com → gcore/testingcf/cdn.jsdelivr.net @cdn → GitHub 官方 apkUrl 恒殿后；**主仓 `@tag`/`@main` APK 镜像永久禁用**（git pack 91.43MiB 超 jsDelivr 50MB 上限）；镜像调序只能随新版本 tag 生效；死道复活须 12h 内三次 206 探活实证。
- **多源竞速是"点击即下"唯一形态**：禁止判断型换道；会话失败自动重开 ≤2 次（`MULTI_SESSION_RETRY_MAX`）+ H5 外层 2 轮 + 顺序单流兜底；`CancellationException` 如实上抛；连接看门狗 30s（`WebUiBridge.UpdateDownload`，桥侧）。
- **更新检查三相全跑、取 versionCode 最大**：禁止"发现即返回"快路径（多步跳版锁死用户）；"已是最新"结论也须全通道探测；全败抛异常不伪装。

### 5.2 规则订阅（§二/§二十二/§三十六/§三十八.2）

- **卫士内置远端订阅源上限 2 个**（当前仅 667；86/233 已入 `removedSeeds` 自动移除）。增减四件套：`EmbeddedSubscriptions.kt` + 资产 `assets/subscriptions/` + 测试 + 文案同步。本地订阅 `#−2` 不占名额。
- **载体订阅启用链核查（五步链）**：合入哪个订阅 → `subs_item.enable` 默认值 → 用户开关入口 → 引擎消费侧过滤 → 真实日志验证。"合入成功 ≠ 生效"（v2.1.1 官方补充规则从未生效事故）。
- **厂商预装应用规则盲区**走 `VendorSplashRules` 批次合入本地订阅（`RULES_VERSION` 抬升加批次，快照 13——含豆瓣 v12 / 朋友圈 v13 批次；一次性守卫 `merged_v{N}`；用户删除后本版本不再强制回加），不改内置订阅快照、不等三方 PR。
- **同应用多批次追加必须拆条目**：`mergeApp` 组名重复即整应用拒绝（`SubscriptionEditor.validateGroupNames` → `RuleNameDuplicate`）；对已合入组升级必须按组名定位 + 键保号替换（`upgradeWechatMiniProgramGroupsToV9` 教训）。

### 5.3 日志真实性（§三）

- **触发 ≠ 跳过成功**：任何计数/文案/报告不得把"动作执行成功"写成"已跳过"；上传报告每条触发行附结果徽标（`splash_dismissed` / `action_no_effect` / `action_no_effect_fn` / `result_unknown`）；功能类动作（非 click 系）走 `action_no_effect_fn` 独立语义；全局规则永不在开屏卫士自身界面生效（`own_app_event` 全量闸）。涉及：`record/EngineSkipOutcomeTracker.kt`、`record/EngineActionEffectTracker.kt`、`upload/FeedbackReport.kt`。

### 5.4 APK 签名铁律（§5.1）

- **唯一构建入口 `scripts/release-build.sh`**，四闸缺一失败；**禁止手敲 gradlew 构建发布物**——v8.1.8 与 v2.1.31 两次错签事故（debug 签名 → 用户覆盖安装失败 -7，后者全量召回）。凭据内置于 release-build.sh 与 CLAUDE.md §5.1。
- **官方证书基线 SHA-256**：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`。验签：`python3 scripts/apk_cert.py <apk>` 或 `apksigner verify --print-certs`；不等 → 立即停止发布。
- **构建期签名铁闸**（`gkd-android/build.gradle.kts` afterEvaluate，v2.1.32）：release 变体 storeFile 非官方 keystore → GradleException 配置阶段失败——**任何重构不得移除此闸**。
- **注意**：v7 build.sh 显式 v1+v2 签名；v8 走 AGP 默认（无显式 scheme 配置）——历史"v2-only"口径与源码不完全吻合，**签名方案以 release-build.sh 闸 4 的 apksigner 实测输出为准**，演进（v3 lineage 等）未经 PoC 不得实施。

### 5.5 versionName / versionCode 一致性（§5.2）

- **七链一一对齐**：APK versionName（tag exact-match 构建提交）/ APK versionCode == 清单声明值 / tag 名 == vX.Y.Z（tag 树自含本版清单）/ 清单双副本 / Release 正文行首 `versionCode: N` / `app.js` `CURRENT_RELEASE` 同名同码 / 用户看到的一切同一版本号。
- **三方版本硬闸**：`python3 scripts/check-version-record.py --expect-version X.Y.Z`（gradle + app.js + 根清单；v7 线的 CURRENT_RELEASE 滞后不在其检查面）。
- **versionCode 单调递增、永不回收复用**（召回版码作废，修复版接续）。
- 时间戳核验：Release publishedAt / latest.json publishedAt / CHANGELOG 日期 / app.js CURRENT_RELEASE.date 四处同版本同一天。

### 5.6 分发一致性（§5.4/§5.5）

- **禁止同名替换已发布字节**：Release asset / dist 同名 APK 一经发布绝不 replace——错了就抬 versionCode 发新版。`scripts/update_manifest.py` 的同名同码闸是服务端影子。
- **清单镜像与 APK 镜像一律 `@tag` 锁定 URL**；禁用 `@main` 做分发镜像。
- **tag 一次性推到位**：本地 tag@release 提交 → 构建 → dist/manifest 提交 → 本地删 tag 重打至最终提交 → 一次性 push main + tag。严禁两段式推送。
- **发布后六通道抽检**：主源 + 全部镜像逐一下载验 SHA-256/签名/大小，任一 ≠ 清单值即事故。
- **发布前本地预检**（零例外）：`python3 scripts/update_manifest.py --release-json /tmp/rel.json --apk … --repo-manifest update/latest.json --out /tmp/latest-preflight.json`（exit 0/3 过，exit 2 拒绝）。

### 5.7 Issue 与反馈处理（§四/§六.9/§十二/§十三/§二十二/§二十三/§二十九）

- **Issue 只承载两类记录**：`engine-log`（72h 自动日志，每设备一 Issue PATCH 归并）与 `feedback`（每次新建）；**任何"通知类"信息绝不通过创建 Issue 送达**（v8.2.7 洪水事故 100 条垃圾 Issue）。唯一权威 Schema：`docs/ISSUE-SCHEMA.md`（改字段三处同步：文档 + `FeedbackRecord.kt` + `scripts/parse-feedback-reports.mjs`，升 schema 号）。
- **每轮修复后必须在对应反馈 Issue 答复**（根因 + 修复说明 + 获取方式）；答复后必须重跑 `scripts/gen-replies-json.mjs` + `scripts/push-extras-branch.sh`（否则卫士内回复停更）；凭据缺失时 BLOCKED 如实记录、恢复后立即补答。
- **单账号 issue 创建二级限流天花板 ~800 条/天**（安全线 ≤400）：任何会推高创建量的机制上线前先算总量上界；限流封禁期间严禁 POST 探针 Issue。
- **扫描分析必须按版本切片**；**标题带版本号的归因必须交叉验证正文客户端版本字段**（标题方括号版本是"发现的新版本"）。

### 5.8 WebView / H5 与桥（§十/§十一/§十五/§二十七.3/§三十一/§三十三/§四十八）

- **桥线程零阻塞**：`@JavascriptInterface` 同步方法只准内存读 + TTL 缓存命中读（`BridgeBoolCache`）；禁止 `runBlocking` / binder / DB IO / 锁等待（JavaBridge 是唯一 JS 桥线程，拖死 = 整页冻死 = ANR）。同步桥统一 `runBridge(3s 上界)`；冷数据用"占位 + `__stateCb` 推送"。
- **H5 原生 JS 对话框禁令**：`window.confirm/alert/prompt` 永不出现——页内 `uiConfirm()` 弹窗体系（`.dlg-mask/.dlg-card` 类选择器共用）。
- **`WebView.pauseTimers()/resumeTimers()` 禁令**：只准 per-WebView onPause/onResume；WebView 宿主必须挂 `onRenderProcessGone`（`MainActivity.kt:274` 在场，渲染器死亡是后台常态，"？"冻结僵尸页的根治件）。
- **H5 模块序铁律**：所有功能模块在启动 IIFE 之前定义（晚定义 = ReferenceError 首帧残废）。
- **桥回调超时兜底**：任何 JS 等原生回调的状态标志必须带硬超时兜底。
- **开关接线三件套缺一不可**：`setStateBool` 键映射 + `subState` 快照键 + `#toggle-*` DOM/绑定；默认开启的打扰面必须有用户两步内可达的关闭入口。
- **H5 开关滑块契约**：`<label class="switch"><input …><span class="slider"></span></label>`；输入框必须包 flex 行容器；弹层动画只准 opacity/transform。
- **桥方法参数签名必须与 H5 调用逐一对齐**；E2E 桩桥照抄原生签名（真实桩：`skip-ad-v8/scripts/e2e-www/stub-bridge.js` + `server.mjs`；~~test-mock.html~~ 不是本仓库惯例）。
- **真机形态红线**：stub 桥桌面绿 ≠ 真机绿（v2.1.5/v2.1.45 两次实锤）——表单/弹窗/键盘/安装类改动真机必测。

### 5.9 引擎与功耗（§二十/§四十二/§五十一/§五十四）

- **GKD 引擎同步纪律**：matching 引擎以 `gkd-kit/gkd` 上游为基准（固定快照 `references/gkd-snapshot/`，commit 301e7e0a）；**改任何时序常数前先 diff 上游**（流程见 §三.7，映射见 `references/upstream-comparison/module-mapping.md`）。上游 8 个时序常数（contentMerge 100/foregroundRetry 100/foregroundWait 3000/rootWait 500/followUp 300/followUpWindow 3000/pageSettle 5000/serviceHandoff 1000）本地全部继承且默认值一致；**三个自有时序面（settledContentFloor 800/settledFollowUp 500/splashFastWindow 1500）上游无对应物，回退它们无需对照上游**。v2.1.45 的稳态地板补偿扫描 / forced 轮询解耦 500ms / 节点缓存 TTL 回滚 1s/2s / 突发合并回滚上游语义是当前形态（`MatchTimingPolicy.kt`、`MatchInputs.kt`、`A11yQueryContext.kt`）。
- **功耗三红线（任何"提速/功耗"改动不得回退）**：①开屏/新窗口（WindowState）零地板零合并；②未稳态页开屏保护窗内零合并；③动作后 3s 验证窗零地板。稳态页扫描 ≤2/s（`settledFollowUpMillis=500` + 稳态内容地板 `settledContentFloorMillis=800` 快照值）。
- **"提速类"需求先找结构性重叠**（串行等待/单点依赖/一次性执行），禁止只砍定时器毫秒。
- **"跳过太慢"类反馈的根因几乎都在订阅规则内容**，不在引擎（引擎链路事件→动作 p50 ~50ms 级）——先查订阅原文与"已停用组"，再怀疑引擎。
- **误触红线**：微信小程序胶囊关闭钮（`desc="关闭"`）绝不裸匹配；"关闭"类 matches 必须广告上下文锚定 + 胶囊排除闸 + 尺寸闸（静态断言 `VendorSplashRulesTest.kt:604-627` 固化）；**无快照不猜结构**。

### 5.10 脚本与运行时（§二十五/§三十四）

- **双运行时纪律**：`scripts/*.mjs` 同时跑本地 Bun 与 CI Node——只用标准 API；改动提交前 `node --check` + 双跑。
- **Git Data API 推送**（github.com git 端口封锁期通道，`scripts/push-dbapi.py`）：blob base64、逐文件 sha 自检、树等价是唯一准绳。
- **两令牌物理分离**：App 内置提交令牌只用于设备端三通道；运维令牌只用于 push/Release/仓库运维，**永不入 App**。轮换一律走 `scripts/rotate-app-token.mjs`。
- 用户偏好（§七）：版本记录简约；自动日志 72h 一次不回退；不 force push；**diff 禁含 build 产物/token/keystore**。

### 5.11 不允许擅自恢复的已废弃机制（负向清单）

以下机制已按用户明令退役，**任何未来会话不得以"历史上曾有"为由恢复**：下载前探测/测速（§一）；[新版本通知] Issue 通道（§十二）；主仓 @tag/@main APK 镜像（§5.5）；版本名元组比较（§十九）；"发现即返回"快路径（§三十七）；帮助页底部 Tab、五磁贴报告形态、日出日落深色机群、H5 中转特权服务页、纯色实底"省电"玻璃档（§五十五）；暂停防护的全局 pauseTimers（§三十三）；`window.confirm` 三件套（§三十三）；"按跳过记录生成名单"（§五十一.4）；逐人回复推送活动（§四十.6）。恢复任何一项前必须有用户明令。

## 六、Skill 参考资料总表与模块诊断索引

本技能全部参考资料的职责与入口（按需读取，禁止一次全读）：

| 文件 | 职责 | 什么时候读 |
|---|---|---|
| `references/module-diagnostics.md` | 10 模块诊断索引（源码路径/调用链/日志关键词/排查步骤/测试入口） | 任何模块相关问题 |
| `references/diagnosis-playbooks.md` | 5 个高频诊断剧本（无障碍/更新下载/版本兼容/规则匹配/ANR，含上游对照步骤） | 同类问题照单执行 |
| `references/upstream-comparison/module-mapping.md` | Skip-Ad ↔ GKD 文件级映射 + 差异五源分类 + 各域逐文件清单 | 引擎域诊断/修改（§三.7） |
| `references/upstream-comparison/behavior-differences.md` | 行为级差异 20 项 + 处理决策树 | "与 GKD 行为不同"类问题 |
| `references/upstream-comparison/GKD-UPSTREAM-INDEX.md` | 上游 15 问题域入口 + 上游官方文档导读 | 进快照找上游实现 |
| `references/upstream-comparison/upstream-change-history.md` | 上游演进检查日志与同步流程 | 上游更新检查/同步决策 |
| `references/gkd-snapshot/` | GKD 上游固定快照 + UPSTREAM-METADATA + 来源声明 + SHA256SUMS | §三.7 第三步对照 |
| `references/case-index.md` | 修复案例索引（九字段 + 证据等级 + 准入纪律） | 同类问题先查案例，防重复已证伪修法 |
| `MAINTENANCE.md`（技能根） | Skill 维护说明：版本快照核对/上游月检/知识库更新/双体系边界/跨账号交接 | 维护会话/新账号交接 |

诊断 10 大模块的完整索引（源码路径 / 关键类与方法 / 调用关系 / 常见故障与日志关键词 grep 表 / 排查步骤 / 测试入口 / 相关历史问题）位于 **`references/module-diagnostics.md`**——处理任何模块相关问题前先读对应小节。

| 模块 | 核心入口文件 | 首查日志关键词 |
|---|---|---|
| 1. AccessibilityService 生命周期与事件处理 | `service/A11yService.kt`、`service/AutomatorServiceSwitching.kt`、`res/xml/a11y_info_*.xml` | `service_connected`、`service_disconnected`、`a11y_start_timeout`、`a11y_settings_write_failed` |
| 2. 控件识别、规则匹配和动作执行 | `matching/`（45+21 文件）、`gkd-selector/` | `service_not_effective`、`event_not_useful`、`rules_not_alive`、`node_read_timeout` |
| 3. 跳过结果记录 | `record/`（10 文件）、`gkd-db/EngineEventLog.kt` | `splash_dismissed`、`result_unknown`、`action_no_effect`、`match_miss`、`rule_filtered` |
| 4. 规则订阅与规则加载 | `subscription/`（29 文件）、`assets/subscriptions/667.json5` | `subscription_state`、`已停用组[`、`不兼容组[`、`subscription_update_failed` |
| 5. 更新检查和更新清单解析 | `network/UpdateClient.kt`、`network/NewVersion.kt` | `Update channel failed`、`清单解析失败`、`release body lacks the explicit versionCode line` |
| 6. 多镜像下载、断点续传和下载恢复 | `network/UpdateDownloader.kt`、`network/MirrorRoutePlanner.kt` | `download_route_*`、`download_session_retry`、`watchdog`、`SHA-256 校验失败` |
| 7. SHA 校验、APK 签名和安装流程 | `UpdateDownloader.verify()`、`WebUiBridge.installUpdate`、`platform/PackageInstall.android.kt` | `needPerm`、`安装包不存在`、`update_signature_mismatch`、`GkdInstall` |
| 8. WebView 与 Compose 更新入口 | `assets/www/app.js`（更新段）、`ui/update/UpdateStatus.kt`、`WebUiBridge.UpdateDownload` | `update_found`、`正在校验文件`、`下载完成（已验 SHA-256）`、`WebView renderer gone` |
| 9. 用户反馈、设备日志和 Issue 流程 | `upload/Feedback*`、`network/FeedbackUploader.kt`、`network/FeedbackReplies.kt` | `内置令牌不可用`、`触发 GitHub 二级限流`、`device-log channel failed` |
| 10. v7 Java 与 v8 Kotlin 升级兼容 | `android-app/`（v7 全线）、`RESTART_LADDER`、救援 tag | `已是最新版本 ·`（v7 卡死信号）、`覆盖安装完成`、`多源均不可达` |

## 七、诊断剧本库（5 个已演练场景）

`references/diagnosis-playbooks.md` 收录 5 个真实诊断场景的完整流程演练（基于当前源码与历史真实事故构建，标注了每步"查什么文件、grep 什么关键词、用哪个官方 Skill、上游对照什么、根因判据是什么、怎么修、怎么验证"）：① AccessibilityService 无法正常工作；② 更新下载或安装失败；③ Android 某版本兼容性问题；④ 规则匹配异常；⑤ ANR 或崩溃。每个剧本在"源码定位"与"根因判断"之间含**"上游对照"步骤**（剧本 1/3/4/5 对照价值最高；剧本 2 的下载器域为分类 C 自建体系，标注"对照不适用"）。遇到同类问题时先读对应剧本照单执行，再按实际情况调整——**剧本中的根因模式引用真实历史事故，但每次诊断必须重新取证，不得直接套用历史结论冒充当前根因**。

## 八、开发与修复工作流（强制九步）

任何代码改动必须按此顺序，**禁止没有调查就直接大面积修改**：

1. **读取规则**：本技能 + CLAUDE.md 相关章节 + `docs/recurring-problems.md` 对应条目。
2. **理解现状**：读当前源码核实（本技能的路径/结论只是快照）；用真实日志/反馈归因而非臆测（诊断"广告没跳过"第一步 grep 引擎日志"已停用组"，命中即查订阅原文 categories）。
3. **定位问题**：画出病灶证据链（日志/截图/复现步骤）；显示类反馈先把截图逐区域转录成病灶清单再动手。
4. **分析影响**：过 §九兼容性清单 + §12 七问（草稿级）。
5. **制定最小修改方案**：最小 diff；多文件联动一次改齐；禁止顺手重构无关代码。
6. **修改**：遵守 §五全部规则；新增任何"向仓库写入"的通道先算总量上界（触发频率 × 设备数 × 保留期）。
7. **测试**：按 §十对号入座执行；没执行的测试如实标 NOT_RUN/BLOCKED。
8. **检查 diff**：`git diff` 逐行过——不含 build 产物/Token/keystore/无关文件。
9. **汇报证据**：按 §12 输出（修改文件 + 关键 diff + 测试命令 + 真实执行结果）。

## 九、长期兼容性与升级保障（强制章节）

**任何开发都必须同时保证：当前版本稳定运行 + 旧版本用户不被破坏 + 未来版本持续兼容、正常升级、安全发布、可靠回滚。**

1. **当前版本功能稳定性**：改动默认"零回归"假设不成立——每轮必须过 §十测试面 + 针对性测试；默认开启的打扰面必须有用户可达的关闭入口。
2. **v7→v8 及未来版本升级路径**：v7.15.x 走 raw@main + jsDelivr @main + @tag（含救援 tag）+ API 四源合流（**v7 cmpVer 名字闸缺陷使其对 v2.1.x"探得到说不出"——v7 存量最终升级依赖救援 tag 树或 @main 不可达窗口，改动更新链前先画"各代客户端分别走哪条链"矩阵**）；v8.0.x 依赖 kilo 仓兜底（发布时手动同步）；v8.x 依赖 RESTART_LADDER + 救援 tag（永久保留）。
3. **历史版本配置、数据库、订阅与用户数据兼容**：Room schema 迁移纪律（禁止破坏性迁移）；设置键新增只能追加（KEY_SHAPE 白名单）；订阅同步不得覆盖用户同名组/自定义 URL；`removedSeeds` 仅按历史种子 URL 精确命中移除；自定义规则入库即拷贝。
4. **versionCode 单调递增**：永不重启、永不回收复用（含召回版码）；抬码步长连续不跳跃。
5. **包名、签名证书与覆盖安装兼容**：v7/v8 同包名 `com.zai.adshield` 是覆盖升级生命线（改包名 = 全体用户断链）；签名证书必须恒等于官方基线（§5.4）；禁止同名替换已发布字节。
6. **Android API Level 行为差异**：minSdk 26（`REQUEST_INSTALL_PACKAGES` API 26+ 必须 manifest 声明 + `canRequestPackageInstalls()` 运行时预检；`verifyApkSignature` 在 API 28+ 走 signingInfo、26-27 走 deprecated signatures 双分支）；`onRenderProcessGone` 必须处理；`canRequestFilterKeyEvents`/`flagRequestFilterKeyEvents` 静态声明；compileSdk 37 平台行为以真机为准。
7. **OEM ROM 差异（小米/华为/荣耀/OPPO/vivo/一加/三星等）**：厂商预装应用是规则覆盖系统性盲区（VendorSplashRules 批次兜底）；省电策略杀后台服务/延迟广播（KeepAlive、静默重入复位 `REENTRY_RESET_SILENCE_MILLIS=10s`）；hidden API 广播投递无契约（永不当主路，Android 14+ 音量广播限投已有兜底收窄）；快照/权限/安装器行为必须真机矩阵验证（当前 BLOCKED）。
8. **AccessibilityService 跨系统稳定性**：服务被杀重绑、无障碍开关检测链（`a11yEnabledInSettings` 走 BridgeBoolCache TTL 2s）、前台会话复位矩阵（同 Activity 静默重入 >10s 复位——任何前台语义改动先画完整触发矩阵）。
9. **更新清单、API 与客户端的向后兼容**：清单字段 additive-only；清单生成脚本与最老在用客户端兼容（v7 的 pageJson 拼装不读 apkMirrors）；`versionCode` 判定双轨制兼容无码清单；API 兜底 versionCode 必须来自 Release 正文显式行，禁止 tag 公式推导。
10. **数据迁移、失败恢复与回滚**：召回纪律三件套（Release prerelease+make_latest=false + 清单字节级恢复 `git show <tag>:update/latest.json` + README 直链切修复版）；灰度 = prerelease 清单不动；回滚前先验证"旧码 ≥ 新码不覆盖"守卫在位；更新链异常时客户端有用户出口（取消按钮/看门狗/自愈重建）。
11. **自动化测试、真机测试与版本回归**：jvmTest 分批串行全量 + E2E mock 桩桥 + **真机验证（表单/弹窗/键盘/安装类改动必做）** + 发布链六通道抽检；每版留 `docs/release-evidence-*.md`。
12. **性能、耗电、内存与后台稳定性**：功耗三红线任何改动不得回退；能耗估算两处同式（事件×0.22 + 扫描×0.72 µWh）；后台 WebView 渲染器死亡即重建；构建/测试内存配方；5s 心跳轮询刻意不门控。
13. **发布质量门禁、故障发现与用户救援**：release-build.sh 四闸 + 清单九重闸 + check-version-record 硬闸 + secret-scan + §5.6 预检 + 发布后六通道抽检 + 每 3h purge 收敛 + 用户救援面（救援 tag、召回声明置顶、升级引导回复）；**每批整改/发布前必答 §12 七问**。

## 十、测试与验收

**按修改类型对号入座；没有实际执行的测试必须标记 NOT_RUN 或 BLOCKED（环境缺真机/SDK/令牌时如实标注，禁止谎报通过）。**

| 修改类型 | 必测项 | 命令/入口 |
|---|---|---|
| 引擎/匹配/功耗 | matching 域全量回归 + 功耗红线专项 | `./gradlew :gkd-app:matchingRegression`（虚拟时钟驱动的场景回归 `src/jvmTest/resources/matching-scenarios/`；时序敏感用例以干净基线树同参复现归因后放行，禁止无限重试也禁止静默忽略） |
| 更新链/下载/镜像 | network 域批跑 + 清单一致性 | `./gradlew :gkd-app:jvmTest --tests "li.gkd.app.network.*"`（包根 107 个 @Test，6-8 批串行）+ `python3 scripts/test_update_manifest.py` |
| 版本/签名/发布 | 三方一致性 + 验签 + 四闸 | `python3 scripts/check-version-record.py --expect-version X.Y.Z`、`python3 scripts/apk_cert.py <apk>`、`scripts/release-build.sh` 四闸、§5.6 预检 |
| 规则匹配与动作结果 | 订阅批 + VendorSplashRules 契约 + `CustomRuleTester` | `--tests "li.gkd.app.subscription.*"`（24 测试类）；误报/极端文字/选择器编译用例 |
| 数据迁移 | Room schema 迁移 + kv 键白名单 | gkd-db 域 jvmTest（`AppDbMigrationTest` 等）；设置键追加型检查 |
| H5/UI/桥 | `scripts/check-appjs.sh` 语义闸 + mock 桩桥 E2E + **真机验证** | `skip-ad-v8/scripts/e2e-www/server.mjs` + `stub-bridge.js`（照抄原生签名）；表单/弹窗/键盘/滑动类改动真机必测 |
| Android 版本兼容 | 真机矩阵（多 API Level/OEM） | 当前 BLOCKED（无真机面板），见 §13.3 |
| Release 构建 | 四闸 + 六通道抽检 | release-build.sh + 发布后逐通道 SHA/签名/大小核验 |
| v7 线 | 宿主 JVM 测试器 | `android-app/run-tests.sh`（test-host 桩 + 28 测试类）；`scripts/device-tests/` 真机侧 |

**测试纪律**：全量 jvmTest 一律分批串行（低内存配方 `-Xmx1150m -XX:MaxMetaspaceSize=440m`、单 worker、与 dev server 争内存时先 kill next-server 腾内存）；`scripts/*.mjs` 改动 Node/Bun 双运行时各跑一遍；dist 轮换必须同步测试夹具（先提交 dist 再改 expect 表再复跑）。

## 十一、安全边界

**本技能没有权力批准任何高风险操作。以下事项必须先做风险分析并等待用户明确批准，不得先斩后奏：**

1. **签名密钥**：keystore 的使用/迁移/轮换/重签、签名方案演进（v3 lineage 轮换等——全部未经 PoC 验证，BLOCKED）。
2. **Token / 凭据**：任何令牌的创建/轮换/吊销/权限调整；把任何长期可提取的 PAT 或其他秘密嵌入 APK（**长期红线：APK 内嵌共享 PAT 不得作为最终架构**——现行内嵌提交令牌属已批准整改计划中的过渡态：短期止血 = fine-grained PAT 单仓 Issues RW + Contents RW 且 ≤90 天到期；长期终态 = 反馈浏览器化 + 零客户端凭据，方案甲/乙由用户裁决）。
3. **GitHub 权限 / Rulesets**：分支保护、bypass 名单、工作流权限调整（Rulesets 识别的是身份不是令牌）。
4. **Release / CDN / 分发面**：发版、召回、镜像增删、通道调序（须随新版 tag）、同名替换（禁止）、cdn 孤儿分支/Gitee 镜像操作。
5. **用户数据迁移**：任何不可逆的用户数据/配置/订阅变换。
6. **不可逆操作**：force push（禁止）、tag 删除/移动（删远端 tag → Release 变 draft 的副作用）、版本号重启/回退。
7. **官方 Android Skills**：不改写/不裁剪 `.agents/skills/` 下的官方内容、不绕过 `android skills` 命令手工增删其文件（会破坏更新机制）；移除官方 Skill 用 `android skills remove <name> --project=.`。

**敏感信息纪律**：发现敏感信息（口令/令牌/私钥）只记录文件位置、风险类别和处理建议，**绝不把敏感值写入任何新文件/提交/回复**；推送前 `bash scripts/secret-scan.sh`；凭据文件在仓库外（`~/.config/skip-ad/gh-token`、`~/.gitee-token`，0600）；诊断日志摘录先脱敏（§三.3）。

## 十二、修改与诊断汇报标准

### 12.1 每批修改必须全部回答（七问）

1. **当前版本有什么影响？**（功能/性能/功耗/稳定性，逐项）
2. **旧用户是否受到影响？**（v7.15.x / v8.0.x–8.3.0 / v2.1.x 存量各自的升级链是否完好——指明各代客户端走的通道）
3. **未来版本是否兼容？**（清单 additive-only？设置/DB 键追加型？接口 @Deprecated 周期？）
4. **是否存在不可逆操作？**（如有：为什么必须 + 用户批准记录）
5. **如何测试？**（实际执行的命令清单，按 §十）
6. **如何回滚？**（代码回滚 + 数据回滚 + 已发布产物召回，三者分开说）
7. **成功判据是什么？**（可观测指标：测试全绿项数 / 六通道 SHA 一致 / 真机复现步骤通过）

### 12.2 诊断报告模板（诊断类任务输出）

```
【现象转译】用户描述 → 技术现象
【日志证据】时间线 + 关键日志行（脱敏后）
【调用链】异常点 → 项目源码位置（文件:行）
【根因判断】候选原因 + 证据 + 反证 + 置信度；或 NEED_MORE_EVIDENCE + 缺失清单
【修复方案】最小修改设计 + 影响面 + 回滚路径
【验证】测试命令 + 真实输出 / BLOCKED 说明
【官方 Skills】本次调用了哪些、各自结论、未调用的原因
```

**证据必须真实**：修改文件清单 + 关键 diff + 测试命令 + 真实执行输出；未执行的测试标 NOT_RUN，无法执行的标 BLOCKED 附解锁条件；凭据缺失导致未完成的动作如实标 BLOCKED，恢复后补做。

## 十三、当前项目事实与待核实事项

### 13.1 已验证事实（快照 2026-12-18 复核更新，全部经当前源码核验）

- 仓库：主仓 = `github.com/xiaobaiba999/Skip-Ad`，Gitee 官方镜像 = `gitee.com/zhao-zhao-lu123/skid-ad`；`git remote` 的 origin 指向因克隆来源而异（本沙箱 clone 自 Gitee，故 origin=Gitee——**不要把 origin 当作主仓判断依据**，多仓关系见 §4.1）。`main` 基线 = `9748d56`（v2.1.46 恢复提交，本地领先 origin/main 1 个提交待推送；工作区常含未提交的 Skill 维护改动，属正常状态——发布前必须干净树）。当前正式版 **v2.1.46 / versionCode 97800**（`skip-ad-v8/build.gradle.kts`；根 `update/latest.json` 同值）；另存 `rust/core` 分支为已停止的 Rust 实验线（不推进、不删除）。
- 包名：v7 与 v8 均为 `com.zai.adshield`；v8 minSdk 26。
- 订阅：唯一远端内嵌源 667（1.4MB 单行 json5）；本地订阅 `#−2` 承载 VendorSplashRules（`RULES_VERSION = 13`，含豆瓣 v12 / 朋友圈 v13 批次）与自定义规则。
- 工作流三个均已激活；测试规模：gkd-app jvmTest 119 个测试类（network 包根 107 @Test；subscription 24 测试类）；核心文件：`WebUiBridge.kt` ≈2541 行、`app.js` ≈7094 行、`UpdateDownloader.kt` ≈1377 行。
- **GKD 上游对照体系已建立**（2026-12-18）：固定快照 `references/gkd-snapshot/`（基准 `301e7e0a` = v1.13.2，与上游逐字节一致，1196 文件 SHA-256 校验通过）+ 文件级映射 + 行为差异 + 上游导读 + 案例索引（资产总表见 §六）；上游关系唯一权威为 `references/gkd-snapshot/UPSTREAM-METADATA.md`。
- **Google 官方 Android Skills 已真实接入 8 个**（安装于 `.agents/skills/`，CLI `android` v1.1.17205650，官方 skills 目录共 44 个）：

| Skill | last-updated（官方 metadata） | 在本项目的典型用途 |
|---|---|---|
| `android-cli` | —（随 CLI 发布） | 设备/构建/安装/文档检索/skills 管理操作入口 |
| `android-intent-security` | 2026-12-02 | manifest 组件导出与 Intent 处理审计 |
| `android-permissions-security` | 2026-12-11 | 权限声明、Service/Receiver/Provider、Binder 调用方验证审计 |
| `android-profiler` | 2026-12-16 | Perfetto/heap/电池性能分析工作流 |
| `anr-audit-and-fix` | 2026-11-10 | ANR 风险扫描与 ANR trace 诊断 |
| `r8-analyzer` | 2026-12-10 | R8 keep 规则审计与 Release 崩溃堆栈还原 |
| `testing-setup` | 2026-12-16 | 修复的回归测试策略 |
| `jetpack-compose-performance` | 2026-12-02 | Compose UI（UpdateStatus 等）性能审计 |

- 官方 Skills 目录无 AccessibilityService / 应用内更新链 / GitHub Issue 工单体系专门 Skill（缺口声明见 §三.5）。
- 诊断剧本库 5 个场景已按当前源码演练（`references/diagnosis-playbooks.md`）。

### 13.2 已确认的代码级风险（CONFIRMED，改动相关模块时必须知情）

1. **空哈希旁路**：`UpdateDownloader.verify()` 中 `expectedSha256` 为空/blank → 跳过哈希校验、`expectedSize<=0` → 跳过大小闸（GitHub API 渠道资产无 digest 时触发，且无告警日志）。
2. **WebView 与通知栏两条直装路径无签名预检**（`installUpdate()` / 通知 PendingIntent）；Compose 弹窗路径（特权+系统两按钮）统一预检 `verifyApkSignature`（注意其语义是"与当前运行包一致"而非基线常量比对）。
3. **v7 遗留缺陷**：app.js JS 侧 `cmpVer` 版本名比较（对 v2.1.x 显示"已是最新"，"探得到说不出"）、`UpdateManifest.codeFromTag` 公式对 8.0.7+ 全盲、`UpdateHosts.java` 白名单含已死道（ghfast.top L134 / gh.ddlc.top L136）。
4. **三清单分歧**：根 `update/latest.json` 新鲜（97700）；`skip-ad-v8/update/latest.json` 与 `dist/latest.json` 副本停更于 97500（无消费代码，P3）。
5. **签名信任模型已知缺陷**：keystore 随 git 分发、APK 内嵌提交令牌（均可提取）——凭据泄露与签名密钥失陷应急处置方案已定稿（本地审计交付物）；更新链安全整改总体方案已定稿但**未获用户批准执行**。
6. **单账号 issue 创建二级限流天花板 ~800 条/天**（设备日志通道设计上限依据）。
7. **kilo 仓清单同步是纯人工义务**（无 CI 强制），漏同步 = v8.0.x 存量"检查不到新版"复发面。

### 13.3 BLOCKED / 待核实清单（无法当前验证，不得声称已验证）

- **令牌与权限现状**：三代运维令牌是否存活、分支保护/Rulesets 现状、Actions Secrets 是否存在历史 PAT——需用户 GitHub Settings 网页核实。
- **真机矩阵**：签名方案演进接受度、OEM 安装器行为、旧钥回滚包行为、三网下载体验、Android 8.x 存量口径——需真机 PoC。
- **发布环境**：apksigner rotate 端到端行为、lineage 再轮换组合行为。
- **用户裁决未决**：T4-4b 自动日志终态（方案甲半自动 vs 方案乙退役）。
- **沙箱环境限制**：Android CLI 的设备/模拟器命令（`android device/emulator/install/run`）在无真机沙箱不可用，只能用其文档检索、构建产物检查与 skills 管理；官方 skills 的真机实操类 references（profiler 等）只能离线阅读。完整 15 项 BLOCKED 清单与解锁路径：`/home/z/my-project/download/Skip-Ad 第五阶段补充复核与修订记录.md` §10（本地交付物，不入仓库）。

### 13.4 时效性警告（给后续开发者）

本项目**每日迭代**。本技能中的版本号、通道排序、镜像清单、订阅源、行数、脚本行为、官方 Skills 版本都可能在你读到的当天就已经变化。**规则是持久的，数字是易腐的**——使用流程：先读本技能建立框架 → 再用当前源码逐项复核你将触碰的路径与结论 → 发现本技能与源码不一致时，以源码为准，并在方便时修订本技能。数字快照的**集中核对机制**（每次维护会话执行，防止本节漂移）见 `MAINTENANCE.md` §二；上游版本状态以 `references/gkd-snapshot/UPSTREAM-METADATA.md` 为准。CLAUDE.md 是更细的案例法，两者共同维护，都不替代对当前源码的直接阅读。
