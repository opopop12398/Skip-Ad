# v2.1.11 发布证据（自定义规则试金石 + 官方补充规则 v2 批次）

> 发布时间：2026-12-05 · 前置 v2.1.10（90500，仍有效）。用户指令：「扫描今天最新的反馈和日志，在以功能正常运行的大前提下，对用户的反馈和日志进行修复和优化，没有把握的技术可以去搜索学习类似项目功能是怎么实现的，功能实现优化后针对性测试再推送，并对反馈进行答复」

## 一、病灶定位（今日反馈全量扫描 · 带实证）

本版驱动 = v2.1.10 发布后 71 分钟内的真实用户反馈四条（#2153-#2156，全部 12-05 12:00 北京前提交）+ device-logs 分支 7 台设备日志：

| 反馈 | 病灶定位 | 证据 |
| --- | --- | --- |
| **#2156**「自定义规则保存后未生效，没有点击我需要点击的文字」（Redmi · 90501） | ① 手敲文字盲区：节点 text 带首尾空白（含全角空格）时 `[text="…"]` 永不命中；② 前置条件写了屏上不存在的字 → 主规则 PrerequisitePending 锁死；③ **保存链与执行链之间没有验证闭环**——用户全程无「为什么没命中」反馈 | 设备日志：用户 12:28-12:30 连改 4 次「以后再说」规则（全局·规则 2 条=前置+点击），引擎在 com.daofeng.shanghubao 上正常评估（69/19/37/79 轮）但 not_matched×41 + PrerequisitePending×2~7——规则在跑、从未命中、无人告诉用户为什么 |
| **#2154**「关闭窗口在左下角就不会进行关闭」（今日油价 · vivo V2547DA） | 规则缺口：com.chuange.youjia 是 uni-app/DCloud 应用，开屏有**两变体**——优量汇 PortraitADActivity 变体（667/86 全局组已覆盖，日志 11:28-11:29 多次成功关闭）+ io.dcloud.PandoraEntryActivity 内嵌变体（关闭钮在左下角，18 轮评估全 not_matched，node_unavailable×9）| 日志 L59/L47：同一应用两种 activity，前者 ✅ 后者 ❌；GKD 官方订阅 grep 该包名不存在（搜索学习确认） |
| **#2155**「广告没跳过·正气」（HONOR BKQ-AN90） | 纯规则缺口：com.yxl.medicinemanager 无任何三方订阅条目 | 日志：407 轮评估 not_matched×396（订阅667·开屏广告-全局 / 订阅86·开屏广告 等四组全空手）；GKD 官方订阅同样无该包 |
| **#2153**（vivo V2307A · 手动引擎日志） | 无功能故障；但抖音自定义滑动规则的成功行带「🔁点击后广告疑似仍在」误报话术——功能类规则（上滑看下一个视频）执行后目标本来就该留在屏上 | 日志 L2-L4：swipe · 成功 × 3，其中 1 条带「疑似仍在」（同页规则再命中 ≠ 广告没关） |

搜索学习（GKD 官方订阅 dist/gkd.json5，npmmirror 拉取）：两包名均无条目——规则缺口由**官方本地订阅补充规则**（VendorSplashRules，v2.1.1 既有机制）补位，而非改三方订阅快照（远程日更会覆盖本地改动）。

## 二、修复实现

1. **自定义规则三件套（#2156）**：
   - **① 锚定 trim 正则**：完全一致模式从 `[text="…"]` 改为 `[text~="^[\s\u3000\u00A0]*…*$"]`（crSelector）——语义仍是完全一致（锚定 ^$、不命中更长文本），但不再被首尾空白/全角空格杀死。字符类特意含 `\u3000`（全角空格，中文 App 按钮常见；Kotlin/JS 正则的 `\s` 默认不含它）与 `\u00A0`。包含匹配（`*=`）不变。
   - **② fastQuery=false**：表单生成的组改全树遍历——快路径 `findAccessibilityNodeInfosByText` 在部分 ROM 上有候选漏配且无从发现；用户规则少而目标转瞬即逝，确定性优先。
   - **③ 「试一试」（CustomRuleTester + 桥 customRuleTestAsync + H5 按钮）**：对最近一张快照（或快照选点带入的那张）**逐规则求值**——与保存同一 GKD 解析校验链（parseAndClamp）+ 引擎同 API（querySingleSelector），报告每条规则命中数/首命中节点（文字/描述/可点/尺寸）/**前置锁死**（locked=true + 「把前置文字清空试试」出路）。GKD 快照页选择器测试的等价物——把「为什么没命中」从猜测变成一眼看穿。
2. **官方补充规则 v2 批次（VendorSplashRules.RULES_VERSION 1→2，#2154/#2155）**：今日油价（com.chuange.youjia）+ 正气（com.yxl.medicinemanager）入库，六档选择器：跳过文本/跳过描述/关闭全等/关闭描述（长度<6 收窄防误吃正文）/vid skip/vid close——「左下角图标关闭钮」（无文字只有图标/vid）与「无跳过字样的开屏」都在射程。合入语义不变：仅追加缺失（用户同名组绝不覆盖）、一次性守卫（merged_v2）、用户可停可删。v1 批次四款在已合入设备上会被组名冲突拒绝跳过（保持用户侧现状）。
3. **功能类规则话术（#2153）**：EngineActionEffectTracker/EngineSkipOutcomeTracker 记录 actionType——非点击动作（swipe/back 等）执行后目标仍在属正常，独立 kind `action_no_effect_fn`（徽标「🔁执行后目标仍在（功能动作，常属正常）」），不再套「点击后广告疑似仍在」误导话术。点击类语义不变。
4. **版本**：2.1.10 → 2.1.11（versionCode 90600）。

## 三、针对性测试（先测后推 · 用户指令）

| 病灶 | 测试（jvmTest 全绿后才开始构建） | 断言要点 |
| --- | --- | --- |
| #2156 手敲空白盲区 | CustomRuleExecutionCheck.v211ExactTrimRegexFormMatchesPaddedButton + CustomRuleTesterTest.exactTrimRegexFormMatchesPaddedButtonText / legacyExactFormIsProvenDeadOnPaddedText | 新形态命中「  以后再说  」；**旧形态在同一棵树必须不命中（病灶存在性证明）**；「以后再说吧」不得命中（锚定防误点） |
| #2156 前置锁死 | CustomRuleTesterTest.preconditionLockIsDiagnosedExplicitly | locked=true + advice 点名前置 + 给出「清空」出路 |
| #2156 图标按钮不回退 | CustomRuleTesterTest.descIconButtonStillMatches | [desc=…] 在试一试链上命中（v2.1.7 主线） |
| #2156 fastQuery 钳制 | CustomRuleTesterTest.formGeneratesFastQueryFalseAndClampKeepsIt | false 原样保留（不被钳回 true） |
| #2154/#2155 规则缺口 | VendorSplashRulesTest（4→6 款）+ v2BatchIconCloseTiersMatchBottomLeftCloseButton | 六款全过标准校验链；v2 批次六档在场（vid close/desc 关闭/text 关闭全等） |
| #2153 话术 | EngineActionEffectTrackerTest.swipeActionUsesFunctionalKindNotAdWording | swipe → action_no_effect_fn（click 语义回归不变） |
| H5 资产 | scripts/check-appjs.sh 四重语义闸（语法/执行/符号/禁令） | 零 window.confirm/alert/prompt；关键符号在场 |

## 四、构建与验签

- 构建命令：GKD_* 签名属性 + `:gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` + Kotlin daemon 分离（`-Xmx1200m -XX:+UseSerialGC`）+ Gradle daemon 压至 `-Xmx1100m`（4GB cgroup 下三连 OOM 后收敛；增量缓存跨重试接力）· BUILD SUCCESSFUL
- 验签：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方证书 ✓（§5.1 铁律）· versionName `2.1.11` 无 git 后缀（tag `v2.1.11-build` 打在构建提交，`git describe --tags --exact-match` 命中）✓ · versionCode `90600` ✓ · package `com.zai.adshield` ✓
- APK 3688139 字节 · SHA-256 `6c9fed1ce96ecf1cc09d7b96619dfd2837a6710a82913ce94355105124f4c31d`
- 产物归档：`android-app/dist/adshield-v2.1.11.apk`（与构建输出同字节）
- P11 三通道探针（发布前实测）：/user **200** · POST issues **201**（探针 #2169 即建即关）· PATCH close **200** · device-logs contents **200**（45 设备文件——文件库通道持续增长）· APK 内置令牌 = gen4（ghp_ciwd… 40 字符，未轮换）✓
- 构建环境重建说明：沙箱在 v2.1.10 发布后被部分回收（android-sdk/jdks/skip-ad-repo 工作副本全失）——本版从零重建：SDK（dl.google.com 直连，**platforms;android-37.0 新命名**——老 sdkmanager 只认旧名会报 Failed to find package，用 cmdline-tools 13114758）、Temurin 21（清华 Adoptium 镜像，规避 foojay→github.com 资产封锁）、gradle 9.8.2（腾讯镜像）。**github.com（git 协议）持续不可达——推送全链改 api.github.com（Git Data API）**，与既有 API 化先例（v2.1.10-build tag 即 API 建 ref）一致。

## 五、反馈答复（发布后逐条评论）

- #2156：三件套说明 + 「试一试」用法（去广告页按音量下键拍一张 → 回来点试一试）
- #2154：v2 批次规则已入库 + 覆盖左下角图标关闭钮 + 若仍有漏网请拍屏上传快照
- #2155：正气规则已入库（开屏窗 10 秒内）+ 若是使用中途弹窗请拍屏反馈
- #2153：话术修正说明（功能规则不再误报「广告疑似仍在」）

## 六、发布核验（全部通过 · 2026-12-05 10:16Z）

- [x] readiness A-F 全绿（F 闸 = 真实构建面 FeedbackUploader.kt 令牌探活，gen4 令牌未轮换）
- [x] cdn 孤儿分支先行（API 建 blob+tree+无父 commit，1a1d7283——Release 之前）
- [x] Release v2.1.11（正文含 versionCode: 90600）+ APK 资产上传（3688139 字节，state=uploaded）
- [x] update-manifest 工作流自动接管清单：latest.json = 2.1.11/90600/v2.1.11 · SHA-256 一致（6c9fed1c…）· 8 镜像 · 陈旧守卫 90600 > 90500 ✓ · workflow conclusion=success
- [x] jsDelivr @cdn 实测：gcore 206 + Range（新 APK 已在 CDN）
- [x] 四条反馈评论答复（#2153/#2154/#2155/#2156 全 201）
- [x] 推送链路（github.com git 封锁期）：链式重放 3 提交（342a4d8→e62851e→14acf1d）· main → 14acf1d · tag v2.1.11-build → e62851e（构建提交）· Release tag → main 尖
