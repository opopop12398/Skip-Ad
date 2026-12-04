# v2.1.8 发布证据（召回修复版）

> 发布时间：2026-12-04 · tag `v2.1.8-build`（构建提交 dcd8d89）· 前置 v2.1.7（90200，已召回）。用户指令：「优化下载2.1.7的问题并召回，2.1.7又经常性出现？然后无法点击控制，只能退出重进。新增的规则那个删除按钮点了没用，还有就是下载更新下载的还是太慢，去搜索方法怎么解决，把遇到多次还出现单独问题永久记录起来」

## 一、召回三件套（v2.1.7，沿 §三十.1 纪律）

1. GitHub Release v2.1.7 → prerelease=true + make_latest=false + 召回警示置顶（id 469199177）✓（`releases/latest` 即刻回落 v2.1.2）
2. `update/latest.json` 字节级回滚 2.1.2（`git show 6c6dfd9:update/latest.json`——上一召回态）✓ 提交 99d158f
3. versionCode 90200 永久作废，90300 接续；重启阶梯跳过 v2.1.6/v2.1.7（召回版不作落点）✓ 提交 dcd8d89

## 二、病灶定位（三项全部带实证）

### 病灶① 「？」冻结 + 无法点击（第 12+ 次复发，两结构性根因）

- **根因 A（全局定时器泄漏）**：`WebView.pauseTimers()` 为进程级全局暂停（AOSP 文档明示 "global requests"）。Activity.onPause 调用后，WebView 在暂停态被 destroy（后台渲染器被杀 → onRenderProcessGone → recreateWebView → releaseWebViewSafely → WebViewRelease.run **不含任何 resume 复位**）→ 全局暂停态随实例销毁泄漏 → 此后进程内任何新建 WebView 的 JS 定时器/解析全部挂起：页面停在静态 HTML「v?」、点击零响应、**reload 与整体重建都无效**（新实例同样被全局暂停钉死），只有进程重启（=用户被迫「退出重进」）复位——与用户症状逐字吻合（「经常性出现？然后无法点击控制，只能退出重进」）。**7.15.14 原版 MainActivity 从未调用过 pauseTimers**（源码 grep 实证：仅 per-WebView onPause/onResume）；v8.0.9 注释「对齐 MainActivity 语义：补 pauseTimers/resumeTimers」为讹传——引入了原版没有的全局调用。
- **根因 B（后台重建烧穿风暴预算）**：v2.1.6 风暴闸 3 次/10 分钟，onRenderProcessGone 在后台也立即 recreateWebView——OEM 后台反复杀渲染器时预算被无人观看的重建烧穿，第 4 次死亡起 recreateWebView 被闸拒绝且**无兜底**，死视图永久搁浅（用户又只能退出重进）。
- 历史病程与已证伪修法全表见 `docs/recurring-problems.md` P1（12+ 轮）。

### 病灶② 删除按钮点击无反应

- 删除分支第一行 `window.confirm(…)`——Android WebView 的 JS 对话框（alert/confirm/prompt）**必须由 WebChromeClient 的 onJsConfirm 等回调实现才显示**；本应用主界面（7.15.14 基座）从未设置 WebChromeClient（MainActivity.kt grep 实证零 webChromeClient）→ confirm() 恒静默返回 false → `if (!window.confirm(...)) return;` 直接退出，点击毫无反应。旧 7.15.14 app.js 零 window.confirm（grep 实证）——v2.1.5 自定义规则模块新引入时踩中。

### 病灶③ 下载仍然过慢（网络实测 2026-12-06 批次）

| 镜像 | Range 探测 | 正文实测 | 结论 |
| --- | --- | --- | --- |
| ghfast.top | 206 ✓ | 1MB/4.3s；**4 流聚合 653KB/s（单流 241KB/s ≈ 2.7×）** | 保留（代理主线） |
| gh-proxy.com | 206 | **25s 零字节（黑洞半死态）** | **除名**（半死比全死更糟：探测通过→进池→正文黑洞） |
| gcore.jsdelivr.net @cdn | 206 ✓ | 229KB/s | 新增（CDN 主线） |
| testingcf.jsdelivr.net @cdn | 206 ✓ | 206KB/s | 新增（CDN 备线） |
| ghproxy.net / gh.api.99988866.xyz / ghproxy.cc / gh-proxy.link / ghproxy.vip / hub.gitmirror.com / gh.ddlc.top(429) / moeyy(429) 等 12 项 | — | — | 全部不可用，不采用 |

- @cdn 孤儿分支通道：主仓 @tag APK 通道因 git pack 91.43MiB 超 jsDelivr 50MB 包体上限永久死亡（v8.2.7 裁决，继续有效）；本通道新建 `cdn` 孤儿分支（树内仅当版 APK 一个 blob，pack ~4MB）绕开——实测 gcore/testingcf `@cdn` 均 206 + Range，且**完整下载 SHA-256 == 本地 APK 逐字节一致**。
- 隐藏缺陷（伪并行）：下载客户端 OkHttp Dispatcher 默认 maxRequestsPerHost=5——六段引擎每源 6 工人 + 探测连接同主机并发 7+，超配额工人**静默排队**（并行车道被砍成伪串行；v8.2.4 清单客户端同款坑）。显式放宽到 16。

## 三、修复实现

1. **冻结终局五件套**（CLAUDE.md §三十三.2）：
   - MainActivity/WebViewPage 全局移除 `pauseTimers()`/`resumeTimers()`（仅留 per-WebView onPause/onResume——7.15.14 原版语义；后台心跳持续反而使 healthy() 判定准确化）；
   - WebViewRelease 销毁协议新增首步 `resumeIfPaused()`（onResume + resumeTimers 再 destroy——历史残留与未知来源的全局暂停泄漏兜底；协议单测 `resumeRebalanceIsTheFirstStep` 钉死顺序）；
   - onRenderProcessGone 后台分支不再立即重建 → `pendingRendererRebuild` 待办，onResume 第一时间重建（后台抢重建 = 白烧风暴预算 + 新实例大概率再被杀）；
   - 风暴闸 3→6 次/10 分钟，闸满转待办（下一轮 onResume 滑窗前移后自动重试，死视图永不永久搁浅）；
   - 回前台快路：`bootOkAt>0`（曾活过）且心跳断流 → 直接 recreateWebView，跳过 reload 阶梯（reload 对僵尸无效为 v2.1.5 实锤；阶梯 15-27s 恰是用户感知的「？又出现了」）。仅「从未活过」（bootOkAt==0）保留 reload 优先。
2. **删除按钮**：`uiConfirm()` 页内确认弹窗（.dlg-mask/.dlg-card 类选择器体系 §三十一.1 + .btn-danger 破坏性按钮样式；visualViewport 键盘守卫沿用）；check-appjs.sh 新增④禁令层——注释剔除后 `window.confirm|alert|prompt` 零调用（P7 永久闸），符号表 +uiConfirm/dlgOpen/dlgClose（14 项）。
3. **下载三件事**：gh-proxy.com 除名；apkMirrors = [gcore @cdn, testingcf @cdn, ghfast.top] + GitHub 官方殿后（客户端拼接，恒在）；段数 2-8MB 档 4→6 + maxRequestsPerHost 16（车道三方对齐：段数 × 工人 × 配额）。
4. **永久问题档案**：`docs/recurring-problems.md`（P1「？」冻结 12+ 次 / P2 下载慢 6 次 / P3 签名 / P4 版本记录 / P5 更新弹窗 / P6 stub≠真机 / P7 JS 对话框 / P8 规则永不匹配 / P9 物理按键触发 / P10 issue 二级限流 + §0 防复发检查清单 10 条）；CLAUDE.md §三十三（规约视角双索引）。
5. **发布流程新增铁律**：Release 发布前必须先推 `cdn` 孤儿分支（`scripts/push-cdn-branch.sh`）——清单前两位镜像即 @cdn 直链，CDN 404 = 新版本全通道失败。

## 四、针对性测试（按用户描述逐条）

| 用户描述 | 测试 | 结果 |
| --- | --- | --- |
| 经常性出现？然后无法点击控制，只能退出重进 | ①全局 pauseTimers 零调用（两 WebView 宿主源码 grep）②WebViewReleaseProtocolTest 4/4（含 resumeRebalanceIsTheFirstStep——复位必须是协议第一步）③看门狗语义：后台死亡→pendingRendererRebuild→onResume 立即重建（resumedNow 分支）④「曾活过后冻死」快路直接重建跳过 reload | ✓（代码层；ROM 行为层以 onRenderProcessGone 权威信号 + 四层兜底对冲） |
| 删除按钮点了没用 | check-appjs.sh ④禁令层：注释剔除后 window.confirm/alert/prompt 零调用 + uiConfirm/dlgOpen/dlgClose 符号在场（14 符号）；删除链 uiConfirm → netCall("customRuleRemoveAsync") → CustomRules.remove（GKD removeAppGroups/removeGlobalGroups） | ✓ |
| 下载更新下载的还是太慢 | network 套件 97/97（segmentCountOf 新断言：3MB/3.6MB/9MB → 6 段）；镜像实测表（§二病灶③）；CDN 双线完整下载 SHA-256 == 本地逐字节一致；maxRequestsPerHost 16 与段数/工人三方对齐 | ✓（沙箱单流限速 ~240KB/s 为出口属性，多流聚合 2.7× 已实测；国内真实提速倍率以 CDN 双线 + 六段并行为上界） |
| 把遇到多次还出现单独问题永久记录起来 | docs/recurring-problems.md P1-P10 一题一档 + §0 清单；CLAUDE.md §三十三；check-appjs.sh 禁令层（P7 机械闸） | ✓ |
| 回归 | subscription 套件 95/95 · WebViewReleaseProtocolTest 4/4 · check-version-record.py 三方一致（2.1.8/90300）· 发布预检 §5.3 exit 0 | ✓ |

注（验证边界，§三十二.3）：stub/单测证明代码逻辑（协议顺序/快路分支/选择器命中），证明不了 ROM 行为（渲染器死亡时机/后台杀进程策略）。冻结修复以「权威信号（onRenderProcessGone）+ 泄漏通道焊死（pauseTimers 移除+销毁复位）+ 待办重建（回前台必达）」三层对冲。

## 五、构建与验签

- 构建命令：CLAUDE.md §5.1（GKD_* 签名属性 + `:gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`；沙箱 4GB 内存 → 显式 -Xmx1500m SerialGC，后台构建会被内核 OOM 击杀（dmesg 实证），前台增量续跑完成）
- 验签：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓ · versionName `2.1.8` 无 git 后缀（tag `v2.1.8-build` 打在构建提交 dcd8d89，`git describe --tags --exact-match` 命中）✓ · versionCode `90300` ✓ · APK 3683495 字节 · SHA-256 `0aaf2171fb79e4128226b34a12ada9e87d21869b1ac6a6d2869ce48368be1988`
- 产物归档：`android-app/dist/adshield-v2.1.8.apk`（与构建输出同字节）

## 六、发布核验

- [x] tag v2.1.8-build 推送（构建提交 dcd8d89）+ Release API 建 tag v2.1.8（target=dcd8d89855c1352fecde35d01c56b43a6e0bf8e7 全 SHA——短 SHA/错 SHA 均 422）
- [x] `cdn` 孤儿分支先行推送（scripts/push-cdn-branch.sh；发布流程新铁律）+ 实测双线 206/Range ✓ + 完整下载 SHA-256 与本地一致
- [x] GitHub Release v2.1.8（id 469326530，published 2026-12-04T15:10:55Z，非草稿非预发布 make_latest=true）+ APK 资产：digest=sha256:0aaf2171… 与本地一致 · 3683495 字节一致
- [x] update-manifest 工作流 run 47361960036 **completed/success**（release 事件）→ 清单提交 047f427
- [x] 远端清单核验：@main = 2.1.8/90300/v2.1.8 · apkSha256=0aaf2171… · apkSize=3683495 · apkMirrors=[gcore @cdn, testingcf @cdn, ghfast.top]（gh-proxy.com 已除名）
- [x] 发布预检（§5.3）：check-release-readiness.mjs exit 0
- [x] #2148 跟进回复（v2.1.8 已发布：删除按钮修复 + 冻结终局 + 下载提速说明）
