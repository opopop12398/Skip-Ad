# v8.1.5 发布证据（Release Evidence）

> 发布时间：2026-11-30（UTC）· 发布通道：清单先于打 Tag 纪律（沿 v8.1.2/v8.1.3/v8.1.4 流程）
> 本文件为一次性审计归档——记录发布链路每道闸的实际验证结果，如实标注（PASS / STALE / FAIL / NOT_RUN）。

## 一、基线与决策

| 项 | 结果 |
|---|---|
| 发布基线 | HEAD = 9b6e070（= origin/main，工作树干净） |
| 本轮改动 | 版本页记录混版根治（0677d0a）：CURRENT_RELEASE 数据同源 + manifestRecord 自愈 + renderChangelog 收口 + publishedAt 透传链 + check-version-record.py 发布闸 + 10 项回归测试 |
| 触发 | 用户实锤截图：版本号 v8.1.4 · 版本记录日期 2026-11-28 · 文案「专项修复版（开屏提示职责收敛…）」= v8.1.2 记录——v8.1.3/v8.1.4 连续两版混版 |
| 官方签名 | 仓库内 `android-app/keystore/adshield.keystore`（v7 既有官方签名材料）；GKD_* 构建属性注入；未新建 keystore / 未改证书 / 未用 debug 签名 |
| 构建工具链 | 沿 v8.1.4 轮沙箱环境（Android SDK + Gradle 9.8.2 腾讯镜像）；首轮 OOM 后清场单 worker 构建成功（4m57s） |

## 二、发布顺序（纪律执行记录）

| 步骤 | 内容 | 结果 |
|---|---|---|
| 1 | fix 提交 0677d0a（记录同源三层修复 + 发布闸 + 测试） | PASS |
| 2 | release 提交 2e07560（8.1.4/88600 → 8.1.5/88700；CURRENT_RELEASE v8.1.5 化 + 回落值同步）· 闸 `--expect-version 8.1.5` 就绪 | PASS |
| 3 | 临时 tag 下干净构建（versionName=8.1.5 无 -hash 后缀）· `:gkd-android:assembleGkdRelease` 单 worker | PASS（3,705,063 字节） |
| 4 | APK 验证：aapt badging `versionCode='88700' versionName='8.1.5'` package `com.zai.adshield` · apksigner 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | PASS |
| 5 | **APK 内置资产版本记录闸**：`check-version-record.py --appjs <APK 抽出 app.js> --expect-version 8.1.5` | PASS（内置 CURRENT_RELEASE=8.1.5/88700/2026-11-30 与构建同名同码） |
| 6 | 工件纪律：APK 副本至 `/tmp/skip-ad-v8.1.5-release.apk`（三处 SHA-256 一致：构建产物 / dist / /tmp = `f88d0198…`） | PASS |
| 7 | dist 归档 + manifest + README/CHANGELOG 提交 9b6e070（update/latest.json = 8.1.5/88700 + 双仓同步副本 + README v8.1.5 化 + CHANGELOG v8.1.5 条目） | PASS |
| 8 | 发布前置双闸：check-release-notes.py（裸行 versionCode: 88700 == gkdVersionCode）+ check-version-record.py 发布完成态（记录日期 2026-11-30 == 清单 publishedAt 2026-11-30T05:22:00Z） | PASS |
| 9 | push main（0677d0a..9b6e070，3 提交；首轮 TLS 瞬断 ×2 + HTTP2 framing ×1，HTTP/1.1 + 大 postBuffer 后过） | PASS |
| 10 | push tag v8.1.5（指向 9b6e070——Tag 树自含本版清单） | PASS |
| 11 | Tag 树内清单（API contents?ref=v8.1.5）= 8.1.5 / 88700 / v8.1.5 / `f88d0198…` / publishedAt=2026-11-30T05:22:00Z / 正文裸行 88700 | PASS |
| 12 | 创建 GitHub Release #462950850（manifest.releaseName/releaseNotes 同源正文） | PASS（Published · 非草稿 · 非预发布 · published_at 2026-11-30T05:27:38Z） |
| 13 | 上传 adshield-v8.1.5.apk（3,705,063 字节） | PASS |
| 14 | Release 资产 digest = sha256:f88d0198…（GitHub 侧计算，与清单/本地三处一致） | PASS |
| 15 | release 事件工作流运行 #46359726784：**success** · 标题「开屏卫士 v8.1.5 · 版本记录修复版（版本页记录与实际版本强制同源 · 检查更新自愈）」——与 v8.1.1/1.2/1.3/1.4 同形态 | PASS |
| 16 | #46359726784 步骤路径：生成清单 success（全闸过：包名/同名同码/抬码 88700/SHA256/大小——对真实 Release 资产独立复验）→ 提交 update/latest.json skipped（陈旧守卫幂等——预提交清单已就绪零改动）→ Purge/线上核验 skipped（已部署旧版条件——c9b5a26 修复件在 docs/ci-workflows 待部署，本轮手动补位） | PASS（已知旧版行为，手动补位见下） |
| 17 | kilo 仓 manifest 同步（d381471） | PASS |
| 18 | 手动 purge（补工作流跳过步骤）：Skip-Ad @main + kilo @main 路径 | PASS（双仓 CF/FY provider 刷新即生效：cdn/fastly/kilo-cdn/kilo-fastly/kilo-testingcf 即时新鲜；gcore×2/testingcf 边缘 TTL 内） |
| 19 | 全源验证 + 时间戳/版本记录对应性核验（见下） | PASS（新鲜 5+ 域全对应；陈旧窗口域返回完整旧版清单，零混版） |

## 三、清单源验证（发布后探测 · 时间戳与版本记录对应性核验——用户强调项）

**版本记录对应性（全部一一对应，无混版）**：新鲜域 manifest versionName=8.1.5 / versionCode=88700 / releaseTag=v8.1.5 / apkSha256=`f88d0198…`（= 本版 APK 实测 = Release 资产 digest）/ apkSize=3,705,063 / publishedAt=2026-11-30T05:22:00Z（本版清单提交时刻）；Release published_at=2026-11-30T05:27:38Z（本版发布时刻）；正文裸行 `versionCode: 88700` 与 APK 一致（抬码闸 B 路径）；APK 内置 app.js CURRENT_RELEASE=8.1.5/88700/2026-11-30 == 清单 publishedAt 日期（发布闸对 APK 抽出资产实测通过）。

| 源 | 结果 | 说明 |
|---|---|---|
| API contents @main（权威） | PASS 88700 | 立即 |
| raw.githubusercontent @main | PASS 88700 | 首轮环境 socket 抖动 ×2，重试即中（v8.1.3/1.4 轮同款） |
| cdn.jsdelivr.net @main | PASS 88700 | purge 后即时新鲜 |
| fastly.jsdelivr.net @main | STALE 88500 | purge 验证时新鲜、终验时回 88500——jsDelivr anycast 多 PoP 边缘差异（TTL 窗口内正常形态）；多源合流下无客户端影响，≤12h 自然回源 |
| gcore.jsdelivr.net @main | STALE 88500 | 同上（v8.1.4 轮 purge 限流未刷新域，TTL 滚动中） |
| testingcf.jsdelivr.net @main | STALE 88500 | 同上 |
| kilo cdn @main | PASS 88700 | 同步后 purge CF/FY 即时生效 |
| cdn / gcore @v8.1.5（不可变键） | PASS 88700 | @tag 通道对新版首次生效（零分支缓存，双域全过） |
| GitHub API releases/latest | PASS 8.1.5 / 88700 | 正文裸行 88700 · 资产 digest 与清单一致（沙箱匿名 403 为 IP 限流，带令牌核验通过） |
| APK 下载通道字节核验 | PASS | gcore dist 与 Release 资产直链均 = `f88d0198…` / 3,705,063 B（与本地三处一致） |

**陈旧窗口域零混版确认**：gcore/fastly/testingcf @main 返回的是完整 v8.1.3 清单（versionName 8.1.3 + versionCode 88500 + releaseTag v8.1.3 + publishedAt 2026-11-29T13:03:46Z + v8.1.3 正文）——版本、时间戳、正文整版一致，**不存在「新版本号配旧记录」或「旧版本号配新记录」的混合体**。本次修复的混版是 App 端版本页「版本号一处源 + 记录另一处源」的分叉渲染（v8.1.5 根治：记录同源 + 自愈 + 发布闸）。

**历史客户端决策逻辑复验**：
- v8.0.4 / v8.0.6 / v8.0.7 / v8.0.8（首源成功即返回，cdn 首位且新鲜）——四代立即发现 8.1.5/88700 ✓
- v8.0.9+ / v8.1.x（多源合流取最大 + @tag + API 兜底）——立即发现 8.1.5/88700（cdn 新鲜即胜出；@tag 双域 88700 兜底）✓
- v7.15.14（jsDelivr 梯度首域 sticky：gcore→cdn→…，gcore 陈旧窗口内返回 88500）——发现更新（88500 > 86400）但为两跳：先 8.1.3、装后（v8 架构）再发现 8.1.5；gcore TTL 回源（≤12h）后单跳 88700。旧客户端 sticky 行为为 v7.15.3 以来既有形态（`UpdateManifest.fetchJsdelivrMain` 首个有效清单即返回），非本版回归，v8 架构已根治（多源合流取最大）。

## 四、测试状态（发布轮实测，如实标注）

| 套件 | 结果 | 说明 |
|---|---|---|
| v8 JVM 分批全量（96 个 @Test 类全覆盖） | network 59/1 预存 · upload/subscription/settings/development/testing/ui 批全绿 · matching 等 12 包 339/1 预存 · 根级模拟器全绿 | 2 项预存基线失败（MatchNodeReader 并发时序 / UpdateClient 镜像回退环境敏感，v8.1.2 起文档基线）；**零新增**；新增 publishedAt 透传断言 2 处（清单渠道 resolveLatest + API 渠道 parseGithubRelease） |
| ApplicationIntegrationTest | 挂起 | 本 1-worker 低内存环境（280s 看门狗，v8.1.4 轮 240s 基线同款时序）；与本版改动无关 |
| androidHostTest | 100/101 | 1 项预存：A11yWindowReadTest（v8.0.7 起基线同败）；零新增 |
| scripts/test_update_manifest.py | **52/52** | 含新增 TestVersionRecordGate 10 项（事故复现拒 / 时间戳不对应拒 / 回落分叉拒 / 清单领先拒 / 发布完成态对应通过 / 发布中警告 / 未来日期拒 / 目标版本双态） |
| 版本记录闸（check-version-record.py） | PASS | 仓库三方 + **APK 内置资产**（--appjs 指向 APK 抽出件）双形态通过；发布完成态记录日期 == 清单 publishedAt 日期 |
| app.js 资产符号闸（check-appjs.sh） | PASS | 语法解析 + stub 顶层执行 + 11 关键符号在场（CURRENT_RELEASE/manifestRecord/renderChangelog 等） |
| manifestRecord 自愈功能验证 | PASS | 真实 v8.1.4 清单驱动四组断言：日期==publishedAt 日期 / 标题提取（首个 # 行剥离前缀）/ 元数据节排除（含「五、发布核验」序号形态）/ 空清单回退内置记录 |
| Secret Scan | PASS | 发布前后各一次 |
| 签名验证 | PASS | apksigner · 证书 05ada6e3… 与历史全部正式版一致 |
| 真机测试 | NOT_RUN | 构建环境无真机 |

## 五、产品交付

- APK：adshield-v8.1.5.apk · 3,705,063 字节 · versionCode 88700 · versionName 8.1.5
- SHA-256：f88d0198f608a6bcf67b3e67f3547d1d5e1c57967297eb672c9e817bfc939037
- 签名证书 SHA-256：05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79
- 清单六镜像：gcore / cdn / fastly / testingcf dist 归档 + ghfast.top / gh-proxy.com Release 代理
- README 已 v8.1.5 化（徽章 / 验证状态实测数字 / 下载区链接与哈希 / 升级说明）；CHANGELOG 补 v8.1.5 完整条目
- Actions 记录：release 事件运行 #46359726784 success · 版本名标题——与 v8.1.1/1.2/1.3/1.4 同形态（用户诉求持续保持）
- kilo 兜底仓清单同步 d381471

## 六、本版修复的用户可见效果

- v8.1.5 装机版本页：版本号 v8.1.5 · 记录「版本记录修复版 · 2026-11-30 · 5 条本版真实功能」——版本号与记录同源（发布闸机械保证）
- v8.1.4 存量装机升级到 v8.1.5 后：版本页记录正确；且任何未来版本即使内置记录意外过期，检查更新确认「已是最新」时记录以本版清单自动重绘（自愈）
- v8.1.3/v8.1.4 装机（未升级）在检查更新发现 v8.1.5 后，「新版本功能」描述来自 v8.1.5 清单正文（既有 renderReleaseNotes 链，本版未改动）
