# v8.1.9 发布后 12 小时日志与反馈专项分析（2026-12-01 第四窗口）

数据源：2026-11-30 14:25Z – 2026-12-01 03:05Z 窗口 GitHub Issues #611–#823（**213 份新建：212 引擎日志 + 1 意见反馈**，正文批量拉取 213 份＝206 缓存 + 7 增量 + 关键词矩阵 + 上下文行归因）。原始索引：`reports/issue-parse-v820/`（fresh-window.json + agg-12h.json）；ETL 镜像首轮回填 806 条（Skip-Ad-Data @5a079d8）。

## 1. 窗口全景

| 维度 | 分布 |
|---|---|
| 版本 | v8.1.3 × 97 · v8.1.4 × 47 · v8.1.2 × 37 · **v8.1.9 × 23** · v8.1.8 × 3 · v8.1.5/8.1.1 × 2 · v8.0.9 × 1 |
| 通道 | 8 小时自动 × 绝大多数（旧版装机）· 72 小时自动（新版）× 少量 · 手动 1 |
| 规模 | 累计拦截总数 2,648 · 规则未命中事件 8,546 · rules_not_alive 2,988 · 引擎未运行 9 |

**核心结论一（旧版存量）**：v8.1.3- 装机占 63%（134/213）持续 8 小时涌入——与 v818 窗口预判一致，收敛靠升级换代 + issue-gardener 仓库侧兜底（**本轮用户已网页端激活，首跑 2026-12-02 10:00 北京**）。

**核心结论二（诊断三缺口实锤）**：三类高频诊断行在报告正文中既无法归因又大量噪音——rules_not_alive 2,988 条不带 App 名、match_miss 8,546 条无页面维度、系统界面「暂无规则」纯噪音 ~200 条。**v8.2.0 三项整改全部落地**（见 P1/P2/P3）。

**核心结论三（自触发防护验证通过）**：v8.1.8 修复实证有效——com.zai.adshield 自触发 56 次中，8.1.3- 客户端 45 次（无防护预期内）+ 新客户端 11 次**全部带「结果未记录(旧版数据)」徽标**（升级前历史记录），**v8.1.8+ 客户端零真实自触发**。

## 2. 问题清单与处置

### P1 rules_not_alive 无归因（本轮修复：appId 入正文）

- 12h 实测 2,988 条「⏸️ 扫描未执行（rules_not_alive）」——appId 只入 DB 列，issue 镜像正文无法归因，本轮只能靠上下文行猜测：抖音 834（28%）· 头条 153 · 番茄 121 · 拼多多 110 · vivo.upslide 102 · systemui 86 · android 77 · dragon.read 70 · 汽水音乐 68。
- 处置：`EngineMessages.rulesNotAlive(appId)`——消息文本带 `rules_not_alive · {appId}`；保留关键词与括号结构，历史分析脚本 `includes('rules_not_alive')` 兼容。**下窗口起归因零成本。**

### P2 match_miss 缺页面维度（本轮修复：activityId 前置防截断）

- 8,546 条未命中汇总的 detail JSON **没有 activityId 字段**——无法区分「开屏未命中」（订阅选择器过期，可修）与「页内评估」（非开屏场景，天然不命中）。
- 处置：`MatchMissDetail.activityId` **首键**（kotlinx 字段序即 JSON 序，报告渲染截断时优先保活）；`record()` 增 `activityId` 形参；`AndroidMatchHost` 两处调用点传 `topActivity.activityId`；null 时整体省略（encodeDefaults=false，向后兼容 v8.1.x 解析）。
- 抖音 1,219 次未命中（176,350 轮评估）下窗口可精确拆分——直接定位 667/86 订阅侧迭代方向。

### P3 系统界面「暂无规则」噪音（本轮修复：静默清单）

- 「应用暂无规则」Top15 中 931/1,095 事件为 vivo/MIUI 系统组件；其中 **android ×113 · com.android.systemui ×32 · com.vivo.fingerprintui ×56 合计 201 条/12h 纯噪音**（窗口动画/状态栏/指纹覆盖层——既无广告面也永不写规则）。
- 处置：`EngineMessages.NO_RULES_QUIET_APPS` 四包静默（android / com.android.systemui / com.vivo.fingerprintui / com.android.incallui）。**收录标准严格**：有广告面或已有规则的系统组件绝不静默（vivo.upslide 侧边栏推荐 · miui.personalassistant 负一屏 · miui.securitycenter 更新弹窗 · miui.systemui.plugin 通知栏推荐 · permissioncontroller 权限提示全局组 · quicksearchbox 搜索流——回归测试逐项断言）。**只影响诊断日志落库，零引擎行为变化。**

### P4 抖音未命中洪流（订阅侧问题；卫士侧行为正确，本轮不修）

- 抖音 1,219 次未命中 · 176,350 轮评估 · MatchTimeout 76%——667/86 开屏组选择器与当前抖音版本不匹配（订阅侧选择器过期）。全局未命中状态聚合：**MatchTimeout 1,285,280（79%）vs not_matched 336,563（21%）**——超时态为主（规则过期后仍在评估窗口内）。
- 卫士侧防线全在岗：rules_not_alive 全死闸（抖音 834 次闸门动作正确）· 8 秒窗口聚合 · 跳过后抑制窗（v8.1.1）——**无卫士侧代码问题**。
- 处置：P2 落地后下窗口按 activity 拆分，向 667（Lin-arm，每日迭代）提精确反馈；依赖 ETL 镜像持续量化跟踪。

### P5 拷贝漫画页内广告（#723 唯一手动反馈 → GKD 式应用内关闭原型第一候选）

- 用户实锤：看漫画**约 2 分钟一次**小屏视频广告，**关闭键在左上角**（Redmi 23113RKC6C · v8.1.9 · Android 16）。
- 订阅#667 有 copymanga 开屏组（上传前 4 分钟刚成功跳过一次）——**页内广告无覆盖**，与多数规则默认右上角关闭键的假设不符。
- 处置：既定路线「GKD 式应用内广告关闭规则原型」第一目标应用；需节点快照采集配合（原型阶段解决），本轮不改引擎。

### P6 屏幕共享授权三组用户大规模停用（订阅补丁候选，下轮评估）

- 「自动允许网易云音乐/白描/QQ音乐共享整个屏幕」各 **521 行/12h** 用户停用——三组绑定出现（同界面同时停用）。
- 处置：下轮 `SubscriptionPatches` 评估内置默认关闭（隐私正向变更，需先与用户沟通）；本轮不动。

## 3. 基础设施里程碑（用户侧操作验收全通过）

| 项 | 证据 | 结论 |
|---|---|---|
| ETL 激活 | 用户网页端创建 etl.yml（cd266c2）+ **亲修 2 个 bug**（4ad9eef isMain 误用 fileURLToPath；c80c066 gh() 双拼 API 前缀）+ 第 3 次运行成功回填 **806 条**（5a079d8 etl-bot） | ✅ 通道健康 |
| issue-gardener 激活 | 用户创建 .github/workflows/issue-gardener.yml（7c24591），**与模板逐字节一致**；首跑 2026-12-02 UTC 02:00（北京 10:00） | ✅ 就绪 |
| PAT-free 验证 | 两工作流均用 Actions 自带 GITHUB_TOKEN，与用户 PAT 零依赖（PAT 推送完成后即可吊销） | ✅ 架构红线保持 |
| ⚠️ cron 注册延迟 | etl.yml `*/10 * * * *` 创建 100+ 分钟零定时触发（3 次运行全 workflow_dispatch）——新仓 cron 注册延迟（GitHub 已知行为） | 观察；若持续不触发，网页端重新保存 etl.yml（加一行注释再 commit）强制重注册 |

## 4. 测试与验证

- 新增 `EngineMessagesTest` 8 项：appId 入正文（含括号结构正则兼容）· 静默清单收录 4 包 · **反收录断言 7 个有广告面组件** · appNoRules 模板逐字兼容 · match_miss activityId 首键 · null 省略回退原字段序 · 正文模板不变。
- record 批次 **31/31 全绿**（既有 23 项零回归：SkipOutcomeTracker 12 + RuleFilterRecorder 6 + ActionEffectTracker 5）。
- 全量 jvmTest（本环境真实执行）：**586 项 · 2 失败均为预存基线**（MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers 断言 · ApplicationIntegrationTest.applicationImportsProfileEditsDataAndRestoresBackup 2000ms 超时）——已在基线 e040f15 工作树隔离复跑实证**逐项相同**，与本轮改动零关联（改动只触 record 消息层 + androidMain 调用点，均在两测试依赖面之外）；后续版本应排期修复这两项预存基线。
- androidMain（AndroidMatchHost 4 处，共 +17/-4 行）：沙箱无 Android SDK 无法编译验证——发布工作流 APK 构建时编译把关；diff 已人工逐处复核（1 import + 静默条件 + 消息构建器调用 + 2 处具名实参）。
- 版本纪律：本轮改动入 **v8.2.0 候选**；未发版不动 CHANGELOG/versionCode，发版时 `check-version-record.py` 把关。

## 5. 执行记录（本环境）

- `./gradlew :gkd-app:jvmTest --tests "li.gkd.app.record.*"` → BUILD SUCCESSFUL（4m32s，31/31）
- `./gradlew :gkd-app:jvmTest`（全量）→ 586 项，2 失败（预存基线，见上）
- 基线对照：`git worktree e040f15` + 同两测试类隔离复跑 → 失败逐项相同（实证非本轮回归）
- 改动文件：`EngineMessages.kt`（新增 commonMain）· `EngineMessagesTest.kt`（新增 jvmTest）· `EngineMatchMissRecorder.kt`（+21/-3）· `AndroidMatchHost.kt`（+17/-4）
