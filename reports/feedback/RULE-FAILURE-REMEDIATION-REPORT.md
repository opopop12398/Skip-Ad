# 规则不生效专项治理报告（微信小程序 / 大麦 / 共性问题）

> 生成：2026-12-19 · 执行依据：任务书七阶段 + skip-ad-project skill §三（诊断）/§3.7（上游对照）/§5.7（反馈闭环）
> 基线：远程 main 22a699c（v2.1.47 已发布）· 修复提交：**4012fc9**（已推送）· 答复脚本提交：b4f6105

## 1. 微信小程序广告不生效的根因

**结论：三层拆解（不混为一谈）**

| 层 | 判定 | 证据 |
|---|---|---|
| 引擎执行链 | **无缺陷** | #3119（v2.1.47 设备）：02:31:16 规则命中→clickCenter→**✅已确认广告消失**——规则开启、评估、匹配、执行全链工作 |
| 点击生效层 | **真实缺陷（本轮修复）** | #3119：02:31:11 首次点击「成功返回」但 🔁广告疑似仍在 → 5 秒后同规则再次命中、第二次点击即成功——**合成点击被 SDK 忽略后无自愈**，用户白等 5 秒 |
| 规则内容层 | **部分广告形态无覆盖（需快照，未修）** | #3124（vivo V2408A）：AppBrandUI00 上 667 小程序组（`[text="广告"]` AND `[text="跳过"]`）+ 本地 v9 插屏/激励组（跳过文案/GDT 结构/vid close）合计 236/257/234 轮 not_matched——**该广告形态无「跳过」文字且 GDT 结构变体**，生态内 667/AIsouler 同组规则同形态（无快照不可编新选择器，红线） |

matches 数组 AND 语义经上游 `RuleSelectorMatcher` 源码确认（每条必须命中，任一 miss 即 null）——667/AIsouler 生态通用写法，非 Skip-Ad 解析缺陷。

## 2. 大麦广告不生效的根因

**结论：点击生效层同族缺陷 + 规则作者明示的特权依赖**

- #3084（realme RMX6699 · v2.1.46）：18:01:09 规则命中（`[vid="homepage_advert_pb"]`）→ clickCenter「成功」→ 0s 内同规则仍命中 3 轮（action_no_effect）→ **114383ms 后才页面切换（广告自然播完）**
- 667 作者在规则 desc 明示：「⚠️该规则需在工作模式中开启[触摸优化]，点击才能生效」——无特权环境时无障碍手势点击被大麦广告 SDK 忽略
- 组级 `resetMatch:'app' + actionMaximum:1`：一次无效点击烧完配额，同次开屏内不再补点——**「规则开了、点了、广告还在」的完整病灶链**
- **引擎与选择器与 GKD 上游逐字节一致**（非 Skip-Ad 独有缺陷；GKD 用户同场景需手动开触摸优化）

## 3. 其他共性问题（本轮反馈扫描结论）

- #3120 Oopz：两次「执行动作·成功」+ 两次「🔁点击后广告疑似仍在」——WebView 开屏同族点击无效
- 朋友圈（#3119 标题提及）：该设备日志**只有开启记录无命中记录**——新版微信朋友圈控件结构漂移（规则够不着），与 v2.1.46 fb200 轮结论一致，需用户快照（无快照不猜结构红线）
- 全量扫描 120 条近期 Issue：微信小程序 not_matched 集中在「新式无文字广告」（激励视频/倒计时型）；**零崩溃零 ANR；引擎评估/调度层健康**

## 4. 规则问题 vs 引擎问题（明确划分）

| 类别 | 判定 | 处置 |
|---|---|---|
| 引擎问题（1 项） | 点击「成功返回」但未生效后**无自愈补点**——上游 GKD 同样没有，Skip-Ad 自有增强机会 | **本轮修复（4012fc9）** |
| 规则内容问题（2 项） | ① 新式小程序广告无覆盖（需快照）；② 朋友圈控件结构漂移（需快照） | 未修——红线约束（无快照不猜结构）；答复已引导拍屏 |
| 非问题（排除项） | 选择器模块（gkd-selector 全模块与上游 v1.13.2 逐字节一致）· 匹配核心 RuleSelectorMatcher 一致 · matches AND 语义一致 · 窗口跟踪一致 · 规则状态机一致 · 包名识别一致 | — |

## 5. 实际修改的文件与代码（4012fc9，3 文件 +108 行）

| 文件 | 修改 |
|---|---|
| `record/EngineActionEffectTracker.kt` | ① `onRetryNeeded` 钩子（@Volatile，默认 no-op）；② Entry.`retryScheduled` 标记——`onObserved` 命中「≥3 轮仍在」时触发（每窗口至多一次，随 `onActionSuccess` 新窗口重置；仅点击系动作；与 60s 日志节流解耦）；③ `resetForTest` 复位钩子 |
| `matching/AndroidMatchHost.kt` | init 块注册回调：三重校验（规则 Ready + 点击系动作 + appId 未变）→ `scheduleFollowUp` 150ms 后一次 `verify` 通道补点评估——**走正常评估链**（状态/配额/冷却照常校验；ActionLimitReached/Cooldown 规则在 queryRules 内自然跳过），非绕过 actionMaximum 的强制点击 |
| `record/EngineActionEffectTrackerTest.kt` | +3 契约用例：每窗口一次 / 功能类跳过 / 日志节流解耦（第二用例首跑实锤 `retryScheduled` 未随窗口重置缺陷并已修——测试驱动发现） |

**保守面（误触防护）**：补点前提 = 同规则仍命中（广告控件仍在屏）+ 状态 Ready；与首次点击同一目标同一选择器，无放宽匹配、无无差别点击；每窗口至多一次，无连点循环；功能类（滑动/长按）不补点。

## 6. GKD 上游对照结论（§3.7 强制流程）

| 文件 | 差异分类 | 结论 |
|---|---|---|
| gkd-selector 全模块 | A（直接继承） | **逐字节一致**（SHA 全量比对）——选择器解析/匹配无缺陷 |
| matching/query/RuleSelectorMatcher.kt | A | 逐字节一致——matches AND 语义同上游 |
| rule/ResolvedRule / RuleExecutionState / RuleGroupCompilation | A | 一致——状态机/配额/冷却同上游 |
| matching/input/ForegroundWindowTracker.kt | A | 一致——窗口判定同上游 |
| record/EngineActionEffectTracker.kt | **C（Skip-Ad 新增）** | 上游无效果追踪体系——修改在自有域 |
| matching/AndroidMatchHost.kt | B（自有修改） | 仅 init 块追加回调注册，主链零触碰 |
| **上游缺失能力（本修复补齐）** | — | GKD 对「点击成功但未生效」无自愈（用户需手动开触摸优化）——本修复为 Skip-Ad 自有增强，不覆盖任何上游代码 |

## 7. 自动化测试及构建结果（全部真实执行）

```
$ ./gradlew :gkd-app:jvmTest --tests "li.gkd.app.record.*" --tests "li.gkd.app.matching.query.*"
BUILD SUCCESSFUL — 61 tests, 0 failures, 0 errors（含 3 个重试钩子新用例；EngineActionEffectTrackerTest 9/9）

$ ./gradlew :gkd-app:matchingRegression --rerun-tasks
BUILD SUCCESSFUL — 23 测试类 204 tests, 0 failures, 0 errors（引擎改动硬要求，强制重跑非缓存）

$ ./gradlew :gkd-android:compileGkdReleaseKotlin（低内存配方）
BUILD SUCCESSFUL（androidMain 真实编译——init 回调注册/标签/签名全验证）

$ bash scripts/secret-scan.sh ✓（提交前）
```

过程实录：首个测试用例 `retryHookFiresEvenWhenLogGated` 首跑 **FAILED**（`retryScheduled` 未随新窗口重置——真实语义缺陷被测试当场抓住）→ 修复后全绿；androidMain 首编译 **UNRESOLVED_LABEL**（lambda 赋值标签问题）→ 显式标签修复后过；沙箱 SDK 目录曾被系统回收 → 重装后复验。

## 8. 真机验证情况

**BLOCKED（沙箱无真机）**——需真机确认：① 大麦开屏补点实际效果（手势第二次是否被 SDK 接受）；② 小程序补点时序（150ms 延迟是否足够）；③ 补点在高频误触场景的稳定性（自动化已覆盖保守面：配额/冷却/每窗口一次）。修复随下一版发布后以 #3084/#3119/#3120 用户回访验证（proxy 指标：action_no_effect 后的 90s 内同 eventId 二次 action_performed）。

## 9. Git 提交与远端推送结果

| 项 | 值 |
|---|---|
| 修复提交 | `4012fc9`（fix(engine) 无效点击自愈补点）|
| 答复脚本提交 | `b4f6105` |
| main 推送 | `22a699c..b4f6105`（两次快进，无 force push）——远端 HEAD `b4f6105` 已核验 |
| extras 推送 | `74b8272...9a9c1b0`（fonts 20 件字节级一致 + replies 144 设备文件；GitHub API + jsDelivr 双通道 200） |
| 反馈闭环 | #3119、#3120 已答复（2/2 HTTP 201，针对性内容非模板）；replies 数据再生成验证 |
| APK | **不发布**（任务书第七节：不未经验证就发布/宣称解决——修复随仓主版本节奏发布后真机验证） |
| Gitee | 未动（无凭据，不伪造） |
| 安全 | 已推送提交/工作区//tmp 全表面零令牌泄漏 |

## 10. 尚未解决的问题（证据缺口如实列出）

| 问题 | 缺口 | 下一步 |
|---|---|---|
| 新式小程序广告（无「跳过」文字、GDT 结构变体）规则覆盖 | **需要用户快照**——GKD 快照服务为 SPA 无公开数据端点；667/AIsouler 生态同盲区 | #3119/#3124 答复已引导音量下键拍屏；快照到达后按 VendorSplashRules 批次合入 |
| 朋友圈广告控件结构漂移 | 同上（#3119 设备日志只有开启记录无命中记录） | 同上 |
| 补点真机效果 | 沙箱无真机 | 随下一版发布 + #3084/#3119/#3120 回访（action_no_effect→二次 action_performed 代理指标） |
| 大麦根治（不经补点的一次成功） | 667 作者明示需触摸优化——特权服务入口 v2.1.42 已在（功能页直达），引导面 | #3084 此前答复已引导；补点作为无特权环境的自动兜底 |
