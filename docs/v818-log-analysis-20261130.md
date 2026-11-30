# v8.1.7 发布后 12 小时日志与反馈专项分析（2026-11-30 第三窗口）

数据源：2026-11-29 19:45Z – 2026-11-30 07:48Z 窗口 GitHub Issues #297–#472（**176 份新建：167 引擎日志 + 6 意见反馈 + 3 非日志类**，正文批量拉取 + 关键词矩阵 + 订阅归因扫描）。原始索引：`reports/issue-parse-v818/`（issues.jsonl + analysis.md + feedback-only.md + subs-performance.md）。

## 1. 窗口全景

| 维度 | 分布 |
|---|---|
| 版本 | v8.1.3 × 92 · v8.1.2 × 55 · v8.1.4 × 8 · v8.1.5 × 4 · v8.1.6 × 3 · v8.1.1 × 3 · v7.15.8/v8.0.9 × 2 |
| 通道 | 8 小时自动 × 114 · 手动 × 50 · 意见反馈 × 6 · 72 小时自动 × 2 · 其他 × 4 |

**核心结论一：Issue 涌入（176/12h）全部来自旧版装机**——8h 自动 × 114 + 手动 × 50 中绝大多数为 v8.1.3- 设备；新版（v8.1.6+）72h + 同设备归并后仅 2 份。**升级是唯一收敛路径，但存量旧版会持续涌入数周**——需要仓库侧兜底（本轮 issue-gardener）。

**核心结论二：用户主诉「触发了规则但没跳过广告，日志却记跳过」在日志中三重实锤**：

1. `com.zai.adshield`（卫士自身）action_no_effect × 14——**社区全局「开屏广告」组在自家 UI 命中「跳过」文案并点击自家按钮**（触发统计被污染 + 误触风险，v8.1.8 自触发防护根治）；
2. no_effect 名单（点了广告仍在）：heytap.browser × 12 · tencent.mm × 8 · ct.client × 7 · coolapk × 5 · taobao × 4 · liuguang.down × 4 · huluxia × 3——**订阅规则质量问题**（v8.1.8 订阅择优 + 结果徽标让问题可见）；
3. 报告/首页把「动作执行」直接计为「跳过」（动作成功 N / 应用战绩 N 次 / X 次累计跳过）——**口径失真**（v8.1.8 结果徽标 + 口径修正）。

## 2. 问题清单与处置

### P1 跳过日志不真实（本轮修复：结果徽标 + 口径修正 + 自触发防护）

- 用户手机实测：「有部分 app 开屏虽然触发了规则但是没有跳过广告，但是日志记录跳过了」
- 处置三件套：
  - 上传报告第 2 节每条触发行附结果徽标（eventId 关联 splash_dismissed ✅ / action_no_effect 🔁 / result_unknown ❔；旧数据如实标「结果未记录」）；
  - 触发记录对话框新增「跳过结果」行（queryByActionLogId → eventId → queryOutcomeByEventId）；
  - 口径诚实化：首页「X 次累计跳过」→「X 次累计触发」；报告「应用战绩」→「应用触发榜（动作执行口径，非确认跳过）」；「动作成功」→「执行动作」+ 第 6 节口径说明行
- 自触发防护：`GlobalRule.matchActivity` 对 `META.appId` 恒 false（全局组永不在自家界面生效；`GlobalSelfExclusionTest` 回归）

### P2 订阅择优（本轮修复：3 → 2，用户指令「最多保留两个」）

12h 日志实证（176 份正文全量归因）+ 生态活跃度核查（2026-11-30）：

| 订阅 | 动作/12h | 未命中窗口参与 | App 覆盖 | 更新迭代 | 结论 |
|---|---|---|---|---|---|
| Lin-arm (667) | 391 | 11561 | 1265 | **当日 v649（每日）** | ✅ 保留（主力） |
| aoguai (86) | 148 | 5992 | 78 + 快速查询兜底 | v89（2026-09-26；仓库 3 周前活跃） | ✅ 保留（兜底） |
| ganlinte (233) | 100 | **12216（最高）** | 722 | **npm 2026-09-24 停更两月** | ❌ 移除 |

已排除候选：AIsouler（12.2k 星但订阅自名「AIsouler的GKD订阅-已停止维护」，dist 停在 2026-02 v406）；gkd 官方（gkd-kit/subscription 仓库 2024-05 归档）；aliuscode（npm 2026-02 停更）；ltt2077/gkd-merged 等（≤2 星个人聚合器，不可信源不内置）。

- 处置：`EmbeddedSubscriptions` seeds 3→2 + `removedSeeds`（233 移除裁决：仅 updateUrl 精确命中历史种子 URL 才自动移除，用户自定义 URL 永不动）；资产 233.json5 删除、667 种子刷新至 v649；`doc_terms_body` 文案同步「两个内置订阅源」

### P3 符号关闭键不生效（本轮修复：补丁 3，用户反馈 #397/#420）

- #397「不会是只对跳过两个字有用，其他无效吧？？⊕，X 这种都没用吗」+ #420（同设备升级 v8.1.4 后复反馈）——开屏广告关闭键常为纯符号按钮（无「跳过」文案），两家全局组 r0 只匹配文案/vid/id，静默失败
- 处置：`SubscriptionPatches` 补丁 3——667/86 全局开屏组 r0 anyMatches 追加符号选择器（⊕ ✕ ✖ ⓧ ⊗ ╳ × X + desc 同族 + visibleToUser + <200×200 小尺寸约束）；组级 matchTime 9–10s + resetMatch:app 保证仅开屏窗口内生效

### P4 Issue 大量涌入（本轮落地：issue-gardener 每日归并）

- 176 份/12h 全部为旧版装机产生（见核心结论一）；首轮会话内清扫：open [引擎日志] **388 → 259**（关闭 129 个重复，每组保留最新 + 归并评论 + 升级引导）
- 长效机制：`scripts/issue-gardener.mjs` + 工作流模板 `docs/ci-workflows/issue-gardener.yml`（每日 UTC 02:00）——按设备签名分组（标题「设备 xxx」> 正文「上传设备号」> 机型兜底），同组保留最新；机型兜底组仅关 24h 以上旧项（防同机型不同用户误伤）；意见反馈/手动上传/E2E 永不自动关闭
- ⚠ 工作流激活受限：当前 PAT 无 workflow scope——git push / trees API / contents API 对 .github/workflows/* 全部 404 拒绝（逐一实测）；模板已入库，待令牌补 scope 或网页端手动添加；激活前每轮会话手动执行 gardener

### P5 其余意见反馈处置

| Issue | 内容 | 处置 |
|---|---|---|
| #407（OnePlus） | 「所有权限开启了，还是出现自启动啥的」 | NOT_NEEDED——v8.1.3 装机；v8.1.6 保活体检已处理记忆（kaOemAck）已修复，升级自愈（上轮 P2 同源） |
| #384（Redmi） | 「微信公众号广告去不掉，感觉订阅规则没启动」 | 部分覆盖——微信文章广告为信息流非开屏；订阅择优后 667 覆盖更全（tencent.mm 专用组），结果徽标可验证效果；后续按需在订阅侧迭代 |
| #346（HONOR） | 「翼支付开屏跳过太慢，有时还不会跳，APP 内弹框不会跳」 | 订阅侧问题——bestpayclient 由 667/86 应用组覆盖；667 每日迭代持续改进；app 内弹窗非开屏场景（卫士定位开屏） |
| #297（vivo） | 「一键恢复无用」 | 信息不足（无复现步骤/截图）；gardener 归并后新反馈会附跳过历史与设备号，便于定位；暂不盲改 |

### P6 MatchTimeout 高频（订阅侧归因，随 P2 择优自然收敛）

- 108/176 份含 MatchTimeout 窗口（选择器查询超时），重灾区 com.dragon.read（287 轮评估 × 223 MatchTimeout）
- 归因：三家订阅全局组叠加评估 + 部分规则选择器重（fastQuery=false）；233 移除后评估负载直接减一档；667 每日迭代持续优化选择器

## 3. 测试与验证

- 新增回归：`GlobalSelfExclusionTest`（自触发防护 2 项）、`SubscriptionPatchesTest.globalSplashRuleGainsSymbolCloseKeySelector`（符号补丁 8 符号 + 约束 + 幂等）、`EmbeddedSubscriptionsTest.removedSeedDecisions`（移除裁决）、`FeedbackReportChecks`（结果徽标 + 触发榜口径断言）
- 既有适配：`BundledSubscriptionAssetsTest`（移除 233 期望）、`SubscriptionPatchesTest.lunaSplashPatchAppliesToBundledV649Content`（种子 v646→v649）
- 全量基线：jvmTest 分批全绿（subscription/rule/upload/record/集成）+ `scripts/test_update_manifest.py` 52 项 + `secret-scan.sh` + `check-version-record.py --expect-version 8.1.8`
