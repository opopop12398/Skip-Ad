# v8.1.7 发布证据（Release Evidence）

> 发布时间：2026-11-30（UTC）· 发布通道：清单先于打 Tag 纪律（沿 v8.1.2-v8.1.6 流程）
> 本文件为一次性审计归档——记录发布链路每道闸的实际验证结果，如实标注（PASS / STALE / FAIL / NOT_RUN）。

## 一、基线与决策

| 项 | 结果 |
|---|---|
| 发布基线 | fix a1640ca → release f2d9daf → dist（本轮第三提交）三轮提交纪律 |
| 本轮改动 | 下载通道择优三件套补全：测速缓存接线（routeCache 漏传修复）· 慢速换道（30s/64KB/s）· 完成线路回写；下载失败分类补全 |
| 触发 | 用户指令「优化用户下载更新版本时测试通道速度，自动切换最优的通道，这次永久记住下次不要忘记了」 |
| 为什么用户觉得「忘了」 | v8.1.3 已实现测速选道但：①发布记录零提及（用户不知已上线）②生产调用漏传 routeCache（缓存从未生效）③换线后缓存不回写、慢而未停滞线路无治理——体验等于没优化。本轮全部补全 + CLAUDE.md 仓库永久记忆固化 |
| NOT_NEEDED（只修真实问题） | 订阅通道/自动日志(72h)/Issue 归并：v8.1.4-v8.1.6 已上线验证，本轮零接触 |
| 官方签名 | 仓库内 `android-app/keystore/adshield.keystore`（凭据沿 v7 build.sh 既有）；GKD_* 构建属性注入；证书与历史全部正式版一致 |
| 构建工具链 | 沿 v8.1.4-6 轮沙箱（Android SDK + Gradle 9.8.2 腾讯镜像）；单 worker 构建（首轮守护进程 OOM，`--stop` 释放 2.6GB 后复构建成功） |

## 二、实现要点（fix a1640ca）

| 缺口 | 修复 | 文件 |
|---|---|---|
| G0 生产缓存从未生效 | `UpdateStatus` 传 `routeCache` 给 `downloadResumable`（此前缺省 null——6h 最快线路缓存零生效、invalidate() 空操作） | UpdateStatus.kt |
| G1 换线后缓存指向已死线路 | `onRouteCompleted(url, kbps)` 回报实际完成线路 + 实测吞吐，`downloadResumable` 原位回写缓存（回写失败不影响下载） | UpdateDownloader.kt + UpdateClient.kt |
| G2 慢而未停滞无治理 | 慢速道：30s 窗口均值 < 64KB/s 且仍有候选 → 换道续传；末道豁免（全网都慢时最后一条慢而完成）；每次下载预算 2 次防折腾 | UpdateDownloader.kt |
| G3 失败分类兜底类名 | 停滞/慢速/完整性/HTTP 自有异常 → 既定中文文案 | UpdateDownloader.kt labelFor |

## 三、测试（本环境真实执行）

| 项 | 结果 |
|---|---|
| v8 JVM network 包（`:gkd-app:jvmTest --tests "li.gkd.app.network.*"`） | 65 项执行 64 过 + 1 预存基线（UpdateClient 镜像回退环境敏感 `downloadFirstAvailableAllFailThrowsAndDeletesFile`——localhost mock label 断言环境差异，v8.1.2 起文档基线，零新增） |
| 新增 6 项（UpdateDownloaderTest） | slowButNotStallingSwitchesToNextRoute（慢速换道+断点续传 999,424B 前沿）/ lastRouteSlowStillCompletes（末道豁免）/ slowSwitchBudgetExhaustedThenCompletes（预算 2 次耗尽）/ onRouteCompletedReportsActualRoute（完成线路回报）/ onRouteCompletedFailureDoesNotFailDownload（回调异常隔离）/ failureClassifierOwnExceptionLabels（分类文案）——全绿 |
| MirrorRoutePlannerTest | 15/15 全过（慢速道不破坏既有停滞闸防抖语义：Test 7 单道豁免、Test 8 停滞闸先于慢速道触发） |
| test_update_manifest.py | 52/52（v8.1.7 清单更新后复跑） |
| check-version-record.py | 发布中形态（release 提交后）→ 发布完成态（dist 提交后）：构建 8.1.7/88900 · 清单 · APK 内置资产三方同名同码 · 记录日期 2026-11-30 == publishedAt 2026-11-30T07:15:00Z |
| check-release-notes.py | 裸行 versionCode: 88900 == 构建 88900 ✓ |
| check-appjs.sh | 11 符号在场 ✓ |
| secret-scan.sh | PASS |

## 四、构建与工件（临时 tag tmp-build-v8.1.7 @ f2d9daf 干净构建）

| 步骤 | 结果 |
|---|---|
| `:gkd-android:assembleGkdRelease`（单 worker + GKD_* 签名） | PASS（3,706,119 字节；versionName=8.1.7 无 -hash 后缀） |
| aapt badging | `com.zai.adshield` · versionCode='88900' · versionName='8.1.7' ✓ |
| apksigner 证书 | V2 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（与 v7.x 全系及 v8.0.x-8.1.6 一致） |
| APK 内置资产闸 | `check-version-record.py --appjs <APK 抽出 app.js> --expect-version 8.1.7` PASS |
| 工件纪律 | APK 三处 SHA-256 一致（构建产物 / android-app/dist / /tmp）= `a71a50eb5302ef3ab84f45eec6e6151b37d6c6201e47043610e1e0dd5413144f` |

## 五、发布顺序（纪律执行记录）

| 步骤 | 内容 | 结果 |
|---|---|---|
| 1 | fix 提交 a1640ca（三件套 + 测试 + CLAUDE.md 永久记忆，不含版本号） | PASS |
| 2 | release 提交 f2d9daf（8.1.6/88800 → 8.1.7/88900；app.js CURRENT_RELEASE 简约清单 + 回落值同步） | PASS |
| 3 | 临时 tag tmp-build-v8.1.7 干净构建 + APK 验证（见上节） | PASS |
| 4 | dist + manifest + README/CHANGELOG 提交 f338adc（update/latest.json = 8.1.7/88900 简约正文 + skip-ad-v8/update 副本 + README v8.1.7 化 + 本证据文件） | PASS |
| 5 | push main（437f1c0..f338adc，3 提交；注意：shell cwd 重置致无 -C 的 push helper 在错误目录执行产生假拒绝，-C 修正后 packet trace 确认 unpack ok） | PASS |
| 6 | push tag v8.1.7（指向 f338adc——Tag 树自含本版清单） | PASS |
| 7 | 发布脚本 `create-release-v817.mjs`：闸0 本地清单/APK 一致 · Tag 树内清单 8.1.7/88900 复验 | PASS |
| 8 | 创建 GitHub Release **#463025104**（manifest.releaseName/releaseNotes 同源简约正文 · 非草稿非预发布） | PASS |
| 9 | 上传 adshield-v8.1.7.apk（3,706,119 字节） | PASS（GitHub 侧 digest sha256:a71a50eb… 与本地三处一致） |
| 10 | kilo 仓 manifest 同步（edb2077） | PASS |
| 11 | 手动 purge：Skip-Ad @main + kilo @main（CF/FY providers 生效） | PASS |
| 12 | release 事件工作流运行 **#46372398714**：completed/success · display_title=「开屏卫士 v8.1.7 · 下载通道择优」——与 v8.1.1-v8.1.6 同形态 | PASS |
| 13 | 全源验证 + 历史客户端决策复验（见下） | PASS（可更新性 100%；边缘 TTL 窗口已知形态） |

## 六、全源验证与可更新性（发布后探测）

| 源 | 结果 |
|---|---|
| github-api /releases/latest | **8.1.7 / 88900** ✓（正式发布源即时生效） |
| @tag v8.1.7 树内清单（API contents?ref=v8.1.7） | 8.1.7 / 88900 / a71a50eb… ✓（不可变键零缓存，v8.0.9+ 客户端 @tag 探测链直达） |
| jsDelivr @main 四域（cdn/gcore/fastly/testingcf） | 发布后 ~10 分钟仍处回源窗口（8.1.3-8.1.6 陈旧——与 v8.1.2-v8.1.6 发布时同款边缘 TTL 形态，12h 内自然新鲜）；purge 已执行（CF/FY 生效） |
| 历史客户端决策复验 | v8.0.4/8.0.6/8.0.7/8.0.8（首源即返）全部发现更新（最陈旧源 8.1.3/88500 亦高于全部存量装机）· v7.15.14（多源合流）发现更新 · v8.0.9（多源+@tag+API）发现更新——**全部客户端可升级** |
| raw @main | 沙箱网络 socket 抖动未测通（历史同款；多源合流兜底，不影响客户端） |

## 七、用户偏好合规自查

- 版本记录简约：CURRENT_RELEASE features 4 条每条 ≤ 20 字；Release 正文「更新内容」一句话清单 ✓
- 时间戳对应：CHANGELOG 日期 / app.js date / latest.json publishedAt 均 2026-11-30，版本均 8.1.7 ✓
- 永久记忆：CLAUDE.md 落仓库根（下载通道三层择优规则 + 发布纪律 + 用户偏好 + 环境备忘）✓
- 只修真实问题：NOT_NEEDED 三项证据在案 ✓
