# v8.2.3 发布证据归档（底栏跳动与界面冻死双根治版）

> 发布日期：2026-12-01 · versionCode 89230 · 用户三项实锤修复版。
> ①「点击版本底栏上移」②「偶发点暂停防护后整个界面动也不能动」③「最近日志数量激增六百多」。

## 1. 缺陷定位与根因

### ① 底栏上移（用户实锤截图一：版本页 · v8.2.2）

- **症状**：点击底栏「版本」Tab，底栏可见上移跳动。
- **根因（双因叠加）**：
  - `.tabbar` 用 `position:sticky; bottom:0`——切页瞬间文档高度骤变（首页白名单展开 ~1700px → 版本页 ~850px），sticky 元素经历「自然位随文档末端上移 → 浏览器钳制滚动 → 再贴回视口底」的中途帧；Android WebView 双帧合成下该中途帧肉眼可见（桌面 Chromium 复测同结构可见时序敏感性）。
  - 路由切换无 `window.scrollTo(0,0)`——旧页滚动位残留，加剧钳制路径的不确定性。

### ② 点暂停防护后界面冻死（用户实锤截图二：「v?」+「检查中」+ 全界面点不动）

- **症状**：小概率点击「暂停防护」后整个界面无响应，只能划掉重进；截图顶栏停留初始「v?」、hero 停留初始「检查中」。
- **根因（结构链）**：JavaBridge 是 WebView 唯一 JS 桥线程——任一 `@JavascriptInterface` 方法无界阻塞（DB 争用/IO 挂起）→ JS 线程同步等待 → 页面全部点击失焦；而 v8.2.0 启动看门狗**只在启动后 8s 检查一次、预算 2 次 reload**——启动期健康过一次即永久退岗，运行中冻死无人接管。「v?/检查中」形态 = 页面被 reload 后首个桥调用（versionName）排在卡死的桥线程队列后。
- **证据**：WebUiBridge 原有 6 处裸 `runBlocking`（subState/energyStats/engineLogDetailJson/buildLogReport/白名单读写 + stateFast 冷路径）均为 DB/IO 查询，引擎高频写入争用下可秒级阻塞；12h 日志窗口 match_miss 8,546 条证明引擎事件写入频繁，争用窗口真实存在。

### ③ 日志激增 671 条/2.3 天（详见 docs/log-surge-analysis-20261201.md）

- Nov29–Dec1 窗口 671 条：v8.1.3 × 311 + v8.1.2 × 164（**70%+ 旧版装机，8h 一条新建 + 零归并**）；
  v8.1.6+（72h+归并）仅 12 条（2%）——**新版机制实证有效，激增 = 旧版存量行为**。
- 单设备风暴：`Xiaomi 23127PN0CC` 35 条/2.2 天（双开双装），单装 2-4h 一条（非 8h 设计值）——
  「成功才写时间戳」+ 上传在途进程被激进省电杀死 → 新进程 30 分钟循环立即重传（#737→#756 同设备 5 分钟两连建）。

## 2. 修复内容

### ①（style.css + app.js）

1. `.tabbar` sticky→**fixed**（`bottom:0; left:50%; translateX(-50%); width:100%; max-width:480px`）——几何位置与文档高度/滚动钳制时序/WebView resize 竞态彻底解耦，任何页面切换/键盘弹出/系统栏进出底栏零位移。
2. `#main` 底部 padding 让位（`calc(72px + env(safe-area-inset-bottom))`）——内容滚到底不被固定栏遮挡。
3. 路由切换一律 `window.scrollTo(0,0)`（移动端 Tab 标准语义）。

### ②（WebUiBridge.kt + WebUiState.kt + MainActivity.kt + app.js 三层防线）

1. **桥线程限时**：新增 `runBridge(fallback, timeoutMs) { runBlocking { withTimeout } }`——subState/energyStats/engineLogDetailJson（3s）· buildLogReport（3.5s，超时返空串走 JS 旧拼装兜底）· 白名单读写（3s）· stateFast 冷路径（3s，超时返全 0 合法 state）。超时释放桥线程，JS 侧全调用点本就有 try/catch + 字段缺省，空形态零影响。
2. **持续心跳**：bootOk 由初始化一次 → 初始化 + 5s 轮询 + visibilitychange 回前台持续续期；`WebUiBoot.healthy()` 语义升级为「JS 线程活着且 25s 内报到过」。
3. **周期看门狗**：v8.2.0 一次性启动检查 → 常驻周期执法（每 10s 一检）：前台在岗（`resumedNow`，onPause 置 false 防误判后台定时器冻结）+ 页面满 8s（`markPageLoaded` 宽限，创建/reload 前登记）+ 心跳断流 → 自动 reload（浏览器进程驱动，不受卡死 JS 线程影响）。防抖三闸：两次至少隔 15s · 10 分钟滑窗最多 5 次 · 活动销毁链条终止（防泄漏）。SAM lambda 无 label return（沿既有约束）。

### ③（FeedbackLogs.kt）

自动上传**尝试预占窗**：进入 `autoUploadOnce` 即先落 `at = now - 72h + 1h`（比当前 at 新才写，不回拨已结清窗口）——上传在途进程被杀不再触发立即重传（风暴根因结构性根治）；成功/跳过覆盖完整 72h；失败 1h 后重试；跳过路径也结清（不再每 30 分钟空转重建报告重算签名）。`planAutoUploadAction` 归并决策纯函数零改动。

## 3. 浏览器实测矩阵（agent-browser · 393×851 视口 · 仓库 www 资产直跑 · 全部通过）

| 路径 | 结果 |
| --- | --- |
| 5 Tab 轮切（home/help/version/feedback/me） | 底栏 gap 恒 `0.0`（`winH - tabbar.bottom` 五次全零位移） |
| 首页滚 500px → 点版本 | `scrollY=0`（回顶生效）· 版本页激活 · 底栏贴底 |
| 版本页滚 300px → 回首页 | `scrollY=0` · 首页激活 · 底栏贴底 |
| 最长页（我的）滚底 | `footNote.bottom=782.6 ≤ tabbar.top=792.0`（间隙 9.4px，内容不被遮挡） |
| 版本号首帧 | `ver-chip = ver-cur = v8.2.3`（早落位无 v?） |
| 开屏提示观闸 | 5s 内按钮 disabled → 到点解锁 → 知道了关闭 |
| VLM 截图复核 | 「底部导航栏紧贴屏幕最底部，无上浮、无缺口」· 布局正常 |
| 控制台 | 零错误零警告 |

## 4. 构建与签名

- 命令：`GKD_STORE_FILE=../../android-app/keystore/adshield.keystore … :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`（§5.1 铁律属性注入）
- 版本：versionName **8.2.3 无后缀**（tag 先行 exact-match：release 提交 99ec137 上打 v8.2.3 后构建）· versionCode **89230**（§5.2 抬码）
- 签名：v2 证书 SHA-256 **05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79**（apk_cert.py 实测 == 历史正式签名）
- 产物：**3607379 字节** · SHA-256 **3b413f706b284a19ffef6a1977b4c62c892bf8020044bd50a4ff7824d0cd353c**

## 5. 测试基线

- jvmTest（:gkd-app，本环境真实执行）：**upload 13/0**（FeedbackConsolidationTest 归并决策 9 + FeedbackUploadE2eTest 4）+ record/network 批——**合计 100/0 全绿，零新增失败**
- `python3 scripts/test_update_manifest.py`：夹具换防 v8.2.3 后 **52/52**
- `bash scripts/check-appjs.sh`：11 符号在场 ✓
- `python3 scripts/check-version-record.py --expect-version 8.2.3`：三方一致 + 发布完成态 ✓
- `bash scripts/secret-scan.sh`：零泄漏 ✓
- 桥限时/心跳/看门狗的 androidMain 侧接线经 APK 构建（assembleGkdRelease 9m06s + 6m43s 两轮）编译把关；type 修复（whitelistAdd/Remove 桥返回 `true` 显式 Boolean）在第二轮构建前落地并随 tag 重打

## 6. 发布形态

按 §5.5 铁律抬码 v8.2.3（89230）全新缓存键发布——v8.2.2 及更早用户经顶部横幅/版本页检查更新升级。
**tag 一次性推到位**（v8.2.2 教训）：本地 tag@release 提交（仅构建用）→ 构建 → dist/manifest 提交 → 本地删 tag 重打至最终提交 → 一次性 push main + tag——工作流回源 `@v8.2.3/update/latest.json` 命中即含本版 manifest 的正确 tree。

## 7. 通道清单（六通道 · 发布后核验 · 2026-12-01 15:0x UTC 全绿）

| 通道 | URL | 核验 |
| --- | --- | --- |
| GitHub Release 主源 | releases/download/v8.2.3/adshield-v8.2.3.apk | ✓ API digest `sha256:3b413f70…` · 3607379 字节 |
| ghfast.top 镜像 | ghfast.top/https://github.com/…v8.2.3… | ✓ SHA-256 一致 · 3607379 字节 |
| gh-proxy 镜像 | gh-proxy.com/https://github.com/…v8.2.3… | ✓ SHA-256 一致 · 3607379 字节 |
| jsDelivr gcore | gcore.jsdelivr.net/gh/…@v8.2.3/android-app/dist/adshield-v8.2.3.apk | ✓ SHA-256 一致 · 3607379 字节 |
| jsDelivr cdn | cdn.jsdelivr.net/gh/…@v8.2.3/android-app/dist/adshield-v8.2.3.apk | ✓ SHA-256 一致 · 3607379 字节 |
| @tag 清单（gcore + cdn） | …@v8.2.3/update/latest.json | ✓ 8.2.3 / 89230 / 3b413f70… / 3607379（tag 一次性推到位——@tag 命中即含本版 manifest，v8.2.2 陈旧窗口教训未重演） |

发布管线核验：update-manifest 工作流（release published 触发）`success`——真实 Release 校验后与本地清单幂等（main 无需新提交，`git pull` Already up to date）。raw 直连本沙箱出口抖动（历史行为），同 tree 经 jsDelivr 双域字节级核验。

## 8. ETL 数据管线处置（本窗口附带）

ETL cron 注册延迟（GitHub 新仓已知行为，8h+ 未自触发）——本轮经 `workflow_dispatch` 手动点火成功：增量同步 223 条（14:57 UTC），Dec 数据 119 → 305 条。最新画像：全天 ~20-31 条/小时持续，8.1.3+8.1.2 仍占 64%（旧版存量），v8.2.0-8.2.2（72h+归并代）仅 6% 实证安静。若 cron 持续不点火：用户网页端重新保存 etl.yml（加一行注释再 commit）强制重注册。

## 9. dist 纪律

移除 `adshield-v8.1.9.apk`（测试基线 7.15.14/8.0.7/8.0.8/8.0.9 之外最旧），新增 `adshield-v8.2.3.apk`——基线 4 版 + 近 4 版 = 8 个（jsDelivr 50MB 红线内）。
