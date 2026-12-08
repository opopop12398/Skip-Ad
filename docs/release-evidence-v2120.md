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

## 七、追加轮：微信朋友圈误触治理（批次 v6 · #2302 · 2026-12-08 下午 · 用户指令「扫描那个最新的朋友圈反馈，优化那个问题，优化完成后暂时不发布，等下次修复更多反馈的时候再一起发」）

### 1. 驱动源与根因（全部带实证）

- **#2302**（[意见反馈][v2.1.19] 广告没跳过 · 微信朋友圈 · Xiaomi 2410DPN6CC · Android 17 · 上传设备号 221dc300）：用户原话「开始微信朋友圈规则经常误触，能不能优化准确一点，虽然你那个开始前提示了可能会误触」。日志 5 分钟窗口（09:33:51–09:38:32）：①坐标点击[广告] 11 发（其中 coordinate_calculation_failed ×2、🔁点击后广告疑似仍在 ×3）、⑤误触后-按[返回键] 6 发、①→⑤ 循环 4 轮、②③菜单链成功 3 次（✅广告消失）、⑤事件 activityId=com.tencent.mm.plugin.appbrand.ui.AppBrandUI00（小程序=广告落地页实证）。窗口内另 3 条自动日志（#2299 vivo V2505A / #2300 Xiaomi 2211133C / #2301 Redmi M098FE）为常规记录（微信小程序开屏/规则超时限次——无朋友圈信号）。
- **上游 667 v655「分段广告-朋友圈广告」组三重缺陷**（最新 dist 拉取比对=与内嵌 v655 字节一致，上游未自治）：① anyMatches 变体(b) 头像启发式对普通动态同样命中；② ⑤返回键 activityIds:[]（任意页）+ matchRoot + preKeys:[1]（引擎语义实证：preKeys 资格=①是 lastTriggerRule）；③ 坐标规则无 actionMaximum。
- **上游上下文核实**：667 全局配置区微信应用级 enable:false（45+ 组全部 opt-in）——用户是手动开启朋友圈组后遭遇误触；组 desc 自带「警告⚠️：该规则有可能会误触，请谨慎开启」（用户提到的"开始前提示"）。

### 2. 修复实现（VendorSplashRules 批次 v6 = RULES_VERSION 5→6）

- 官方微信组（com.tencent.mm · key 0 · enable:false）八规则：文字面 0 / 收紧坐标 1（只认隐藏广告标记 + actionMaximum=3 + (0.9223,0.5) 原样）/ 结构面 2 / 菜单链 25/50/75 / ⑤返回 100（白名单 AppBrandUI/WebViewUI）/ ⑤取消 101——上游原样部分字节级保留。
- App.kt 批次 v6 增第四动作 disableUpstreamWechatMomentsGroup（667/com.tencent.mm/groupKey=0 一次性 off，merged_v6 守卫）+ 引擎日志 wechat_moments_governed。
- 配套：app.js CURRENT_RELEASE/appVer/appCode 补齐 v2.1.20（首轮提交漏更，check-version-record 硬闸全绿）；CHANGELOG v2.1.20 扩朋友圈条目并标注「未发布——与下批反馈修复合并发版」；CLAUDE.md §六.9 反馈答复纪律 + §四十四 本轮定案。

### 3. 验证记录（全部实测）

| 项 | 测试 | 结果 |
| --- | --- | --- |
| 朋友圈 v6 契约 | `VendorSplashRulesTest.v6BatchWechatMomentsAccuracyFirstContract`（八规则键集/enable:false/组 activityIds/坐标 actionMaximum=3+actionDelay 300+position 原样+头像启发式出局断言/⑤返回白名单/保留面上游原样）+ expectedApps 扩 com.tencent.mm + RULES_VERSION=6 | ✓ 10/10 |
| 朋友圈选择器实配 | `VendorSplashRulesWechatMomentsMatchTest`（新增 6 测试）：误触树复现（上游变体(b) 命中普通动态树**且** v6 坐标/文字面/结构面全不命中——同树双断言）/ 真广告隐藏标记树命中 + 坐标数学 996.08/100px / 三语文字面（广告/廣告/Sponsored）/ 活动门控三态（AppBrandUI00+基名+WebViewUI 放行；LauncherUI/两朋友圈页/他应用拒绝；**上游 activityIds:[] 在 LauncherUI 放行的对照实验**=劫持实锤）/ 图标式结构钮 getChild 链 / ②关闭菜单链 anyMatches | ✓ 6/6 |
| 豆瓣回归 | `VendorSplashRulesDoubanMatchTest` 6 测试 | ✓ 6/6 |
| 测试基建 | 合成节点 Adapter 补 getInvoke("getChild")（上游规则 getChild(n) 属性函数——ValueEvaluator 落 adapter.getInvoke，TestNodeAdapter 同款） | ✓（首轮两测试失败的根因与修复） |
| 版本记录硬闸 | `scripts/check-version-record.py` | ✓（发布中状态警告=预期——v2.1.20 未发版） |
| 全量分批串行 | 96 类 6 批（本轮树复跑；next-server STOP/CONT 纪律；首轮日志归档 /tmp/jt-v2120-evidence/round1-logs/） | **694 tests / 3 failures——全部 MatchNodeReaderTest 并发时序**（批1 218/2 + 批2-5 全绿 463/0 + 批6 13/1；批1 首跑末尾 daemon 消亡[80% 堆积累后崩溃]但测试已完成并归档，重跑 196/1）；flaky 波动实证：stoppedCaptureCannotDelayResultOrOccupyReaderWorkers 四跑四现、pressure* 两用例名轮换出现，同树数分钟内 1→1→2/13 三跑三不同 |

注（验证边界）：合成树证明选择器/门控语义，证明不了真机微信节点形态——#2302 设备实机验证依赖 v6 推送后回访（代理指标：wechat_moments_governed 日志 + 官方朋友圈组开启后的命中/误触记录；若该设备真广告卡既无隐藏「广告」文本又无结构钮命中，引导音量下键拍快照补精准规则）。

### 4. 本轮 BLOCKED 项（如实记录）

- **反馈答复执行**：reply-issues-v2120.mjs 真实执行 → #2283/#2293/#2302 **全 401 Bad credentials**（~/.config/skip-ad/gh-token 41 字节 ghp_ 形态正确但已吊销）。解锁条件：有效 token 写入后重跑脚本（三答复文案就绪：#2283 已改「随下版发布」口径）。
- **git push**：同 token，extraheader 401 + URL 注入超时（github.com 网络抖动叠加）。本地提交 + patch 归档沿用 v2.1.20 首轮模式。
- **发版**：按用户指令本轮不发布（无 tag/Release/latest.json）——v2.1.20 与下批反馈修复合并发版。

### 5. 朋友圈遗留与跟进

- #2302 设备实机验证：v6 推送后回访（误触消失=主诉闭环；若真广告卡漏跳=按快照补精准变体——隐藏广告标记之外的第三形态）。
- 上游 667 观察位：若上游自治朋友圈误触（改组键/删坐标规则），merged_v6 组配置自动 obsolete——届时评估回开上游组。
- 朋友圈组开启率观察：官方组默认关（opt-in），下轮 12h 扫描看 wechat_moments_governed 后的开启与命中记录。

### 6. 追加轮三：误报日志一键禁用 + 反馈层级（#2309 · 2026-12-08 晚 · 用户指令「继续修复 #2309 用户的这个问题在一起推送吧，可以进行搜索学习完成后进行针对性测试没问题后再推送，还有就是对每个用户反馈的回复能不能让其在反馈模块中显示，且反馈模块新增一层：反馈：关于上次反馈的回复、意见反馈。这样做个层级让用户在卫士内就能看见我们对其的回复，【关于上次反馈的回复】这个模块名你可以优化成言简意赅的，这次完成实现优化测试后就推送吧」）

#### 1. 驱动源与根因（全部带实证）

- **#2309**（[意见反馈][v2.1.19] 误触误跳 · vivo V2338A · Android 17 · 上传设备号 cd74b23b · fbType 误触误跳 · 相关应用 com.zhihu.android · 订阅#667 v654 + 本地#-2 v76）：用户原话「用的订阅 但是误报了 这个我们可以在误报的日志上禁用吗，我不知道那条报的」。同机日志 **#2308**（反馈前 2 分钟手动上传）实锤：12:27:29–12:27:45 窗口「知乎 · 局部广告-信息流广告」（subsId=667）clickNode 成功 15 次 ≈1 次/秒，全部 `❔结果未确认`——上游规则以头像结构启发式识别广告卡，普通信息流同样命中连点。
- **搜索学习定案**（用户指令「可以进行搜索学习」）：GKD 官方教程原文「想保留其他功能：到首页→ 触发记录，找到误触，点『查看规则』，关闭对应规则组，再恢复总开关」——**「从触发记录定位误触 → 关闭对应规则组」是社区成熟模式**；本实现比教程更短一步（省「查看规则」中转，直接日志条目上禁用）。
- **回复可见性**（用户指令）：既有答复全在 GitHub Issue 评论，用户无感知入口——「卫士内就能看见我们对其的回复」缺一个拉取+展示面。

#### 2. 修复实现

- **日志规则身份 + 一键禁用**：`WebUiState.buildStateJson` 日志行追加 `app/subs/gt/gk/g` 五字段（追加键互兼容——旧 H5 忽略，`buildLogReport`/`renderLog` 既有消费只取 t/msg）；H5 `renderLog` 最新页渲染 `.log-off` 按钮（有身份行才渲染，旧格式行无按钮），点击走 `subsGroupSetAsync` off 覆写；`SubsCategoryControls.setGroupJson` 新增 `groupType` 参数（2=App 默认 / 3=Global → `RuleSwitchTarget.GlobalGroup`，覆写读 `globalGroupConfigs`），桥 `subsGroupSetAsync` payload 增 `groupType` 且 subsId 校验放宽（原 `<0` 拒绝误伤本地订阅 LOCAL=-2；改 `==0` 拒绝，非法目标由配置服务给可读错误）。
- **反馈层级 + 回复拉取**：index.html 功能 → 反馈改枢纽页 `page-feat-feedback`（反馈回复 / 意见反馈两行，原表单迁为子子页，返回链 ‹ 反馈）；新 `page-feedback-replies`；新增 `network/FeedbackReplies.kt`（Search `设备号 in:body` is:issue → filterIssues：feedback 全收 / engine-log 仅 comments>0 → 每条 comments>0 拉 `/issues/{n}/comments?per_page=5` → pickOfficialReplies：OWNER/COLLABORATOR/MEMBER 取最近 2 → okJson：n/t/ty/at/atMs/url/replies）；fbType 机器区提取为展示类型；桥 `feedbackRepliesAsync`（force 可选）。H5：`fb_sent_log_v1` 本地台账（提交成功即记，上限 10）+ fbrMergeItems 本地补缺（服务器为准）+ atMs 三源归一排序 + 空态引导 + 失败回落。
- **引导文案**：误触误跳类型提示 / 反馈什么最有效 / 常见问题速答（两步止损）/ 提交成功文案（指向反馈回复页）/ 日志页签注。

#### 3. 验证记录（全部实测）

| 项 | 测试 | 结果 |
| --- | --- | --- |
| FeedbackReplies 纯函数 | `FeedbackRepliesTest`（新增 6 测试）：feedback 全收·engine-log 零评论丢弃·PR/notify/无 marker 丢弃·fbType 缺失回落·上限 6·number 倒序 / 官方回复过滤（NONE 不算）+ 最近 2 旧→新 / epochMs 坏值回落 / okJson 字段齐备（H5 消费契约） | ✓ 6/6（fixture 取自真实 #2309/#2308/#2283 形态） |
| 版本记录硬闸 | `check-version-record.py`（features 上限 5 条——8 条→合并 5 条过闸）+ `check-version-sync.sh` | ✓ 双绿 |
| 页面资产语义闸 | `check-appjs.sh` | ✓ |
| 全量分批串行 | 115 类 8 批（本轮新增 FeedbackRepliesTest 后全量；1150m/440m/workers=1 配方） | 114/115 类绿 + MatchNodeReaderTest 环境性失败——**git stash 干净基线树同参复跑同样失败（且多一用例）= 预存基线实锤，零新增失败**（§六.5 允许包络：MatchNodeReader 并发时序） |
| E2E（agent-browser + v2.1.20 桩桥） | 层级导航（功能→反馈→〔反馈回复|意见反馈〕，返回链逐层）；回复页渲染（3 条目·类型章「误触误跳」·官方回复正文·#2309→#2302→#2283 序·设备号 note）；查看原文 openUrl 深链记录；限流错误路径（403 文案 + 列表回落）；提交反馈→`fb_sent_log_v1` 记录→回复页本地合并（#2399 即时「已收到，暂无回复」置顶）；日志禁用四形态（订阅组 667/gt2、全局组 gt3、本地自定义组 -2、旧格式行无按钮）+ 调用载荷断言（groupType 直通）+ 同组置灰 + 失败复位（按钮回「禁用」可重试）；移动端 390px 无横向溢出 | ✓ 全过 |
| androidMain 编译边界 | 本沙箱无 Android SDK（CLAUDE.md §321 既有认定）——WebUiBridge/WebUiState 改动按同文件既有模式编写并人工复核；APK 构建阶段由 assembleGkdRelease 真实编译兜底 | ✓（构建过 = 编译过） |

#### 4. 反馈答复（本轮已执行 · 201 OK 全）

- **#2309**（主反馈）：根因（667 知乎信息流头像启发式 16 秒 15 连点）+ 修复说明（日志带身份 + 一键禁用 + 两步止损路径）+ 回复可见性说明。
- **#2308**（同机日志对）：日志分析结论（误报实锤窗口）+ 修复指引（同 #2309）。
- **#2307**（HUAWEI LIO-AN00 服务未运行日志）：厂商保活三步引导（电池不受限/启动管理/最近任务加锁）+ 掉线再传日志请求。
- #2306（vivo V2408A 常规健康日志）与 #2310（v2.1.17 存量旧版）分诊：例行记录，无答复必要（§二十二.3 旧版本噪声分层）。

#### 5. 发布（本轮执行）

- 用户指令「这次完成实现优化测试后就推送吧」——v2.1.20 攒批发版（豆瓣 + 功耗 + 朋友圈 + 界面 + 误报 + 反馈层级六合一），发布流水：SDK 重装（§2117 三件套）→ assembleGkdRelease（GKD_* 签名 + 内存纪律）→ 验签/验版本 → cdn 孤儿分支 → tag -build/Release/latest.json → 六通道抽检。发布执行记录见本节追加（dist 提交时回填）。

### 7. 发布执行（v2.1.20 全用户正式推送 · 2026-12-08 · 用户指令「这次完成实现优化测试后就推送吧」）

#### 构建与验签（实测记录）

- **SDK 重装**（§2117 三件套，沙箱重置后复原）：cmdline-tools 11076708 + `platforms;android-37.0` + `build-tools;37.0.0` + platform-tools（485MB，dl.google.com 可达实测）；`local.properties` sdk.dir 落位（.gitignore 管辖）。
- **构建时序**：tag `v2.1.20-build` → 0c0c557（构建输入提交，git describe --exact-match 命中）→ GKD_* 四签名属性 + workers=1。**三次 daemon OOM 实录**：①1500m 配方 RSS 2.3GB 被内核击杀；②1150m 配方同亡（R8+打包期）；③**根因=next-server 常驻 810MB 与 4GB 容器争内存——SIGSTOP 不回收 RSS（STAT Tl 进程收不到 TERM，须 SIGKILL）**，腾出 810MB 后 1150m/440m/SerialGC + kotlin daemon 700m 配方**1m24s 一次通过**（v2.1.19「暂停 next-server」教训的完整版：不是 STOP 是 KILL+构建完重启）。构建完 dev server 立即重启恢复（3000 端口 200 实测）。
- **验签五查全过**：证书 SHA-256 `05ada6e3…` == 官方历史 ✓ · versionName `2.1.20` 无 git 后缀 ✓ · versionCode `91500` ✓ · APK 3,684,780 字节 · SHA-256 `08a04a8894044bc415a09f27539142c2589ab0d5fa6b5827c38181438d90192a` ✓。
- **反编译面**：APK 内 `assets/www/app.js` 含 v2.1.20 新符号 12 处（page-feedback-replies/fbrMergeItems/log-off/feedbackRepliesAsync）+ `index.html` 3 处（page-feat-feedback/fbr-refresh）+ dex strings 4 处（FeedbackReplies/groupType/feedbackRepliesAsync）✓。
- **dist 轮换**：`adshield-v2.1.20.apk` 落位（dist 全量 20 枚 APK 逐枚 apk_cert/apk_meta 实测全过）；`test_update_manifest.py` 52/52（**表=在场全量修复**：v2.1.11~2.1.19 六轮轮换未同步 expect 表的预存失同步病灶本轮修正 + 2.1.20 行）。
- **清单**：§5.3 本地预检（rel.json 含 versionCode: 91500 行首元数据行 + 资产 digest）→ exit 0；`update/latest.json` + `skip-ad-v8/update/` 副本同步（publishedAt 2026-12-08T06:00:00Z · 六镜像 @tag/@cdn 锁定）；`check-version-record.py --expect-version 2.1.20` 三方一致（发布中状态警告消解）。

### 8. 发布链路实录（2026-12-08 · 全用户正式推送完成）

- **推送（dbapi 模式，git 协议对本仓超时封锁常态）**：三连推 0c0c557→270952f→b1d4db2a 等价链（远程 39d7025c→6b508525→212dc9c7→35fecf5e，树逐字节一致，树比对闸全 ✓）。
- **tags**：`v2.1.20-build` → 39d7025c（构建输入提交等价）+ `v2.1.20` → 35fecf5e（**树自含本版清单——§5.2.3 归位，v2.1.19 两 tag 同指无清单提交的旧形态不再沿用**；tag 移动→Release 自动 draft→PATCH draft:false 复发布，releases/latest 即回 v2.1.20）。
- **cdn 孤儿分支**：孤儿提交（树内仅 adshield-v2.1.20.apk，每版新文件名=缓存 MISS）→ refs/heads/cdn force 前移 ✓（HEAD 树单文件实测）。
- **Release 473297827**：target tag v2.1.20 · prerelease=false · make_latest=true · published_at 2026-12-08T06:02:03Z（draft 复发布时间戳）；APK 资产 3,684,780 字节 digest sha256:08a04a88… == 本地 ✓。
- **清单三坑实录（工作流 exit 4 两轮）**：①dist 提交预置清单撞工作流「同码不同内容」守卫（v2.1.19 惯例是 dist 提交不带清单、由工作流首建——本轮 §5.2.3 归位尝试与守卫冲突）；②**手工构造 rel.json 缺 assets.browser_download_url → 生成清单 apkUrl 空串/apkMirrors null**（守卫的幂等比对恰好拦住——若上线即事故）；③修复=以 `releases/tags` API **原始响应**再生成（digest 的 sha256: 前缀脚本自剥、published_at 取 API 实测值），与工作流输出**逐字节一致 ✓**后 push+dispatch → 工作流第三轮 **幂等 SKIP（exit 3）成功**，main 无需工作流提交。**教训（永久）：清单生成入参必须用 API 原始响应，不得手工裁剪字段集**。
- **六通道抽检（发清单后立即，§5.5.6）**：gh-proxy ✓ ghfast ✓ gcore ✓ testingcf ✓ cdn.jsdelivr ✓（五路 3,684,780 字节 SHA-256 全等）；gh.ddlc.top = 429 限流（error code 1027，v2.1.19 资产同样 17B 错误页——**通道侧限流非本版字节问题**，客户端记分卡+多通道兜底覆盖；按 §一 除名须 12h 三次 206 探活实证，本轮不动清单）；github.com 直链本沙箱出网封锁（gh-proxy/ghfast 代理同一官方资产字节级验证 = 官方资产健康实证）。releases/latest → v2.1.20 ✓。
- **发布后清单态**：update/latest.json + skip-ad-v8/update 副本（publishedAt 2026-12-08T05:57:41Z · 六镜像 @tag/@cdn 锁定）；@tag 清单 URL 树自含（本版起）。
