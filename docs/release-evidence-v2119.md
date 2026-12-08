# release-evidence-v2119 · 功耗治理 + 仅名单内生效 + 上滑动作 + 快照一键清空（2026-12-07）

> 发布链：构建提交 `56b8e4f`（本地 `e35368b` 同树——dbapi 推送模式位事件见 §五）· tag `v2.1.19-build` · Release **472178025**（make_latest）· APK `adshield-v2.1.19.apk`（3,671,048 字节 · SHA-256 `46355ea9167689c9abc1b30f7d4bd121bdda402fd8f2ee9d2a7e65d77a6a7aef`）· 清单 `update/latest.json`（v2.1.19/91400 · 6 镜像）。
> 驱动源：5h 扫描 21 Issue（反馈 8 + 日志 13，2026-12-07 02:02–07:29Z，`reports/issue-parse-5h-v218/issues.jsonl`）+ 用户 IM 指令「优化广告跳转速度以及功耗压一压」。v2.1.18（`30c8eff`，攒批未发）随本版合并发布，其要点见 CHANGELOG v2.1.18 节与 CLAUDE.md §四十一.7。

## 一、病灶定位（三项全部带实证）

### 病灶① 功耗（#2250 OPPO 扫描比 34454 事件/16000 扫描 46% · #2259 同源 · #2249 一加 57%）

- 引擎链路实测**事件→动作 39~87ms 无瓶颈**——「跳过慢」与「耗电」的真因都不在引擎调度，而在**扫描次数**：信息流滚动页内容事件经 100ms 合并仍可达 **10 扫/s 全程空转**（用户没在看广告、页面在稳态滚动）。
- 修法落点 `MatchTimingPolicy.settledContentFloorMillis = 500`：**稳态页**（静置 >5s 且 3s 内无动作）内容扫描压到 **≤2/s**；开屏页、新窗口（WindowState 变化）、动作后验证窗**永不设地板**（跳过速度红线不动）。专项测试 `MatchInputsTest` 16/16 钉死三豁免路径。

### 病灶② 规则误伤面（#2242「有广告的软件很少，只想针对特定的软件跳过广告」）

- 旧语义只有「名单内豁免」单向档：想让卫士只管几个 app，只能反向把全世界加进名单——不现实。
- 修法：`SettingsStore.matchAllowMode` + `AppScopePolicy.blocksMatch` **语义反转**——同一份名单，开关决定「名单内豁免」（默认）或「**仅名单内生效**」（开启后名单外 `consumeEvent` 闸早退：零树读、零评估，反而更省电）。SystemUI 两处（`AndroidMatchHost`）+ 批量开关（`RuleGroupConfigService`）+ a11y 显式拦截三处旧判定统一走 `checkAppBlockMatch`；blockedA11y 跟随断开。
- **修复上一轮半成品的两个缺陷**（新测试当场抓出）：名单外 app 未真正拦截（闸门只挡了订阅规则没挡自定义）、a11y 显式拦截未叠加。

### 病灶③ 自定义规则形态缺口（#2244「表单只能点击 导致只能做成全局又误报」/#2240「自己做的规则会自动变成所有应用都有」/#2243 同源/#2254 快照堆积）

- 表单只有「点击」一档——「上滑继续观看」类场景只能退源码模式手写，而手写裸 `swipe`（无 `swipeArg`）引擎必败（`swipe_arg_missing`），且滑动规则进源码编辑即**丢参数**（`listJson` 不携带 `swipeArg` 的静默破坏链）。
- 源码模式新增/编辑时作用域**无声落回全局**——#2240 原话「自动变成所有应用都有」的成因。
- 快照只能逐张左滑删——#2254「希望能增加快照一键删除功能」。

## 二、修复实现

1. **功耗地板**（§一.①）：`MatchTimingPolicy.settledContentFloorMillis=500`；`MatchInputs` 稳态判定接入。
2. **仅名单内生效**（§一.②）：`matchAllowMode` 设置 + `AppScopePolicy` 反转 + 三处闸统一 + `blockedA11y` 跟随；H5 白名单页开关 `#toggle-wl-allow`（`bindToggle` + `applyWlModeCopy` 三处动态文案：卡片标题/副注/功能页入口）+ 原生桥 `setStateBool`/state JSON 下发。
3. **上滑动作**（#2244）：动作行出高级区三档（点击/上滑/仅匹配）；标准参数 `CR_STD_SWIPE_ARG`（屏幕中心 0.6→0.3 屏高、200ms，上游 667 同款）；`CustomRules.listJson/entryJson` 携带 `swipeArg`；手写裸 swipe 回表单保存**自动补参**（`crIsStdSwipeArg(null)=true` 放行表单化 + 保存时补标准参数——顺手根治 #2244 用户自写滑动永不生效）；列表摘要按动作分档显示（E2E 抓出补齐）。
4. **源码模式作用域**（#2240/#2243）：备注/包名两输入移出模式分区**常显**；源码模式保存作用域跟包名走（填=app/空=global）；编辑改包名给明确指引——**表单/源码双模式防护**（表单模式缺口为 E2E 当场抓出补齐：`scopeApp` 即「包名非空」，编辑改包名会让 upsert 按 `scope+appId+groupKey` 定位不到旧组 → 走新增分支 → 旧组残留+新组漂移=同一规则双份，正是 #2240 的成因之一）。
5. **快照一键清空**（#2254）：`WebUiBridge.snapshotClearAsync`（文件+DB 行同事务清理）+ 弹窗底栏「清空全部」+ 页内确认（对齐 v2.1.8 禁令，绝不用 window.confirm）+ 确认/取消/失败三路径回建快照弹窗。
6. **#2247 头条跳过慢**：不盲写规则——引擎 39-87ms 无瓶颈，根因定案为上游 667 头条竖屏视频广告「更多→不感兴趣」两段规则的第二步在该设备菜单结构不命中；回复引导音量下键拍菜单快照，按快照补精准规则。

## 三、针对性测试（21 Issue 逐条 + 全量回归）

| 项 | 测试 | 结果 |
| --- | --- | --- |
| 全量 jvmTest（96 类） | **分批串行**（单进程全量在 4GB 容器连续两次被杀：OOM + SIGTERM——批 1~6 每批独立 gradle 调用，挂了只重跑该批） | 686 用例（含跨批重跑）**基线外零失败**：`MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers` 为**存量**（git stash 回 v2.1.18 基线同样失败——基线口径一致）；`ApplicationIntegrationTest` 为**时序 flaky**（同代码 3 次真跑 2 过 1 挂，3s 防抖窗口+2s 发布等待在争用 CPU 上抖动；v2.1.18 基线通过 10.5s） |
| 功耗地板语义 | `MatchInputsTest` 16/16（含开屏/新窗口/动作后三豁免路径） | ✓ |
| 仅名单内生效 | `AppScopePolicyTest`（含上轮半成品两缺陷回归）+ matching 全包 21 类 | ✓ |
| 自定义规则 | `CustomRulesTest`/`CustomRuleExecutionCheck`/`RuleScopePolicyTest`/`RuleSwitchPolicyTest` + subscription/rule 全包 29 类 | ✓ |
| H5 机械闸 | check-appjs.sh（14 符号 + JS 对话框禁令）+ node --check | ✓ |
| E2E-1 白名单开关链 | agent-browser 对 `scripts/e2e-www/server.mjs`（真实 www 资产 + stub 桥）：开关 → `setStateBool("matchAllowMode")` 桥调用 → 三处文案切换（「应用生效名单」/「只有名单内应用参与跳过广告，名单外一律忽略（更省电）」/功能页描述）→ 关闭回退 | ✓ |
| E2E-2 快照清空链 | 快照弹窗 2 条 → 「清空全部」→ 页内确认（「共 2 张快照将全部删除…」）→ `snapshotClearAsync` 桥（calls=1）→ toast「已清空 2 张快照」→ 弹窗回建 → 列表实时重读 | ✓ |
| E2E-3 上滑往返 | 表单选「上滑」保存 → 数据 `action=swipe` + `swipeArg` 标准参数（0.6→0.3/200ms）+ 包名空=global → 编辑回填（表单模式/备注/按钮文字/**上滑档位**）→ 摘要显示「上滑「跳过 广告」」；裸 swipe（`swipeArg:null`）源码保存 → 重新编辑以表单模式打开+上滑选中 → 保存**自动补标准参数** | ✓（列表摘要分档与表单编辑防漂移两缺陷为 E2E 当场抓出，当场修复当场复验） |
| E2E-4 源码模式作用域 | 空包名保存 → `scope=global,appId=""`；填 `com.demo.app` → `scope=app,appId` 跟随；编辑改包名 → **双模式**（表单+源码）均报「编辑时不能改作用域——要换应用请删除后重新新增」且桥零调用 | ✓ |
| 发布预检三件套 | `test_update_manifest.py` 52/52 · `check-version-record.py` 发布完成态（清单 v2.1.19/91400 == releaseTag == 记录日期 2026-12-07）· `secret-scan.sh` 金库零容忍 | ✓ |

注（验证边界，§三十二.3）：stub/单测/E2E 证明代码逻辑与 H5 链路（桥调用、序列化、防漂移闸），证明不了真机 ROM 行为（稳态页判定在实际滚动页的命中、省电量绝对值——以扫描次数下降为代理指标）。#2247 菜单不命中结论基于该设备日志的规则轨迹，快照补规则路径待用户回传。

## 四、构建与验签

- 构建：`:gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` + GKD_* 签名属性 + `-Xmx1500m SerialGC`。**构建期 daemon 两次被内核 OOM 击杀**（next-server 常驻 820MB + R8 1.5GB 堆 > 4GB 容器）——处置：暂停 next-server（腾 820MB，构建完即恢复）→ 前台增量续跑 1m19s 完成。§41.8 内存纪律新增案例：**全量测试与构建期间暂停非必要常驻大户**。
- 验签：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方证书 ✓ · versionName `2.1.19` 无 git 后缀 ✓ · versionCode `91400` ✓ · APK 3,671,048 字节 · SHA-256 `46355ea9167689c9abc1b30f7d4bd121bdda402fd8f2ee9d2a7e65d77a6a7aef`。
- 反编译面：APK 内 `assets/www/app.js` 含 v2.1.19 符号 13 处（snapshotClearAsync/matchAllowMode/CR_STD_SWIPE_ARG）+ `index.html` 含 `#toggle-wl-allow` + dex 含 `matchAllowMode`/`settledContentFloor` 5 处 + `version: "2.1.19"`。
- 产物归档：`android-app/dist/adshield-v2.1.19.apk`（与构建输出同字节）。

## 五、发布核验

- [x] 代码推送：`30c8eff`（v2.1.18 攒批）+ `56b8e4f`（v2.1.19 实现，树逐字节比对 ✓）。**dbapi 模式位事件**：`run-jt-batches.sh` 本地 100755、push-dbapi.py 硬编码 100644 → 远程树差一个 mode 位——本地 `update-index --chmod=-x` + amend 对齐（树 `5a1975fc` 与远程逐字节一致），后续推送走同树续推分支。教训入 CLAUDE.md §四十二：**dbapi 推送前勿引入可执行位**。
- [x] tag `v2.1.19-build` → `56b8e4f`（api.github.com git/refs 直建轻量 tag——github.com:443 git push 间歇认证失败）
- [x] `cdn` 孤儿分支先行推送（`eb92b63`，树内仅当版 APK）——发布铁律 §5.1
- [x] Release **v2.1.19**（id 472178025 · target `56b8e4f` · prerelease=false · make_latest=true · 正文含 v2.1.18 攒批节 + versionCode 裸行 91400）+ APK 资产上传（官方 URL 回下逐字节 == 本地）
- [x] `update/latest.json`：Release 触发的 GitHub Actions 工作流自动提交（`04d208f`）与本地 `update_manifest.py` 生成版**逐字段一致**（双路合流验证）；本地 rebase 后补齐 `rel-v2119-body.md`（`55819045`，树比对 ✓）
- [x] CDN 三线 + 首选镜像完整下载 SHA-256 == 本地：gcore @cdn 200 · testingcf @cdn 200 · cdn.jsdelivr.net 301→200 · gh-proxy.com 200，**四通道全部 `46355ea9…` 逐字节一致**
- [x] 双闸发布完成态：check-release-notes.py（正文契约 91400 == 构建）+ check-version-record.py（清单/记录/时间戳三方一致）
- [x] 反馈回复：`scripts/release-tmp/reply-issues-v219.mjs` 6 条（#2247/#2242/#2240+#2243/#2244/#2254，Release 后执行）

## 六、遗留与跟进

- push-dbapi.py 的 100755 硬编码未修（本次本地对齐绕过；长期修复=mode 取本地 `git ls-tree` 实际值——待下版顺手）。
- 稳态扫描地板的真机省电数据待 #2250/#2249 用户升级后回访（代理指标：扫描比从 46%/57% 的回落幅度）。
- #2247 快照回传后按快照补头条「不感兴趣」精准规则。
