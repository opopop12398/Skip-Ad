# Skip-Ad 与 GKD 行为差异记录（behavior-differences.md）

> **定位**：记录**行为级**差异（运行时表现不同），与文件级映射（`module-mapping.md`）互补——诊断"Skip-Ad 与 GKD 行为不一样"时先查本表：差异是 Bug、是叠加优化、还是有意设计。
> **铁律**：**"与 GKD 不同"本身不构成 Bug 结论**。判定前必须回到：①该文件的差异分类（A/B/C/D/E，见 module-mapping.md）；②历史改动证据（CLAUDE.md / docs/release-evidence-*）；③用户业务需求。GKD 上游是参考依据，不是绝对正确答案。
> **维护**：每次诊断发现新的行为差异，走完 SKILL.md §三.7 流程后补入本表（带证据等级）。

---

## 一、引擎与调度行为差异

| # | 行为面 | GKD 上游（301e7e0a） | Skip-Ad v2.1.x | 分类 | 差异原因与证据 |
|---|---|---|---|---|---|
| D1 | 稳态页扫描节拍 | 无稳态地板概念：事件即扫描 | 稳态页（pageSettle 5s 后）内容事件进 800ms 地板（`settledContentFloorMillis`），forced/verify 节拍 500ms → 稳态页 ≤2/s | **B（叠加）** | 功耗三红线（#2250/#2249/#2889 信息流扫描功耗事故的根治，v2.1.38/45）；上游无对应物，**回退此项无需对照上游** |
| D2 | 事件合并窗 | `contentMergeMillis=100` | 同为 100ms（继承），但**仅稳态页合并**；开屏/新窗口零合并（WindowState 零地板零合并红线） | B（语义收窄） | 开屏检出延迟根治（v2.1.45：896→468ms）；上游合并不分稳态/非稳态 |
| D3 | 地板补偿扫描 | 无 | 地板吞掉的事件由 `scheduleFloorCompensation` 补偿扫描兜底（ContentFloorDeferred → 补扫） | **C** | v2.1.45"稳态页永不检出"缺陷的兜底（地板与检出率双刃刀的平衡件） |
| D4 | 自应用事件闸 | 无（上游无自身界面保护概念） | `own_app_event` 全量闸：卫士自身 UI 的事件不进匹配；全局规则永不在自身界面生效 | **C** | 12h 日志实锤社区全局组误点自家 UI 后的防线；`GlobalRule.kt` + `GlobalSelfExclusionTest` 固化 |
| D5 | 前台语义 | 无静默重入复位 | 同 Activity 静默重入 >10s 复位（`REENTRY_RESET_SILENCE_MILLIS=10s`） | B（叠加） | 后台切回不重置导致的开屏慢（v2.1.38）；改动前先画完整触发矩阵 |
| D6 | 时序常数 | 8 常数（contentMerge 100/foregroundRetry 100/foregroundWait 3000/rootWait 500/followUp 300/followUpWindow 3000/pageSettle 5000/serviceHandoff 1000） | 8 常数**全部继承且默认值一致** + 3 个自有时序面（settledContentFloor 800/settledFollowUp 500/splashFastWindow 1500） | B（纯叠加） | module-mapping.md M12；**改 8 个继承常数前必须 diff 上游** |
| D7 | 节点缓存 TTL | A11yQueryContext 节点缓存基础实现 | TTL 治理三轮（1s/2s → 1.5s/3s → 回滚 1s/2s，v2.1.34/38/45）——当前与上游语义一致 | B（回归一致） | 缓存 TTL 是性能与检出率双刃刀；v2.1.45 检出延迟根治的一部分 |

## 二、动作执行行为差异

| # | 行为面 | GKD 上游 | Skip-Ad v2.1.x | 分类 | 差异原因与证据 |
|---|---|---|---|---|---|
| D8 | 特权 tap 失败处理 | Shizuku 通道 IO 异常 → 判负 | **三态降级**：IOException 不判负 → 回退无障碍手势补发（v2.1.43 #2870 根治） | **B（叠加）** | 特权通道异常不等于动作失败；上游无降级链 |
| D9 | 短手势注册 | 无下限 | 短手势 ≥150ms 注册下限（#2921：过短手势部分系统不回调） | **C** | 手势回调丢失问题的根治；A11yGestures 10s 兜底配合 |
| D10 | 动作结果语义 | "执行了动作"日志 | outcomeReason 细化 + `splash_dismissed`/`action_no_effect`/`action_no_effect_fn`/`result_unknown` 结果徽标体系 | **C** | "触发 ≠ 跳过成功"日志真实性原则（CLAUDE.md §三） |

## 三、服务与系统集成行为差异

| # | 行为面 | GKD 上游 | Skip-Ad v2.1.x | 分类 | 差异原因与证据 |
|---|---|---|---|---|---|
| D11 | 按键事件 | A11yService **无 onKeyEvent**（上游不做按键消费） | 本地 override `onKeyEvent`（:112）按键消费制 | **E（有意设计）** | v2.1.7 定案：超越上游广播方案（广播投递无契约，永不当主路）；**不得"对齐上游"删除** |
| D12 | 快设磁贴 | TileService 家族 7 个（Activity/Button/Event/Gkd/Http/Match/Snapshot） | 文件与注册**全部保留**，产品主推 SnapshotTileService（快照磁贴）一支 | A（无裁剪） | module-mapping.md §3.4 修正：此前误记"部分裁剪" |
| D13 | 应用身份 | `li.gkd.app`（GKD） | `com.zai.adshield`（与 v7 同包名，覆盖升级生命线） | **E** | v7→v8 存量用户覆盖升级的唯一通道；包名红线（SKILL.md §九.5） |
| D14 | UI 入口 | Compose UI 全家桶 | Compose 保留（更新页等）+ **H5 产品界面**（`assets/www/app.js` 7094 行 + `WebUiBridge.kt` 2541 行 JS 桥） | **C** | 内核×产品层融合（README 定位）；桥线程零阻塞红线见 SKILL.md §5.8 |

## 四、订阅与数据行为差异

| # | 行为面 | GKD 上游 | Skip-Ad v2.1.x | 分类 | 差异原因与证据 |
|---|---|---|---|---|---|
| D15 | 订阅来源 | 远端订阅 URL 拉取 | 远端内嵌订阅（唯一源 667，随 APK 分发）+ 本地订阅 `#−2`（VendorSplashRules + CustomRules 载体） | **C** | 无感开箱即用 + 厂商预装应用规则盲区兜底；上游无内嵌/本地订阅概念 |
| D16 | 订阅解析与编辑 | `SubscriptionInputParser`/`SubscriptionEditor` | **逐字节一致**（md5 相同）——社区订阅行为完全同源 | **A** | "用户规则只走 GKD 构件"纪律（CLAUDE.md §二十八.2） |
| D17 | 数据库 schema | 1–19 | +20（`engine_event_log` 表，环形保留 1200 条） | **C** | 触发记录页数据源；迁移测试覆盖 |
| D18 | 规则开关三态 | on/off/follow 作者默认 + 覆写优先级链 | 完全继承（分类 A 域）——三态语义陷阱（分类覆写遮蔽组级默认）在双方同样成立 | A | module-mapping.md §3.6 |

## 五、更新与反馈行为差异

| # | 行为面 | GKD 上游 | Skip-Ad v2.1.x | 分类 | 差异原因与证据 |
|---|---|---|---|---|---|
| D19 | 应用内更新 | 走系统应用商店/GitHub 页面 | 自建更新链：三相探测（@tag 不可变键/@main 9 源/API 显式码）+ 多源竞速下载器 + SHA-256 完整性闸 + 安装编排 | **C** | 独立分发渠道需要（Gitee 镜像 + jsDelivr）；对照不适用（上游无对应自建下载器） |
| D20 | 用户反馈 | 无（GitHub Issues 手动） | 反馈三通道（createIssue/updateIssue 归并/device-logs 分支）+ 回复三级拉取 + 72h 自动日志 | **C** | 产品层反馈体系（Schema v2）；对照不适用 |

---

## 六、差异处理决策树（诊断时照此判定）

```
发现 Skip-Ad 与 GKD 行为不同
├─ 查 module-mapping.md 该文件分类
│   ├─ A（逐字节一致）→ 行为不同的前提不成立，复核对照对象/版本（快照 commit 是否 301e7e0a）
│   ├─ B（修改）→ diff 逐条对照修改意图（本表 + CLAUDE.md 对应章节）：
│   │     ├─ 修改有明确历史事故/需求证据（如 D1/D8）→ 叠加优化，保住意图，禁止无脑回退
│   │     └─ 修改无证据支撑且引入问题 → 候选根因，进入修复设计（最小 diff，可考虑对齐上游）
│   ├─ C（新增）→ 问题在新增逻辑内，上游无参考；按自有体系修
│   ├─ D（上游已改未同步）→ 当前恒为零；出现时按 UPSTREAM-METADATA §五判据
│   └─ E（有意设计差异，如 D11/D13）→ 不是 Bug；"对齐上游"提案直接否决（除非用户明令重新裁决）
├─ 结论必须带置信度；低置信 → NEED_MORE_EVIDENCE + 缺失清单
└─ 新发现的行为差异 → 补入本表（走完 SKILL.md §三.7 流程后）
```
