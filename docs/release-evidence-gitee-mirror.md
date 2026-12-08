# 发布证据 · v2.1.20 后置基础设施轮：Gitee 官方镜像仓下载根治（2026-12-08）

> 用户 IM 指令：「还有就是下载一直很慢然后失败，不断循环失败重试，能不能把下载放到我的gitee上，这样应该就可以完美修复这个问题了」+ Gitee 仓库 gitee.com/zhao-zhao-lu123/skid-ad。
> 本轮为**已发布 v2.1.20 的下载通道基础设施升级**——无新 APK、无新 tag；清单/生成器/客户端源码/镜像仓四面同批落地。详细技术定案见 CLAUDE.md §四十七。

## 1. 邮件截图定性（附件 pasted_image_1796709719724.png）

QQ 邮箱 GitHub 通知：`Run failed: update-manifest - main (212dc9c)`（2026-12-08 14:00 CST · Failed in 11 seconds · 2 annotations）。
API 实测核验：该失败为发布过程**中间态** workflow_dispatch（run 47998652465 · 06:00:22Z）；终态 run 47998894954（release 事件 · tag v2.1.20）**success**（06:02:05Z）。远端 main（64826ed）与本地 HEAD（1dafb23）树逐字节一致（6d401cf）——上轮工作全部在库，邮件为历史通知非待修问题。真问题=下载通道本体。

## 2. Gitee 镜像仓落地实测（2026-12-08 ~06:50Z）

| 项 | 实测值 |
| --- | --- |
| 仓库 | gitee.com/zhao-zhao-lu123/skid-ad（公开 · push 前空仓） |
| 推送 | main（461 提交全史 · fetch --unshallow 后）+ cdn（孤儿分支 · 树内仅 adshield-v2.1.20.apk） |
| 全量下载（匿名） | HTTP 200（302→raw.giteeusercontent.com 签名链）· 3,684,780 字节 · **SHA-256 `08a04a88…90192a` 与 Release 资产逐字节全等** · 2.19MB/s · 1.7s |
| Range 探测（bytes=0-0/0-1023） | 签名 URL 直连 **206 Partial Content**（1024 字节整）——进并行分段池资格在位 |
| ETag | `W/"3f1bdc08…"`（= git blob SHA · 同源续传一致性证据） |
| 清单 raw（main） | 200 · 5,891 字节 · 0.41s · versionCode 91500 新鲜 |
| 凭据 | 私人令牌仅经 `~/.gitee-token`（仓库外）/ `GITEE_TOKEN` 环境变量 → `credential.helper=store --file=`（临时文件 600）——不入库/不入远程 URL/不入 .git 配置/不入日志 |

工具坑实录：`curl -L -r` 跨域重定向**不重发 Range 头**（得到 200 全量而非 206）——是 curl 行为不是 Gitee 限制；OkHttp/Ktor 重定向保留 Range（下载引擎探测路径实测 206 成立）。

## 3. 四面落地清单

1. **镜像仓**：main + cdn 双分支推送 ✓（脚本 `scripts/push-gitee-mirror.sh` 固化——发布铁律：清单 Gitee 首道上线前 APK 必须已在 Gitee cdn 分支）
2. **清单**（全量在用客户端即刻受益——apkMirrors 服务端可控）：
   - `scripts/update_manifest.py` apkMirrors 首位插入 `https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/{apk}`（七通道：Gitee → gh-proxy → ghfast → gh.ddlc → jsDelivr 三线）
   - v2.1.20 Release 正文下载表 PATCH 补 Gitee 行（published_at 不变）→ latest.json 以 releases/tags API 原始响应 + 真实 APK 再生（不带 --repo-manifest 绕过同码幂等 SKIP）——diff 仅三处：releaseNotes +Gitee 行 / apkMirrors +Gitee 首位 / publishedAt·manifestUpdatedAt 05:57:41Z→06:02:03Z（API 真值）
   - 双副本 update/latest.json + skip-ad-v8/update/latest.json 逐字节一致
3. **客户端**（随下版 v2.1.21+ 生效）：AppLinks.`StableUpdateGitee` 进 UpdateClient.manifestSources（@main 相内并行全等语义不变）；app.js manifestToPage + GitHub API 兜底两处 Gitee 首道（浏览器预览路径）
4. **文档**：README 下载表 Gitee 置顶 + 通道 6→7 + SHA-256 行修正（上轮漏更 v2.1.19 值）+ versionCode 91400→91500；CLAUDE.md §四十七；本证据文档

**旧客户端零影响实证**：v7.15.x Java UpdateManifest.pageJson / H5 manifestToPage 均本地拼装镜像链（不读清单 apkMirrors）；v8.1.1+ 清单声明优先且下载侧仅 https 前置闸（无 host 白名单）——SHA-256/大小双闸对全部通道恒有效，镜像面不扩投毒面。

## 4. 测试实录

| 面 | 结果 |
| --- | --- |
| test_update_manifest.py | **57/57 全绿**（TestMirrorChain 新增五项：Gitee 首道 / 七通道逐项一致 / 全 https+官方 apkUrl 不进镜像链 / 资产 URL 缺失整个 apkMirrors 不产出（d7c4145 事故回归）/ Gitee URL 文件名纯度） |
| jvmTest network 包（先行） | **101 tests · 0 failures · 0 errors**（UpdateClientResolutionTest 12 项含新清单源） |
| jvmTest 全量 | **110 @Test 类 8 批串行**（类清单以 @Test 注解实筛——`*Checks.kt`/runAll() 形态类进 `--tests` 过滤器会整批 "No tests found" 失败；批参必须数组传递——sed 拼 `--tests "cls"` 引号成字面字符同批全灭）；ApplicationIntegrationTest 按 §六.5 低内存环境基线豁免 |
| check-appjs.sh | ✓ 语法+顶层执行+关键符号 14 项+JS 对话框禁令 |
| check-version-record.py | ✓ 三方一致（清单 v2.1.20/91500 · 记录日期 2026-12-08 == publishedAt 日期） |
| secret-scan（改动面） | ✓ 无令牌泄露（gitee token / gh token 双 pattern） |

## 5. 新反馈分诊（12h 窗尾 · 发布后）

- **#2313**（[引擎日志][v2.1.20] vivo V2505A · 06:39Z）：零警告/零错误/零动作失败；「发现新版本」两连（11:57 v2.1.19 → 14:33 v2.1.20，本地时刻——与两次发布时刻吻合的步进更新，无一步直达异常）。**例行**。
- **#2314**（[引擎日志][v2.1.19] vivo V2118A · 06:52Z）：❌⚠️🚫 计数全零；抖音 not_matched ℹ️ 信息级若干（无广告窗口正常评估 + 用户本地自定义「点跳过」规则不命中当前抖音形态——引导路径已有）。**例行**。
- 下载慢**无用户 Issue**（报告直来自维护者本轮对话）——修复经 Release 正文下载表 / README / 清单 apkMirrors 三面直达全部用户，无需逐条答复。

## 6. 推送与线上核验（2026-12-08 07:49–07:55Z 实测）

- **GitHub main**：`64826ed..7c2489a` 快进推送（HTTP/1.1 + PAT extraheader；本地已对齐远端 lineage 后单提交）✓
- **Gitee main**：`64826ed..7c2489a` 同步 ✓（`scripts/push-gitee-mirror.sh` 首跑真实执行——~/.gitee-token 凭据链 + 匿名探活收尾全通过；cdn 分支已在位 Everything up-to-date）
- **jsDelivr purge**：`purge.jsdelivr.net/gh/...@main/update/latest.json` → status finished · providers CF:true FY:true（gcore/testingcf 不在 purge 面——按 §一 规约自然过期 ≤12h，多源合流语义容忍陈旧边）
- **线上字节级核验**（本地清单 SHA-256 `de6e53b9…29990` 为基准）：

| 源 | 结果 |
| --- | --- |
| raw.githubusercontent.com（经 GitHub contents API 间接核验——沙箱直连被阻断，非线上问题） | **逐字节 MATCH** · apkMirrors[0]=Gitee ✓ |
| gitee.com/skid-ad raw @main | **逐字节 MATCH** ✓（新通道即时刻生效） |
| cdn.jsdelivr.net @main | **逐字节 MATCH** ✓（purge 生效） |
| gcore/testingcf @main | 陈旧缓存 v2.1.19/91400（发布前缓存 · 与本轮无关的存量边缘延迟，≤12h 自然过期；陈旧源无法压制新鲜源——v2.1.13 相内合流取 versionCode 最大者，用户照常发现 v2.1.20 并拿到新七通道链） |

- **Gitee APK 通道终验**（清单指向的下载位）：`https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.20.apk` 匿名 200/206 · SHA-256 与 Release 资产逐字节全等（§2 实测复验）。
- **发布链路自洽复核**：update-manifest 工作流守卫三态——未来 dispatch 于 v2.1.20 → 陈旧守卫 same 判定（sha/vn/apkUrl 一致）幂等 SKIP；未来 v2.1.21 发布 → 新生成器产出同结构 Gitee 首道（TestMirrorChain 锁序）→ 无需人工干预。
