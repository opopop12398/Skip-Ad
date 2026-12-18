# 修复案例索引（case-index.md）

> **定位**：修复案例的结构化索引（"曾怎么修的"）——每条 ≤15 行，详情链回 `docs/release-evidence-v2*.md` 原文与 CLAUDE.md 对应章节。诊断同类问题时先查本索引，防止重复已证伪修法、复用已验证模式。
> **与其他知识载体的分工**：CLAUDE.md = 规约层（怎么做，唯一权威）；`docs/recurring-problems.md` = 病程层（曾怎么错的，P1–P13）；**本文件 = 案例层（曾怎么修的，可检索）**；`upstream-comparison/` = 上游层（和 GKD 什么关系）。

## 准入纪律（红线）

1. 只有走完 SKILL.md §三.7 强制源码对照流程**并验证通过**的案例才可入本索引；
2. 每条必须填满九字段；**禁止凭记忆添加**——写入前须打开引用的 release-evidence/CLAUDE.md 节核对；
3. 证据等级三档：【实测确证】（日志/复现/测试三证齐）/【强证据】（两证）/【推断】（一证，须列待验证项）；
4. **【推断】级条目只能追加在 §三"推断区"，禁止混入 §二确认区**——未验证推测不得冒充已确认知识；
5. 新案例编号递增（CASE-006 起），不复用已删编号。

---

## 一、九字段模板

```markdown
### CASE-<序号>：<一句话标题>
- 问题现象：（用户可感知的表现）
- 根本原因：（机理一句话 + 证据锚点）
- 涉及文件：（本地 文件:行 清单）
- 相关上游源码：（快照路径 或 "无对应（分类 C）" + 差异分类 A–E）
- 修复方式：（最小 diff 描述 + 版本号）
- 验证方式：（实际执行的测试 + 真实结果）
- 副作用与边界：（已知副作用 / "未发现"+验证面说明）
- 适用版本：（引入版本–修复版本）
- 证据等级：【实测确证 / 强证据 / 推断】
```

---

## 二、确认区（已验证案例）

### CASE-001：特权 tap 失败误判负 → 三态降级无障碍手势补发（#2870）

- 问题现象：微信小程序/公众号广告点击失败（"跳转不了"），引擎日志 Shizuku 通道 IOException 大量出现。
- 根本原因：特权 tap 旧实现仅在返回 null 时走手势，**尝试后失败（false）直接判负**——特权通道 IO 异常 ≠ 动作不可执行（release-evidence-v2143.md 24h 扫描节）。
- 涉及文件：`skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt`（privilegedTapOrGesture）。
- 相关上游源码：`gkd-snapshot/gkd-app/…/matching/action/ActionPerformer.kt`（339 行版，无降级链）+ `priv/`（PrivilegeContext.injectInputIfPermitted 三态语义）——差异分类 **B（叠加）**。
- 修复方式：三态降级——特权 tap/长按/滑动 false 时回退无障碍手势补发；v2.1.43（versionCode 97500）。
- 验证方式：Kotlin 编译 + jvmTest + 语义走查（GKD PrivilegeContext 三态对齐）——release-evidence-v2143.md 修复对照表。
- 副作用与边界：未发现（jvmTest + 后续版本生产日志无回归信号）。
- 适用版本：v8.x–v2.1.42 引入判负缺陷；v2.1.43 根治。
- 证据等级：【实测确证】

### CASE-002：快慢设备检出 40 倍差 → 五项时序修复（#2889/#2961，含节点缓存 TTL 回滚上游）

- 问题现象："同版本有人秒跳、有人等 1 秒甚至没反应"（#2864=52ms vs #2889 vivo=2028ms）。
- 根本原因：全部在检出调度侧——稳态地板 1600ms 过高 + forced 轮询被地板压制 + **节点缓存 TTL 1.5s/3s 陈旧子树遮蔽新渲入广告节点**（#2961 日志实锤：小程序开屏页 229 轮 not_matched×205 正是对陈旧树评估）（release-evidence-v2145.md）。
- 涉及文件：`matching/input/MatchTimingPolicy.kt`（1600→800）、`matching/input/MatchInputs.kt`（ContentFloorDeferred 分流）、`AM: matching/AndroidMatchHost.kt`（scheduleFloorCompensation 补偿扫描）、`AM: matching/query/A11yQueryContext.kt`（TTL 回滚 1s/2s）。
- 相关上游源码：`A11yQueryContext.kt` 上游版（TTL 基线）+ `MatchTimingPolicy.kt` 上游版（8 常数）——**本案例是"上游对照驱动修复"的典范：TTL 直接回滚上游值**；差异分类 B。
- 修复方式：五项时序修复（地板 800+补偿扫描 / forced 解耦 500ms / TTL 回滚 / 合并回滚上游语义 / 对照仿真）；v2.1.45（97700）。
- 验证方式：对照仿真小程序主路径均值 896→468ms（p95 1684→715）、"永不检出"35%→0%；12 条反馈复盘（release-evidence-v2145.md）。
- 副作用与边界：稳态扫描频率回升（地板 800ms），由补偿扫描兜底检出率；功耗红线未破。
- 适用版本：v2.1.38（地板 1600 引入）–v2.1.45 根治。
- 证据等级：【实测确证】

### CASE-003：能耗压不住 → 稳态地板/合并/TTL 三阶治理（#2732/#2714/#2737）

- 问题现象：用户实测能耗投诉（12h 日志：小米 86936 事件/10175 扫描）。
- 根本原因：未稳态期 10+ 事件/s 全部逐条入管线（事件量主体）+ 稳态扫描无地板 + 单扫树读 Binder 成本高（release-evidence-v2138.md；CHANGELOG v2.1.38 节）。
- 涉及文件：`MatchTimingPolicy.kt`（settledContentFloorMillis=800→当时 1600、splashFastWindowMillis=1500）、`MatchInputs.kt`（未稳态合并）、`A11yQueryContext.kt`（TTL 1s→1.5s/2s→3s）。
- 相关上游源码：`MatchTimingPolicy.kt` 上游版**无稳态地板概念**（分类 C 自建面）；合并窗与上游 `contentMergeMillis=100` 对齐但多保留开屏零合并保护窗（分类 B）。
- 修复方式：三刀（稳态地板/未稳态合并/缓存 TTL 回补）——能耗目标 -50% 达成；v2.1.38（97000）。
- 验证方式：12h 反馈实证画像 + 能耗估算两处同式（事件×0.22+扫描×0.72µWh）；后续 v2.1.45 对地板过高副作用二次修正（见 CASE-002）。
- 副作用与边界：**地板 1600ms 引入"稳态页检出慢"副作用，v2.1.45 回滚 800+补偿**——本案例与 CASE-002 构成"功耗 vs 检出率"双刃刀的完整弧线，动时序常数前必读。
- 适用版本：v2.1.36 及以前无治理；v2.1.38 三阶落地。
- 证据等级：【实测确证】

### CASE-004：豆瓣"点进广告"级联放大 → 无结构门控坐标档永久出局（#2237/#2283/#2921/#3018）

- 问题现象：豆瓣开屏点击后打开淘宝/京东 deeplink（误点被级联规则放大成连点）。
- 根本原因：上游 667 豆瓣组停用态下，本地补充组的纯容器坐标档（无结构门控的 clickCenter 盲坐标）全梯落在广告热区 + 级联规则 3-7 逐档补发（CHANGELOG v2.1.46 节，四轮病程收官）。
- 涉及文件：`subscription/VendorSplashRules.kt`（APPS_JSON5 豆瓣 keys20-24/30-33 剪除、actionMaximum 5→3、V6_DOUBAN_JSON5 冻结常量、upgradeDoubanGroupToV7 批次链）。
- 相关上游源码：无对应（差异分类 **C**——VendorSplashRules 是 Skip-Ad 独有批次体系；上游订阅组本身不在此仓修复范围）。
- 修复方式：无结构门控的纯容器坐标档永久出局 + 键保号替换批次升级（跳版设备同批次落位，用户改动尊重不覆盖）；v2.1.46（97800）。
- 验证方式：VendorSplashRulesTest 契约断言 + 双路径合入仿真（老设备拒绝+追加/新设备全量）（release-evidence-v2146.md）。
- 副作用与边界：图标式无文本无 id 变体明确回为"零补充"——**无快照不猜结构**红线（图标变体待快照取证）。
- 适用版本：v2.1.18 起（宽度分档坐标引入）–v2.1.46 终局。
- 证据等级：【实测确证】

### CASE-005：全局规则误点自家 UI → own_app_event 全量闸（E 类设计差异的防御性固化）

- 问题现象：社区全局规则组在开屏卫士自身界面误触发（12h 日志实锤）。
- 根本原因：上游无"自身应用保护"概念，全局组对所有前台应用生效——卫士 H5 界面的可点元素被社区规则命中。
- 涉及文件：`rule/GlobalRule.kt`（自身界面不生效闸）、`matching/input/MatchInputs.kt`（own_app_event 裁决）、测试 `jvmTest/…/rule/GlobalSelfExclusionTest.kt`。
- 相关上游源码：无对应（差异分类 **C**）；同类设计差异见 `upstream-comparison/behavior-differences.md` D4。
- 修复方式：own_app_event 全量闸 + 静态断言固化；生效版本见 CLAUDE.md 对应定案节。
- 验证方式：GlobalSelfExclusionTest + 生产日志自身应用零触发。
- 副作用与边界：无（全局组在卫士自身界面本就无正当用途）。
- 适用版本：v2.1.x 全系（防线常在）。
- 证据等级：【强证据】（代码+测试在场；生产日志结论引自 CLAUDE.md 归档）

---

## 三、推断区（未验证条目，禁止作为修复依据）

（暂无。按准入纪律：本区条目必须列待验证清单，验证通过后移入 §二并升级证据等级。）

---

## 四、索引维护

- 新增案例 → §二追加（或 §三推断区）；每季度维护会话巡检一次：适用版本字段是否仍准确、引用的 release-evidence 文件是否仍在（防文档移动断链）。
- 与 `docs/recurring-problems.md`（P1–P13）交叉引用：复发类问题两者都查——病程档案看"为什么反复错"，本索引看"每轮怎么修的"。
