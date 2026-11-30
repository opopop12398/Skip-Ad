# v8.1.3 发布证据（Release Evidence）

> 发布时间：2026-11-29（UTC）· 发布通道：清单先于打 Tag 纪律（沿 v8.1.2 流程）
> 本文件为一次性审计归档——记录发布链路每道闸的实际验证结果，如实标注（PASS / STALE / FAIL / NOT_VERIFIED）。

## 一、基线与决策

| 项 | 结果 |
|---|---|
| 发布基线 | HEAD = c6741d7（= origin/main，工作树干净，v8.1.2 发布后含身份证脱敏修正） |
| 日志/反馈链路核验 | **NOT_NEEDED**（逐项代码级核验符合契约——15s 频控 / 128·24000 限制 / 401·403·429·5xx 备用入口 / 瞬时重试×1+600ms / 8h+亮屏+服务运行三门 / 成功才计时 / 签名去重不建空 Issue——不为产生 commit 而修改代码） |
| 官方签名环境 | 仓库内 `android-app/keystore/adshield.keystore`（v7 build.sh 既有官方签名材料，证书 05ada6e3… 与 v8.1.2 正式发布 APK 实测一致）；经 GKD_* 构建属性注入，未新建 keystore / 未改证书 / 未改 GkdSigning.kt / 未用 debug 签名 |

## 二、发布顺序（纪律执行记录）

| 步骤 | 内容 | 结果 |
|---|---|---|
| 1 | release 提交 8ceda6a（8.1.2/88400 → 8.1.3/88500） | PASS |
| 2 | 临时 tag 下干净构建（versionName=8.1.3 无 -hash 后缀）· `:gkd-android:assembleGkdRelease` | PASS（3,697,363 字节） |
| 3 | APK 验证：apksigner V2 通过 · 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` · aapt badging `versionCode='88500' versionName='8.1.3'` package `com.zai.adshield` | PASS |
| 4 | 工件纪律：APK 副本至 `/tmp/skip-ad-v8.1.3-release.apk`（SHA-256 与构建产物一致） | PASS |
| 5 | dist 归档 + manifest + README 提交 e8300b6（update/latest.json = 8.1.3/88500 + 双仓同步副本 + README v8.1.3 化） | PASS |
| 6 | 本地验证：清单 apkSha256 == 4ff818ec… == 本地 APK 实测 SHA-256（/tmp、dist、构建产物三处一致） | PASS |
| 7 | push main（c6741d7..e8300b6）；远端 raw @main 清单 = 8.1.3/88500 | PASS（首次探测即中） |
| 8 | push tag v8.1.3（指向 e8300b6——Tag 树自含本版清单） | PASS（tag 对象 60dc0d8） |
| 9 | Tag 树内清单（API contents?ref=v8.1.3）= 8.1.3 / 88500 / 4ff818ec… | PASS |
| 10 | 创建 GitHub Release #462357118（manifest.releaseName/releaseNotes） | PASS（Published · 非草稿 · 非预发布） |
| 11 | 上传 adshield-v8.1.3.apk（3,697,363 字节） | PASS |
| 12 | Release 资产 digest = sha256:4ff818ec…（GitHub 侧计算，与清单一致） | PASS |
| 13 | kilo 仓 manifest 同步（84f3340；正文修正后重同步 138072e） | PASS |
| 14 | 发现并修复：Release 正文版本行初版误带列表符，GitHub API 匿名兜底通道（按 `^versionCode: N$` 裸行解析）不可提取——修正为 v8.1.2 同款裸行格式（Release 正文 PATCH + manifest 修正提交 0360872 + kilo 重同步），复验 API 通道 = 8.1.3/88500 | PASS（发现即修，全链复验） |
| 15 | 全源验证（见下）+ 历史客户端决策复验 | PASS |

## 三、清单源验证（发布后即时探测）

| 源 | 结果 | 说明 |
|---|---|---|
| raw.githubusercontent @main | PASS 88500 | 首次探测即中（另有两次环境瞬时 socket 抖动，重试即中） |
| cdn.jsdelivr.net @main | PASS 88500 | |
| fastly.jsdelivr.net @main | PASS 88500 | |
| gcore.jsdelivr.net @main | STALE 88400 | jsDelivr 边缘分支缓存（已知行为，≤12h 自然过期；@tag / cdn / fastly / kilo / API 全部新鲜 + 多源合流兜底） |
| testingcf.jsdelivr.net @main | STALE 88400 | 同上 |
| cdn / gcore @v8.1.3（不可变键） | PASS 88500 | @tag 通道对新版首次生效（零分支缓存） |
| kilo cdn / gcore @main | PASS 88500 | Legacy 通道已指向最新正式版 |
| GitHub API releases/latest | PASS 8.1.3 / 88500 | 正文裸行修正后；资产 digest 与清单一致 |

**历史客户端决策逻辑复验（最新版必须被各代客户端发现）**：v8.0.4 / v8.0.6 / v8.0.7 / v8.0.8（首源成功即返回）· v7.15.14（多源合流取最大）· v8.0.9（多源合流 + @tag + API 兜底）——**六代全部发现 8.1.3/88500**。

## 四、测试状态（发布轮实测，如实标注）

| 套件 | 结果 | 说明 |
|---|---|---|
| v7 Host 全量 | **4594/4594** | 核心 4540 + 服务级 54，零失败 |
| v8 JVM（分批全量 95 类） | **524/527** | 3 项预存基线失败：MatchNodeReaderTest.stoppedCapture…（并发时序，v8.1.2 Preflight 同款）/ UpdateClientResolutionTest.downloadFirst…（环境敏感，同款）/ ApplicationIntegrationTest.applicationImports…（快照分享并发断言——README v8.0.8 版即记载「v8.0.6 基线复现」+ v8.1.1 CHANGELOG「基线同点失败」+ 基线崩溃存档 `.local/.../gkd-crash-20261129104014.json`（versionName 8.1.2-c6741d7，早于本轮任何修改）；**零新增失败** |
| v8 androidHostTest | **100/101** | 1 项预存（A11yWindowReadTest，v8.0.7 起基线同败）；零新增 |
| ID 脱敏 Java | **9/9** | 真实代码编译执行（ECJ + android.jar） |
| ID 脱敏 Kotlin | **3/3** | FeedbackUploadE2eTest（含 18 位正反例） |
| ID 脱敏 JS | **9/9** | 真实 app.js maskText 提取执行 |
| Secret Scan | **PASS** | 硬门脚本（发布前后各一次） |
| 真机测试 | **NOT_RUN** | 构建环境无真机 |
| 中国大陆真实网络下载 | **NOT_RUN** | 构建环境在境外；下载链由既有引擎测试覆盖 |

> 注：v8.1.2 Preflight 手工汇总口径为 549 项（2 预存失败）；本轮以 XML 结果文件逐类统计为 527 项（3 预存失败，含上表快照分享时序项）——两者差异为统计口径与该时序项的随机性，预存失败集合零扩大、新增失败为零。

## 五、产品交付

- APK：adshield-v8.1.3.apk · 3,697,363 字节 · versionCode 88500 · versionName 8.1.3
- SHA-256：4ff818ec21aa94112dcc51254f121a3df7bb58b1b011053027647ec1541e9853
- 签名证书 SHA-256：05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79（与历史全部正式版一致）
- 清单六镜像：gcore / cdn / fastly / testingcf dist 归档 + ghfast.top / gh-proxy.com Release 代理
- README 已 v8.1.3 化（GitHub-only 架构说明 + 日志与反馈行为说明六条 + 用户意见反馈能力行 + 实测验证状态表）

## 六、发布后记录补正（2026-11-30 03:05Z · G4 归档）

用户反馈 Actions 历史中 v8.1.3 的 Release 事件运行为红叉（正文列表符事故，run #36）且补救运行为无版本标识的 dispatch——经 draft → publish 重发布补正：

- published_at：`2026-11-29T13:07:33Z` → **`2026-11-30T03:05:19Z`**（release id 462357118 / 资产 / 正文均不变；manifest publishedAt 为信息性字段，无闸比对）
- 新运行 #38（46344833741）：**success** · event=release · 标题「开屏卫士 v8.1.3 · 脱敏对齐与发布核验版（…）」——与 v8.1.2/v8.1.1 同形态
- 全过程四道前置闸（G1 形态/G2 裸行契约/G3 清单就绪/G4 本归档）见 `scripts/republish-release-v813.mjs` 与 `docs/v813-log-analysis-20261130.md` §3
