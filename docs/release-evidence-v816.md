# v8.1.6 发布证据（Release Evidence）

> 发布时间：2026-11-30（UTC）· 发布通道：清单先于打 Tag 纪律（沿 v8.1.2-v8.1.5 流程）
> 本文件为一次性审计归档——记录发布链路每道闸的实际验证结果，如实标注（PASS / STALE / FAIL / NOT_RUN）。

## 一、基线与决策

| 项 | 结果 |
|---|---|
| 发布基线 | fix bca2452 → release d00da44 → dist 9cd707f（三轮提交纪律） |
| 本轮改动 | 12h 日志反馈专项四修：自动日志 8h→72h · 保活体检已处理记忆 · 版本记录简约化 · 反馈附跳过历史 |
| 触发 | 用户指令（72h 频率 / 保活体检误提示 / 版本记录简约化）+ 12h 第二窗口 149 份 Issue 分析（`docs/v816-log-analysis-20261130.md`） |
| NOT_NEEDED（只修真实问题） | 订阅通道零改动（v8.1.4 gcore 迁移真机零失败验证 #425；id=86 失败 46 次全来自未升级装机）；Issue 归并零改动（v8.1.4 已上线实证） |
| 官方签名 | 仓库内 `android-app/keystore/adshield.keystore`（凭据沿 v7 build.sh 既有）；GKD_* 构建属性注入；首轮误签 debug 证书已废弃重建，正式件证书与历史全部正式版一致 |
| 构建工具链 | 沿 v8.1.4/5 轮沙箱（Android SDK + Gradle 9.8.2 腾讯镜像）；单 worker 构建 |

## 二、发布顺序（纪律执行记录）

| 步骤 | 内容 | 结果 |
|---|---|---|
| 1 | fix 提交 bca2452（四修，不含版本号——app.js 重放三处功能块，CURRENT_RELEASE 保持 8.1.5 无混入） | PASS |
| 2 | release 提交 d00da44（8.1.5/88700 → 8.1.6/88800；CURRENT_RELEASE v8.1.6 一句话清单 + 回落值同步）· 闸 `--expect-version 8.1.6` 就绪 | PASS |
| 3 | 临时 tag 下干净构建（versionName=8.1.6 无 -hash 后缀）· `:gkd-android:assembleGkdRelease` 单 worker + GKD_* 签名属性 | PASS（3,704,807 字节） |
| 4 | APK 验证：aapt badging `versionCode='88800' versionName='8.1.6'` package `com.zai.adshield` · apksigner 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（首轮 debug 签名件 f475f9f0… 已弃用重签） | PASS |
| 5 | APK 内置资产版本记录闸：`check-version-record.py --appjs <APK 抽出 app.js> --expect-version 8.1.6` | PASS |
| 6 | 工件纪律：APK 副本三处 SHA-256 一致（构建产物 / dist / /tmp = `0d373442…`） | PASS |
| 7 | dist + manifest + README/CHANGELOG 提交 9cd707f（update/latest.json = 8.1.6/88800 **简约版正文**（「更新内容」一句话短条目）+ skip-ad-v8/update 副本 + 12h 分析归档 + kilo 同步脚本 v816 化） | PASS |
| 8 | 发布前置双闸：check-release-notes.py（裸行 versionCode: 88800）+ check-version-record.py 发布完成态（记录日期 2026-11-30 == 清单 publishedAt 2026-11-30T06:12:00Z） | PASS |
| 9 | push main（8371335..9cd707f，3 提交；首轮 GnuTLS 瞬断，git-push-once.sh 重试过） | PASS |
| 10 | push tag v8.1.6（指向 9cd707f——Tag 树自含本版清单；首轮 443 连接超时 ×1，间隔重试过） | PASS |
| 11 | Tag 树内清单（API contents?ref=v8.1.6）= 8.1.6 / 88800 / v8.1.6 / `0d373442…` / publishedAt=2026-11-30T06:12:00Z | PASS |
| 12 | 创建 GitHub Release #462987405（manifest.releaseName/releaseNotes 同源简约正文 · 非草稿非预发布 · published_at 2026-11-30T06:23:30Z） | PASS |
| 13 | 上传 adshield-v8.1.6.apk（3,704,807 字节） | PASS（GitHub 侧 digest sha256:0d373442… 与本地三处一致） |
| 14 | release 事件工作流运行 #46365985813：**completed/success** · event=release · display_title=「开屏卫士 v8.1.6 · 日志降噪与体检修正」——与 v8.1.1-v8.1.5 同形态 | PASS |
| 15 | kilo 仓 manifest 同步（1038471） | PASS |
| 16 | 手动 purge：Skip-Ad @main 三路径 + kilo @main（CF/FY providers 生效；testingcf 即时新鲜） | PASS |
| 17 | 全源验证 + 时间戳/版本记录对应性核验（见下） | PASS（关键通道全新鲜；边缘 TTL 窗口已知形态） |
| 18 | 用户反馈回复 × 5（#297/#384/#397/#407/#420，comment 7270715942-7270716971） | PASS |

## 三、清单源验证（发布后探测 · 时间戳与版本记录对应性核验——用户强调项）

**版本记录对应性（全部一一对应，无混版）**：manifest versionName=8.1.6 / versionCode=88800 / releaseTag=v8.1.6 / apkSha256=`0d373442…`（= 本版 APK 实测 = Release 资产 digest）/ apkSize=3,704,807 / publishedAt=2026-11-30T06:12:00Z（本版清单提交时刻）；Release published_at=2026-11-30T06:23:30Z（本版发布时刻）；正文裸行 `versionCode: 88800` 与 APK 一致；APK 内置 app.js CURRENT_RELEASE=8.1.6/88800/2026-11-30 == 清单 publishedAt 日期（发布闸对 APK 抽出资产实测通过）。

| 源 | 结果 | 说明 |
|---|---|---|
| API contents @main（权威） | PASS 88800 | 立即 |
| @tag 不可变键 cdn/gcore @v8.1.6 | PASS 88800 | 新版本零缓存双域全过（六代客户端 @tag 探测链立即发现） |
| testingcf.jsdelivr.net @main | PASS 88800 | purge 后即时新鲜 |
| cdn / fastly @main | STALE 88700 | jsDelivr 分支解析缓存 TTL ≤12h 已知形态（v8.1.5 轮同款）；多源合流 + @tag 探测链下客户端零影响 |
| gcore @main | STALE 88500 | 同上 |
| kilo @main 四域 | STALE | 同步 commit 1038471 已推送，边缘 TTL 窗口内 |
| raw @main | NOT_RUN（沙箱 socket 抖动） | v8.1.3/1.4/1.5 轮同款环境问题；API contents @main 同内容已核验 |
| GitHub API releases/latest | PASS v8.1.6 / 88800 | 正文裸行 88800 · 资产 digest 与清单一致 |
| APK 下载通道字节核验 | PASS | cdn/gcore 版本化直链 @main/dist 均 = `0d373442…` / 3,704,807 B（与本地三处一致） |

**历史客户端决策逻辑复验**：v8.0.9+ 多源合流（testingcf 新鲜 → 立即发现 88800）✓；v8.1.x @tag 探测链（cdn/gcore @v8.1.6 全新鲜）✓；v8.0.4-8.0.8 首源 cdn（暂 88700 > 全部历史码 → 先升 v8.1.5，再经多源合流升 v8.1.6，≤12h 窗口内自然直连，无锁死）✓。

## 四、v8.1.6 正文新格式（简约版首版）

Release 正文与清单 releaseNotes 自 v8.1.6 起为**一句话清单格式**（用户指令「清楚简约写明哪些地方更新，不要一大串字显示在记录里」）：

- `## 更新内容` 小节：≤5 条短条目（每条 ≤30 字）
- App 端 `manifestRecord` 优先解析该小节短条目（旧格式清单回落节标题，兼容已发布版本）
- 详细测试证据与发布核验不入 App 记录（归本文件）
- 裸行 `versionCode: 88800` 契约保留（抬码闸 + GitHub API 兜底通道依赖）

## 五、测试与闸（全量）

| 项 | 结果 |
|---|---|
| v8 JVM 分批全量 | upload 13/13（含 72h 新断言）· network 59/1 预存 · 订阅/设置/规则/记录 150/150 · matching 等 9 包 259/1 预存 · ui/开发/测试/根级 70/70——**2 项预存基线失败零新增**（MatchNodeReader 并发时序 / UpdateClient 镜像回退环境敏感，v8.1.2 起文档基线）；ApplicationIntegrationTest 低内存挂起（基线同款） |
| androidHostTest | 101 执行 1 预存（A11yWindowReadTest，v8.0.7 起基线）零新增 |
| manifest 闸 | `test_update_manifest.py` 52/52 |
| 版本记录闸 | `check-version-record.py`（源码 + APK 抽出资产双实测 + `--expect-version 8.1.6`） |
| 正文契约 | `check-release-notes.py`（裸行 versionCode: 88800 == gkdVersionCode） |
| 资产符号闸 | `check-appjs.sh` 11 符号（源码态 + fix/release 双态均过） |
| manifestRecord 解析 | 三态单测：新格式短条目 5 条全取 / 旧格式节标题回落 / 空输入 |
| Secret Scan | PASS（发布前后） |
| 签名 | apksigner V2 · 证书 SHA-256 `05ada6e3…` 与历史全部正式版精确一致 |
| 真机测试 | NOT_RUN（构建环境无真机） |
