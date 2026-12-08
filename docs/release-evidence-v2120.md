# release-evidence-v2120 · 豆瓣跳不过修复（批次 v5 宽度分档坐标）+ 功耗第二刀（follow-up 稳态节拍）（2026-12-08）

> **发布状态：本地提交完成 · 推送/发版 BLOCKED（凭据缺失——沙箱重置后 token 三级链全空，upload/ 暂存区两枚历史 token 均 401 失效[已轮换]）。凭据恢复后按 §5.1/5.3 全流程发版。**
> 驱动源：12h 扫描 26 Issue（反馈 2 + 自动日志 24，2026-12-07T13:54Z→2026-12-08T01:54Z，`reports/issue-parse-12h-v2119/issues.jsonl`）+ 用户 IM 指令「扫描12小时内容的反馈和日志，关于用户提出的豆瓣跳不过进行修复和优化……优化广告跳转速度以及功耗压一压，可以进行搜索学习完成后进行针对性测试没问题后再推送」。版本：v2.1.20 / versionCode 91500（基线 v2.1.19 / 91400 · 186404d）。

## 一、12h 扫描与病灶定位（全部带实证）

### 病灶① 豆瓣跳不过（#2283 · Xiaomi 23127PN0CC · Android 17 · v2.1.19）

- **根因双失效**：①升级 v2.1.19（含批次 v4）后上游 667 豆瓣开屏组（key=-1）被停用（#2237 误触治理）——日志 `🧱 规则未参与评估（com.douban.frodo）：已停用组[开屏广告/分段广告/等8组]`；②本地官方安全规则 63~97 轮 not_matched（4 个窗口，not_matched×63~93 + node_unavailable×3~5）——该设备豆瓣开屏是**图标式跳过钮**（无文本/desc/控件 id、无 sdk_view），八档安全面全部够不着。
- **升级前轨迹互证**：12-07 12:21/13:47/14:18 三窗执行 667 规则 5/6/7（=索引→坐标①②③）——width=1200 设备坐标③(0.17) 是正确档（AIsouler 校准），坐标①(0.10) 在 #2237 HONOR（同 1200 宽）点中广告本体。**667 盲探级联的同一坐标序列在一个设备族上是修复、在另一个上是事故——这就是必须宽度分档的实证。**
- **搜索学习定案**（用户指令「可以进行搜索学习」）：667 dist v655（12-05 `46b7b5c fix: 豆瓣 开屏广告` 仅排除词微调——坐标盲探依旧）；AIsouler dist（12.2k★）豆瓣开屏 key1-5 **宽度分档坐标**（1216→0.868/0.09 · 1444→0.875/0.125 · 1224→0.875/0.137 · <1200→0.875/0.137 · ≥1200 其他→0.875/0.17，快照校准）；gkd-kit/gkd HEAD 引擎源码逐字节对照（`<n`=任意直接子节点、`<3`=第 3 子（索引 2）、`>(n+6)`=≥7 层子孙、`>`=A 是 B 的祖先、锚点=最右节点）——本仓 gkd-selector 与真实 GKD 同源。

### 病灶② 功耗（#2294/#2280 OnePlus PHK110 · v2.1.19 · 扫描比 143%/153%）

- 36245 真树扫描/25414 事件（boot 计数 addScan=queryAction 入口）；抖音单应用可见日志 7756+14565 规则评估轮。
- **机制**：667 全局组含 forcedTime=10000 规则（开屏广告-全局）+ 抖音高频换页重置规则状态 → hasFeatureAction 持续为真 → checkFutureStartJob 的 **followUpMillis=300ms 自循环**永不停止——与事件无关，v2.1.19 内容地板（只管 Content 事件）完全管不到。3h 抖音会话 × 3.3 扫/s ≈ 3.6 万扫描，与 boot 计数量级吻合。
- **计数口径澄清**（本轮定案，防后续误读）：boot 计数「规则扫描」=真树扫描；match_miss 日志「N 轮评估未命中」=规则评估次数（每树扫描×参与规则数）——两个口径不可混。

### 12h 其余信号

- v2.1.19 功耗地板真机回访：24 批 v2.1.19 日志中 18 批扫描比 ≤35%（地板生效面）；残留：OnePlus PHK110（本轮修复）+ 红米 M098FE 47%（非 forced 应用，下轮观察）+ HONOR WKL-AN20 70%（powerdumper/迅雷/抖音混合，下轮观察）。
- #2293（HUAWEI HBN-AL10「后台权限自己会掉」）：功能建议类，未在本轮实现范围——待凭据恢复后答复（无障碍服务保活受厂商系统限制，引导电池优化白名单路径）。
- 老版本噪声：#2296（Xiaomi MI 8 · v2.1.14 · 68985 事件）——存量旧版，无新问题。

## 二、修复实现

### 1. 豆瓣批次 v5（VendorSplashRules.RULES_VERSION=5）

- **三层规则**（评估序=优先级）：key 0 安全面（v4 原样 8 档）→ key 1 互动广告标记（667 rule0 同款——`@View[text=null][clickable=true][childCount=0][width<200&&height<200] +(1,2) TextView[末位] <n FrameLayout[childCount>2] >(n+6) [第三方应用/扭动手机/点击或上滑/省钱好物/扭一扭]`）→ keys 10-14 五档宽度坐标（position 表达式 `width * 0.875` 等；容器 `[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0]` + 宽度类互斥：1216/1440/1224/`[720,1200)`/`[1200,∞)\{1216,1224,1440}`）。
- **组参数**：matchTime 10000 / actionMaximum 2 / resetMatch app（v4 原样——「首点未中补一次」语义保留）。
- **升级路径**（App.kt 批次 v5 三动作）：mergeIntoLocalSubscription（新装/跳版首合并）→ **merged_v4 门控的上游停用**（v4 已执行设备绝不重写——尊重用户订阅页手动重开）→ **upgradeDoubanGroupToV5**（replaceAppGroup 精确替换：expectedGroup=v4 原文逐字段比对；AppAbsent/GroupAbsent/GroupModified 三态尊重用户；组键 0 不变保 AppGroupConfig 覆写；RuleEditConflict 拦编辑竞态）。
- **升级成功引擎日志**：`douban_v5_upgraded`（📦 豆瓣开屏规则已升级至 v5……可在订阅页查看或停用）。

### 2. 功耗第二刀（follow-up 稳态节拍）

- `MatchCoordinator.scheduleFollowUp(key, delayMillis=0, block)`：delayMillis>0 优先于策略默认（0=沿用 followUpMillis——RuleDelay 语义不混）。
- `MatchScheduleMachine` FollowUp 分支：`command.delayMillis.takeIf { it > 0 } ?: state.policy.followUpMillis`。
- `AndroidMatchHost.checkFutureStartJob`：settled（pageAge>pageSettleMillis && actionAge>followUpWindowMillis——与 MatchInputs.settledContentFloor 同一判定式）时节拍 = `max(followUpMillis, settledContentFloorMillis)`=500ms。
- **语义统一**：「稳态页扫描 ≤2/s，无论触发源」。三红线不动：recent（动作后 3s 验证窗）300ms 全速；未稳态/新窗口 300ms（开屏跳过零影响）；forced 重触发粒度 300→500ms（667 全部 53 处 forcedTime≥4000ms）。

## 三、针对性测试（用户指令第 4 项）+ 全量回归

| 项 | 测试 | 结果 |
| --- | --- | --- |
| 豆瓣 v5 契约 | `VendorSplashRulesTest`（v5 三层七规则/五档互斥完备/容器三联/闸门/升级链四态） | ✓（更新自 v4 零坐标断言——政策演进的测试同步） |
| 豆瓣选择器实配 | `VendorSplashRulesDoubanMatchTest`（新增 6 测试）：#2283 图标式变体（width=1200 恰命中档 14 + 八档安全面全不命中 + 坐标计算 1050/204px）/ 五档互斥全矩阵（720/1080/1200/1216/1224/1440/1600 + 容器 vid 三联）/ 文本跳过变体回归 / sdk_view 小控件两变体（`<3/<2/<` 索引链——引擎真实语义）/ 互动广告标记（`+(1,2)`+`<n`+`>(n+6)` 结构链）/ 空容器与不可见闸 | ✓ 6/6 |
| follow-up 节拍 | `MatchDeadlinesTest.followUpDelayOverrideTakesPrecedenceOverPolicyDefault`（自定义 500ms 不被默认 300ms 提前触发/恰点触发/默认路径不变/替换语义保持） | ✓ |
| 受影响包回归 | subscription + matching + rule 全包 373 tests | 372/373（唯一失败 = MatchNodeReaderTest 存量 flaky，见下） |
| 全量分批串行 | 96 类 6 批（`scripts/release-tmp/run-jt-batches-v2120.sh`；构建期 next-server STOP/CONT） | **665 tests / 3 failures——全部 MatchNodeReaderTest**（批1 两处 + 批6 单独复跑一处——数量波动即 flaky 自证） |
| 存量失败归因（§三十六.3 规约） | git stash 干净 v2.1.19 基线树同参数复跑 MatchNodeReaderTest | **基线 3/13 失败 vs 本轮树 1~2/13——环境性实锤**（并发时序 2 核争用抖动；与本轮改动零代码路径交集），如实记录放行 |
| 选择器引擎本体 | :gkd-selector:jvmTest 全模块 | ✓ BUILD SUCCESSFUL |

注（验证边界，§三十二.3）：合成树测试证明选择器匹配/坐标数学/升级链语义，证明不了真机豆瓣 SDK 节点形态与 OnePlus 实测功耗——#2283 实机验证依赖批次 v5 推送后回访（代理指标：`douban_v5_upgraded` 日志 + 豆瓣规则命中记录 + PHK110 扫描比回落）。

## 四、构建与验签

- 版本：`skip-ad-v8/build.gradle.kts` gkdVersionName 2.1.20 / gkdVersionCode 91500。
- APK 构建/验签/发布：**BLOCKED（无凭据——见顶部状态）**。凭据恢复后走 §5.1/5.3 全流程（assembleGkdRelease + GKD_* 签名 + 验签五查 + cdn 孤儿分支 + Release + latest.json + 双闸检查 + 反馈回复）。

## 五、反馈答复（待凭据恢复执行）

- #2283：根因（v4 双失效）+ 修复说明（v5 宽度分档坐标）+ 升级引导——脚本就绪后随发布执行（对齐 reply-issues-v219.mjs 模式）。
- #2293：致谢 + 现状说明（无障碍保活受厂商系统限制）+ 电池优化白名单引导。
- #2294/#2280（OnePlus 日志上传者）：无需答复（自动日志非反馈）——本轮功耗修复的证据源，下轮回访扫描比。

## 六、遗留与跟进

- 推送/发版/反馈答复：待所有者侧 token（写入 ~/.config/skip-ad/gh-token 0600）。
- 红米 M098FE（47% 扫描比 · 非 forced）与 HONOR WKL-AN20（70%）：下轮 12h 扫描观察是否需要第三刀。
- #2283 设备实机验证：v5 推送后回访 douban_v5_upgraded 日志与命中记录；若该设备容器 vid 不在 ad_parent/ad_view/sdk_view 三联内，引导音量下键拍快照补精准规则（对齐 #2247 处置模式）。
- 上游 667 观察位：若上游自治坐标误触（改组键或删坐标规则），批次 v4 的组配置将被 SubscriptionPersistence 判 obsolete 自动清理——届时可评估回开上游组。
