# v8.2.5 发布证据归档（弱网检测链加固）

> 发布时间：2026-12-02 04:10 UTC（预估）· tag `v8.2.5` · versionCode 89250 ·
> 本版为 v8.2.4「更新秒达」的补强轮——修复相内并行遗留的通道级超时炸相缺口。

## 一、根因链（用户实锤「更新下载方面还是慢，老是在检测通道」的残余根因）

v8.2.4 已把 16 通道串行链改为三相相内并行（弱网 48s+ → 相最坏 6s）。但复检
`UpdateClient.kt` 发现遗留缺口：

```kotlin
// v8.2.4 旧代码（炸相根因）：
} catch (e: CancellationException) {
    throw e   // ← 无差别重抛
}
```

Ktor `HttpTimeout` 的 `requestTimeout` 内部实现即 `withTimeout`——超时抛出的
`TimeoutCancellationException` 属 `CancellationException` 家族。旧代码把它当
「作用域取消」无差别重抛：

- 真实弱网形态：jsDelivr 被污染域名「TCP 连得上、但 6s 不出任何数据块」——
  正是 requestTimeout 超时路径；
- async 子协程抛 CancellationException → `coroutineScope`（probePhase）子失败
  即整体失败 → **整相被炸**——其余健康通道（ghfast/gh-proxy/raw）已发出的
  请求结论全部作废；
- 用户侧表现：「检查更新失败」或横幅不弹（全相结论丢失）——感知为
  「还是慢 / 老是在检测通道」。

## 二、修复（UpdateClient.kt probePhase async 边界）

两类取消判别（`currentCoroutineContext().isActive`）：

1. **作用域级取消**（调用方放弃 / 兄弟通道发现更新取消本通道）：协程已不在岗
   （`isActive == false`）→ 如实重抛（正常取消语义，select 早退依赖它）；
2. **通道级超时**（Ktor requestTimeout 家族）：本协程仍活着（`isActive == true`）
   → 降级为本通道失败记录（`logFailure` + `Probe(error)`），绝不扩散。

效果：挂死域名只记自身失败，健康源「暂无更新 / 发现更新」结论照常得出。

## 三、测试证据（全部本轮真实执行）

| 项 | 结果 |
| --- | --- |
| `:gkd-app:jvmTest --tests "li.gkd.app.network.*"` | **71/71 全绿**（v8.2.4 为 70，+1 新增） |
| 新增 `channelLevelTimeoutDoesNotKillPhase` | PASS——withTimeout(300) 复刻 Ktor 超时语义（协程未被取消 + CancellationException 家族异常）：挂死通道 + 本地健康源并探，断言 ① 健康源「暂无更新」结论正常得出（88000 == 88000）② 挂死通道落失败记录（可诊断） |
| `python3 scripts/test_update_manifest.py` | 52/52 OK（v8.2.5 夹具换防：抬码路径 89240→89250 + 幂等当前线上态） |
| `check-version-record.py --expect-version 8.2.5` | 三方一致性通过（build.gradle.kts 8.2.5/89250 · app.js CURRENT_RELEASE · appVer/appCode 回落值） |
| `bash scripts/secret-scan.sh` | 零泄漏 PASS |
| §5.3 本地预检 | exit 3 幂等（清单已在库且内容一致）✓ |
| §5.1 验签 `apk_cert.py` | v2 证书 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓ |
| `apk_meta.py` | package com.zai.adshield · versionName **8.2.5（无 git 后缀）** · versionCode 89250 ✓ |
| 构建命令 | 带 GKD_* 签名属性 · `--no-daemon -Dorg.gradle.workers.max=1`（守护进程崩溃改无守护模式，BUILD SUCCESSFUL 1m22s） |

## 四、发布物

- APK：`android-app/dist/adshield-v8.2.5.apk` · **3,610,899 字节**
- SHA-256：`abde8a5cc5c8d98f1d31856dac6b581ec491225bb520b4497f3f803970d3fe91`
- 清单：`update/latest.json` + `skip-ad-v8/update/latest.json`（双处同字节）
- 镜像序（§一 通道定序铁律）：ghfast.top → gh-proxy → gcore(@tag) → cdn(@tag) → GitHub 官方殿后
- dist 纪律：移除 8.2.1，新增 8.2.5（基线 4 版 + 近 4 版 = 8 个）

## 五、12h 日志/反馈扫描与 Issue 治理（本轮真实执行）

- 扫描窗口：2026-12-01 ~16:00Z – 12-02 01:36Z，共 229 条（[引擎日志] 192 ·
  [新版本通知] 34 · [意见反馈] 3）
- 版本分布：v8.1.3 89 · v8.1.2 38 · v8.1.4 28（存量 v8.1.x 合计 165/192 = 86%，
  8h 节奏新建无归并——激增主因不变）；v8.2.x 已升级 23 条
- 反馈处置：#1227「不弹安装」→ v8.2.4 §5.6 根治；#1126「一键恢复卡死」→
  v8.2.4 §十 根治；#1028 美团误触 → 订阅规则范畴（非引擎缺陷）
- issue-gardener 实跑至收敛：open [引擎日志] **790 → 529**（三轮归并
  262+181+8 条，全部设备组单条 open，复核「无需归并」）
- 严重异常扫描：12h 窗口 ANR / FATAL / crash / 安装失败 / 签名关键词**零命中**

## 六、推送与分发核验

- 时序（§5.5.5 铁律）：fix 提交 `1e765f9` → release 提交 `8deaab9`（本地 tag
  v8.2.5 先打于此）→ 构建 → dist 提交 → **tag 移至最终提交** → main + tag
  **一次性推送**（工作流回源 @tag 命中含本版清单的正确 tree）
- GitHub Release 正文与 latest.json releaseNotes 同源（含行首
  `versionCode: 89250` 元数据行）
- 发布后六通道抽检（§5.5.6，2026-12-02 04:00–04:04Z 实测）：

| 通道 | 结果 |
| --- | --- |
| GitHub releases/latest API | ✓ tag v8.2.5 · digest sha256:abde8a5c… == 本地 · versionCode 行首元数据在场 |
| ghfast.top | ✓ 全量下载 SHA-256 逐字节一致（Range 206 · 全量 3,610,899B） |
| gh-proxy.com | ✓ 全量下载 SHA-256 逐字节一致 |
| gcore.jsdelivr.net @tag | ✓ 清单 89250 + APK 全量下载 SHA 一致（@tag 不可变链——客户端「发现更新」权威源） |
| cdn.jsdelivr.net @tag | ✓ APK 全量下载 SHA 一致 |
| update-manifest 工作流 | ✓ v8.2.5 run 04:00:47Z completed/success |

补充：@main 解析层 gcore/testingcf 仍回放 89230（12h TTL 已知局限 §5.4，purge 文件层已执行、cdn/fastly@main 已刷新 89250；ghfast/gh-proxy 代理 raw 恒新鲜 89250）——@tag 前置链已保证「发现更新」结论恒新鲜，@main 陈旧至多重复「无更新」结论，无害（§5.5.3）。

## 七、永久教训（CLAUDE.md 已有铁律不动，本条补强）

- **CancellationException 家族不等于作用域取消**：Ktor/协程库的超时异常
  （TimeoutCancellationException）是「子任务超时」信号而非「调用方放弃」
  信号——async 并行边界的 catch 必须以 `currentCoroutineContext().isActive`
  判别，无差别重抛 = 单点故障炸全体并行相。今后任何 select/async 并行探测
  结构照此模板实现。
