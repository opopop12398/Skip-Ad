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

## 二、发布纪律（每轮版本迭代固定流程）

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

## 三、用户偏好（跨会话稳定）

- 版本记录**简约**：一句话清单（每条 ≤ 20 字），详细证据进 docs/ 不进记录。
- 自动日志 72 小时一次（v8.1.6 定稿，勿回退到 8h/24h×3）。
- Issue 按设备归并更新（v8.1.4 上线），不新建重复 Issue。
- **禁止在 GLM 做定时任务**——周期性扫描仅在会话内手动执行。
- 只修真实问题；合规即 NOT_NEEDED（写明证据），不为 commit 而改代码。
- 不 force push；diff 禁含 build 产物/token/keystore。

## 四、环境备忘

- Android SDK：`/home/z/android-sdk`（local.properties 已配）；Gradle 9.8.2 腾讯镜像；单 worker 构建（`-Dorg.gradle.workers.max=1`，低内存环境）。
- APK 构建：`cd skip-ad-v8 && ./gradlew :gkd-android:assembleGkdRelease`（GKD_* 签名属性沿 build.sh 既有）。
- 官方签名 keystore：`android-app/keystore/adshield.keystore`（证书 SHA-256 `05ada6e3…86f79`，与历史全部正式版一致）。
- 预存测试基线详见 README「单元测试」节。
