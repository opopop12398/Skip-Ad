# CLAUDE.md — 仓库永久工作记忆

> 本文件是仓库级持久规则，任何 AI 会话/代理在本仓库工作前**必须先读本文件**。
> 用户明令「永久记住」的规则都固化在此，防止跨会话遗忘。

## 一、下载更新通道规则（用户两次明令，永久生效——2026-11-30 定稿）

用户指令原话（2026-11-30）：「优化用户下载更新版本时测试通道速度，自动切换最优的通道，这次永久记住下次不要忘记了。」

**规则：用户在 App 内下载新版本 APK 时，必须始终满足以下三层通道择优，任何未来改动不得回退：**

1. **下载前测速选道**（v8.1.3 起 `MirrorRoutePlanner`）：
   - 候选 = `apkUrl + apkMirrors` 保序去重，永不丢弃原始 URL；
   - 6h 内有「最近成功线路」缓存 → 缓存线路置顶零等待（缓存必须真正接线——
     v8.1.7 修复过调用方漏传 `routeCache` 导致缓存从未生效的事故，勿再犯）；
   - 无缓存 → 并行轻量探测（每源至多 64KB / 4.5s 预算），吞吐为主 + 首字节为辅评分；
   - 全部探测失败 → 回退 Manifest 原始顺序（测速模块异常绝不导致无法更新）。
2. **下载中停滞换道**（v8.1.1 起 `UpdateDownloader` 停滞闸）：
   15s 窗口 < 64KB → 中止换下一道，断点（.part + ETag meta）保留续传。
3. **下载中慢速换道**（v8.1.7 起，用户主诉求场景）：
   30s 窗口均值 < 64KB/s（慢而未停滞）且仍有候选 → 主动换道续传；
   末道豁免（全网都慢时最后一条线路慢而完成）+ 每次下载至多 2 次慢速换道（预算防折腾）；
   换道后实际完成线路 + 实测吞吐经 `onRouteCompleted` 回写缓存（记住真正跑通的线路）。

**涉及文件**（改动前必读）：
- `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/MirrorRoutePlanner.kt`（测速选道 + 缓存）
- `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/UpdateDownloader.kt`（停滞闸/慢速道/续传/完整性闸）
- `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/UpdateClient.kt`（downloadResumable 编排 + 缓存回写）
- `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/ui/update/UpdateStatus.kt`（UI 调用点，必须传 routeCache）
- 测试：`UpdateDownloaderTest.kt` / `MirrorRoutePlannerTest.kt`（jvmTest）

**历史教训（为什么用户说「又忘了」）**：v8.1.3 功能已写好，但
①发布记录/README/CHANGELOG 只字未提（用户不知道已上线）；
②生产调用漏传 routeCache（缓存从未生效）；
③换线后缓存不回写、慢而未停滞线路无治理（体验上等于没优化）。
**结论：功能上线必须三件套——代码接线正确 + 测试覆盖 + 发布记录明写，缺一即等于没做。**

## 二、规则订阅择优规则（用户明令 2026-11-30：「寻找最优的规则订阅……卫士最多只保留两个订阅规则」）

**上限硬约束：卫士内置订阅源最多 2 个，不得擅自增加。**

选型三标准（用户原话）：规则健全 · 范围设计广 · 会更新迭代；并结合 12h 日志实证（动作产出 vs 评估负载）。

当前定案（v8.1.8）：**667 Lin-arm**（1265 App/每日迭代，主力）+ **86 aoguai**（快速查询兑底）；**233 ganlinte 已移除**（npm 2026-09-24 停更、实证评估负载最高产出最低）。

淘汰种子移除机制：`EmbeddedSubscriptions.removedSeeds` + `shouldRemoveLegacySeed`（仅 updateUrl 精确命中历史种子 URL 才自动移除；用户自定义 URL 永不动）。

已排除候选（勿重提）：AIsouler（订阅自名「已停止维护」）、gkd 官方（gkd-kit/subscription 仓库 2024-05 已归档）、小星高更新个人仓（不可信源）。

换源/增减必须：改 `EmbeddedSubscriptions.kt` + 资产 `gkd-android/src/main/assets/subscriptions/` + 测试 + `doc_terms_body` 文案订阅数量同步。

## 三、日志真实性原则（用户明令 2026-11-30：「触发了规则但是没有跳过广告，但是日志记录跳过了」）

**触发 ≠ 跳过成功。任何计数/文案/报告不得把「动作执行成功」写成「已跳过」。**

1. 上传报告第 2 节每条触发行附结果徽标（eventId 关联 splash_dismissed / action_no_effect / result_unknown；旧数据如实标「结果未记录」）。
2. 触发记录对话框（ActionLogPage）展示跳过结果行（queryByActionLogId → eventId → queryOutcomeByEventId）。
3. 首页 hero 计数口径 = 累计触发（动作执行），非确认跳过；报告「应用触发榜」同样标注口径。
4. 全局规则永不在开屏卫士自身界面生效（`GlobalRule.matchActivity` 对 `META.appId` 恒 false——12h 日志实锤社区全局组在自家 UI 点击自身按钮）。改动前必读：
   - `record/EngineSkipOutcomeTracker.kt`（结果状态机）
   - `record/EngineActionEffectTracker.kt`（action_no_effect 链）
   - `upload/FeedbackReport.kt`（报告构建）
   - `gkd-db/.../EngineEventLog.kt`（结果查询 DAO）

## 四、Issue 涌入规整（issue-gardener，v8.1.8）

- 脚本 `scripts/issue-gardener.mjs`：按设备签名分组归并 [引擎日志] open issue（保留最新，其余关闭+归并评论+升级引导）；幂等可重跑。
- **工作流待激活**：模板在 `docs/ci-workflows/issue-gardener.yml`——当前 PAT 无 workflow scope，GitHub 对 .github/workflows/* 的一切写入通道（git push / trees API / contents API）均以 404 拒绝（2026-11-30 逐一实测）。激活路径二选一：①令牌补 workflow scope 后推入 ②网页端按模板手动添加。**激活前每轮会话必须手动跑一次 gardener**（`node scripts/issue-gardener.mjs --apply`，首轮 388→259）。
- 新版客户端（v8.1.6+）已 72h+同设备 PATCH 归并；涌入主因是存量旧版（≤v8.1.3 每 8h 新建），gardener 兜底至旧设备全部升级。
- 意见反馈/手动上传/E2E-TEST 永不自动关闭。

## 五、发布纪律（每轮版本迭代固定流程）

1. **三轮提交**：`fix(...)`（功能修复，不含版本号）→ `release(v8): X.Y.Z`（bump 版本 + app.js CURRENT_RELEASE）→ `dist + manifest + README/CHANGELOG`。
2. **版本号**：`skip-ad-v8/build.gradle.kts` 的 `gkdVersionName`/`gkdVersionCode`（8.1.6=88800 → 8.1.7=88900，百位递增抬码）；**同步** `skip-ad-v8/gkd-android/src/main/assets/www/app.js` 的 `CURRENT_RELEASE` 对象 + `appVer()/appCode()` 回落值（v8.1.5 起三方一致性硬闸 `scripts/check-version-record.py`）。
3. **更新清单**：`update/latest.json`（+ `skip-ad-v8/update/` 副本）——versionName/versionCode/apkUrl/apkMirrors/apkSha256/apkSize/publishedAt 与 Release 严格同源；正文用简约一句话清单（用户指令：不长篇大论）。
4. **测试基准**（推送前全过，只修真实问题）：
   - v8 JVM 分批：`:gkd-app:jvmTest --tests "li.gkd.app.network.*"` 等（2 项预存基线失败允许：MatchNodeReader 并发时序 / UpdateClient 镜像回退环境敏感，零新增才可发布）；
   - `python3 scripts/test_update_manifest.py`（清单一致性 52 项）；
   - `bash scripts/secret-scan.sh`（密钥零泄漏）；
   - `python3 scripts/check-version-record.py --expect-version X.Y.Z`（三方版本一致性）。
5. **推送**：main → tag `vX.Y.Z`（tag 树自含本版清单）→ GitHub Release（正文与 latest.json releaseNotes 同源）→ 上传 APK → CDN 全源新鲜验证（jsDelivr 多域 + ghfast + gh-proxy，发现陈旧即手动 purge）。
6. **同步**：README 更新说明段 + `docs/CHANGELOG.md` 新版本节 + `docs/release-evidence-v8XY.md` 发布证据归档。
7. **时间戳核验**（用户强调）：Release publishedAt / latest.json publishedAt / CHANGELOG 日期 / app.js CURRENT_RELEASE.date 四处必须对应同一版本同一天，防混版。

## 六、用户偏好（跨会话稳定）

- 版本记录**简约**：一句话清单（每条 ≤ 20 字），详细证据进 docs/ 不进记录。
- 自动日志 72 小时一次（v8.1.6 定稿，勿回退到 8h/24h×3）。
- Issue 按设备归并更新（v8.1.4 上线），不新建重复 Issue。
- **禁止在 GLM 做定时任务**——周期性扫描仅在会话内手动执行。
- 只修真实问题；合规即 NOT_NEEDED（写明证据），不为 commit 而改代码。
- 不 force push；diff 禁含 build 产物/token/keystore。

## 七、环境备忘

- Android SDK：`/home/z/android-sdk`（local.properties 已配）；Gradle 9.8.2 腾讯镜像；单 worker 构建（`-Dorg.gradle.workers.max=1`，低内存环境）。
- APK 构建：`cd skip-ad-v8 && ./gradlew :gkd-android:assembleGkdRelease`（GKD_* 签名属性沿 build.sh 既有）。
- 官方签名 keystore：`android-app/keystore/adshield.keystore`（证书 SHA-256 `05ada6e3…86f79`，与历史全部正式版一致）。
- 预存测试基线详见 README「单元测试」节。
