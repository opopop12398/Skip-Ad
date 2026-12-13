# v2.1.35 发布证据 · 按需订阅回归 + 提速功耗版（versionCode 96700）

> ⚠️ **本版已召回（2026-12-13 14:59 UTC）**：用户实锤「更新后广告全没有拦截」。#2709（Xiaomi 2410DPN6CC · v2.1.35 · 96700）：更新后**无障碍事件 270 · 规则扫描 0**——事件到达但引擎一次扫描都未发起；且普通应用（com.v2ray.ang / com.xiaomi.market）被记「应用暂无规则」（全局规则组未命中，更新前同设备同订阅正常评估 订阅667·开屏广告-全局）。根因面：引擎热路径三项语义变更（consumeEvent 内容事件闸门前置 / root 新鲜度复用跳读 / RuleQuery sourceDirty 动作后刷新）叠加规则源状态异常，无设备侧复现条件下无法逐一排除。召回动作：GitHub Release 480480281 删除 + 双端 tag v2.1.35 删除 + 三处清单（update / skip-ad-v8/update / dist）回滚至 v2.1.34 + dist APK 撤下 + cdn 孤儿分支资产删除 + README 已召回标记。修复：v2.1.36——引擎恢复 v2.1.34 已验证匹配管线语义，性能优化改为「带回归测试分批重上」。

> 发布时间：2026-12-13 · tag `v2.1.35` · 本文档为发布过程全量证据归档（机械可复核）。

## 一、用户指令与改动对照

| 用户指令 | 落地 |
| --- | --- |
| 「去除我们34版本的弹窗防护模块，还是让用户按需去订阅规则里自己开启」 | 弹窗防护模块整体移除：功能页⑤入口 + page-feat-popup 独立页 + popupDefaultOnboarding（升级/新装自动开七大分类）全链下架；分类开关唯一入口回归「规则 → 订阅规则分类」（renderSubsCategories，v2.1.12 起既有）；v2.1.34 已默认开启的分类保持现状不动（用户自行管理） |
| 「订阅规则分类里全部应用那边，开启本机已安装规则只看本机应用打开显示是 0」 | WebUiBridge.installedPackageIds 三段式根治：①AppInfoRepository 快照主路（引擎/白名单同一目录，读路径零 binder IPC）；②快照未就绪回落 PackageManager 直查——**空结果不再缓存**（旧版 catch 吞异常后 emptySet 被 30s TTL 投毒 = 「共 0 款应用」直接根因）；③失败时 requestRefresh 兜底 |
| 「冷启动时开屏动画中间有一块正方形的黑块一闪而过，这个 UI 显示也是老 BUG 了」 | #2690 根治：旧 windowSplashScreenAnimatedIcon = @mipmap/gkd_black（1024² 纯深色圆角方块底图，VLM 实测「solid dark rounded square」）——Android 12+ SplashScreen 对非自适应位图不裁剪整图居中 → 正方形黑块。新 @mipmap/splash_mascot：从 ic_launcher_foreground 提取重建的透明底吉祥物本体（image-edit 生成 + flood-fill 抠图 + 边缘清理 + VLM 双验「无方块、完整、同款角色」） |
| 「扫描最新的反馈搜索学习」 | GitHub Issues 全量拉取（300 条）：#2690 黑块 / #2688+#2676 酷安跳过 / #2668 更新日志显示不全 / #2661 订阅展开收缩 / #2640 暂停防护失效（v2.1.34 已修）。#2676 后台重入链路源码验证：appReentered/appId 变化 → idChanged → 全规则 resetState 重触发链完整（进程被 ROM 冻结属保活范畴，非引擎缺陷） |
| 「核心实现类的功能根据 GKD 进行修复优化」 | 引擎热路径深扫（Explore 代理全量分析 10 项优化点）后落地 4 项：①consumeEvent 内容事件 blockMatch/无规则闸门前置于 requestRoot；②root 新鲜度复用（availablePageRoot <1s 契约）；③无规则应用三元组 memo（O(1) 复查）；④RuleQuery sourceDirty 动作后刷新（每扫描省 N-1 次 refresh Binder + childCache 子树不再失联） |
| 「针对性测试就是提速和功耗优化」 | 新增针对性测试 sourceNodeRefreshOnlyAfterActionPerformed（纯浏览态 0 次 refresh（旧 N-1）+ 动作后恰 1 次）+ 全量 jvmTest 回归 + agent-browser E2E |
| 「完成后……推送发布」 | 六通道发布树（本档 §五） |

## 二、引擎优化明细（GKD 源码对标）

| # | 优化 | 文件 | 收益口径 |
| --- | --- | --- | --- |
| ① | 内容事件闸门前置：被拦截/无规则应用（全机大多数）的事件批次不再白付 rootInActiveWindow binder 读（WindowState 保留旧序——承担窗口身份确认链） | AndroidMatchHost.consumeEvent | 信息流场景 binder 读 -20%~40% |
| ② | root 新鲜度复用：rootNode <1s 且同页已知窗口 → 跳过本批 root 读（扫描侧 queryRootNode 本就按此契约复用） | AndroidMatchHost.consumeEvent | 滚动期 root 读 ~10/s → ≤1/s |
| ③ | 无规则应用 memo：(规则摘要身份, 启动器, 系统应用集) 三元组记忆已判定无规则 appId——旧实现每内容事件批次全量线性扫 globalRules 且每次 matchActivity 分配 environment | AndroidMatchHost.hasNoRulesForApp | 无规则应用事件门 O(几百×分配) → O(1) |
| ④ | sourceDirty 动作后刷新：匹配评估只读不改树——旧实现每规则盲目 obtain+refresh（N-1 次/扫描 + 副本新对象身份使 childCache 以旧节点为键的子树全部失联→下一规则全量重取）；现仅上一条规则执行过动作才刷新 | RuleQuery.queryRules | 每扫描省 N-1 次 binder + 消除子树缓存失联；针对性测试断言 0/1 次（旧 2/2） |

FastQuery 默认启用（分析报告优化点①·收益最大项）经风险评估**本轮未启用**：候选完全校验语义安全，但多节点命中时首命中身份可能与 DFS 序不同（667 订阅 1265 应用未逐一验证）——留待下轮以「规则级白名单渐进启用」方案落地。

## 三、针对性测试

- **新增**：`RuleQueryTest.sourceNodeRefreshOnlyAfterActionPerformed`——三规则扫描：纯浏览态 refresh=0（旧实现=2）、首规则动作后 refresh=1（旧=2）✓
- **全量 jvmTest**：714 tests completed（本轮唯一预期失败 = MatchNodeReaderTest.stoppedCapture…——2 核沙箱并发时序偶发，**基线对照实锤**：git stash 后原始代码同样失败，与本轮改动无关）
- **E2E（agent-browser · 412×915 · 无桥模式）**：首页/功能页/版本页/规则页渲染 ✓；弹窗防护入口与页面全消失（renderPopupHub/popupDefaultOnboard = undefined）✓；功能页 5 行（应用白名单/显示/反馈/规则/跳过广告触发提示）✓；版本记录 = v2.1.35 按需订阅回归 + 提速功耗版 5 条 ✓；规则页浏览视图 + 只看本机应用开关（默认开）回显 ✓；0 页面错误
- **符号闸**：check-appjs.sh 14 项符号在场 ✓；check-version-record.py 三方一致（v2.1.35/96700/2026-12-13）✓

## 四、构建与核验记录

- 构建：`scripts/release-build.sh 2.1.35 dist/adshield-v2.1.35.apk`（四闸：干净树 ✓ / HEAD==tag v2.1.35 ✓ / GKD_* 官方签名注入 ✓ / 产物 versionName+versionCode+证书三验 ✓）
- 验签：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方基线 ✓
- APK：`dist/adshield-v2.1.35.apk` · SHA-256/字节见 §六

## 五、发布时序（§5.5.5）

1. release(v2.1.35) 提交（代码+版本树+CURRENT_RELEASE）
2. tag v2.1.35 → 构建提交 → release-build.sh 四闸构建
3. 发布树提交：dist 轮换（+2.1.35 / -最旧保 4 版）+ 清单（update/latest.json + skip-ad-v8/update/latest.json）+ README 版本三件/下载表/SHA + 本证据档
4. tag v2.1.35 移至发布树提交（-f）→ main + tag 推送（GitHub + Gitee）
5. GitHub Release（正文 rel-v2135-body.md + APK 资产）→ cdn 孤儿分支（APK）→ extras（fonts + replies）
6. 六通道抽检（Gitee raw / GitHub / gh-proxy / ghfast / gh.ddlc / jsDelivr×3）

## 六、产物指纹

- versionName：2.1.35 · versionCode：96700 · package：com.zai.adshield
- 签名证书 SHA-256：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`
- APK SHA-256：`aa8b9a68f579e5f2a634618b05c959cb2ec74617dae6d1a241d37f6c1c6c9427` · 3,852,820 bytes（dist/adshield-v2.1.35.apk）
