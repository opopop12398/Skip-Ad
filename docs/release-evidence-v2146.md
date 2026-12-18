# v2.1.46 发布证据档（豆瓣误点根治·朋友圈默认开启版）

> 发布时间：2026-12-18 · versionName 2.1.46 · versionCode 97800 · tag v2.1.46（落位 321a83f6——**精确对准产物构建树**）
> 本档为发布核验记录（CLAUDE.md §五十五 规约），全链路真实执行留痕。

## 一、背景（本轮触发）

用户指令：「开始使用刚升级的 Skill 处理尚未解决的真实用户反馈……最终发布闭环：
完成前两轮修复的最终验证；所有发布门禁通过后，直接推送代码、处理对应 Issue、
构建并发布 v2.1.46。不要只给方案，要实际执行。」输入：两轮诊断修复提交
（43bd62a2 豆瓣盲坐标剪除 + 拍屏回流 extra 类型修复；6a9ae5f4 朋友圈 v13
默认开启）+ Skill 升级提交（518696a1）+ 答复脚本提交（44558538）。

## 二、前两轮修复最终专项验证

### A. 豆瓣规则修复（#3018/#2986 · 批次 v12）

- v11→v12 升级链：`App.kt` 批次流 `upgradeDoubanGroupToV5 → V6 → V7` 三跳链
  逐行核验（跳版设备 ≤v2.1.19 → v2.1.46 同批次落位）；失败只记日志不回滚
  批次标记。
- 冻结原文：`V6_DOUBAN_JSON5` 常量化（升级精确匹配基准）；APPS_JSON5 豆瓣
  组现为 v7 剪梯版——**实测仅 keys 0/1/2 在场、零 `position:` 坐标档、
  actionMaximum 3**（keys20-24/30-33 全量剪除实证）。
- 用户保护：`DoubanUpgradeOutcome` 四态（Upgraded/GroupAbsent/GroupsModified/
  Conflict）——用户改动/删除/停用精确比对不覆盖。
- 结构化选择器保留：key0 安全面六档 + key1 结构化跳过钮 + key2 互动标记三层
  原样（源文件逐行核验）。

### B. 快照生成修复（#3011）

- extra 类型一致：写入侧 `bringShieldToFront` `putExtra(EXTRA_SNAP_TO_RULES, at)`
  （Long）↔ 读取侧 `MainActivity` `getLongExtra`——**写读类型一致性源码级
  核验通过**（v2.1.30 起 Long 存 Boolean 读的 16 版暗病根治）。
- 60s 窗口：`VolumeCaptureFlow.isRecentCaptureWithin(60_000)`——`lastCaptureAt`
  于 `onCaptured()` 赋值（285 行）、窗口判断 `elapsed in 0..windowMillis`；
  与 H5 `__snapToRules` 直达窗同宽。
- 默认行为不变：`returnAfterCapture` 留原地（captureAutoReturn=false）+
  toast 指路原样——#2927 决策不回滚；`captureAutoReturn=true` 自动回流路径
  保持 v2.1.30 语义。

### C. 微信朋友圈修复（#3030/#2969/#2967 · 批次 v13）

- v12→v13 升级逻辑：`upgradeWechatMomentsGroupToV13` 双段式（只读判定
  `upgradeWechatMomentsIn` + 原子 `editSubscription` 组内二次精确比对）——
  按组名定位（组名应用内唯一）+ 键保号 `replaceAppGroup`。
- 冻结比对：`V6_WECHAT_MOMENTS_JSON5`（enable:false）↔ `V13_WECHAT_MOMENTS_JSON5`
  （enable:true）——**机器级文本 diff：76 行 vs 76 行，全差异恰 2 行
  （desc/enable），0 意外差异**（scripts/verify-v6-v13-diff.mjs 实跑留痕）。
- 只有冻结旧版用户组升级：`stored != v6Group.copy(key=stored.key)` →
  `GroupsModified` 不覆盖（用户编辑过/手动开过 enable 即与原文不等，天然
  排除）；删除 → `GroupsAbsent` 不重建；无微信应用 → `AppAbsent`。
- 新装默认开启：APPS_JSON5 直合 `V13_WECHAT_MOMENTS_JSON5`（源码 705 行实证）。
- 用户仍可手动关闭：`AppGroupConfig`（subsId=-2）存储于独立 DB 表
  （gkd-db `SubsAppGroupConfig`），订阅内容替换不触碰用户开关层——组级
  覆写跨升级保留且最高优先（`SubsCategoryGroupViewModel` 生效链核验）。
- App.kt 生命周期与顺序：v13 调用位列批次流末位（合入→豆瓣 v4→v5→v6→v7→
  朋友圈上游停用→拼多多停用→小程序 v9→朋友圈 v13），全部 `runCatching` 失败
  不阻断、日志留痕（`wechat_moments_v13_upgraded`）。
- 默认开启≠必然命中（三态区分）：组未启用（本修复对象）/ 组启用但选择器
  未命中（微信版本差异——#3024 相关，见 §七 真机验证）/ 命中但动作失败
  （v2.1.43 已根治 privilegedTapOrGesture 降级补发）。误触再引入风险评估：
  规则内容字节级冻结 + #2302 治理后零误触反馈历史 + WechatMomentsMatchTest
  误触红线断言在场。

### D. 微信版本兼容风险（#3024）

现有选择器与当前微信版本的匹配性**无最新微信真机环境可验证**——真机验证
**BLOCKED**（见 §七）。选择器缺口引导（拍快照迭代口径）已随
`reply-issues-v2146.mjs` 文本就绪。

## 三、测试（全部真实执行）

| 套件 | 执行 | 结果 | 失败归因 |
|---|---|---|---|
| `:gkd-app:jvmTest`（全量） | 744 用例 / 122 类 | **743 绿 / 1 败** | MatchNodeReaderTest（v8.0.6 基线记载并发时序 flaky 家族）——失败点运行间漂移（全量默认环境败 stoppedCapture…→ 类隔离 13/13 全绿 → 全量带环境对齐参数败 pressureIncludes…），2 核沙箱 `Dispatchers.Default` 线程数依赖实证（注入 `scheduler.core.pool.size=4` 类隔离全绿）；与两轮修复改动文件（订阅域/快照流）零交集，**零新增** |
| `:gkd-app:testAndroidHostTest`（分批串行·先例配方） | 82 用例 / 20 类 | **81 绿 / 1 败** | A11yWindowReadTest——**v8.0.7 起基线预存失败**（历版证据档同败：Robolectric Application 上下文未初始化 → `UninitializedPropertyAccessException: innerApp`；本轮堆栈复现一致）；host 套件所有 Robolectric 类均显式 `application=Application::class`，无人初始化 `li.gkd.app.App`——先天非封闭测试，与本版改动零交集，**零新增** |
| `:gkd-selector:jvmTest` | 88 用例 / 10 类 | **88/88 全绿** | 唯一一次败因=诊断参数 `JAVA_TOOL_OPTIONS` 污染 fork 进程 stdout（SelectorColdStartTest 断言精确 stdout），去除参数复跑全绿 |
| `:gkd-db:jvmTest` | 0 用例 | N/A | 模块无 jvmTest 源集 |

总计 **914 执行 / 912 绿 / 2 失败均为历史预存基线**（CHANGELOG 与历版证据档
多处记载同败）——**零新增失败，无删除测试、无降低断言、无跳过用例**。

## 四、构建（四闸全过 · release-build.sh 实跑）

| 闸 | 结果 |
|---|---|
| 闸1 干净树 | ✓（2697 个沙箱文件模式伪影经 `core.fileMode=false` 消噪——0 内容改动，无覆盖任何用户工作） |
| 闸2 HEAD==tag v2.1.46（versionNameSuffix=null） | ✓（321a83f6） |
| 闸3 官方 keystore 四属性注入 | ✓（keystore 在位 + `~/.gradle/gradle.properties` 仓库外注入，不入库不上日志） |
| 闸4a versionName=2.1.46 无后缀 | ✓ |
| 闸4b 证书 SHA-256 = 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79 | ✓ |
| 闸4c versionCode 97800 > dist 历史 97700 | ✓ |

**Gradle 真实编译**：`:gkd-android:assembleGkdRelease` BUILD SUCCESSFUL in
7m 29s（150 任务：89 执行 + 1 缓存命中 + 60 up-to-date；JDK 21 · Gradle 9.8.2 ·
AGP 9.5.0 · Kotlin 2.4.21 · compileSdk 37 · buildTools 37.0.0）。

**产物**：`dist/adshield-v2.1.46.apk` · 4,318,513 字节 · SHA-256
`efd62698d0e0e702b4fc7328dc097467c2542930dc4f5d25fd71b4be471d9d23`

**独立复核**（build-tools 37.0.0 实跑）：V2 签名方案（v1=false/v2=true——与
v2.1.45 实测一致）；证书 DN CN=AdShield；包名 `com.zai.adshield`；
versionCode='97800' versionName='2.1.46'；minSdk 26 / targetSdk 37（与 v2.1.45
一致）；keystore 证书有效期至 2056（keytool 实查）。

## 五、发布门禁其余项

- **Secret scan**：4 个目标提交 diff + 本次全部新提交 diff 扫描（ghp_/PAT/
  AKIA/sk-/BEGIN PRIVATE KEY/password=/token= 等模式）——**零命中**；无
  Token/密钥/密码入 diff；无 build 产物误提交（build/ 在 .gitignore）。
- **版本一致性闸**：`check-version-record.py --expect-version 2.1.46` ✓
  （发布完成态：build.gradle 2.1.46/97800 · app.js CURRENT_RELEASE · 清单
  v2.1.46/97800/publishedAt 2026-12-18 三方一致）；`check-appjs.sh` ✓
  （14 符号在场 + JS 对话框禁令零调用）。
- **凭据**：GitHub/Gitee 凭据三级链（SKIPAD_GH_TOKEN/GH_TOKEN/GITHUB_TOKEN
  环境变量 → `~/.config/skip-ad/gh-token` → 仓内 `local-gh-token`）**全空**，
  `git push --dry-run` 实测 `could not read Username`——**推送/Release/Issue
  回复 BLOCKED**（凭据缺失，不提取不索要不打印）。
- **真机**：无 adb/无设备（模拟器亦不可行——v2.1.45 证据档 §七 磁盘上限
  实测依旧成立）——**真机验证 BLOCKED**。

## 六、发布序列（铁律遵从）

1. 两轮修复提交（43bd62a2 + 44558538 + 6a9ae5f4）+ Skill 升级（518696a1）
   ——前三轮已入库（本地领先 origin/main）
2. 版本三件 v2.1.46 化提交 321a83f6（build.gradle + app.js + CHANGELOG +
   GitHub/Gitee Release 脚本〔路径修仓库相对〕+ Release 正文）
3. **tag v2.1.46 → 321a83f6（精确构建树落位，一次定型不移动——无 force push
   需求）** → 四闸构建（§四）
4. dist 归档提交（dist APK + 清单 v2.1.46 化 + README 版本三件/下载表/SHA/
   沿革 + 本证据档 + 最终报告）
5. 推送 GitHub main + tag → push-cdn-branch.sh → push-gitee-mirror.sh --apk
   ——**BLOCKED（凭据缺失）**
6. GitHub Release（create-release-v2146.mjs）→ Gitee Release
   （create-gitee-release-v2146.py）——**BLOCKED（凭据缺失，脚本已内置
   NO_TOKEN 优雅退出）**
7. 通道复测（verify-update-sources.mjs）——待发布后
8. Issue 答复（reply-issues-v2146.mjs 17 条 + reply-issues-v2146-moments.mjs
   ——#3030/#2969/#2967/#3028 朋友圈修复通报与 vivo 引导；脚本幂等设计
   已回复不重复）——**BLOCKED（凭据缺失）**

## 七、真机验证协议（发布后执行）

无真机环境（adb 不存在、模拟器磁盘不可行）——朋友圈/豆瓣修复真机复验
**BLOCKED，不得虚报**。发布后回访协议：
- #3030/#2969/#2967 设备升级后：订阅页应有「分段广告-朋友圈广告」组且默认
  开启（存量 v6 原样用户组除外）；朋友圈广告触发日志应出现本组规则行
  （组未启用→已修；组启用未命中→拍快照迭代；命中失败→v2.1.43 降级链复核）。
- #3018/#2986 设备升级后：豆瓣开屏日志不应再出现 clickCenter 级联（keys
  20-24/30-33 已剪除——如仍出现即为存量未升级态，`douban_v7_upgraded`
  引擎日志行可证升级落位）。
- #3011 设备：拍屏后 60s 内打开卫士应直达快照点选流（`snap_to_rules_at`
  extra 或 `isRecentCaptureWithin` 路径）。

## 八、七问（发布判定）

1. **当前影响**：v2.1.46 存量升级三动作全为订阅内容层精准替换 + 一个
   Intent extra 类型修复——引擎/数据库/签名/包名零触碰。
2. **旧用户会怎样**：v2.1.20–v2.1.45 豆瓣 v6 原样组升 v7 剪梯版（防误点）；
   朋友圈 v6 原样组升 v13 默认开（可停）；其余原样。用户改过/删过/停过的组
   一概不动。versionCode 97800 > 全部存量——直接覆盖升级。
3. **未来兼容**：RULES_VERSION=13 批次守卫键 `merged_v13`——下批次抬版本
   号才再合入；升级函数全部幂等（精确比对不重试不覆盖）。
4. **不可逆操作**：无（订阅内容替换可被用户随时手动改回/停用；组级开关层
   全程未触碰；无数据库迁移）。
5. **如何测试**：§三 914 用例（含订阅域 148 用例专项）+ §四 四闸构建 + §二
   源码级核验三件（extra 类型/冻结 diff 机器比对/升级链逐行）。
6. **如何回滚**：tag v2.1.46 一次定型不移动；产物层回滚=发布 v2.1.47 降级
   不可能（versionCode 单调），运营层回滚=撤 Release 资产+清单指回 v2.1.45
   （latest.json 服务端可控）；用户层回滚=订阅页停用朋友圈组即可关闭默认开启。
7. **成功判据**：存量 v6 原样设备升级后朋友圈组 enable=true 且用户开关保留；
   豆瓣日志零 clickCenter 级联；拍屏 60s 窗直达点选流；更新链 SHA 校验通过
   装机成功。
