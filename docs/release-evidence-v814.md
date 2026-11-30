# v8.1.4 发布证据（Release Evidence）

> 发布时间：2026-11-30（UTC）· 发布通道：清单先于打 Tag 纪律（沿 v8.1.2/v8.1.3 流程）
> 本文件为一次性审计归档——记录发布链路每道闸的实际验证结果，如实标注（PASS / STALE / FAIL / NOT_VERIFIED）。

## 一、基线与决策

| 项 | 结果 |
|---|---|
| 发布基线 | HEAD = 4008674（= origin/main，工作树干净；含 b800320 归并治理 + 4567f20 版本迭代 + 6dda715 gitignore + 64d48d9 E2E） |
| 本轮改动 | 12h 日志专项双修复：e34816e 订阅通道大陆可达性（上一会话已推送）+ b800320 自动日志 Issue 归并更新（Issue 激增治理） |
| 日志/反馈核查纪律 | 只修真实问题：P1 订阅通道（修复）；P2 #346（分析闭环无代码缺陷，已回复）；P3 瞬态（不行动）；49 份日志零崩溃 |
| 官方签名环境 | 仓库内 `android-app/keystore/adshield.keystore`（v7 既有官方签名材料）；经 GKD_* 构建属性注入（-PGKD_STORE_FILE=../../android-app/keystore/adshield.keystore），未新建 keystore / 未改证书 / 未用 debug 签名 |
| 构建工具链 | 本沙箱重建：Android cmdline-tools + platform-34 + build-tools 34.0.0（dl.google.com 直连）；Gradle 9.8.2 腾讯镜像（沿 e34816e 备忘） |

## 二、发布顺序（纪律执行记录）

| 步骤 | 内容 | 结果 |
|---|---|---|
| 1 | release 提交 4567f20（8.1.3/88500 → 8.1.4/88600） | PASS |
| 2 | 临时 tag 下干净构建（versionName=8.1.4 无 -hash 后缀）· `:gkd-android:assembleGkdRelease` | PASS（3,703,883 字节） |
| 3 | APK 验证：aapt badging `versionCode='88600' versionName='8.1.4'` package `com.zai.adshield` · apksigner 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | PASS |
| 4 | 工件纪律：APK 副本至 `/tmp/skip-ad-v8.1.4-release.apk`（三处 SHA-256 一致：构建产物 / dist / /tmp） | PASS |
| 5 | 归并更新真实通道 E2E（发布前）：#392 创建 → updateIssue PATCH → 匿名 GET 复验（新标题/新正文生效、旧正文已替换）· #393 创建面存档 | PASS（E2E_UPLOAD=on，4/4） |
| 6 | dist 归档 + manifest + README/CHANGELOG 提交 4008674（update/latest.json = 8.1.4/88600 + 双仓同步副本 + README v8.1.4 化 + CHANGELOG v8.1.4/1.3/1.2 条目） | PASS |
| 7 | 本地验证：清单 apkSha256 == 442723004a… == 本地 APK 实测（三处一致）；双仓清单字节一致 | PASS |
| 8 | push main（4e619e6..4008674）；远端 @main 清单 = 8.1.4/88600 | PASS（raw 首次抖动 2 次，第 3 次探测即中——环境 socket 抖动与 v8.1.3 轮同款；API contents 权威核验即时通过） |
| 9 | push tag v8.1.4（指向 4008674——Tag 树自含本版清单） | PASS（首次 TLS 瞬断，重试即中） |
| 10 | Tag 树内清单（API contents?ref=v8.1.4）= 8.1.4 / 88600 / 442723004a… / publishedAt=2026-11-30T04:14:07Z | PASS |
| 11 | 创建 GitHub Release #462910080（manifest.releaseName/releaseNotes 同源正文） | PASS（Published · 非草稿 · 非预发布 · published_at 2026-11-30T04:18:28Z） |
| 12 | 上传 adshield-v8.1.4.apk（3,703,883 字节） | PASS |
| 13 | Release 资产 digest = sha256:442723004a…（GitHub 侧计算，与清单一致） | PASS |
| 14 | release 事件工作流运行 #46352415353：**success** · 标题「开屏卫士 v8.1.4 · 订阅通道大陆可达性修复 + 日志归并版（Issue 激增治理）」——与 v8.1.1/1.2/1.3 同形态 | PASS |
| 15 | #46352415353 步骤路径：生成清单 success（全闸过：包名/同名同码/抬码 88600/SHA256/大小——对真实 Release 资产独立复验）→ 提交 update/latest.json skipped（陈旧守卫幂等——预提交清单已就绪零改动）→ Purge/线上核验 skipped（已部署旧版 `skipped != 'true'` 条件——c9b5a26 修复件在 docs/ci-workflows 待部署，本轮手动补位） | PASS（已知旧版行为，手动补位见下） |
| 16 | kilo 仓 manifest 同步（9737da0） | PASS |
| 17 | 手动 purge（补工作流跳过步骤）：Skip-Ad @main + kilo @main 路径 | PASS（kilo CF/FY 双 provider 刷新即生效；Skip-Ad 首刷生效 cdn 即新鲜，续刷命中路径级限流 throttlingReset≈56min——预期内） |
| 18 | 全源验证（见下）+ 历史客户端决策复验 | PASS（gcore/testingcf @main 边缘缓存 TTL 内自然回源，见下） |

## 三、清单源验证（发布后即时探测 · 时间戳与版本记录对应性核验——用户强调项）

**版本记录对应性（全部一一对应，无混版）**：manifest versionName=8.1.4 / versionCode=88600 / releaseTag=v8.1.4 / apkSha256=442723004a…（= 本版 APK 实测 = Release 资产 digest）/ apkSize=3,703,883 / publishedAt=manifestUpdatedAt=2026-11-30T04:14:07Z（本版清单提交时刻）；Release published_at=2026-11-30T04:18:28Z（本版发布时刻）；正文裸行 `versionCode: 88600` 与 APK 一致（抬码闸 B 路径）。

| 源 | 结果 | 说明 |
|---|---|---|
| API contents @main（权威） | PASS 88600 | 立即 |
| raw.githubusercontent @main | PASS 88600 | 首次 2 次环境 socket 抖动后第 3 次即中（v8.1.3 轮同款） |
| cdn.jsdelivr.net @main | PASS 88600 | purge 后即时新鲜 |
| fastly.jsdelivr.net @main | STALE 88500（TTL 内） | purge 限流窗口内未能二次刷新；多源合流下无客户端影响，TTL ≤12h 自然回源 |
| gcore.jsdelivr.net @main | STALE 88500（TTL 内） | 同上（已知 jsDelivr 边缘分支缓存行为） |
| testingcf.jsdelivr.net @main | STALE 88500（TTL 内） | 同上 |
| cdn / gcore @v8.1.4（不可变键） | PASS 88600 | @tag 通道对新版首次生效（零分支缓存） |
| kilo cdn @main | PASS 88600 | 同步后 purge CF/FY 即时生效 |
| kilo gcore @main | STALE 88500（TTL 内） | 同 Skip-Ad gcore |
| GitHub API releases/latest | PASS 8.1.4 / 88600 | 正文裸行 88600 · 资产 digest 与清单一致 |
| APK 下载通道字节核验 | PASS | gcore dist 与 Release 资产直链均 = 442723004a… / 3,703,883 B（与本地三处一致） |

**历史客户端决策逻辑（多源合流取最大 versionCode）**：raw / cdn / @tag / API 四族新鲜源全部 88600——v8.0.4 / v8.0.6 / v8.0.7 / v8.0.8（首源成功即返回）· v7.15.14（多源合流取最大）· v8.0.9（多源合流 + @tag + API 兜底）——**六代全部立即发现 8.1.4/88600**；STALE 源服务 88500 在合流比较中落败，不产生任何错误「最新版」判定。

## 四、测试状态（发布轮实测，如实标注）

| 套件 | 结果 | 说明 |
|---|---|---|
| v8 JVM 分批全量（96 个 @Test 类全覆盖） | **557/559** | 2 项预存基线失败：MatchNodeReaderTest.stoppedCapture…（并发时序，v8.1.2 基线同败）/ UpdateClientResolutionTest.downloadFirst…（镜像回退环境敏感，基线同败）；**零新增失败** |
| ApplicationIntegrationTest | 挂起 | 本 1-worker 低内存环境 240s 看门狗（e34816e 基线同款时序；发布轮更强环境实测为失败形态——v8.1.3 证据归档第三项基线）；与本版改动无关 |
| FeedbackConsolidationTest（新增） | **9/9** | 状态序列化往返 / 旧文件兼容 / 归并决策表 / GET 解析纯函数 / 设备号稳定与格式 / 标题解析兼容 |
| FeedbackUploadE2eTest（E2E_UPLOAD=on） | **4/4** | 脱敏 2 + 真实创建 #393 + 归并更新 #392（PATCH → GET 复验） |
| 订阅包 | **65/65** | 含 e34816e 通道迁移 5 项 |
| scripts/test_update_manifest.py | **42/42** | 含 c9b5a26 幂等 purge 回归 4 项 |
| Secret Scan | **PASS** | 发布前后各一次 |
| 签名验证 | PASS | apksigner · 证书 05ada6e3… 与历史全部正式版一致 |
| 真机测试 | NOT_RUN | 构建环境无真机 |

## 五、产品交付

- APK：adshield-v8.1.4.apk · 3,703,883 字节 · versionCode 88600 · versionName 8.1.4
- SHA-256：442723004a196a1e6fb316a69c8a6ec55f4f320e171bde97825bf4243a8af92b
- 签名证书 SHA-256：05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79
- 清单六镜像：gcore / cdn / fastly / testingcf dist 归档 + ghfast.top / gh-proxy.com Release 代理
- README 已 v8.1.4 化（下载区 / 验证状态实测数字 / 日志归并行为说明 / 设备短号关联 / E2E 存档 #392·#393）；CHANGELOG 补 v8.1.4 完整条目 + v8.1.2/v8.1.3 回填
- Actions 记录：release 事件运行 #46352415353 success · 版本名标题——与 v8.1.1/1.2/1.3 同形态（用户诉求持续保持）

## 六、待办移交（不阻塞本版）

- gcore/testingcf @main 与 kilo gcore @main 边缘缓存：TTL（s-maxage=43200）内自然回源，无需干预；后续可复查
- purge 路径级限流窗口（throttlingReset ≈ 56min）过后可对 fastly 再刷一次（可选）
- c9b5a26 工作流修复件（幂等路径 purge + 线上核验）仍在 docs/ci-workflows 待部署——需 workflow scope 令牌；部署后本节手动补位步骤由工作流自动完成
