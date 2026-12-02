# v8.2.4 发布证据归档（页内安装弹窗根治与更新秒达版）

> 发布日期：2026-12-02 · versionCode 89240 · 12h 日志/反馈三实锤 + 用户两项指令修复版。
> ①反馈 #1227「无法弹出安装 8.2.3」②反馈 #1126「一键恢复点了没反应、一直在恢复中」
> ③用户指令「更新下载还是慢，老是在检测通道，直接定义一个稳定速度快的通道」
> ④用户指令「版本通知进 app 不弹或者得过好大一会才弹——老是重复产生，永久记住不要再犯」。

## 1. 12h 日志与反馈扫描（2026-12-01 13:36Z ~ 2026-12-02 01:36Z，229 条）

| 类别 | 数量 | 要点 |
|---|---|---|
| [引擎日志] | 192 | 版本分布：v8.1.3 ×89 · v8.1.2 ×38 · v8.1.4 ×28（**81% 旧版 8h 节奏**）；v8.1.9 ×10 · v8.2.2 ×9 · v8.2.3 ×8（新版 72h+归并）；v7.15.14/8.1.1/7.15.8/8.0.9 各 1 |
| [新版本通知] | 34 | 顶部横幅触发自动建 Issue（设计内，向所有者发邮件） |
| [意见反馈] | 3 | #1227 安装弹窗（本版①）· #1126 一键恢复卡死（本版②）· #1028 美团外卖误触（规则侧，订阅迭代处理） |

订阅更新失败（SubscriptionUpdateUrlRequestFailed）：id=86 ×22 · id=667 ×11 · id=233 ×3——失败全部来自旧版种子通道（pages.dev / cdn.jsdelivr.net / npm 停更源），v8.1.8+ 已迁 gcore + 移除 233，升级即自愈。
动作失败 TOP：李跳跳/豆包等 coordinate_calculation_failed ×26（订阅规则侧，随订阅迭代收敛）。
Issue 治理实跑：issue-gardener 归并 343 条重复（open 947→853）。

## 2. 缺陷定位与根因

### ① 页内安装弹窗永不弹出（#1227 · HONOR PCT-AL10 · Android 10 · v8.2.2）

- **症状**：下载 8.2.3 完成后点「立即安装」，安装器不弹。
- **根因（权限丢失实锤）**：v7 Java 版 `android-app/AndroidManifest.xml` 声明 `REQUEST_INSTALL_PACKAGES`；v8 重写（skip-ad-v8/gkd-android）清单**整条丢失**。Android 8+（API 26+）未声明该权限时 `ACTION_VIEW` + `application/vnd.android.package-archive` 意图不解析——系统安装器对全体 Android 8+ 用户永不弹出（v8.0.0 起断链一个多月，无报错无日志，仅表现为「点了没反应」）。
- **证据**：两清单字节级 diff（v7 第 10 行有 / v8 无）；旧版 Downloader.java 另有 openInstallPermission() 引导（v8 重写时同样丢失）。
- **修复**：manifest 补回权限 + `installUpdate()` 预检 `canRequestPackageInstalls()`（未授权 → needPerm）+ 新增 `openInstallPerm()` 桥直达 `ACTION_MANAGE_UNKNOWN_APP_SOURCES`（回落 ACTION_SECURITY_SETTINGS）+ JS 引导闭环（进度区明示三步：去授权 → 允许 → 返回再点安装）。

### ② 一键恢复点了没反应、一直在恢复中（#1126 · vivo V2338A · Android 16 · v8.2.3）

- **症状**：杀后台重进后一直显示待恢复，点「一键恢复」无反应。
- **根因（回调单点依赖）**：`doRevive()` 置 `reviving=true` 后唯一复位路径是原生 `netCb` 回调——送达链任一环丢失（Activity 重建 / WebView 换实例 / `a11yEnabledInSettings()` 抛异常使协程静默死亡）回调即永不到达，`reviving` 永卡 true；此后按钮点击与 3s 看门狗全部被 `if (reviving) return` 静默吞掉。
- **修复（双端）**：JS 侧 20s 硬超时（原生承诺 15s + 5s 余量）自动复位 + toast「请再点一次」+ 点击守卫超窗直接放行重试；Kotlin 侧协程体整体 try/catch（CancellationException 透传），异常也回调终局结论（failed/disabled）——回调必达、恰好一次。

### ③ 更新下载「老是在检测通道」（用户指令）

- **根因**：旧镜像序 gcore（jsDelivr 域）居首——大陆接入质量随 ISP 波动，首通道慢/死时 6s 连接超时 × 多次换道，用户全程看着「正在连接下载源/切换备用通道」。
- **通道实测（2026-12-02，沙箱双端）**：ghfast.top 清单 200 OK 0.88s（新鲜 8.2.3）· gh-proxy 200 OK 0.74s（新鲜）· gcore 200 OK 0.74s · cdn 200 OK 1.02s · **raw 直连超时不可达**；APK Range 抽测 ghfast 206 正常 434KB/s（本沙箱非大陆网络，大陆侧为 ghfast 类代理的设计目标场景）。
- **修复（定序）**：`scripts/update_manifest.py` apkMirrors 定序 ghfast（固定首选）→ gh-proxy → gcore(@tag) → cdn(@tag) → GitHub 官方殿后；记分卡（MirrorRoutePlanner）保留真实下载结果微调；§一通道定序永久规则入 CLAUDE.md。

### ④ 版本通知进 app 不弹 / 得好大一会才弹（用户指令 · 老是重复产生）

- **根因（三层）**：
  - 静默检查唯一路径 = 1.4s 固定延迟 + 16 通道全串行（@tag 8 + @main 7 + API 1，单源 6s 超时）——弱网下 48s+ 才有结论，横幅迟到；
  - 检查失败（网络抖动/解锁瞬间网络未就绪）后 `entryUpdateChecked=true` 永久放弃本会话——横幅永不出现；
  - 无本地缓存——每次进入都从零等网络。
- **修复（三层对位）**：
  - **缓存优先秒弹**：`updFound` kv（KEY_SHAPE 白名单内）存上次发现的已验证清单数据（桥侧 validated 闸过的完整对象），进 app 0ms 直弹横幅；后台检查负责刷新（发现更新版本 → 静默换新横幅）/ 纠偏（结论「暂无更新」→ 清缓存）；
  - **相内并行**：`UpdateResolution.probePhase`——三相（@tag/@main/API）相间串行、相内全并发（async + select 任一完成即裁决，发现更新立即取消兄弟）；@tag 前置防毒清单语义不变；OkHttp Dispatcher 同域上限 5→16（防并行排队退化伪串行）；@main 链 +ghfast/gh-proxy 代理 raw 源；
  - **失败重试**：`updRetryKick` 回前台重试 ≤3 次；静默检查延迟 1.4s→600ms。

## 3. 构建与测试

- 构建：`assembleGkdRelease` 带 GKD_* 签名属性（§5.1 铁律）· tag v8.2.4 精确命中（versionName 8.2.4 无 git 后缀）· versionCode 89240 · 包名 com.zai.adshield · APK 3,610,847 字节。
- 验签（§5.1）：`apk_cert.py` → v2 证书 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方历史签名。
- jvmTest：network 70/70（含新增 `parallelPhaseDiscoveryNotBlockedBySlowSibling`：慢源 delayMs=2500 串行语义必阻塞，并行实测 elapsed<2000ms 断言通过；`earlyExitKeepsFastPathOnDiscovery` 换防为「并行兄弟 ≤1 + 后续相零请求」新语义；`staleMainChainDiscoversFromFreshLaterSource` 以 400ms 新鲜源保证计数确定性；LocalServer 换多线程 executor 测真并行）；upload/subscription/settings/rule/record/app/backup/logging/snapshot/state/storage/time 批全绿；matching 仅 2 项已知基线失败（MatchNodeReader 并发时序，v8.1.2 起文档基线，零新增）；ui/development/根级全绿；ApplicationIntegrationTest 低内存环境挂起（基线同款，未跑）。
- `test_update_manifest.py` 52/52（v8.2.4 夹具换防：抬码路径 89230→89240 + 幂等当前态）。
- `check-version-record.py --expect-version 8.2.4`：三方一致（build 8.2.4/89240 · appjs 8.2.4/89240/2026-12-02 · 清单发布时态核验）。
- `secret-scan.sh`：零泄漏 PASS。
- §5.3 预检：generator 产物 == 手写清单（幂等 SKIP，内容一致）；apkUrl/apkMirrors/apkSha256/apkSize 与 Release 资产严格同源。
- dist 纪律：移除 8.2.0（基线外最旧）→ 测试基线 4 版（7.15.14/8.0.7/8.0.8/8.0.9）+ 近 4 版（8.2.1/8.2.2/8.2.3/8.2.4）= 8 个；.git 36M（50MB 红线内）。

## 4. 发布清单（六通道）

| 通道 | URL | 校验 |
|---|---|---|
| GitHub Release（主源） | …/releases/download/v8.2.4/adshield-v8.2.4.apk | 发布后六通道抽检（§5.5.6）逐一验 SHA-256/大小 |
| ghfast.top（首选镜像） | https://ghfast.top/https://github.com/…/v8.2.4/adshield-v8.2.4.apk | 同上 |
| gh-proxy.com | https://gh-proxy.com/https://github.com/…/v8.2.4/adshield-v8.2.4.apk | 同上 |
| gcore @tag dist | https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@v8.2.4/android-app/dist/adshield-v8.2.4.apk | 同上 |
| cdn @tag dist | https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@v8.2.4/android-app/dist/adshield-v8.2.4.apk | 同上 |
| 清单 | update/latest.json + skip-ad-v8/update/ 副本 | versionCode 89240 · SHA 7f938bcc… · 镜像序 ghfast 前置 |

SHA-256：`7f938bcc6cee26a73c956e0bc5a61b7e8d69888263236c56f55486fe29edc9cc` · 大小 3,610,847 字节。
