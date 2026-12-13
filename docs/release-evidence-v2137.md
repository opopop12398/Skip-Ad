# 发布证据档案 · v2.1.37「核心引擎回源重造版」

> 本档案为 v2.1.37 发布过程的永久证据记录（召回根因 / 修复面 / 测试面 / 发布核验全录）。
> 前序档案：`release-evidence-v2136.md`（v2.1.35 召回 + v2.1.36 发布）、`release-evidence-v2135.md`。

## 一、事故与召回（v2.1.35 / v2.1.36 双召回）

| 项 | 记录 |
|---|---|
| 用户实锤 | 「这次更新后广告全没有拦截」（v2.1.35）→「35.36 版本核心功能完全失效」（v2.1.36 同症） |
| 引擎证据 | #2709（Xiaomi 2410DPN6CC）：更新后「无障碍事件 270 · 规则扫描 0」；普通应用（com.v2ray.ang / com.xiaomi.market）全记「应用暂无规则」——全局规则组（订阅667·开屏广告-全局）未参与命中；同设备更新前 v2.1.34 同订阅正常评估 |
| 对照组 | #2710（OPPO PKB110 · v2.1.35）引擎正常——状态相关故障，非全量性代码崩溃 |
| v2.1.36 为何没修好 | 只回退了 root 新鲜度复用与 sourceDirty 两项，保留了「前置闸门 + hasNoRulesForApp 三元组 memo」——v34→v36 引擎面唯一残留语义差异 |
| v2.1.36 召回操作 | GitHub Release 480546742 + tag v2.1.36 双端删除；cdn 分支 v36 APK 撤下 + v34 恢复；三处清单回滚 v2.1.34；dist 撤下；README 已召回标记；Gitee 默认分支被 cdn 推送波及 → 已纠正回 main（PATCH API name=skid-ad&default_branch=main） |

## 二、根因定案（引擎面）

**v2.1.35 引入、v2.1.36 保留的「内容事件前置闸门」**（`consumeEvent` 中
`requestRoot` 之前的 blockMatch/无规则判定 + `hasNoRulesForApp` 三元组 memo）：

1. 判定式虽与 v34 内联检查等价，但**执行位提前到 root 读取之前**——
   一旦无规则判定为假阳性（升级后规则摘要过渡态/设备侧状态异常），
   事件批次在 `requestRoot` 前被丢弃；
2. root 不读 → rootNode/窗口身份链断裂 → 后续事件继续命中同一闸门；
3. memo 将 appId 记为「无规则」（按规则摘要实例失效——但摘要不换实例
   就不失效）→ **自锁循环：270 事件 0 扫描，广告完全不拦截**；
4. v34 语义中无规则判定在 `requestRoot` **之后**：root 每批必读不断链，
   每批用最新摘要现算判定——过渡态误判下一批自然恢复，天然自愈。

## 三、v2.1.37 修复面

| # | 项 | 内容 | 文件 |
|---|---|---|---|
| 1 | 引擎整体回源 | 前置闸门 + memo 整体移除，恢复 v33/v34 位序（requestRoot 无条件先行、判定回内联位每批现算）。**引擎代码与 v2.1.34 逐字节同语义（git diff v2.1.34 -- AndroidMatchHost.kt = 仅 +25 行注释）** | `AndroidMatchHost.kt` |
| 2 | 节点缓存回源 | TTL 回退 v33 值：text 1s / 无 text 2s（v34 曾放宽 1.5s/3s；命中率红线优先） | `A11yQueryContext.kt` |
| 3 | 规则状态自愈（新增） | 5s 轮询哨兵：①设置归一 enableMatch:=enableAutomator；②摘要就绪但零规则持续 ≥20s → 订阅解析失败/启用行缺失/内容空壳 → 自动 `SubscriptionRepository.refresh()` 远程重建（限频 10min）；用户开关面只 WARNING 不越权；③恢复播报 INFO | `RuleStateSelfHeal.kt`（新） |
| 4 | 审计协同 | GlobalRuleAudit（v36）保留，告警文案指向自愈 | `GlobalRuleAudit.kt` |
| 5 | 启动接线 | `App.initializeRuntimeComponents` 挂 `RuleStateSelfHeal.start()` | `App.kt` |

**速度红线**（跳转速度不减）：事件零合并延迟（未稳态页不合并/地板不设限，
`contentMergeMillis=100` 仅作用于已稳态页）、`notificationTimeout=0`、
fastQuery 直查、开屏全局组 `priorityTime:10000` 首位评估——全部随 33/34
语义原样恢复。

## 四、测试面（用户指令「这次一定要检查测试」）

| 项 | 结果 |
|---|---|
| jvmTest 基线（改动前） | 714 用例，1 失败（`MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers` 时序 flake，预存） |
| jvmTest 修复后 | 714 用例，**同一预存 flake，零新增失败** |
| androidMain 编译 | 首轮抓出 RuleStateSelfHeal suspend 调用错误（jvmTest 不编译 androidMain）→ 修复后全绿 |
| app.js 校验 | `node --check` 语法通过 + `check-appjs.sh` 符号 14 项在场 + JS 对话框禁令零调用 |
| dex 二进制验证 | `hasNoRulesForApp`/`no_rules_for_app_pre` **零残留**；`RuleStateSelfHeal`/`GlobalRuleAudit` 在场 |
| APK 内容验证 | `assets/www/app.js` 含 v2.1.37 版本记录 |

## 五、发布核验（四闸 + 通道）

- 闸1 干净树 ✓ · 闸2 HEAD==tag v2.1.37（versionNameSuffix=null）✓ ·
  闸3 官方 keystore 注入 ✓ · 闸4 versionName=2.1.37 · versionCode=96900（>96600）
  · 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` ✓
- 产物：`dist/adshield-v2.1.37.apk` · **3855548 bytes**
- SHA-256：**`adcf4ab26e3b583e9af9a16e0034beac235c17ba47f62c7b69fffa11e6265fa5`**
- 通道抽检：见 §六（发布后回填）

## 六、通道抽检记录（发布后回填）

| 通道 | 结果 |
|---|---|
| GitHub Release | 待发布后回填 |
| Gitee raw cdn | 待发布后回填 |
| jsDelivr @cdn 三线 | 待发布后回填 |
| 代理三线 | 待发布后回填 |

## 七、答复反馈（发布后回填）

- #2709（Xiaomi · v35 首报「更新后广告全不拦截」）：v37 修复说明 + 升级指引 —— 待回填
- #2710（OPPO · 引擎正常对照组）：v37 升级建议 —— 待回填
