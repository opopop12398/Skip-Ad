# v8.1.3 发布后 12 小时日志与反馈专项分析（2026-11-30）

数据源：2026-11-29 13:26Z – 2026-11-30 01:30Z 窗口内 GitHub Issues #300–#349（**50 份：49 引擎日志 + 1 意见反馈**，正文批量拉取 + 错误关键词矩阵扫描）+ 同窗口 Actions 工作流运行列表。

## 1. 问题排名（按影响面 × 可行动性）

### P1 订阅更新失败 SubscriptionUpdateUrlRequestFailed（跨设备系统性——本轮修复项）

| 证据（12h 窗口） | 详情 |
|---|---|
| #303 vivo V2505A（v8.1.2 手动） | id=86 × 4 次 |
| #309 POCO M2012K11AG（v8.1.2） | id=667 × 2 + id=86 × 2 |
| #311 meizu MEIZU 21（v8.1.2） | id=86 × 2 |
| #326 OnePlus PLK110（v8.1.2） | id=86 × 2 |
| #339 vivo V2520A（v8.1.3） | id=86 |
| #342 Xiaomi 2106118C（v8.1.3） | id=86 × 2 |
| #347 nubia NX721J（v8.1.3） | id=86 × 3 |

- 复现设备全部为中国大陆品牌（vivo / POCO / meizu / OnePlus / Xiaomi / nubia），跨 v8.1.2 与 v8.1.3 两个版本
- 三通道境外实测全部 200 OK（pages.dev 1.4MB / cdn.jsdelivr 330KB / npmmirror 302→文件）
- **通道分流结论**：id=667 `gkd-subscription-667.pages.dev`（Cloudflare Pages，大陆多数运营商不可达）与 id=86 `cdn.jsdelivr.net`（大陆间歇污染）持续失败；id=233 `registry.npmmirror.com`（阿里 CDN，大陆原生可达）**零失败**
- 与 v8.1.2 轮分析的口径升级：当时（#179/#201 各 1 次）判「网络瞬态」；本窗口 7+ 设备反复失败——升级为**系统性通道问题**

### P2 意见反馈 #346「跳过太慢 · 翼支付」（HONOR PCT-AL10 · Android 10 · v8.1.3）——分析闭环，无代码缺陷

同设备手动上传日志 #348 实锤三件事：

1. **开屏跳过在工作**：翼支付 clickNode 成功 × 3（41/53/63ms），跳过结果确认「目标消失+页面切换」
2. **「APP 内弹框不会跳」根因**：`🧱 规则未参与评估（com.chinatelecom.bestpayclient）：已停用组[更新提示/全屏广告-弹窗广告/局部广告-悬浮窗小广告 等9组]`——弹窗类规则组为订阅作者保守默认停用（非缺陷）；回复已备稿（`scripts/reply-issue-346.mjs`），指导「应用页 → 翼支付 → 开启弹窗组」
3. **「跳过太慢」**：459 轮评估 408 轮 MatchTimeout——v8.1.2 轮 P0-1 已知引擎匹配时序项（核心算法，按约束不改）；缓解建议：精简重复订阅

### P3 低频瞬态（不行动）

- action_failed × 3（#313/#324 同一 HONOR PPG-AN00 同时段：开屏卫士自身/SKIP 开屏 + 兜底查询 clickCenter）——相邻时间同规则成功，单设备瞬态节点不可用
- 全部 49 份日志「上次崩溃堆栈：无」「窗口内无警告/错误级记录」——**零崩溃**

### Actions 工作流

窗口内仅 1 次运行（#37 dispatch success）；#36 失败为窗口外历史（2026-11-29 13:07Z，正文列表符事故——已由 9aab657 修复）。用户反馈的「推送版本 8.1.3 但 Actions 记录是失败/无版本标识」由重发布方案处理（见 §3）。

## 2. 本轮修复（订阅通道 + 存量迁移）

### 代码（下一版本生效；现有装机自动迁移）

- `EmbeddedSubscriptions.kt`：
  - id=667 → `gcore.jsdelivr.net/gh/Lin-arm/GKD_subscription@main/dist/gkd.json5`（jsDelivr 大陆优化接入点；切换日快照 648 落后 pages.dev 649 一版——可达性换实时性，作者 push 后即同步）
  - id=86 → `gcore.jsdelivr.net/gh/aoguai/subscription@custom/dist/aoguai_gkd.json5`（与 cdn 字节级一致，sha256 `f6151dd6…` 双通道实测相同）
  - id=233 保持 `registry.npmmirror.com`（12h 窗口零失败的选型依据）
  - 新增纯函数 `migratedUpdateUrl`：仅精确命中本应用历史种子 URL 才迁移；用户自定义 URL / 空 / 已最新一律不动
- `SubscriptionRepository.ensureEmbeddedSubscriptions`：迁移步骤置于「existing+内容文件双在即提前返回」**之前**（否则健康安装——迁移目标人群——永远走不到）；迁移持久化 `subsItemDao.upsert` + 引擎日志 `subscription_update_url_migrated`
- 不改动：规则匹配引擎 / Accessibility / 更新架构 / 签名证书

### 测试（本环境真实执行）

- `EmbeddedSubscriptionsTest`（新增 5 项）：历史 URL 必迁移且落白名单域 · 种子域白名单 · 用户自定义 URL 永不触碰 · null/已最新幂等 · 种子 id 契约与 HTTPS
- 订阅包 `li.gkd.app.subscription.*`：**65/65 全绿**（含新增 5 项）
- 全量 `:gkd-app:jvmTest`：见本轮提交说明（基线对照 v8.1.3 发布轮：3 项预存失败不得扩大）

### 工具链备忘（沙箱重建）

- Gradle 9.8.2 经腾讯镜像下载（sha256 与 `gradle-wrapper.properties.distributionSha256Sum` 一致：`21bd5da2…`）
- `~/.gradle/init.d/cn-mirrors.gradle`：仅注入 `dependencyResolutionManagement` 镜像（阿里云 central/google/public，实测 13.8MB/s vs 直连 930KB/s）。**教训**：任何 `pluginManagement` 覆盖都会破坏 buildSrc 的 `kotlin-dsl` 核心插件解析（`org.gradle.kotlin.kotlin-dsl:6.7.6` 仅存在于 Gradle 发行版内，不发布于任何仓库）

## 3. v8.1.3 Actions 记录修复方案（需凭据）——已执行（2026-11-30 03:05Z）

用户诉求：让 Actions 历史中 v8.1.3 与 v8.1.2 / v8.1.1 同形态（Release 事件运行 + 版本名标题 + 绿勾）。

- 直接 re-run #36（46265799933）**不可行**：release 事件运行消费触发时刻冻结的事件负载（`jq '.release' $EVENT_PATH`），正文修正（PATCH）晚于事件快照——重跑仍读旧坏正文再失败
- **唯一正解**：draft → publish 重发布（`scripts/republish-release-v813.mjs`，四道前置闸：Release 形态 / 正文裸行契约 / 仓库清单就绪 / published_at 变化归档）——全新 `published` 事件取当前已修正正文 → 陈旧守卫幂等 SKIP → 绿勾 + 版本名标题

**执行记录（全部真实 API 输出）**：

| 项 | 结果 |
|---|---|
| G1–G3 前置闸 | 全过（资产 3,697,363B · 裸行 `versionCode: 88500` · 清单 8.1.3/88500） |
| draft → publish | published_at `2026-11-29T13:07:33Z` → `2026-11-30T03:05:19Z`（release id 462357118 不变 · 资产 URL 不变） |
| 新运行 #38（46344833741） | **completed / success** · event=release · head_branch=v8.1.3 · display_title=「开屏卫士 v8.1.3 · 脱敏对齐与发布核验版（身份证脱敏 18 位修正 · 日志反馈全量核验）」——与 v8.1.2/v8.1.1 同形态 |
| #38 步骤路径 | 生成清单 success（全闸过）→ 提交 update/latest.json skipped（陈旧守卫幂等——清单已在库，零改动）→ 结果汇总 success |
| releases/latest | 仍指向 v8.1.3 · 资产完整 · manifest apkUrl/publishedAt 不受影响（无闸比对发布时间戳） |

幂等路径 purge/线上核验仍被已部署旧版条件跳过（`skipped != 'true'`）——该缺口已由 c9b5a26 在 docs 暂存副本修复（待 workflow scope 令牌部署）；本轮无实际影响（四接入点缓存已于 11-29 手动 purge + TTL 到期全部新鲜）。

## 4. v8.1.4 迭代执行记录（2026-11-30 04:30Z · 本轮任务收尾）

用户指令：解决 issue 短时间激增（建议：按用户/设备归并更新，不强制方案）；完成后测试再推送；README 与 releases 每次同步；更新链时间戳与版本记录必须与当前版本一一对应。

**实现（commit b800320 + 64d48d9）**：自动日志按设备归并——安装内稳定随机设备号 + 首传建专属 Issue 后续 PATCH 更新（Gone 才重建）+ 15s 频控语义不变（仅手动）+ 标题/报告/意见反馈携带设备短号 + 中英文隐私披露 + 状态文件向后兼容。新增 FeedbackConsolidationTest 9 项 + 归并更新真实通道 E2E（#392 PATCH→GET 复验 · #393 创建面存档）。

**测试（本环境真实执行）**：v8 JVM 分批全量 96 类全覆盖 559 项执行 557 过（2 项预存基线失败零新增；ApplicationIntegrationTest 低内存挂起与 e34816e 基线同款）；订阅包 65/65；test_update_manifest.py 42/42；Secret Scan PASS。

**发布（v8.1.4 / 88600 · Release #462910080 · tag v8.1.4 → 4008674）**：清单先于打 Tag 纪律全程执行；工作流运行 #46352415353 success（生成清单全闸过 → 陈旧守卫幂等 SKIP——预提交清单就绪）；kilo 同步 9737da0；手动 purge 补位（cdn/kilo 即时新鲜；fastly/gcore/testingcf TTL 内自然回源，多源合流下六代客户端全部立即发现 88600）。时间戳与版本记录对应性逐项核验（manifest 8.1.4/88600/442723004a…/04:14:07Z；Release 04:18:28Z；正文裸行 versionCode: 88600）——零混版。完整证据：`docs/release-evidence-v814.md`。

**Issue 面预期变化**：v8.1.4 覆盖安装后，自动日志通道每台设备收敛为一条持续更新的 Issue（12h/50 份的形态不再复现）；存量 v8.1.3- 装机在升级前仍按旧形态新建——升级自然收敛，无需服务端清理。
