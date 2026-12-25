# 版本变更记录：v2.1.74（正式版）→ v2.1.76（正式版）

> 对比基线：`origin/main` = `53f00147`（v2.1.75 发布后证据档提交；线上正式清单为 v2.1.74/100600）
> 对比目标：v2.1.76 正式版（versionName 2.1.76 · versionCode 100800）
> 迭代范围：`53f00147..ed1e3a60`，共 **9 个提交**（含 v2.1.75 召回回退 1 个 + v2.1.76 修复 8 个）；正式发布在其上追加发布提交（版本三件套 / 发布说明 / 差异档 / CHANGELOG）与 dist 提交（正式 APK / 双清单 / README）
> 合并关系：merge-base = `53f00147`，`test/v2.1.75-iteration` 对 `main` 为干净快进（fast-forward）

---

## 一、版本线概览

| 项目 | v2.1.74（线上基线） | v2.1.76（本次发布） |
| --- | --- | --- |
| versionName | 2.1.74 | **2.1.76** |
| versionCode | 100600 | **100800** |
| 包名 | com.zai.adshield | com.zai.adshield（不变） |
| 签名证书 SHA-256 | `05ada6e3…8e6f79` | `05ada6e3…8e6f79`（不变） |
| 发布性质 | 正式版（2026-12-24） | 正式版（2026-12-25，快照规则与微信适配修复版） |
| 规则版本 | 13 | 14（v2.1.75 合并）+ 微信朋友圈 v16 / 小程序 v11 |

---

## 二、逐提交变更记录（9 个，按时间升序）

| # | 提交 | 类型 | 变更摘要 |
| --- | --- | --- | --- |
| 1 | `515297df` | 召回 | 召回 v2.1.75（朋友圈仍不跳过）：清单回退 v2.1.74、README/CHANGELOG/证据档召回声明 |
| 2 | `6fda0a6a` | 修复 | 朋友圈「广告 ⌄」截图识别兜底（空节点树）——像素定位胶囊 + 两层弹层自动点选 |
| 3 | `fabd0b02` | 修复 | 截屏间隔 ≥1.1s 避开系统 takeScreenshot 限频 |
| 4 | `562a1104` | 修复 | 手动启用无障碍不再被服务自禁用（小米 18 Pro 开关自动弹回） |
| 5 | `1c5c5c87` | 修复 | 快照规则不再绑定创意文案/素材几何（易校园规则不触发根因） |
| 6 | `0945c2e5` | 修复 | 快照规则生效保障 + 点选精度增强（禁用/旧快照节点可点、同边界特征优先、落点准星） |
| 7 | `f10d5438` | 修复 | 快照规则优先评估（order=-1000000）并修复根节点不可用静默跳过 |
| 8 | `82df7e30` | 修复 | 对照参考实现补齐快照规则生效链路与反馈日志准确性（priorityTime 分层、重拍更新、超时不记未命中、按页面分窗） |
| 9 | `ed1e3a60` | 修复/提速 | 微信朋友圈窗口栈真实树（隐藏 getWindowInfos）+ v16 四规则；小程序 v11 提速；单轮单动作防双点；v2.1.75 全部内容（手动规则+强制坐标、六档模板 anyMatches、反馈去重）保留 |

> 正式发布追加：发布提交（版本三件套 / 发布说明 / 本差异档 / CHANGELOG）→ dist 提交（官方签名四闸 APK 归档 / 双清单 / README）→ 发布证据档。

---

## 三、关键问题闭环

| 问题 | 根因 | 修复 |
| --- | --- | --- |
| 新增快照开启后不执行 | 学习规则默认 order=0 排最后，且厂商 priorityTime 规则抢占前置，根节点 1s 过期后饿死；source 为空壳时 RootUnavailable 直接跳过 | 本地学习/自建规则 order=-1000000 并优先于厂商 priorityTime；priorityRules 分层；guardInterrupt/调度保留；根不可用补读 root；空壳 source 回退真实根 |
| 重拍/换点叠出重复规则双点 | 每次保存生成新 id/组，重叠规则同轮各点一次 | 同一语义目标（含根节点开屏换落点）原地更新旧规则；引擎一轮只提交一个成功动作 |
| 微信朋友圈仍不跳 | rootInActiveWindow 空壳 + 公开 getWindows 过滤被屏蔽窗口；v15 短文案兜底与广告入口重叠双点、缺直接关闭独立规则、未优先评估 | 隐藏 getWindowInfos + 顶层内容窗口根；v16 四规则对齐、去重叠、补直接关闭、本地优先评估；仍无法稳定跳过的形态明确标注属上游订阅源尚未实现 |
| 小程序跳过慢 | 规则排在微信大量 priorityTime 慢规则之后；进入容器无短窗快扫；首击失败重试 1s | v11 本地优先 order + 2.5s/220ms 短窗快扫 + 首击失败 300ms 重试 + 隐藏窗口真实树 |
| 日志误报 176 轮未命中 | MatchTimeout 等非未命中状态计入；窗口按应用混算开屏/首页；样本取到厂商规则 | 过滤非未命中状态、按应用+页面分窗、本地规则样本优先并显示可读组名 |

---

## 四、文件变更统计

- 源码：`SnapshotLearning.kt`、`GkdRuleDocument.kt`、`LearningRuleStore.kt`、`LearningPages.kt`、`LearningRuleForm.kt`、`ForegroundRuleSnapshot.kt`、`RuleQuery.kt`、`ResolvedRule.kt`、`MatchCoordinator.kt`、`A11yQueryContext.kt`、`AndroidMatchHost.kt`、`A11yService.kt`、`EngineMatchMissRecorder.kt`、`SubscriptionPatches.kt`、`VendorSplashRules.kt`、`CustomRules.kt`、`App.kt`
- 测试：`SnapshotLearningTest.kt`、`LearnedRuleRuntimeTest.kt`、`SnapshotDeviceSimulationTest.kt`（纯 JVM 模拟真机）、`WechatAdSimulationTest.kt`、`ForegroundRuleSnapshotTest.kt`、`RuleQueryTest.kt`、`EngineMessagesTest.kt`、`VendorSplashRulesTest.kt`、`VendorSplashRulesV14Test.kt`、`VendorSplashRulesWechatMomentsMatchTest.kt`
- 发布文档：`docs/CHANGELOG.md`、`docs/release-notes-v2.1.76.md`、本文件、`docs/release-evidence-v2176.md`
- 产物：`dist/adshield-v2.1.76.apk`、`update/latest.json`、`skip-ad-v8/update/latest.json`、`README.md`
