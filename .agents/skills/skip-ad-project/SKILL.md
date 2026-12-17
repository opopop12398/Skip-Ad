---
name: skip-ad-project
description: Skip-Ad（开屏卫士 / adshield）项目专属开发技能。适用仓库 xiaobaiba999/Skip-Ad：Android 开屏广告一键跳过 App，GKD 引擎血统，v7 Java 与 v8 Kotlin 双线，WebView+H5 混合 UI，自建更新链与多镜像下载。凡涉及本项目的功能开发、Bug 修复、代码审查、重构、性能/功耗优化、测试、版本升级与发布，或涉及更新链、下载通道、规则订阅、无障碍服务、反馈日志、签名与清单的任何改动，必须先加载本技能，遵循其中的永久开发规则、长期兼容性红线与安全边界。
---

# Skip-Ad（开屏卫士）项目开发技能

> **快照与来源**：本技能生成于 2026-12-17，基于仓库 `main` 分支 HEAD `d6124fcf` 的实际源码逐项核实，并完整提炼根目录 `CLAUDE.md`（1097 行 / 55 节）中仍然有效的永久规则。文中所有文件路径、类名、函数名均经过源码存在性核验。
> **与 CLAUDE.md 的关系**：CLAUDE.md 是"案例法"（事故归档 + 逐轮定案），本技能是"导航图"（架构地图 + 规则索引 + 边界）。两者内容冲突时，以当前源码为准，并回头修正本技能。
> **时效警告**：本项目迭代极快（常态 ≥24h 一版）。本技能中的版本号、行号、通道排序、订阅源都只是生成时刻的快照，使用前必须以当前源码复核（见 §10.4）。

## 一、技能触发范围与使用方式

**以下任一场景，必须在动手前完整加载本技能：**

1. Skip-Ad / 开屏卫士 / adshield 仓库的任何代码改动（新功能、Bug 修复、重构、优化）。
2. 代码审查（Code Review）、回归分析、日志与反馈扫描归因。
3. 性能、功耗、内存、后台稳定性类需求（有专门红线，见 §3.9 与 §六）。
4. 测试编写与执行（单元 / 更新链 / E2E / 真机）。
5. 版本升级、versionCode/versionName 变更、发布、灰度、召回、救援。
6. 更新链（清单 / 下载 / 镜像 / 安装）、规则订阅、自定义规则、无障碍服务、反馈日志、Issue 处理相关的任何改动。
7. 涉及签名、令牌、GitHub 权限、Rulesets、Release、CDN、工作流的操作（先读 §八安全边界）。

**加载后必做三件事：**

1. 读 `CLAUDE.md` 中与本次任务相关的章节（章节号在本文中用 `§N` 引用），复发类问题先读 `docs/recurring-problems.md` 对应条目。
2. 用 `git status` / 当前源码核对本技能引用的路径、类名、版本号是否仍然成立。
3. 按 `CLAUDE.md §二十一` 做会话预检：运维令牌（`~/.config/skip-ad/gh-token`）、Android SDK（`/home/z/android-sdk`）、`git remote -v`——缺项属环境事实，如实标注 BLOCKED，不伪装完成。

**本技能不授权任何高风险操作**（签名密钥、Token、GitHub 权限、Rulesets、Release、CDN、用户数据迁移、不可逆操作——一律等待用户明确批准，见 §八）。

## 二、项目架构地图

### 2.1 仓库身份与多仓关系

| 仓库 | 角色 |
|---|---|
| `github.com/xiaobaiba999/Skip-Ad` | 主仓（本仓）：双版本线源码、更新清单、发布管道 |
| `gitee.com/zhao-zhao-lu123/skid-ad` | Gitee 官方镜像（main + cdn 孤儿分支），大陆免 VPN 下载主通道 |
| `github.com/xiaobaiba999/kilo` | 历史仓：v8.0.x 旧客户端的清单兜底源，发布时 `kilo/update/latest.json` 需手动同步（`AppLinks.kt` 中 `Repository = "https://github.com/xiaobaiba999/kilo"`） |
| Skip-Ad-Logs（私有） | 历史日志仓（凭据恢复用，见 CLAUDE.md §二十一） |

### 2.2 顶层目录布局（实测）

| 路径 | 职责 |
|---|---|
| `CLAUDE.md` | 仓库永久工作记忆（55 节事故档案与定案）——每次会话必读 |
| `skip-ad-v8/` | **现役 Android 工程**（Kotlin，GKD 血统），见 §2.3 |
| `android-app/` | **v7 Java 线**（7.15.x 冻结遗留），见 §2.4 |
| `update/latest.json` | 更新清单主源（服务端管道产物，客户端三相探测的目标） |
| `scripts/` | 发布 / 运维 / 分析脚本（约百个，关键者见 §2.7） |
| `.github/workflows/` | 三个已激活工作流（update-manifest / jsdelivr-purge / issue-gardener），见 §2.7 |
| `docs/` | `ISSUE-SCHEMA.md`、`CHANGELOG.md`、`recurring-problems.md`（复发问题永久档案）、`SECURITY.md`、`GKD-COMPAT.md`、`TEST-PLAN.md`、发布证据 `release-evidence-*.md`、工作流模板副本 `docs/ci-workflows/` |
| `src/` + `public/` + `prisma/` + `package.json` | 根 Web 站点（Next.js 辅助面：下载页 / 展示 / 数据面板；与 APK 构建无关） |
| `android-app/dist/` | APK 发布归档（v7.15.x 客户端的 jsDelivr `@main android-app/dist/` 更新通道文件源 + 测试基线夹具） |
| `reports/`、`compatibility/`、`db/`、`data/`、`examples/`、`mini-services/` | 本地分析工件与兼容性矩阵（不进发布链） |

### 2.3 v8 现役工程（`skip-ad-v8/`，Kotlin Multiplatform）

- `build.gradle.kts`：版本权威源——`extra["gkdVersionName"] = "2.1.45"`、`extra["gkdVersionCode"] = 97700`（快照值）。
- **`gkd-app/`** 核心逻辑模块（包 `li.gkd.app`），源集 `commonMain` + `androidMain`：
  - `network/`：`AppLinks.kt`（全部清单源 URL）、`UpdateClient.kt`（`probePhase`/`resolveLatest`/`prewarm`/`manifestSources`，含 `UpdateResolution`）、`UpdateDownloader.kt`（多源竞速 + 并行分段 + 完整性闸 `verify()`）、`MirrorRoutePlanner.kt`（镜像记分卡）、`NewVersion.kt`（清单数据模型与 `validated()`）、`FeedbackUploader.kt` / `FeedbackReplies.kt`（反馈链）；
  - `matching/`：匹配引擎 `MatchScheduleMachine.kt`、`MatchCoordinator.kt`、`MatchingRuntime.kt`、`MatchInputs.kt`、`MatchTimingPolicy.kt` 及 `input/`、`query/`、`action/`、`diagnostics/` 子包；
  - `record/`：`EngineSkipOutcomeTracker.kt`、`EngineActionEffectTracker.kt`、`EngineEventLogWriter.kt`、`EngineMatchMissRecorder.kt` 等（结果状态机）；
  - `subscription/`：`EmbeddedSubscriptions.kt`（内嵌订阅种子 + `removedSeeds`）、`SubscriptionInputParser.kt` / `SubscriptionEditor.kt`（GKD 原生构件）、`CustomRules.kt`（自定义规则契约，头注释为权威）、`VendorSplashRules.kt`（官方补充规则批次）、`SnapshotRulePicks.kt`、`SubscriptionPatches.kt`；
  - `service/`（androidMain）：`A11yService.kt`（抽象基类）及子类 `ButtonService.kt` / `EventService.kt` / `DebugService.kt` / `ExposeService.kt` 等；
  - `ui/webui/WebUiBridge.kt`（androidMain，约 2541 行）：JS 桥（`kvGet` / `setStateBool` / `installUpdate` / `openInstallPerm` / `__stateCb` 推送 / 私有 `UpdateDownload` 对象）；
  - `ui/update/UpdateStatus.kt`：Compose 侧更新 UI（安装路径含 `verifyApkSignature` 预检）。
- **`gkd-android/`** Android 应用壳：`applicationId = "com.zai.adshield"`（**与 v7 同包名，覆盖升级的生命线**）、`skip-ad-v8/gkd-android/src/main/AndroidManifest.xml`（`REQUEST_INSTALL_PACKAGES` 在第 31 行附近，**永久保留**）、`skip-ad-v8/gkd-android/src/main/res/xml/` 下的 `a11y_info_standard.xml` / `a11y_info_privileged.xml` / `a11y_info_companion.xml`（无障碍服务配置）、`skip-ad-v8/gkd-android/src/main/assets/www/`（H5：`app.js` 约 7093 行、`index.html`、`style.css`）、`skip-ad-v8/gkd-android/src/main/assets/subscriptions/667.json5`（唯一内嵌订阅快照）、`skip-ad-v8/gkd-android/build.gradle.kts`（release 变体签名铁闸 afterEvaluate）。
- **`gkd-selector/`** 选择器引擎（包 `li.gkd.selector`：`SelectorParser.kt`、`SelectorMatch.kt`、`relation/`、`property/` 等，跨 js/jvm 双平台）。
- **`gkd-db/`** 数据库层（Room；`EngineEventLog` 等查询 DAO）。
- **`gkd-hidden-api/`** 隐藏 API 桩（`android.accessibilityservice`、`android.content.pm` 等）。
- **`gkd-aidl/`、`gkd-a11y-fixture/`**：AIDL 与无障碍测试夹具。
- `update/latest.json`：清单副本之一（快照时刻停更于 97500，已知 P3 问题，见 §10.2）。
- minSdk 26（Android 8.0）/ compileSdk 37 / buildTools 37.0.0；签名方案 v2-only（历史实测）。

### 2.4 v7 Java 线（`android-app/`，7.15.x 冻结）

- 包名 `com.zai.adshield`（`android-app/AndroidManifest.xml` 第 3 行），源码在 `android-app/src/com/zai/adshield/`：
  - `MainActivity.java`、`AdSkipService.java`（无障碍服务）、`Net.java`、`Downloader.java`（系统 DownloadManager 下载 + SHA-256 全量闸）、`UpdateManifest.java`（清单拉取与合流）、`SubscriptionManager.java`、`KeepAliveReceiver.java` 等；
  - `core/`：`RuleEngine.java`、`GkdSelector.java`、`PowerGovernor.java`、`SmartScanPlanner.java`、`UpdateHosts.java`（host 白名单 `isReleaseHost`）等。
- v7 已冻结（仅维护不死），但其更新通道仍活着：**v7.15.x 客户端经 jsDelivr `@main android-app/dist/` 合成通道更新——每个新版 APK 必须提交进 `android-app/dist/` 并推送 main**（CLAUDE.md §四十.5）。
- 已知 v7 遗留缺陷（CONFIRMED，属第五阶段审计事实基线，见 §10.2）：JS 侧 `cmpVer` 字符串比较、API 兜底 `codeFromTag` 公式探不到 v2.x、`UpdateHosts.java` 白名单仍含已死道（ghfast.top / gh.ddlc.top）。

### 2.5 版本演进与版本号体系（必须先懂再动手）

- 演进线：v1.x → … → v7.15.x（Java 线）→ v8.0.x–v8.3.0（Kotlin 重写，GKD 血统）→ **v2.1.0 起版本名重启**（`8.2.10 → 2.1.0` 是升级不是降级）。
- **versionName 自 v2.1.0 重启；versionCode 永不重启也永不回收复用**（89000 → … → 97700 持续单调递增，Android 只认码）。
- **码优先比较双轨制**：任何"是否更新 / 谁更新 / 钉是否过期"判定一律 versionCode 优先（`updCodeOf` / `updNewerThanApp` / `updNewerManifest`），禁止新代码直接用 versionName 字符串/元组比较——重启线两侧（8.x ↔ 2.x）字符串比较必然误判（CLAUDE.md §十八/§十九）。
- **重启阶梯 `RESTART_LADDER`**（`UpdateResolution`）与**救援 tag `v7.16.0` / `v6.0.1`**（指向 v8.3.0 发布提交）：跨线升级的桥接件，**永久保留，不得删除/移动**。
- GitHub Releases 历史只保留 v7.15.0 起（2026-12-02 清理定案）；**已删 tag 名不可复用**（CDN 陈旧字节回放不可控）。

### 2.6 核心调用链（四条主链）

1. **无障碍匹配链（v8）**：系统事件 → `A11yService.onAccessibilityEvent`（service/ 子类承载）→ `MatchingRuntime` / `MatchCoordinator` → `MatchScheduleMachine`（调度）→ `MatchInputs` / `MatchTimingPolicy`（节流）→ `query/` `RuleQuery` + gkd-selector 匹配 → `action/` 动作执行 → `record/` 结果记录（`EngineSkipOutcomeTracker` 等）→ `gkd-db` 落库 → H5 触发记录页 / 72h 上传。
2. **更新链（v8）**：`MainActivity` 预热线 → `UpdateClient.prewarm` → `probePhase` 三相探测（①@tag 不可变键 ②@main 多源 ③GitHub Releases API 兜底）→ `resolveLatest` 相间合流**取 versionCode 最大者** → H5 版本页/弹窗（app.js）→ `WebUiBridge` 内 `UpdateDownload` 状态机 → `UpdateDownloader.downloadResumable`（镜像在前官方殿后 + `MirrorRoutePlanner` 记分卡排序 + 多源竞速并行分段 + 断点续传）→ 完整性闸（SHA-256 + 大小）→ `installUpdate()`（权限预检 → `openInstallPerm` 引导 → ACTION_VIEW 安装）。
3. **反馈链（v8）**：H5 表单 / 72h 自动日志 → `FeedbackUploader` 三通道（`createIssue` 手动反馈 / `updateIssue` 设备归并 PATCH / `putDeviceLogFile` device-logs 分支文件库 PUT）→ GitHub Issues（Schema v2 记录头）→ `scripts/issue-gardener.mjs` 每日归并 → `FeedbackReplies.kt` 三级拉取（Gitee extras 分支 `replies/<device>.json` → GitHub raw → GitHub Search）→ H5 回复页红点。
4. **规则订阅链（v8）**：`EmbeddedSubscriptions`（唯一远端源 667）+ 本地订阅 `#−2`（`VendorSplashRules` 官方补充批次与 `CustomRules` 自定义规则的载体）→ `SubscriptionInputParser`（JSON5 + 选择器编译）→ `SubscriptionEditor`（mergeApp / appendGlobalGroup / replaceAppGroup 等 GKD 原生 DSL）→ 引擎消费（`item.enable && hasRule` 过滤链）。

### 2.7 构建 / 发布 / CI 管道

- **唯一发布构建入口：`scripts/release-build.sh <ver> [out.apk]`**——四闸：①干净树；②HEAD 精确命中 tag（消 versionName 后缀）；③GKD_* 签名属性注入；④产物验证（apksigner 证书 == 官方基线 + versionName 无 `-hash` 后缀 + versionCode > dist 历史最大）。**禁止手敲 `./gradlew` 直接构建发布物。**
- 日常 JVM 测试：`./gradlew :gkd-app:jvmTest --tests "li.gkd.app.network.*"` 等，分批串行（低内存配方 `-Xmx1150m -XX:MaxMetaspaceSize=440m`、单 worker、与 dev server 争内存时先 kill next-server 腾内存）。
- 清单生成：`.github/workflows/update-manifest.yml`（`release.published` + `workflow_dispatch`，仅 GITHUB_TOKEN，九重闸）调 `scripts/update_manifest.py`；本地预检命令见 CLAUDE.md §5.3。
- 定时任务：`.github/workflows/jsdelivr-purge.yml`（每 3h purge + 核验）、`.github/workflows/issue-gardener.yml`（每日 UTC 02:00 归并）。三个工作流均已激活（`docs/ci-workflows/` 下是模板副本）。
- 发布顺序铁律（多仓联动）：`scripts/push-cdn-branch.sh`（GitHub cdn 孤儿分支）→ `scripts/push-gitee-mirror.sh`（Gitee main + cdn）→ GitHub Release 发布 → 工作流生成清单 → 三清单核验。**Release 发布前 cdn 分支必须先推**（否则清单前两位镜像 404 = 全通道失败）。
- 令牌注入：运维令牌 `~/.config/skip-ad/gh-token`（0600，仓库外）、Gitee `~/.gitee-token` 或 `GITEE_TOKEN` 环境变量——**绝不入库、不入远程 URL、不入 .git 配置**；`scripts/rotate-app-token.mjs` 轮换 App 提交令牌（三硬闸）。

## 三、永久开发规则

> 以下规则提取自 CLAUDE.md 中仍然有效且已经机制化的条款。每条给出：要求 → 涉及文件 → 违反后果。章节号（§N）指向 CLAUDE.md。

### 3.1 下载与更新通道（§一/§三十/§三十七/§三十八）

- **静态优先 + 记分卡，零探测永久定案**：禁止把"下载前测速/并行轻量探测/按完整 URL 缓存"以任何理由加回；线路质量认知只来自真实下载结果（`MirrorRoutePlanner` 按 host 键记分：EMA α=0.3、失败 ×0.2、连续 2 败 24h 冷却、损坏回静态序）。涉及文件：`network/MirrorRoutePlanner.kt`、`network/UpdateDownloader.kt`、`network/UpdateClient.kt`、`ui/update/UpdateStatus.kt`。违反后果：回到"老是检测通道"的用户实锤投诉。
- **通道定序（快照，v2.1.44 定序）**：Gitee Release 直链 → Gitee raw @cdn → gh-proxy.com → gcore/testingcf/cdn.jsdelivr.net @cdn → GitHub 官方殿后。ghfast.top、gh.ddlc.top 已死整链剪除；**主仓 `@tag`/`@main` APK 镜像永久禁用**（git pack 91.43MiB 超 jsDelivr /gh/ 50MB 上限）；镜像调序只能随新版本 tag 生效。死道复活须 12h 内三次 206 探活实证。
- **多源竞速是"点击即下"的唯一形态**：禁止任何"先测速/先试一条/等到超时再换"的判断型换道；会话失败自动重开 ≤2 次 + 单流兜底；`CancellationException` 如实上抛。涉及文件：`UpdateDownloader.kt`（`runMultiSourceSession`）。
- **更新检查三相全跑、取 versionCode 最大**：禁止"发现即返回"快路径（多步跳版锁死用户）；"已是最新"结论也须全通道探测。

### 3.2 规则订阅（§二/§二十二/§三十六/§三十八.2）

- **卫士内置远端订阅源上限 2 个**（当前定案仅 667 Lin-arm 一个；86/233 已入 `EmbeddedSubscriptions.removedSeeds` 自动移除）。增减必须四件套：改 `EmbeddedSubscriptions.kt` + 资产 `skip-ad-v8/gkd-android/src/main/assets/subscriptions/` + 测试 + 文案订阅数量同步。本地订阅 `#−2` 是官方补充面，不占名额。
- **载体订阅启用链核查**：任何依赖本地订阅/内嵌订阅作为载体的功能，发布前必须走通五步链（合入哪个订阅 → `subs_item.enable` 默认值 → 用户开关入口 → 引擎消费侧过滤 → 真实日志验证）。"合入成功 ≠ 生效"（v2.1.1 官方补充规则从未生效事故）。
- **厂商预装应用规则盲区**走 `VendorSplashRules` 批次合入本地订阅（抬 `RULES_VERSION` 加批次，每条带反馈编号），不改内置订阅快照、不等三方 PR。

### 3.3 日志真实性（§三）

- **触发 ≠ 跳过成功**：任何计数/文案/报告不得把"动作执行成功"写成"已跳过"；上传报告每条触发行附结果徽标（splash_dismissed / action_no_effect / result_unknown）；全局规则永不在开屏卫士自身界面生效。涉及文件：`record/EngineSkipOutcomeTracker.kt`、`record/EngineActionEffectTracker.kt`、`upload/FeedbackReport.kt`。

### 3.4 APK 签名铁律（§5.1）

- **唯一构建入口 `scripts/release-build.sh`**，四闸缺一失败；**禁止手敲 gradlew 构建发布物**——v8.1.8 与 v2.1.31 两次错签事故（debug 签名 → 用户覆盖安装失败 -7，后者全量召回）都是这个形态。凭据（keystore 位置、alias、口令）内置于 release-build.sh 与 CLAUDE.md §5.1（本技能不重复敏感值）。
- **官方证书基线 SHA-256**：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（`android-app/keystore/adshield.keystore`）。验签：`python3 scripts/apk_cert.py <apk>` 或 `apksigner verify --print-certs`；不等 → 立即停止发布。
- **构建期签名铁闸**（`skip-ad-v8/gkd-android/build.gradle.kts` afterEvaluate）：release 变体 storeFile 必须指向官方 keystore，否则 GradleException 配置阶段直接失败——任何重构不得移除此闸。

### 3.5 versionName / versionCode 一致性（§5.2）

- **七链一一对齐**：APK versionName（无 git 后缀，tag 必须 exact-match 构建提交）/ APK versionCode == 清单声明值 / tag 名 == vX.Y.Z（tag 树自含本版清单）/ 清单双副本（`update/latest.json` + `skip-ad-v8/update/`）/ Release 正文必须含**行首** `versionCode: N` 独立元数据行 / `app.js` `CURRENT_RELEASE` 同名同码 / 用户看到的一切同一版本号。
- **三方版本硬闸**：`python3 scripts/check-version-record.py --expect-version X.Y.Z`（gradle 版本字段 + app.js CURRENT_RELEASE + appVer()/appCode() 浏览器回落值）。
- **versionCode 单调递增、永不回收复用**（召回版码作废，修复版接续——回收会让已装召回版的设备探测不到修复版）。
- 时间戳核验：Release publishedAt / latest.json publishedAt / CHANGELOG 日期 / app.js CURRENT_RELEASE.date 四处同版本同一天。

### 3.6 分发一致性（§5.4/§5.5）

- **禁止同名替换已发布字节**：Release asset / dist 同名 APK 一经发布绝不 replace——错了就抬 versionCode 发新版（新文件名 = 全网全新缓存键）。`scripts/update_manifest.py` 的同名同码闸是服务端影子。
- **清单镜像与 APK 镜像一律 `@tag` 锁定 URL**；禁用 `@main` 做分发镜像（解析层缓存 ≤12h 不可控，purge 无效）。
- **tag 一次性推到位**：本地 tag@release 提交（仅构建用）→ 构建 → dist/manifest 提交 → 本地删 tag 重打至最终提交 → 一次性 push main + tag。严禁两段式推送（工作流回源命中旧树 → jsDelivr 锁定陈旧清单 ~12h）。
- **发布后六通道抽检**：主源 + 全部镜像逐一下载验 SHA-256/签名/大小，任一 ≠ 清单值即事故，按抬码发新版处置。
- **发布前本地预检**（§5.3，零例外）：`python3 scripts/update_manifest.py --release-json /tmp/rel.json --apk … --repo-manifest update/latest.json --out /tmp/latest-preflight.json`（exit 0/3 过，exit 2 拒绝）。

### 3.7 Issue 与反馈处理（§四/§六.9/§十二/§十三/§二十二/§二十三/§二十九）

- **Issue 只承载两类记录**：`engine-log`（72h 自动日志，每设备一 Issue PATCH 归并）与 `feedback`（每次新建）；**任何"通知类"信息绝不通过创建 Issue 送达**（v8.2.7 [新版本通知] 洪水事故：100 条垃圾 Issue）。唯一权威 Schema：`docs/ISSUE-SCHEMA.md`（改字段三处同步：文档 + `FeedbackRecord.kt` + `scripts/parse-feedback-reports.mjs`，升 schema 号）。
- **每轮修复后必须在对应反馈 Issue 答复**（根因 + 修复说明 + 获取方式）；答复脚本与实现同批提交；凭据缺失时 BLOCKED 如实记录、恢复后立即补答。
- **单账号 issue 创建二级限流天花板 ~800 条/天**（833 触线实测，安全线 ≤400）：任何会推高创建量的机制上线前必须先算总量上界；限流封禁期间严禁 POST 探针 Issue（只读与关闭/归并可照常）。
- **扫描分析必须按版本切片**：某信号 ≥80% 集中在旧版本且现行版已修复 → 处置策略是"回复 + 升级引导"，不进修复排期。
- **标题带版本号的归因必须交叉验证正文客户端版本字段**（标题方括号版本是"发现的新版本"，不是客户端版本）。

### 3.8 WebView / H5 与桥（§十/§十一/§十五/§二十七.3/§三十一/§三十三/§四十八）

- **桥线程零阻塞**：`@JavascriptInterface` 同步方法只准做内存读 + TTL 缓存命中读；禁止 `runBlocking` / binder / DB IO / 锁等待（JavaBridge 是唯一 JS 桥线程，拖死 = 整页冻死）。系统查询一律 `BridgeBoolCache` 模式；冷数据用"占位 + `__stateCb` 推送"。
- **H5 原生 JS 对话框禁令**：`window.confirm/alert/prompt` 永不出现（主界面无 WebChromeClient，静默返回 false）——页内 `uiConfirm()` 弹窗体系（`.dlg-mask/.dlg-card` 类选择器共用，禁按 #id 作用域写样式）。
- **`WebView.pauseTimers()/resumeTimers()` 禁令**：进程级全局暂停随实例销毁泄漏，新 WebView 全部钉死——省电诉求只准 per-WebView onPause/onResume；WebView 宿主必须挂 `onRenderProcessGone`（渲染器死亡是后台常态）。
- **H5 模块序铁律**：所有功能模块必须在启动 IIFE（`/* ═══ 启动 ═══ */`）之前定义（tab 记忆会同步 `.click()` 任意页签，晚定义 = ReferenceError 首帧残废）。
- **桥回调超时兜底**：任何 JS 等原生回调的状态标志必须带硬超时兜底；新增 `netCb` 异步桥照双端模板实现，不得裸等回调。
- **开关接线三件套缺一不可**：`setStateBool` 键映射 + `subState` 快照键 + `#toggle-*` DOM/绑定；"功能存在 ≠ 用户可用"——默认开启的打扰面必须有用户两步内可达的关闭入口。
- **H5 开关滑块契约**：`<label class="switch"><input …><span class="slider"></span></label>`——新增开关一律复制现成结构。
- **输入框必须包 flex 行容器**（textZoom 大字号溢出两次复发）；**弹层动画禁止布局属性参与过渡**（只 opacity/transform）。
- **桥方法参数签名必须与 H5 调用逐一对齐**；E2E 桩桥必须照抄原生签名（`netCb` 传对象不是字符串；`kvGet("state")` 桩必须特判返回实时聚合）。

### 3.9 引擎与功耗（§二十/§四十二/§五十一/§五十四）

- **GKD 引擎同步纪律**：matching 引擎（`MatchScheduleMachine`/`MatchCoordinator`/`MatchInputs`/`MatchTimingPolicy`/`RuleQuery`/`A11yQueryContext`）以 `gkd-kit/gkd` 上游为基准；**改任何时序常数前先 diff 上游**（上游对照：浅克隆 gkd-kit/gkd 后 `diff -rq` 按目录比对）。自有改动（稳态扫描地板/自身事件闸/节点缓存 TTL）是叠加优化，回退前必须先对齐上游同文件。
- **功耗三红线（任何"提速/功耗"改动不得回退）**：①开屏/新窗口（WindowState）零地板零合并；②未稳态页开屏保护窗内零合并（冷启动开屏露头即扫）；③动作后 3s 验证窗零地板。稳态页扫描 ≤2/s 语义（稳态地板与 follow-up 节拍，当前值以源码为准）。
- **"提速类"需求先找结构性重叠**（串行等待/单点依赖/一次性执行），禁止只砍定时器毫秒。
- **"跳过太慢"类反馈的根因几乎都在订阅规则内容**，不在引擎（引擎链路事件→动作实测 39~87ms）——先查订阅原文与"已停用组"，再怀疑引擎。
- **误触红线**：微信小程序胶囊关闭钮（`desc="关闭"`）绝不裸匹配；"关闭"类 matches 必须广告上下文锚定（静态断言 `VendorSplashRulesTest` 已固化）；**无快照不猜结构**。

### 3.10 脚本与运行时（§二十五/§三十四）

- **双运行时纪律**：`scripts/*.mjs` 同时跑本地 Bun 与 CI Node——只用标准 API（`import.meta.url`，禁 Bun 专属）；改动提交前 `node --check` + Node/Bun 双跑。
- **Git Data API 推送**（`scripts/push-dbapi.py`，github.com git 端口封锁期通道）：blob 一律 base64、逐文件 blob sha 自检 + 最终树 sha 核验、可执行位 mode 预检——树等价是唯一准绳（API 复刻提交 SHA 分叉为常态）。
- **两令牌物理分离**：App 内置提交令牌（`FeedbackUploader.kt` L2）只用于设备端三通道；运维令牌（`~/.config/skip-ad/gh-token`）只用于 push/Release/仓库运维，**永不入 App**。轮换一律走 `scripts/rotate-app-token.mjs`（三硬闸），发布前探针实测三通道。
- 用户偏好（§七）：版本记录简约（一句话清单每条 ≤20 字，详细证据进 docs/）；自动日志 72h 一次不回退；不 force push；**diff 禁含 build 产物/token/keystore**。

### 3.11 不允许擅自恢复的已废弃机制（负向清单）

以下机制已按用户明令退役/废止，**任何未来会话不得以"历史上曾有"为由恢复**：下载前探测/测速（§一）；[新版本通知] Issue 通道（§十二）；主仓 @tag/@main APK 镜像（§5.5）；版本名元组比较（§十九）；"发现即返回"快路径（§三十七）；帮助页底部 Tab、五磁贴报告形态、日出日落深色机群（`dfSolar` 等 248 行）、H5 中转特权服务页、纯色实底"省电"玻璃档（§五十五）；暂停防护的全局 pauseTimers（§三十三）；`window.confirm` 三件套（§三十三）；"按跳过记录生成名单"（§五十一.4）；逐人回复推送活动（§四十.6——只答当轮驱动反馈的 Issue）。恢复任何一项前必须有用户明令。

## 四、核心模块开发指南

> 每个模块：改前必读 → 关键约束 → 测试入口 → 高发回归。

### 4.1 AccessibilityService

- **改前必读**：`skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt`（抽象基类：`onAccessibilityEvent` / `onKeyEvent` / `onServiceConnected`）、同目录子类（`ButtonService.kt` / `EventService.kt` / `DebugService.kt` / `ExposeService.kt`）、`skip-ad-v8/gkd-android/src/main/res/xml/a11y_info_standard.xml`（`canRequestFilterKeyEvents="true"`）。
- **关键约束**：物理按键→动作的唯一主路是无障碍 `onKeyEvent` 消费制（return true），事件广播永远只配兜底（时序事后 + OEM 投递无契约）；本服务无 `setServiceInfo` 调用，静态 XML 声明的标志不会被运行时覆写；OEM 省电策略杀服务是常态——KeepAlive 与 `AutomatorServiceSwitching.kt` 在场，勿另造保活。
- **测试入口**：`gkd-a11y-fixture` 夹具 + matching 相关 jvmTest；音量键拍屏链（`VolumeKeySnapshotTrigger`）有专项测试。
- **高发回归**：音量下键变回"只减音量不拍屏"（标志丢失/放行清单漏分支）；服务重绑期桥方法无界阻塞（§3.8）；权限/标志被重构瘦身删除（§5.6 同类教训——用户侧无报错存活以月计）。

### 4.2 规则匹配与执行（引擎）

- **改前必读**：`skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/`（`MatchScheduleMachine.kt`、`MatchCoordinator.kt`、`MatchingRuntime.kt`、`input/MatchInputs.kt`、`MatchTimingPolicy.kt`、`query/`、`action/`、`diagnostics/`）+ `skip-ad-v8/gkd-selector/src/commonMain/kotlin/li/gkd/selector/`（选择器语义：`A < B` 首位直接子节点、`A > B` 父节点、`<<n` 任意深度子孙——以 CLAUDE.md §四十三.1 实证语义为准）。
- **关键约束**：时序常数（contentMerge/followUp/pageSettle/foregroundWait）= GKD 上游同款，改动前先 diff 上游；功耗三红线（§3.9）不动；`MatchInputs.acceptEvent` 稳态地板语义与 follow-up 节拍联动。
- **测试入口**：matching 域 jvmTest 批；`MatchInputsTest`（地板/合并专项）。
- **高发回归**：开屏跳过速度退化（合并/地板越界）、稳态功耗回涨（扫描比）、forcedTime 规则重触发粒度。

### 4.3 跳过结果追踪

- **改前必读**：`record/EngineSkipOutcomeTracker.kt`（结果状态机）、`record/EngineActionEffectTracker.kt`（action_no_effect 链）、`record/EngineEventLogWriter.kt`、`record/EngineMatchMissRecorder.kt`、`gkd-db` 的 `EngineEventLog` DAO、`upload/FeedbackReport.kt`。
- **关键约束**：触发 ≠ 跳过（§3.3）；功能类动作（滑动/返回）走独立结果语义 `action_no_effect_fn`（"执行后目标仍在"对这类动作常属正常），确认话术禁止跨语义复用。
- **测试入口**：record 域 jvmTest + `FeedbackReportChecks`（能耗系数同式断言：事件×0.22 + 扫描×0.72 µWh，两处同口径）。
- **高发回归**：日志口径回退成"触发即跳过"；报告徽标与真实结果脱钩；能耗估算两处公式分叉。

### 4.4 规则订阅与自定义规则

- **改前必读**：`subscription/EmbeddedSubscriptions.kt`、`SubscriptionInputParser.kt`、`SubscriptionEditor.kt`、`SubscriptionPatches.kt`、`VendorSplashRules.kt`（批次合入，`RULES_VERSION` 抬升）、`CustomRules.kt`（**头注释为契约权威**）、`SnapshotRulePicks.kt`、`CustomRuleTester.kt`、`subscription/SubsCategoryControls.kt`（分类/组开关）；资产 `skip-ad-v8/gkd-android/src/main/assets/subscriptions/667.json5`。
- **关键约束**：上限 2（§3.2）；自定义规则只走 GKD 原生构件（禁止自创表单糖/第二条组装链）；保险丝不可拆（组级 actionCd 2000ms + actionMaximum 6 + `[visibleToUser=true]`）；同名避让绝不覆盖用户规则；快照选点主交互 = 截图点选（清单永远只是备选）；同应用多批次追加必须拆条目（mergeApp 组名重复即整应用拒绝）；面向用户手敲文字的精确匹配一律锚定 trim 正则（字符类必须含 `\u3000`/`\u00A0`），禁裸 `=`。
- **测试入口**：subscription 批 jvmTest；`VendorSplashRulesTest`（含微信小程序契约静态断言）；`CustomRuleTester`（"试一试"验证闭环——保存链与执行链之间的试金石）。
- **高发回归**：载体订阅 `enable=false` 功能从未生效（五步链）；批次升级把用户同名组覆盖/重排组键（`upgradeWechatMiniProgramGroupsToV9` 教训：对已合入组升级必须按组名定位 + 键保号替换）；`subsId` 校验误伤本地订阅 `LOCAL=-2`。

### 4.5 更新检查与下载

- **改前必读**：`network/AppLinks.kt`（全部源 URL 常量）、`network/UpdateClient.kt`（`probePhase`/`resolveLatest`/`UpdateResolution`/`prewarm`/`manifestSources`/`InFlightShare`）、`network/NewVersion.kt`（`validated()`）、`network/UpdateDownloader.kt`、`network/UpdateCheckFailures.kt`、`ui/update/UpdateStatus.kt`、`WebUiBridge.kt` 内私有 `UpdateDownload`、`assets/www/app.js` 更新相关段。
- **关键约束**：三相全跑取 versionCode 最大（发现即返回禁令）；@tag 不可变键前置；码优先比较；重启阶梯不可移除；多源竞速 + 会话重试 ≤2 + 单流兜底；连接看门狗（30s 无进度取消）+ 用户出口（`cancelUpdateDownload` 三态按钮）；四闸免打扰矩阵 + 处置钉（会话级 `updBannerActedVer` + 安装级 `updActedVer` 双写码优先）。
- **测试入口**：network 批 jvmTest（`UpdateClientResolutionTest`、`UpdateDownloaderTest`/`ParallelTest`/`MultiSourceTest`、`MirrorRoutePlannerTest`、`InFlightShareTest` 等）。
- **高发回归**：快路径复活（步长锁死）；通道级超时炸掉整个 probePhase（`TimeoutCancellationException` 必须 `isActive` 判别）；横幅迟到/重复弹出；下载跑回主线程（任何磁盘 IO 一律 `Dispatchers.IO`）。

### 4.6 多镜像路由与记分卡

- **改前必读**：`network/MirrorRoutePlanner.kt`（`RouteScore`/`RouteScoreStore`）、`network/UpdateDownloader.kt`（`onRouteCompleted`/`onRouteFailed` 回写点）、`scripts/update_manifest.py`（apkMirrors 数组，工作流回写以脚本为准）。
- **关键约束**：记分卡 key = host（非完整 URL，镜像 URL 每版必变）；只在真实下载结束后回写；失败 ×0.2、连续 2 败 24h 冷却（排序殿后不清零不拉黑）；记分卡损坏直接静态序；镜像清单是运维资产（发布前实测 206+正文首块，死/半死即除名）。
- **测试入口**：`MirrorRoutePlannerTest.kt`。
- **高发回归**：镜像调序未随新版 tag 生效（改已发布清单字节 = 违反 §3.6）；客户端与清单生成端通道序不同步（三方对齐：update_manifest.py + AppLinks/UpdateClient + app.js 拼装）。

### 4.7 更新清单

- **改前必读**：`scripts/update_manifest.py`（生成 + 九重闸：非 Draft/Pre、.apk 资产、包名、同名同码、定码闸、SHA 实算==资产 digest、大小一致、签名证书闸==基线、陈旧守卫；同码同 APK 自愈再生、同码不同 APK 拒绝）、`update/latest.json`、`skip-ad-v8/update/latest.json`（副本）、`android-app/dist/`（v7 频道源）、`.github/workflows/update-manifest.yml`、`kilo` 仓清单同步义务。
- **关键约束**：清单与 Release 严格同源（versionName/versionCode/apkUrl/apkMirrors/apkSha256/apkSize/publishedAt/releaseNotes）；**清单入参必须用 releases/tags API 原始响应，不得手工裁剪字段集**（缺 `assets.browser_download_url` → apkUrl 空串事故）；@tag 锁定；发布步长连续不跳跃；三副本一致性（当前 skip-ad-v8/update/ 停更为已知问题，改清单必须同步双副本）；`prerelease=true` 灰度 = 清单不动，转正 = 编辑 Release 即自动接管。
- **测试入口**：`python3 scripts/test_update_manifest.py`（项数随版本递增，以实际输出为准；**dist 轮换必须同步测试夹具** expect 表——先提交 dist 再改夹具再复跑）。
- **高发回归**：预置清单缺 apkMirrors（零下载通道事故 v2.1.24 召回）；版本发布但 dist/cdn/Gitee 分支未先推（镜像 404）。

### 4.8 APK 完整性与签名验证

- **改前必读**：`network/UpdateDownloader.kt` 的 `verify()`（完整性闸：SHA-256 + 大小）、`scripts/release-build.sh`（闸4 产物验证）、`scripts/apk_cert.py` / `scripts/apk_meta.py`、`skip-ad-v8/gkd-android/build.gradle.kts`（签名铁闸）、`ui/update/UpdateStatus.kt` 与 `WebUiBridge.installUpdate()`（两条安装路径）。
- **关键约束（已知风险，改动时必须知情）**：`expectedSha256` 为空/blank 时**跳过哈希校验**、size≤0 跳过大小闸（API 渠道资产无 digest 时触发——第五阶段 CONFIRMED，属已批准整改计划对象）；**WebView 安装路径（用户主路径）无签名预检**，仅 Compose 特权路径有 `verifyApkSignature`；安装前必须 `canRequestPackageInstalls()` 预检 + `openInstallPerm` 引导。
- **测试入口**：完整性闸相关用例在 `UpdateDownloaderTest`；发布验证 = release-build.sh 四闸 + `apk_cert.py`。
- **高发回归**：删掉 `REQUEST_INSTALL_PACKAGES`（页内直装全灭，无报错存活以月计）；v2-only 签名基座对签名方案演进的接受度（PoP 未做，见 §10.3）。

### 4.9 反馈日志与 Issue 处理

- **改前必读**：`upload/FeedbackUploader.kt`（三通道 + 403/429 限流退避 + 关闭态 PATCH 归档）、`upload/FeedbackRecord.kt` + `docs/ISSUE-SCHEMA.md`（记录头 `<!-- skip-ad-record:{…} -->`，键序恒定、追加字段只能追加不可改序）、`upload/FeedbackReport.kt`、`network/FeedbackReplies.kt`（三级数据源 + 官方答复判定 `author_association ∈ OWNER/COLLABORATOR/MEMBER` + 5min memo）、`scripts/issue-gardener.mjs`、`scripts/merge-nvn-issues.mjs`、`scripts/rotate-app-token.mjs`、`scripts/gen-replies-json.mjs` + `scripts/push-extras-branch.sh`（答复后必须执行，否则卫士内回复停更）。
- **关键约束**：反馈固定附带诊断日志（`includeLogs` 恒 true 双保险）；意见反馈/手动上传/E2E-TEST 永不自动关闭；通知类信息归设备总日志（`WebUiBridge.logUpdateFoundOnce` 每版本每安装一次）；设备日志文件库 = device-logs 分支 `logs/<短设备号>.md`（Contents API PUT，绕开 issue 创建限流）；**APK 内嵌提交令牌是已知过渡架构**（长期红线见 §八）。
- **测试入口**：`FeedbackRepliesTest` 等 jvmTest + `scripts/test_update_manifest.py` 清单侧。
- **高发回归**：回复排序键（ISO 字符串直接做减法 = NaN 乱序——必须 `atMs > number > Date.parse` 三级归一）；答复后忘推 extras 分支；限流期误发探针 Issue。

### 4.10 UI 与桥接层（H5）

- **改前必读**：`skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/webui/WebUiBridge.kt`（约 2541 行：`kvGet`/`setStateBool`/`installUpdate`/`openInstallPerm`/`__stateCb`/`BridgeBoolCache`/`netCall` 分发）、`skip-ad-v8/gkd-android/src/main/assets/www/app.js`（约 7093 行，H5 全部逻辑：`CURRENT_RELEASE`、状态机、五页签、featStack 导航栈）、`skip-ad-v8/gkd-android/src/main/assets/www/index.html`（底栏四 Tab 结构）、`style.css`（液态玻璃/深色/字体缩放）。
- **关键约束**：§3.8 全部条款适用；新增 H5 模块放启动 IIFE 之前；`setStateBool` 写后 `snapshotState(force=true)` 强刷 + 无条件 `__stateCb` 推送（开关回弹三层修复不得回退）；含 SVG 图标的按钮改文案走内层 label；侧滑返回旗标 `setH5CanBack` 必须注册在 Activity 层（OnBackPressedCallback 单例）；真机形态（弹窗居中卡片、键盘让位双保险、visualViewport 守卫）——**stub 桥桌面绿 ≠ 真机绿**（v2.1.5/v2.1.45 两次实锤，验证边界见 §七）。
- **测试入口**：`scripts/check-appjs.sh`（语义闸：三件套零出现等断言）+ agent-browser mock 桥 E2E（`test-mock.html` 惯例，验证完删除）+ 真机验证（表单/弹窗/键盘类必做）。
- **高发回归**：新增 class 忘落 CSS 规则；开关缺 `.slider` 结构；弹窗样式按 #id 隔离；显示类改动未对照用户截图逐区域转录病灶清单。

## 五、开发工作流（强制九步）

任何代码改动必须按此顺序，**禁止没有调查就直接大面积修改**：

1. **读取规则**：本技能 + CLAUDE.md 相关章节 + `docs/recurring-problems.md` 对应条目（复发问题禁止重复已证伪修法）。
2. **理解现状**：读当前源码核实（本技能的路径/结论只是快照）；用真实日志/反馈归因而非臆测（"不要自以为是的以为，一定要准确的确定问题"——诊断"广告没跳过"第一步 grep 引擎日志"已停用组"，命中即查订阅原文 categories）。
3. **定位问题**：画出病灶证据链（日志/截图/复现步骤）；显示类反馈先把截图逐区域转录成病灶清单再动手。
4. **分析影响**：过 §六兼容性清单 + §九七问（草稿级）。
5. **制定最小修改方案**：最小 diff；涉及多文件联动（如通道三方对齐、开关三件套）必须一次改齐；**禁止顺手重构无关代码**。
6. **修改**：遵守 §三全部规则；新增任何"向仓库写入"的通道先算总量上界（触发频率 × 设备数 × 保留期）。
7. **测试**：按 §七对号入座执行；没执行的测试如实标 NOT_RUN/BLOCKED。
8. **检查 diff**：`git diff` 逐行过——不含 build 产物/Token/keystore/无关文件；对照 docs/CHANGELOG 与发布纪律的提交格式。
9. **汇报证据**：按 §九七问输出（修改文件 + 关键 diff + 测试命令 + 真实执行结果）。

## 六、长期兼容性与升级保障（强制章节）

**任何开发都必须同时保证：当前版本稳定运行 + 旧版本用户不被破坏 + 未来版本持续兼容、正常升级、安全发布、可靠回滚。** 不能为了新功能破坏旧版本用户的正常使用；不能只验证新安装，还要考虑覆盖升级、跨版本升级和异常恢复。

1. **当前版本功能稳定性**：改动默认"零回归"假设不成立——每轮必须过 §七测试面 + 针对性测试；默认开启的打扰面必须有用户可达的关闭入口。
2. **v7→v8 及未来版本升级路径**：v7.15.x 客户端依赖 `android-app/dist/` 频道（**每个新版 APK 必须提交进 dist 并推送 main**）；v8.0.x 依赖 kilo 仓兜底（发布时手动同步 `kilo/update/latest.json`）；v8.x 依赖重启阶梯 + 救援 tag（`v7.16.0`/`v6.0.1` 永久保留）。改更新链前先画"各代客户端分别走哪条链"的完整矩阵。
3. **历史版本配置、数据库、订阅与用户数据兼容**：Room schema 迁移纪律（见 gkd-db schema history，禁止破坏性迁移）；设置键新增只能追加（KEY_SHAPE 白名单）；订阅同步不得覆盖用户同名组/自定义 URL；`removedSeeds` 仅按历史种子 URL 精确命中移除；自定义规则入库即拷贝（快照删除不影响已建规则）。
4. **versionCode 单调递增**：永不重启、永不回收复用（含召回版码）；抬码步长连续（不跳 candidateTags 覆盖步长）。
5. **包名、签名证书与覆盖安装兼容**：v7/v8 同包名 `com.zai.adshield` 是覆盖升级生命线（改包名 = 全体用户断链）；签名证书必须恒等于官方基线（§3.4）——签名方案演进（如 lineage 轮换）属未验证事项，未经 PoC 与用户批准不得实施；禁止同名替换已发布字节。
6. **Android API Level 行为差异**：minSdk 26（`REQUEST_INSTALL_PACKAGES` 在 API 26+ 必须 manifest 声明、`canRequestPackageInstalls()` 运行时预检）；`onRenderProcessGone`（API 26+）必须处理；`canRequestFilterKeyEvents`/`flagRequestFilterKeyEvents` 静态声明；`onBackInvokedCallback=false` legacy 模式；compileSdk 37 平台行为以真机为准。
7. **OEM ROM 差异（小米/华为/荣耀/OPPO/vivo/一加/三星等）**：厂商预装应用是规则覆盖系统性盲区（VendorSplashRules 批次兜底）；省电策略杀后台服务/延迟广播（KeepAlive、静默重入复位在 `AndroidForegroundState`）；hidden API 广播投递无契约（永不当主路）；快照/权限/安装器行为必须真机矩阵验证（当前 BLOCKED，见 §10.3）。
8. **AccessibilityService 跨系统稳定性**：服务被杀重绑、无障碍开关被用户/系统关闭的检测链（`a11yEnabledInSettings` 走 BridgeBoolCache）、前台会话复位矩阵（同 Activity 静默重入 >10s 复位——任何前台语义改动先画完整触发矩阵）。
9. **更新清单、API 与客户端的向后兼容**：清单字段只能 additive-only（旧客户端忽略新字段，不得改语义）；清单生成脚本与最老在用客户端兼容（v7 的 pageJson 拼装不读 apkMirrors）；`versionCode` 判定双轨制兼容无码清单；API 兜底 versionCode 必须来自显式数据（正文行），禁止 tag 公式推导。
10. **数据迁移、失败恢复与回滚**：召回纪律三件套（Release prerelease+make_latest=false + 清单字节级恢复 `git show <tag>:update/latest.json` + README 直链切修复版）；灰度 = prerelease 清单不动；回滚前先验证"旧码 ≥ 新码不覆盖"守卫在位；更新链异常时客户端有用户出口（取消按钮/看门狗/自愈重建）。
11. **自动化测试、真机测试与版本回归**：jvmTest 分批串行全量 + E2E mock 桥 + **真机验证（表单/弹窗/键盘/安装类改动必做）** + 发布链六通道抽检；每版留 `docs/release-evidence-*.md` 可复现证据。
12. **性能、耗电、内存与后台稳定性**：功耗三红线（§3.9）任何改动不得回退；能耗估算两处同式；后台 WebView 渲染器死亡即重建；构建/测试内存配方（1150m/440m、单 worker、kill next-server 腾内存）；5s 心跳轮询刻意不门控（后台门控会误判"曾活过后冻死"触发整建）。
13. **发布质量门禁、故障发现与用户救援**：release-build.sh 四闸 + 清单九重闸 + check-version-record 硬闸 + secret-scan + §5.3 预检 + 发布后六通道抽检 + 每 3h purge 收敛 + 用户救援面（救援 tag、召回声明置顶、升级引导回复）；**每批整改/发布前必答批次七问**（§九）。

## 七、测试与验收

**按修改类型对号入座；没有实际执行的测试必须标记 NOT_RUN 或 BLOCKED（环境缺真机/SDK/令牌时如实标注，禁止谎报通过）。**

| 修改类型 | 必测项 | 命令/入口 |
|---|---|---|
| 引擎/匹配/功耗 | matching 域批跑 + 功耗红线专项 | `./gradlew :gkd-app:jvmTest --tests "li.gkd.app.matching.*"`（分批串行；2 核沙箱已知环境性 flaky 基线：`MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers`、`ApplicationIntegrationTest`——干净基线树同参复现归因后放行，禁止无限重试也禁止静默忽略） |
| 更新链/下载/镜像 | network 域批跑 + 清单一致性 | `--tests "li.gkd.app.network.*"`（119 个测试类按 6-8 批串行）+ `python3 scripts/test_update_manifest.py` |
| 版本/签名/发布 | 三方一致性 + 验签 + 四闸 | `python3 scripts/check-version-record.py --expect-version X.Y.Z`、`python3 scripts/apk_cert.py <apk>`、`scripts/release-build.sh` 四闸、§5.3 本地预检 |
| 规则匹配与动作结果 | 订阅批 + VendorSplashRules 契约 + `CustomRuleTester` | `--tests "li.gkd.app.subscription.*"`；误报/极端文字/选择器编译用例 |
| 数据迁移 | Room schema 迁移 + kv 键白名单 | gkd-db 域 jvmTest；设置键追加型检查 |
| H5/UI/桥 | `scripts/check-appjs.sh` 语义闸 + mock 桥 E2E + **真机验证** | agent-browser + test-mock.html（验证完删除）；表单/弹窗/键盘/滑动类改动真机必测（stub 绿 ≠ 真机绿，两次召回实证） |
| Android 版本兼容 | 真机矩阵（多 API Level/OEM） | 当前 BLOCKED（无真机面板），见 §10.3 |
| Release 构建 | 四闸 + 六通道抽检 | release-build.sh + 发布后逐通道 SHA/签名/大小核验 |

**测试纪律**：全量 jvmTest 一律分批串行（单进程全量与 dev server 争内存必被杀）；构建/测试期 `pkill -STOP next-server` 的正确语义是 **kill 后重建**（SIGSTOP 不回收 RSS）；`scripts/*.mjs` 改动 Node/Bun 双运行时各跑一遍；dist 轮换必须同步测试夹具（先提交 dist 再改 expect 表再复跑）。

## 八、安全边界

**本技能没有权力批准任何高风险操作。以下事项必须先做风险分析并等待用户明确批准，不得先斩后奏：**

1. **签名密钥**：keystore 的使用/迁移/轮换/重签、签名方案演进（v3 lineage 轮换等——全部未经 PoC 验证，BLOCKED）。
2. **Token / 凭据**：任何令牌的创建/轮换/吊销/权限调整；把任何长期可提取的 PAT 或其他秘密嵌入 APK（**长期红线：APK 内嵌共享 PAT 不得作为最终架构**——现行内嵌提交令牌属已批准整改计划中的过渡态：短期止血 = fine-grained PAT 单仓 Issues RW + Contents RW 且 ≤90 天到期；长期终态 = 反馈浏览器化 + 零客户端凭据，方案甲/乙由用户裁决；GitHub App Installation Token 客户端路线已裁定不可行）。
3. **GitHub 权限 / Rulesets**：分支保护、bypass 名单、工作流权限调整（Rulesets 识别的是身份不是令牌：PAT = 创建者用户身份、GITHUB_TOKEN = github-actions[bot]、App 令牌 = 安装身份——不得假设 Rulesets 可按某枚 PAT 单独识别）。
4. **Release / CDN / 分发面**：发版、召回、镜像增删、通道调序（须随新版 tag）、同名替换（禁止）、cdn 孤儿分支/Gitee 镜像操作。
5. **用户数据迁移**：任何不可逆的用户数据/配置/订阅变换。
6. **不可逆操作**：force push（禁止）、tag 删除/移动（删远端 tag → Release 变 draft 的副作用）、版本号重启/回退。

**敏感信息纪律**：发现敏感信息（口令/令牌/私钥）只记录文件位置、风险类别和处理建议，**绝不把敏感值写入任何新文件/提交/回复**；推送前 `bash scripts/secret-scan.sh`；凭据文件在仓库外（`~/.config/skip-ad/gh-token`、`~/.gitee-token`，0600），`local-*` 已 gitignore；不把凭据写进远程 URL、`.git/config`、脚本参数或日志。

## 九、修改汇报标准（七问，每批修改必须全部回答）

1. **当前版本有什么影响？**（功能/性能/功耗/稳定性，逐项）
2. **旧用户是否受到影响？**（v7.15.x / v8.0.x–8.3.0 / v2.1.x 存量各自的升级链是否完好——指明各代客户端走的通道）
3. **未来版本是否兼容？**（清单 additive-only？设置/DB 键追加型？接口 @Deprecated 周期？）
4. **是否存在不可逆操作？**（如有：为什么必须 + 用户批准记录）
5. **如何测试？**（实际执行的命令清单，按 §七）
6. **如何回滚？**（代码回滚路径 + 数据回滚路径 + 已发布产物的召回路径（§六.10），三者分开说）
7. **成功判据是什么？**（可观测指标：测试全绿项数 / 六通道 SHA 一致 / 真机复现步骤通过）

**证据必须真实**：修改文件清单 + 关键 diff + 测试命令 + 真实执行输出；未执行的测试标 NOT_RUN，无法执行的标 BLOCKED 附解锁条件；凭据缺失导致未完成的动作（如 Issue 答复）如实标 BLOCKED，恢复后补做。

## 十、当前项目事实与待核实事项

### 10.1 已验证事实（快照 2026-12-17，全部经当前源码核验）

- 仓库：`main` 分支干净，远程 `origin = https://github.com/xiaobaiba999/Skip-Ad.git`；HEAD `d6124fcf`；最新 tag `v2.1.45`（tag 树自含本版清单）。
- 当前正式版：**v2.1.45 / versionCode 97700**（`skip-ad-v8/build.gradle.kts` `gkdVersionName`/`gkdVersionCode`；`update/latest.json` 同值）。
- 包名：v7 与 v8 均为 `com.zai.adshield`；v8 minSdk 26；签名 v2-only。
- 订阅：唯一远端内嵌源 667（`assets/subscriptions/667.json5` + `EmbeddedSubscriptions.kt`）；本地订阅 `#−2` 承载 `VendorSplashRules` 与自定义规则。
- 工作流三个均已激活：update-manifest（release published + dispatch）、jsdelivr-purge（每 3h）、issue-gardener（每日 UTC 02:00）。
- 测试规模：`gkd-app` jvmTest 119 个测试类；核心文件规模：`WebUiBridge.kt` ≈2541 行、`app.js` ≈7093 行、`UpdateDownloader.kt` ≈1377 行。

### 10.2 已确认的代码级风险（CONFIRMED，改动相关模块时必须知情）

1. **空哈希旁路**：`UpdateDownloader.verify()` 中 `expectedSha256` 为空/blank → 跳过哈希校验（GitHub API 渠道资产无 digest 时触发）。
2. **WebView 安装路径无签名预检**（Compose 特权路径有 `verifyApkSignature`，用户主路径没有）。
3. **v7 遗留缺陷**：app.js JS 侧 `cmpVer` 字符串比较（v2.1.x 被判"已是最新"）、`UpdateManifest.codeFromTag` 公式探不到 v2.x 真码、`UpdateHosts.java` 白名单含已死道（ghfast.top / gh.ddlc.top）。
4. **三清单分歧**：根 `update/latest.json` 新鲜（97700）；`skip-ad-v8/update/latest.json` 副本停更（97500，无消费代码，P3）。
5. **签名信任模型已知缺陷**：keystore 随 git 分发、APK 内嵌提交令牌（均可提取）——凭据泄露与签名密钥失陷的应急处置方案在 `/home/z/my-project/download/Skip-Ad 凭据泄露与签名密钥失陷应急处置方案.md`（本地审计交付物）；更新链安全整改总体方案已定稿但**未获用户批准执行**。
6. **单账号 issue 创建二级限流天花板 ~800 条/天**（设备日志通道设计上限依据）。

### 10.3 BLOCKED / 待核实清单（无法当前验证，不得声称已验证）

- **令牌与权限现状**：三代运维令牌是否存活、分支保护/Rulesets 现状、Actions Secrets 是否存在历史 PAT——均需用户 GitHub Settings/网页核实。
- **真机矩阵**：v2-only 基座对 v3 谱系升级的接受度、OEM 安装器对 lineage/轮换包行为、旧钥回滚包在 Android 13+ 真机行为、三网/家宽下载体验、Android 8.x 全量存量口径——需真机 PoC（P1/P2/P4/P8/P9 矩阵，见《签名迁移兼容性评估》§6.1）。
- **发布环境**：apksigner rotate 端到端行为（P5/T3-4）、lineage 再轮换组合行为（P4）。
- **用户裁决未决**：T4-4b 自动日志终态（方案甲半自动 vs 方案乙退役）。
- 完整 15 项 BLOCKED 清单与解锁路径：`/home/z/my-project/download/Skip-Ad 第五阶段补充复核与修订记录.md` §10。

### 10.4 时效性警告（给后续开发者）

本项目**每日迭代**。本技能中的版本号、通道排序、镜像清单、订阅源、行数、脚本行为都可能在你读到的当天就已经变化。**规则是持久的，数字是易腐的**——使用流程：先读本技能建立框架 → 再用当前源码逐项复核你将触碰的路径与结论 → 发现本技能与源码不一致时，以源码为准，并在方便时修订本技能。CLAUDE.md 是更细的案例法，两者共同维护，都不替代对当前源码的直接阅读。
