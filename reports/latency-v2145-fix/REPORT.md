# v2.1.45 修复报告：微信广告不跳与「同版本有人完美有人无反应」（对照 GKD v1.13.2）

> 承接 `latency-v2144` 诊断报告（沙箱回收丢失，结论经本轮重新验证）。本报告 =
> 诊断五处差异的**修复实施** + **设备差异根因专节** + **android-cli（谷歌官方
> agent 工具）实测记录**。源码基线：fork v2.1.44（a39652f 发布线）；对照
> 基线：GKD v1.13.2（gh-proxy 重克隆，逐行核对）。

## 一、修复实施（v2.1.45 / 97700）

| # | 修复 | 实现 | 文件 |
|---|---|---|---|
| 1 | **地板吞掉事件补到期扫描**（根治「不跳」） | 被吞事件从 `content_merged` 混用中分流为 `ContentFloorDeferred`；`MatchInputStream` 新增 `settledContentFloorExpiryMillis()`（流域锚+origin→宿主单调钟域）与 `lastAccessibilityEventReason()`；`AndroidMatchHost.scheduleFloorCompensation()` 到期补扫（锚后移则跳过，幂等） | `MatchEventDecision.kt` `MatchInputs.kt` `AndroidMatchHost.kt` |
| 2 | **forced 轮询与地板解耦** | 新增独立策略字段 `settledFollowUpMillis=500ms`（v2.1.20 发布值）；`checkFutureStartJob` 稳态节拍不再派生 `max(followUpMillis, settledContentFloorMillis)`——v2.1.38 地板抬到 1600ms 时 forced 通道被压到 1600ms 是 #2889 p95=2028ms 主因；微信小程序 v9 组 `forcedTime=30000` 提速版复活 | `MatchTimingPolicy.kt` `AndroidMatchHost.kt` |
| 3 | 地板 1600→800ms | 回滚 v2.1.34 发布值（全生命周期零召回）；v2.1.38「能耗 -50%」回吐约一半（换取秒级检出感消失） | `MatchTimingPolicy.kt` |
| 4a | 缓存 TTL 回滚上游 1s/2s | `expiryMillis = if (text == null) 2000L else 1000L`（1.5s/3s 陈旧子树遮蔽新渲入广告节点） | `A11yQueryContext.kt` |
| 4b | 突发合并回滚 GKD 上游语义 | `bursty = settled`（仅稳态页；v2.1.38「页龄>1.5s 即合并」方向与上游相反，未稳态页密集突发被静默吞掉） | `MatchInputs.kt` |
| 5 | actionDelay=800 叠加 | **维持不动**：667 组10「开屏广告-微信小程序」`actionDelay:800` 是上游订阅数据（GKD 用户同有）；本地 v9 组已在 v2.1.41 移除。引擎侧不再叠加（见 #1/#2） | 无改动（评估结论） |

**修复前后对照仿真**（`sim_before_after.py`，口径：广告渲入→检出→动作完成）：

| 场景 | v2.1.44 | v2.1.45 | GKD 上游 |
|---|---|---|---|
| A. 小程序主路径（稳态） | 均值 896ms / p95 1684ms | **均值 468ms / p95 715ms** | 274ms / 311ms |
| B. 无 forcedTime 规则 | 1069ms / p95 1789ms / **永不检出 35%** | 671ms / p95 1030ms / **0%** | 275ms |
| C. 信息流滚动中段 | 1070ms | 671ms | 320ms |
| D. 慢加载开屏（5~6.6s 渲入撞稳态边界） | 1231ms / 最差 1870ms | 524ms / 最差 770ms | 423ms |

生产遥测锚点：#2889（vivo V2408A，微信小程序广告投诉设备）实测 p50=383/p95=2028ms
与 v2.1.44 理论区间（场景 A）吻合；v2.1.45 理论均值 ~470ms（forced 500ms 通道
主导）。能耗对账：稳态 forced 通道 0.625→2 扫/s（+137%）、稳态内容通道
0.625→1.25 扫/s（+100%）——v2.1.38「-50%」回吐约一半，与秒级检出感交换。

## 二、设备差异专节：为什么同版本有人完美、有人无反应

### 决定性证据（v2.1.42 同版本生产遥测，事件→动作 p50/p95，ms）

| 设备 | 事件→动作 | 动作 API 耗时 | 体感 |
|---|---|---|---|
| #2864 | **52 / 52** (n=2) | 108 / 108 | 完美 |
| #2898 | 125 / 365 (n=7) | 39 / 138 | 良好 |
| #2889 vivo V2408A（Android 16） | **383 / 2028** (n=10) | 101 / 104 | 「过了 1 秒才跳/无反应」 |

**关键读法**：三台设备的动作 API 耗时全部在 39~108ms（动作执行层零设备差异）——
40 倍差的全部来源在**检出调度侧**。所谓「设备差异」实际是三层结构：

1. **场景差异（主因，本轮已修）**：冷启动开屏（pageAge<5s）零地板 → 全设备完美
   （#2864/#2898 的 52/125ms 即此类）；稳态页（微信已开>5s 再进小程序、信息流
   中后段）→ 1600ms 地板 + 被吞事件无补偿 → 秒级甚至「永不检出」（#2889 的
   2028ms 即此类）。
2. **ROM 事件派发密度差异（次因，同一根因的另一面）**：#2714 小米 86936 事件/
   24h vs #2732 Samsung 8811 事件/24h（10 倍差）。事件密的设备在稳态页仍有
   机会撞上下一次地板节拍放行（「能用，慢」）；事件稀 + 页面静止 → 被吞事件
   丢弃后无任何触发源（「没反应」，直到用户碰一下屏幕）。v2.1.45 补偿扫描
   把两种形态统一钉在 ≤800ms。
3. **真·硬件/ROM 差异（历史已修，本轮复核保持）**：
   - 短手势不注册（Xiaomi HyperOS Android 17：tapTimeout=100ms 的
     GestureDescription 单点 stroke 被手势识别器丢弃）→ v2.1.44
     `reliableTapDurationMillis() = max(getTapTimeout(), 150)`（GKD 上游用系统
     值 `getTapTimeout()`——设备自适应即 GKD 的解法；我方在下限上更保守）；
   - 特权通道 IOException（Shizuku 僵死/SELinux）→ v2.1.43 `privilegedTapOrGesture`
     三态回退（GKD 上游只有 elvis null→手势）；
   - 后台静默重入不复位（厂商省电策略延迟/丢弃 SCREEN_ON 广播）→ v2.1.38
     `REENTRY_RESET_SILENCE_MILLIS=10s` 静默重入判定。

### 代码层全量核对结论（本轮逐文件 diff /tmp/gkd-src，GKD v1.13.2）

| 层 | 结论 |
|---|---|
| `a11y_info_*.xml`（standard/privileged/companion） | `canPerformGestures=true`、`canRetrieveWindowContent=true`、事件/flags 全集**与 GKD 完全一致**（fork 仅多 `canRequestFilterKeyEvents`——v2.1.7 音量键拍快照） |
| `A11yService.kt` | 仅功能增强（音量键、连接/断开日志、GlobalRuleAudit）；**无 setServiceInfo 动态覆写**（能力位静态声明，不会被 ROM 覆写） |
| `A11yGestures.kt` | 与 GKD 同构（CAPABILITY_CAN_PERFORM_GESTURES 检查一致）；fork 多 10s 回调丢失兜底（无害） |
| `ActionPerformer.kt` | 同构 + 两处保守增强（150ms 下限、特权失败回退） |
| `AndroidForegroundState.kt` | 同构 + v2.1.38 静默重入复位增强 |

**结论：代码层不存在未修复的设备差异面。「有人完美有人无反应」的根因就是
上轮诊断的时序差异（本轮 v2.1.45 全部修复），叠加已修的三处真 ROM 差异。**

## 三、android-cli 实测记录（谷歌官方 agent 工具，用户指定测试路线）

- **安装**：`googledownloads.cn/android/cli/latest/linux_x86_64/android` 直链
  下载（谷歌中国 CDN 可达），v1.1.17205650，`android update` 确认最新。
- **文档**：developer.android.google.cn/tools/agents/android-cli（.md 直取技巧
  实测有效）。
- **SDK 管理**：`android --sdk=… sdk list` 正确识别已装包（build-tools 37.0.0 /
  platforms android-37.0 / platform-tools 37.0.3）。
- **emulator create small_phone**（两次实测）：emulator 引擎 851.6MB 下载安装
  成功 → system image `android-36.1/google_apis_playstore/x86_64` 解压
  **ENOSPC**。沙箱物理约束：总盘 9.9G，固定占用（仓库+依赖+SDK+emulator 引擎）
  后可用 ~2.4G < 镜像解压需求 ~2.5G+；且新版模拟器启动另需 ~7.2G（data 分区
  6G×1.2 硬性检查，上轮已实测 4 种绕法均被 EncryptUserData 门控拦回）。
  **模拟器 E2E 在本沙箱不可行——如实报告，不伪装**。
- **build 验证**（替代用户已叫停的 jvmTest 路线）：
  `android build --build-working-dir=. -- -PGKD_STORE_FILE=… -PGKD_STORE_PASSWORD=…
  -PGKD_KEY_ALIAS=… -PGKD_KEY_PASSWORD=… assembleGkdRelease`
  → **BUILD SUCCESSFUL in 19m 9s**（签名铁闸+R8+lintVital 全链）。
  产物验证（aapt2/apksigner 实测）：`com.zai.adshield` ·
  versionName 2.1.44/code 97600（构建发起于版本 bump 前，代码已含全部
  v2.1.45 修复；正式发布轮由 release-build.sh 以 2.1.45/97700 出包）·
  签名 SHA-256 `05ada6e3…86f79`（官方 keystore 一致）· v2 方案 ✓。
  CLI 尾部 12s 失败段 = 其自动追加的 `:assembleDebug`（multi-flavor 项目
  无裸 debug 任务），与本次构建无关。
- **analyze 验证**：`android analyze <apk>` → R8 Enabled=true / Full Mode
  true / 混淆率 99.03% / 权限面 23 项全量可见。

## 四、验证与后续

- `MatchInputsTest` 重写：地板节拍/分流/补偿锚三专项（含
  `settledContentFloorExpiryFeedsCompensationDeadlineInHostClockDomain` 新用例）；
  `MatchDeadlinesTest` 注释更新（settledFollowUpMillis）。jvmTest 目标类于版本
  bump 前已全绿（BUILD SUCCESSFUL in 4m11s，17 用例；用户随后指令改走
  android-cli 路线，全量 jvmTest 不再重跑）。
- 诚实声明：模拟器 E2E 未执行（磁盘物理上限，见三节）；真机复验协议同上轮
  报告第十节（A/B 双 APK 5 分钟复跑）。
- 发布链（Release/三清单/cdn/双端）待用户指令——本次仅提交+推送。
