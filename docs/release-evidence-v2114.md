# v2.1.14 发布证据（下载会话自动重试 + 订阅单源化 + 规则页精修 + 报告五磁贴 + 帮助页退役）

> 用户指令（IM 八点反馈 2026-12-06）：①按应用精确开关输入框溢出边界（显示 bug）②开关放规则顶部 ③顶部描述新增功耗与订阅挂钩 ④id667 覆盖奥怪则只保留 id667 ⑤底栏帮助模块去除、卫士状态放我的模块 ⑥使用报告精简（不要滚动条、不要那么多信息、按用户图样式、只保留 5 个矩形模块）⑦我的页底注有误 + 检查更新一步直达永久记住 ⑧下载中途失败一次需点重新下载（几乎每次两次）——「反正优化你看着来，前提功能完美运行，针对性测试再推送」。
> 定案档案：CLAUDE.md §三十八。

## 一、问题定位（以用户反馈原文与真实代码为准 · 不臆测）

### ⑧ 下载「每次都要两次」结构性根因（UpdateDownloader 代码链路实锤）

多源竞速会话（v2.1.5）单次失败路径：工人 2 连败退场 + `failedBy` 段×源失败矩阵**会话内永久中毒**（一轮瞬时抖动即可烧穿组合）→ `runMultiSourceSession` 抛异常 → `UpdateDownload` 落 `state=failed` → UI 显示「重新下载」。而位图断点（segDone）完好——用户手动重下只拉缺失段，必然成功。这就是「几乎每次都需要两次」的代码级解释：**第一次承担了抖动，第二次收割了断点**。

### ④ 订阅覆盖实测（当日最新版字节级比对，2026-12-06）

| 订阅 | 应用数 | 重叠 | 独有 |
|---|---|---|---|
| id667 v654 | 1325 | 81（与奥怪） | 1244 |
| 奥怪 v89 | 82 | — | **1（com.zhaopin.social 智联招聘，两组规则作者默认关 enable:false——从未默认生效）** |

结论：667 覆盖奥怪的有效范围 → 只保留 667（单源 = 更少评估负载与同步流量 = 更低功耗）；智联招聘移植官方本地补充（零覆盖损失）。

### ① 搜索框溢出根因

v2.1.13 创建 `.subs-cat-search-row` 类**遗漏 CSS 规则定义**（style.css 无此规则）——搜索行为 block 容器，`.wl-search` 的 `flex:1/min-width:0` 失效，输入框按固有宽度渲染；Android WebView 的 textZoom 跟随系统字体缩放，大字号下固有宽度超过卡片内容宽 → 溢出边界。浏览器实测复现：`rowDisplay: "block"`（应为 flex）。

### ⑥⑦ 其余病灶

报告 v2.1.13 形态（10 磁贴+饼图+Top5+尾注）超出一屏有内部滚动；我的页底注「每 8 小时自动提交一次（一日 3 次）」为 v8.1.6 前旧口径（`FeedbackLogs.AUTO_UPLOAD_INTERVAL_MS = 72h`）。

## 二、修复实现

### Kotlin（3 文件）

- **UpdateDownloader.kt**：多源会话级自动重试（`MULTI_SESSION_RETRY_MAX=2`，线性退避 `sessionRetryBackoffMs`；重开=全新 failedBy 矩阵+全新工人，位图复用只拉缺失段）→ 耗尽回退顺序单流循环（v8.1.x 语义）；`DownloadIntegrityException` 删断点防毒段复用；`CancellationException` 如实上抛；工人段失败微退避 `workerFailureBackoffMs=500ms`；重试 UI 事件复用换道通道（switchingFrom/To/Reason）；探测失败回报去重（防会话重开时记分卡双重降权）。
- **EmbeddedSubscriptions.kt**：86 移入 `removedSeeds`（knownUpdateUrls 含现行 gcore + 历史 cdn.jsdelivr 双通道，精确命中才移除）；seeds 仅 667。
- **VendorSplashRules.kt**：`RULES_VERSION 2→3` + 智联招聘两组规则（组名/键/activityIds/选择器与奥怪源字节级一致，enable:false 语义保留）。

### H5（3 文件）

- **index.html**：按应用精确开关卡置顶 + 订阅分类卡描述功耗挂钩 + 帮助页整页移除 + 卫士状态卡迁入我的页顶部（id 零改动）+ 底栏五 Tab + 报告卡描述五磁贴口径 + 底注 72h。
- **app.js**：路由（help→me 刷新卫士状态、白名单去 help）、`renderReport` 重写为五磁贴（累计拦截整行主数字 + 开屏秒跳/弹窗关闭/拦截应用/能耗估算 2×2；饼图/图例/分组标题/Top5/尾注退役；reportLine/reportSec/RP_PIE_COLORS 清理）、`CURRENT_RELEASE` v2.1.14。
- **style.css**：`.subs-cat-search-row { display: flex }`（溢出根因修复）+ `.rp-tiles-5/.rp-tile-wide`（五磁贴形态）+ `.report-box` 解除 max-height/overflow（零滚动条）+ 退役样式清理（饼图/图例/排行/分组标题/help-group/help-row）。

## 三、针对性测试（先测后推）

| 批次 | 结果 |
|---|---|
| UpdateDownloaderMultiSourceTest | **9/9 绿**：新增 3 项——`transientWaveSessionRetriesAndCompletesWithoutManualRetry`（核心场景复刻：首会话全段×源烧穿→自动重开→第二会话完成，断言无 fallback 事件）/ `sessionRetriesExhaustedFallsBackToSequentialAndSucceeds`（三会话全败→重试耗尽→顺序单流兜底完成）/ `cancellationPropagatesWithoutRetryOrFallback`（真实作业取消——段请求挂起中外部 cancel，CE 如实上抛零重试）+ 既有 6 项回归 |
| 下载器全套 | **44/44 绿**（UpdateDownloaderTest 22 + ParallelTest 13 + MultiSource 9——多轮复跑） |
| 订阅面 | EmbeddedSubscriptionsTest（ids={667}、removedSeeds=[233,86] 契约）/ VendorSplashRulesTest（新增 `v3BatchZhaopinPortKeepsAoguaiSemantics` 智联招聘语义零变化断言）/ BundledSubscriptionAssetsTest（仅 667）/ SubscriptionPatchesTest / SubsCategoryControlsTest 等**全绿** |
| ApplicationIntegrationTest | 独跑**绿**（修正预存断言漂移：标题通道后缀自 v8.1.4 设备后缀上线起 `endsWith("（手动上传）")` 即陈旧——对齐 `（手动上传 · 设备 [0-9a-f]{8}）`） |
| 测试采集器加固 | 两 FakeSource 的 probes/segmentRequests/openGets 改 CopyOnWriteArrayList（并发协程无同步追加高负载下丢更新——「900KB→3 段各拉一次 expected 3 but was 2」假红根因；加固后组合复跑 3+1 轮全绿） |
| check-appjs.sh | 四重语义闸 ✓ |
| agent-browser 视觉验证（mock 桥 · 393px 移动视口） | DOM 断言全过：5 Tab（首页/规则/版本/反馈/我的）/规则页首卡=subs-app-card、搜索行 display:flex、输入框右缘 360≤卡片右缘 377（零溢出）/功耗描述在场/搜索交互 3 行组/我的页首卡=help-status-card、状态行 2、报告恰 5 磁贴（1 整行+2×2，标签与数值全对：210/128/36/6/98.16）/报告区 maxHeight:none 零内滚/底注 72h/版本页 v2.1.14/逐 tab 点击零异常 |
| VLM 截图复核 | 规则页+我的页双图复核：置顶✓/搜索框卡片内✓/功耗描述✓/卫士状态置顶✓/恰 5 磁贴标签全对✓/无滚动条✓/无溢出重叠✓ |

### 环境性说明（4GB 沙箱 · 沿 v2.1.12 先例归因）

低内存全量批跑偶发两处预存 flaky：①ParallelTest 采集器竞态（本轮已加固根治）②SnapshotShareChecks:135 分享竞态（独跑通过，快照分享域与本版改动零交集）。全量首跑 112 项 0 失败；改动域全部专项批次多轮全绿。

## 四、构建与验签

- 构建：tag `v2.1.14-build` 打在构建提交 → `GKD_STORE_FILE/…（gkd-android 相对路径 ../../android-app/keystore/adshield.keystore）:gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`（低内存配方）
- 验签：v2 证书 SHA-256 == 官方证书 `05ada6e3…6f79` ✓ · versionName `2.1.14` 无后缀 ✓ · versionCode `90900` ✓ · package `com.zai.adshield` ✓
- 实测：APK **3,641,252 字节** · SHA-256 `ac37a9b785afe281b9d5bfc6b233c59a1273602d03969ef87fdfba4771757ef1` · v2 scheme `Verifies` ✓ · 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方 ✓

## 五、发布链路

提交 → tag `v2.1.14-build` → 构建 → 验签 → readiness → 探针三通道 → 推送（令牌 `~/.config/skip-ad/gh-token`，/user 200 实测）→ Release `v2.1.14`（正文带 `versionCode: 90900` 行）+ APK 资产 → `update/latest.json` 清单接管 → cdn 孤儿分支 → 答复反馈（#2187/#2182/#2178/#2166/#2165/#2164）。

**发布后核验（逐步状态码）**：
- readiness A-F 全绿（令牌指纹 ghp_… · /user 200 · push=true）
- push：extraheader + HTTP/1.1 配方 → main `ea8175d` + tag `v2.1.14-build` ✓（首试 URL 内嵌令牌形态静默未达——远端核验发现后换 extraheader 配方成功）
- Release `v2.1.14`（id 471009180）创建 ✓ · 正文含 `versionCode: 90900` 行 ✓ · APK 资产 `adshield-v2.1.14.apk`（3,641,252 字节）uploaded ✓
- 清单：release 触发的 update-manifest 工作流自动接管（`73cf313`）——v2.1.14/90900/SHA `ac37a9b785afe281…`/8 镜像，与本地生成版逐字段一致（手动版让位丢弃，无冲突）
- cdn 孤儿分支：`d5f6edd`（adshield-v2.1.13.apk + adshield-v2.1.14.apk）✓
- 六通道抽检（§5.5.6）：GitHub 主源 SHA ✓（首试传输截断，重传即验）· ghfast ✓ · gh-proxy ✓ · gcore @cdn APK 200 + SHA ✓（孤儿分支 pack 小于 50MB 红线，通道健康）· testingcf/cdn.jsdelivr @cdn APK 沿 §5.5.7 红线不可用（清单内即有，下载器按失败线路处理）
- 三通道探针：GitHub API `releases/latest` → v2.1.14 ✓ · @tag `v2.1.14` → 陈旧 2.1.13（**§5.5.5 v8.2.2 同款时序坑**：tag 打在构建提交早于清单提交——jsDelivr 文件缓存锁定陈旧清单 ≤12h；客户端无卡死风险（versionCode>当前 才返回，raw/代理 @main 与 API 兜底链新鲜），仅拖慢相邻版本引导；下版必须严格走「本地 tag@release（不 push）→ 构建 → manifest 提交 → 本地重打 tag → 一次性 push」时序）· @main → gcore 缓存陈旧 2.1.13（12h TTL 兜底内，raw/代理源新鲜）
- 答复：#2187/#2182/#2182/#2178/#2166/#2165/#2164 六条全部 201 ✓（图片点选规划/分类开关指引/大麦规则样本归档）
