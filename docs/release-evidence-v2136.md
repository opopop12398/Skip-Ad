# v2.1.36 发布证据 · 召回修复 + 引擎语义回归版（versionCode 96800）

> 发布时间：2026-12-13 · tag `v2.1.36` · 本文档为发布过程全量证据归档（机械可复核）。

## 一、事故与修复对照

| 项 | 内容 |
| --- | --- |
| 事故 | v2.1.35（96700，2026-12-13 14:08 UTC 发布）用户实锤「更新后广告全没有拦截」 |
| 关键证据 | #2709（Xiaomi 2410DPN6CC · v2.1.35）：「进程本次启动：无障碍事件 270 · 规则扫描 0」——事件到达但引擎一次扫描都未发起；普通应用（com.v2ray.ang / com.xiaomi.market）被记「应用暂无规则」（全局规则组未命中；同设备更新前 v2.1.34 同订阅正常评估 订阅667·开屏广告-全局）。对照组 #2710（OPPO PKB110 · v2.1.35）引擎正常（说明与状态相关，非全量性代码崩溃） |
| 召回动作 | GitHub Release 480480281 删除 + tag v2.1.35 双端删除（commit 53a83df）+ 三处清单回滚 v2.1.34 + dist/cdn 撤下（commit 6935afb）+ README 已召回标记 + 证据档 v2135 加盖召回印章 |
| 修复（v2.1.36） | ①AndroidMatchHost.consumeEvent 恢复 v2.1.34 无条件 requestRoot（回退 v2.1.35 root 新鲜度复用）；②RuleQuery.queryRules 恢复 sourceUsed 每规则 refresh（回退 v2.1.35 sourceDirty 脏标记）；③保留 hasNoRulesForApp 三元组 memo 前置闸门（判定式与 v34 内联检查完全一致——保守上界：AppRule null activityId 直通 true、GlobalRule null 走 defaultEnabled 乐观路径；memo 按规则摘要实例失效）；④新增 GlobalRuleAudit（androidMain）全局规则组健康审计，挂 A11yService 连接 |

## 二、改动清单

- `AndroidMatchHost.kt`：v2.1.35 root 新鲜度复用块整体回退（内容事件闸门前置保留，注释更新 v2.1.36 复盘）
- `RuleQuery.kt`：sourceDirty → sourceUsed（v34 语义恢复，CRLF 保持）
- `A11yService.kt`：onServiceConnected 挂 GlobalRuleAudit.start()
- `GlobalRuleAudit.kt`（新文件）：ruleSummaryFlow 收集审计——全局组缺席 → WARNING（kind=global_rule_audit level=1），状态翻转去重不刷库
- `build.gradle.kts`：2.1.36 / 96800（v2.1.35 历史块保留并标注已召回）
- `app.js`：appVer/appCode 回落 2.1.36/96800 + CURRENT_RELEASE v2.1.36 记录
- `RuleQueryTest.kt`：sourceNodeRefreshOnlyAfterActionPerformed（v35 语义）→ sourceNodeRefreshedFromSecondRuleOnwards（v34 N-1 语义钉住）

## 三、针对性测试

- jvmTest 全量：714 tests completed，唯一失败 MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers（2 核沙箱并发时序偶发——v2.1.35 会话同款已知失败，基线 git stash 对照与本轮无关）
- 基线对照：ApplicationIntegrationTest 首轮全量冷编失败（EngineEventLogWriter.drain 2000ms 超时）——热态复跑通过；stash 对照通过（负载相关抖动，非本轮回退引入）
- 新增回归：sourceNodeRefreshedFromSecondRuleOnwards 通过（纯浏览态/动作态均 = N-1 = 2 次刷新）
- 符号闸：check-appjs.sh 14 项在场 ✓
- E2E（agent-browser · 412×915 · 无桥模式 · :8923 静态服务）：首页/版本页渲染 ✓；版本记录 = v2.1.36 · 2026-12-13 · 召回修复 + 引擎语义回归版 · 功能 5 条全出 ✓；0 页面错误 / 0 控制台错误 ✓
- 版本闸：check-version-record.py 三方一致（v2.1.36/96800/2026-12-13）✓

## 四、构建与产物

- 构建：`scripts/release-build.sh 2.1.36 dist/adshield-v2.1.36.apk`（四闸：干净树 / HEAD==tag / GKD_* 官方签名注入 / 产物三验）
- 签名证书 SHA-256：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`
- APK SHA-256：`59f436ab0ca5ae8d2f393c54a2090477615886ef5d37228a23db835a7bea0e00` · 3,852,572 bytes（dist/adshield-v2.1.36.apk）

## 五、发布时序（§5.5.5）

1. release(v2.1.36) 提交 → tag v2.1.36 → 四闸构建
2. 发布树提交：dist（+2.1.36）+ 清单三处 + README 版本三件/下载表/SHA + 本证据档
3. tag 移至发布树提交（-f）→ main + tag 推送（GitHub + Gitee）
4. GitHub Release（rel-v2136-body.md + APK 资产）→ cdn 孤儿分支 → extras
5. 六通道抽检（15:33-15:36 UTC）：Gitee raw @cdn ✓ / GitHub Release ✓ / gh-proxy ✓ / ghfast ✓ / jsDelivr gcore+testingcf+cdn ✓（6 通道 5 个逐字节一致——SHA 59f436ab…·3,852,572 bytes）；gh.ddlc HTTP 429×2（通道侧限流，该通道为 Release 资产透传，主源已验，恢复后自动同字节；应用内更新链自带失败降权换道不受影响）。清单抽检：gitee raw main/update/latest.json = 2.1.36/96800/v2.1.36 ✓
6. 答复反馈（15:35 UTC）：#2709（Xiaomi 2410DPN6CC · 召回说明+升级指引+global_rule_audit 验证法）/ #2710（OPPO PKB110 · 状态栏常驻需求入池+升级建议）/ #2707（HONOR PTP-AN00 · 豆瓣坐标误触自查路径）——GitHub 评论 3×201，回复数据面 3 文件（3acbdc08 新建/c3648cb4 新建/80d58d0a 追加）入 extras 通道
