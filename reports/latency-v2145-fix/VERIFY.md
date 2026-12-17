# v2.1.45 修复验证报告（最新反馈对照 + GKD 源码复核 + 日志优化）

> 用户指令（2026-12-17）：「根据45版本已修复的问题结合最新的反馈和日志再结合
> GKD 源码再次测试确认是否修复反馈中的问题，如果需要可以优化日志详情为后续
> 迭代做准备，没有问题就直接推送发布」。
> 输入：v2.1.44 发布（2026-12-16 23:28）后 12h 窗口的 12 条新反馈（#2958~#2969）
> + v2.1.45 五项时序修复（8116e74）+ GKD v1.13.2 源码（/tmp/gkd-src 重克隆）。

## 一、12 条新反馈逐条分诊（修复覆盖核对）

| Issue | 设备/版本 | 诉求 | 日志关键证据 | 分诊 | v2.1.45 覆盖 |
|---|---|---|---|---|---|
| #2961 | Xiaomi 23116PN5BC / v2.1.44 | 小程序开屏广告还是去不掉 | AppBrandLaunchProxyUI 229 轮评估 not_matched×205 + node_unavailable×5 + query_child_unavailable×2（扫描在跑、对着**陈旧树**评估） | **时序（已修）** | ✅ 地板 800ms + 补偿扫描 + TTL 1s/2s + forced 500ms |
| #2967 | HUAWEI PLA-AL10 / Android 12 | 朋友圈广告不识别 | 朋友圈页面零朋友圈组评估（仅「订阅号消息-推荐文章」在 BizFlutterTLFlutterViewActivity） | **组默认关**（#2302 误触治理：上游组停用 + 官方组默认关） | 引导开官方组；速度侧受益 |
| #2969 | 同 #2967 设备 | 朋友圈中英文都不能跳 | 同上（零组在场——与广告语言无关） | 同上 | 同上 |
| #2960 | HONOR PTP-AN70 / v2.1.43 | 微信广告没跳过 | ImproveSnsTimelineUI（朋友圈页）70 轮 not_matched×30 + PrerequisitePending×40，样本「①点击[广告]」——组**在场**但选择器不命中 | **上游选择器过时**（规则内容层） | 引导官方组 + 快照迭代 |
| #2965 | HONOR WKL-AN20 / v2.1.44 | 微信功能类全废（原图/付款/返回） | LauncherUI 1291 轮 not_matched×1072（组在场、扫描充分、选择器不匹配） | **规则内容层**（需当前微信 UI 快照） | 速度侧受益；快照迭代 |
| #2964 | OnePlus PLZ110 / PixelOS | 无法启动 | 服务 00:51:22 连接 → 00:51:25 断开（3 秒被杀），此后引擎未运行（事件 0） | **ROM 服务保活**（PixelOS 省电策略） | 三步引导（电池无限制/自启动/锁任务） |
| #2962 | Redmi M098FE / v2.1.42 | 引擎日志 | QQ 开屏 not_matched×85、抖音 800 轮 not_matched×796 + node_unavailable×4 | 归档（node_unavailable 正是 TTL 回滚修复对象） | ✅ 受益 |
| #2958/#2959/#2963/#2966/#2968 | — | 引擎日志 | 归并处理（与主 issue 同设备） | 归档 | 受益 |

**结论**：12 条中 7 条（#2961/#2962 类 + 引擎日志归并）由 v2.1.45 时序修复覆盖；
4 条为配置/规则内容/ROM 保活层（引导 + 下轮快照迭代），1 条（#2965）需快照补规则。
**无一反馈指向 v2.1.45 未修复的引擎缺陷面**——分诊与 v2.1.45 修复范围自洽。

## 二、修复效果复验（仿真 + 编译 + 测试）

1. **sim_before_after.py 复跑**（口径：广告渲入→检出→动作完成）——与
   修复报告完全一致：
   - A 小程序主路径：896/1684ms（p95）→ **468/715ms**
   - B 无 forcedTime：「永不检出」35% → **0%**
   - C 信息流滚动：1070 → **670ms**
   - D 慢加载开屏：1231 → **524ms**
2. `:gkd-android:compileGkdDebugKotlin`（签名铁闸注入）**BUILD SUCCESSFUL**（含
   本轮日志优化全部改动，0 错误）。
3. record/upload jvmTest **52/52 绿**（7 类：EngineSkipOutcomeTracker 12 /
   EngineMessages 13 / EngineActionEffectTracker 6 / EngineRuleFilterRecorder 6 /
   FeedbackConsolidation 9 / FeedbackUploadE2e 4 / DeviceLogFileChannel 2）。
4. GKD v1.13.2 对照复核：上游匹配层**零运行时日志**（仅 MatchDiagnostics 快照
   调试系统）——我方引擎日志已领先，日志优化按我方诊断缺口设计（无上游可抄面）。

## 三、日志详情优化（为后续迭代准备——本轮复盘实锤三缺口）

本轮 12 条反馈的诊断过程中，三个缺口反复出现——v2.1.45 日志优化全部补齐：

1. **检出通道归因**：#2864=52ms vs #2889=2028ms 的 40 倍差归因到检出调度侧
   靠的是理论推演（上版日志无通道字段）。现在每条 ⚡ 行自带
   `· 检出:event/settled/52ms`（通道/页态/端到端），消息文本携带（对
   detail JSON 160 字符头部截断**免疫**）+ detail JSON 结构化字段双载体。
   通道全集（AndroidMatchHost 10 调度点）：event / forced / verify /
   compensation / rules / connected / screen / root / foreground / app_fix /
   rule_delay / recheck（兜底）。
2. **页态归因**：命中时 settled/fresh + 页龄——「微信已开>5s 再进小程序」
   稳态主场景（#2889/#2961 类）的触发行将直接显示「settled」标签。
3. **事件→首扫延迟**：地板/节流效果第一手测量（v2.1.44 设备应呈 800/1600ms
   台阶，v2.1.45 应回落 ≤500ms）——§5 新增行。

§5 新增「检出通道窗口」行：`命中 n=19〔event 12 · forced 5 · compensation 2〕｜
稳态命中 7（37%）· 地板补偿派发 3 次`——compensation 占比 = v2.1.45 补偿扫描
挽回的「永不检出」量（生产遥测直接验证）；稳态占比 = #2889 同类场景直接对照。

实现文件：MatchLatencyStats（归因计数 + 事件→首扫 ring + channelSummaryText）、
EngineEventDetail（detectChannel/pageState/pageAgeMs/eventToActionMs 四新字段，
encodeDefaults=false 新旧互兼容）、AndroidActionRecord（归因四参 + 消息尾部
后缀）、AndroidMatchHost（10 调度点通道贯穿 + completed 接线 + 补偿派发计数）、
FeedbackReport §5、app.js CURRENT_RELEASE v2.1.45 化。

## 四、发布链（CLAUDE.md §六 铁律遵从）

1. 本提交（日志优化 + app.js/CHANGELOG v2.1.45 化 + 发布脚本/答复脚本就绪）
2. tag v2.1.45（临时位）→ release-build.sh 四闸构建（2.1.45/97700）
3. dist 归档提交（dist + 三清单 + README）→ 证据档提交 → tag 移终位
4. 推送 GitHub main + tag → cdn/extras → GitHub/Gitee 双端 Release
5. 通道抽检（六通道 SHA 一致性）→ 12 条反馈答复（reply-issues-v2145.mjs）
