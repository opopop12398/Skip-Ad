# v8.2.0 发布证据归档（2026-12-01）

## 用户指令（本轮三项）

1. **修复偶发卡顿**：进入卫士偶发卡顿/冻结，界面空白（显示「v?」），无法操作，只能退出重进
2. **新版本检测**：扫描 GitHub 项目，有新版本时进入卫士顶部弹窗提示——UI 精美流畅
3. **邮箱消息**：新版本邮件通知（进入卫士发现新版当日一封，GitHub issue 通知通道）

## 卡顿根因（发布线 v8.1.9 实测代码路径）

| 病灶 | 死因链 | v8.2.0 对策 |
| --- | --- | --- |
| `whitelistJson` 桥 | `runBlocking` 冷算：DB 查询 + 500 项排序 + 8KB JSON 构建；DB 被引擎写入争用时秒级阻塞——JS 主线程同步等待 = 「v?/点不动」 | 热缓存直返；冷启动瞬时返 `{computing:true,list:[当前白名单]}`；后台重算完成 UI 线程推 `window.__wlCb(json)`；代际计数防在途旧算覆盖增删后 memo |
| `kvGet("state")` 桥 | `runBlocking` 冷重建（RuleTriggerStats/ActionLog 聚合，2s TTL 每次轮询过期重算）；首页 5s 轮询 + visibilitychange + 进入首帧全走此路径 | stale-while-revalidate：memo 直返（陈旧上界 ≈ 一个轮询周期）+ 过期后台刷新；无 memo 才同步兜底；`stateMemo/wlMemo @Volatile` |
| 无自愈 | JS 卡死 → 用户只能划掉重进（用户原话） | MainActivity 启动看门狗：JS 8s 未亮 `bootOk` → 自动 reload（最多 2 次）；与 index.html 5s 保险丝文案联动「正在自动恢复」 |
| `v?` 残留 | ver-chip 绑定在 941 行（晚于全部顶层重活）；JS 线程阻塞/早期异常即停留初始 HTML「v?」 | app.js 头部首帧落位（38 行后立即绑定）；保险丝兜底把「v?」换成「…」 |
| 冷 IO 首帧 | 页面装载后 JS 首问即触发冷重建 | MainActivity 预热线（state/白名单 memo 在装载窗口内暖机） |

## 新版本顶部通知（进入卫士）

- 静默检查：进入 1.4s 后 `netCall("netGetUpdateAsync")`（既有异步桥，多源合流 + @tag 不可变键，v8.1.9 通道零改动）；仅当 `hasRelease && cmpVer(latest, appVer()) > 0` 才出现
- UI：`#upd-banner-wrap` 容器 + `.upd-banner` 弹簧高度动画（cubic-bezier(.22,1.18,.36,1)）+ 一次性微光扫过（2.8s 后停，耗电红线）+ 呼吸点 + 版本胶囊 + 亮点两行 + 「立即更新/查看详情」
- 互斥：横幅在场时本次进入不弹开屏提示（v7.0.0 双提示用户实锤不重演）；手动「检查更新」路径完全不变
- 动作：「立即更新」→ `startPageDownload`（页内多镜像自动切换 + SHA-256 校验）+ 跳版本页；「查看详情」→ 版本页就地渲染功能描述

## 新版本邮件提醒（每版本一封）

- `notifyUpdateByEmail`：`tipUpdVer` 版本钉（同一版本仅一次）→ `netPostIssueAsync`（既有 GitHub issue 通道，15s 频控、双重脱敏）→ 仓库通知邮件直达邮箱；静默 fire-and-forget
- kvSet 放行 `tipUpdVer`（键形状闸 + ≤16 字符值钉）
- Web 下载页订阅卡（Prisma `EmailSubscriber`，zod 校验 + 去重 + IP 限频）——发布通知经 GitHub 通道送达

## 构建（本环境真实执行）

- SDK 重建：`/home/z/android-sdk`（platform-37.0_r02 + build-tools r37 + AGP 自动许可/补件）；`local.properties` sdk.dir 复配
- 工具链：JDK 21（`/home/z/.gradle/jdks/`）+ Gradle 9.8.2（既有缓存）
- **4GB cgroup OOM 实证**：in-process Kotlin 编译（默认策略）触发 cgroup OOM kill（`memory.events oom_kill=1`，无 JVM 堆转储——内核级击杀）；**对策**：`-Pkotlin.compiler.execution.strategy=daemon -Pkotlin.daemon.jvmargs=-Xmx1500m`（编译进程分离 + 限堆）→ BUILD SUCCESSFUL（首次 7m57s，tag 重建 3m56s）
- 签名：GKD_* 属性注入（§5.1）；`apk_cert.py` = `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（官方证书，历史全一致）
- 版本一致性七链：APK versionName **8.2.0 无后缀**（tag 先行构建：`git describe --tags --exact-match` 命中）· versionCode 89200 · 清单同名同码 · `check-version-record.py` 三方核对 ✓

## APK 指纹

- `adshield-v8.2.0.apk` · 3598247 字节 · SHA-256 `c4bff2ef9b78b08caf1b28319e32b19903808e052a3d03393204148c1e286aa0`
- versionCode 89200（显式抬码：tag 公式码 82000 → 89200，跨 7.15.x 存量段 85000-86400）

## 50MB 红线处置

- 12h 日志分析提交（6497925）原含 `reports/issue-parse-v820/fresh-window.json` **13MB** 原始镜像——重组剥离（本地保留 + .gitignore），改入库仅聚合 `agg-12h.json`（78KB）
- `android-app/dist` 维持「测试基线 5 版 + 近 3 版」：移除 8.1.6/8.1.7，新增 8.2.0
- 实测备注：远端 pack 现已 58.36MiB（v8.1.9 后自然增长）而 jsDelivr @main/@v8.1.9 仍正常服务——「Package size exceeded 50MB」为 testingcf 专属行为（已剔除镜像域）。红线纪律不变：禁大文件入库

## 待用户侧操作（推送后）

1. ops 面板（下载页 URL 加 `#ops`）注入 PAT → 推送 main + tag `v8.2.0`
2. 创建 GitHub Release `v8.2.0`（正文 = 清单 releaseNotes 同源，含 `versionCode: 89200` 行）+ 上传验签 APK（`create-release` 脚本模式）
3. `update-manifest` 工作流自动以真实 Release 回写 @main 清单；发布后六通道抽检（Release/ghfast/gh-proxy/gcore@tag/cdn@tag/@tag 清单）
4. 推送验收完成后 ops 面板清除 token（零落盘协议）
