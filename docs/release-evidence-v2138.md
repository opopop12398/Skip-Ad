# 发布证据档案 · v2.1.38「能耗大减半 + 后台切回根治 + 版本提醒零丢弃版」

> 本档案为 v2.1.38 发布过程的永久证据记录。前序档案：`release-evidence-v2137.md`。
> 发布会话说明：v2.1.38 的功能开发、构建与测试在上一会话完成（commit 1aaa46a + tag + APK 构建），
> 因会话中断未走完发布流程——本会话接续完成发布树（清单三处 / README / dist 轮换 / 本档案）、
> 全套预检、推送与通道验证，未改动任何引擎/H5 代码（APK SHA 与 1aaa46a 构建产物一致）。

## 一、用户指令与需求映射

| 用户原话（IM 2026-12-13） | 落地 |
|---|---|
| 「扫描最新的日志和反馈解决优化其问题」 | 12h 反馈扫描（#2732/#2714/#2737 能耗画像 + #2740/#2738 跳过记录）实证定位 |
| 「把那个跳过记录生成名单去掉……有些 app 已经开启，导致不能跳转，所以直接去掉」 | 白名单「按跳过记录生成名单」按钮/文案/逻辑整体下架（名单语义反转残留防护根治） |
| 「优化能耗问题……把能耗优化至少 -50%」 | 能耗三阶治理（见下）+ CLAUDE.md §五十一永久记录 |
| 「提高跳转速度」 | 开屏保护窗零合并 + 后台切回 pageAge 归零（与冷启动同口径全速） |
| 「优化一个 app 长久在后台再次切回去时出现广告无法跳过问题」 | 前台会话重入复位（静默 >10s 首个观察 = 会话重入 → 规则全量复位） |
| 「版本更新有时候不提示」 | 提醒零丢弃（搁浅根因 + 丢弃根因双修）+ CLAUDE.md §五十一永久记录 |

## 二、能耗三阶治理（用户红线「至少 -50%」）

12h 反馈实证画像（能耗模型：事件 0.22µWh/件 + 扫描 0.72µWh/扫）：

| 反馈 | 设备 | 事件 | 扫描 | 估算 |
|---|---|---|---|---|
| #2732 | Samsung SM-S9380 | 8811 | 2490 | 3730µWh |
| #2714 | Xiaomi 23046RP50C | 86936 | 10175 | 26451µWh |
| #2737 | realme RMX8899 | 2780 | 2025 | 2069µWh |

三刀（skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/input/MatchTimingPolicy.kt）：
1. `settledContentFloorMillis` 800→1600ms——稳态扫描 1.25→0.625 扫/s 再砍半；
2. 新增 `splashFastWindowMillis`=1500 开屏零合并保护窗：窗外未稳态突发内容事件按
   `contentMergeMillis`（100ms）合并（此前 10+ 事件/s 全部逐条入管线——事件量主体来源；
   合并后 ≤10 事件/s 固定节拍，与 GKD 上游 contentMerge 无条件合并对齐）；
3. 节点缓存 TTL 回补 v2.1.34 实证值（text 1.5s / 无 text 3s）——单扫树读 Binder 成本直接下降。

三红线不动：开屏/新窗口（WindowState）零地板零合并；开屏窗内（pageAge≤1.5s）零合并；
动作后 3s 验证窗零地板。

## 三、后台切回根治 + 版本提醒零丢弃 + 名单生成下架

- **后台切回**（AndroidForegroundState）：前台观察锚（updateTopActivity 全路径刷新）+
  静默 >10s 首个观察 = 会话重入 → 同 idChanged 全量复位（actionMaximum/冷却/MatchTimeout
  清零重新武装）+ appChangeTime 刷新（pageAge 归零——切回后开屏/弹窗全程未稳态零地板、
  follow-up 全速 300ms，与冷启动同口径）。
- **版本提醒**：①搁浅根因——splashTipShown 会话旗标（实弹过一次后「即将弹出」态不再占用）
  + 兜底定时器自重排（≤3 轮）；②丢弃根因——updNotifyFound 统一入口分流：版本页前台就地
  渲染清单+下载按钮（renderUpdateInVersionPage）、下载中排队 updPendingDl 终态后仅严格
  更新版补弹、处置钉按设计静默。
- **名单生成下架**（用户指令「直接去掉」）：生成后关闭「仅名单内生效」→ 名单语义反转回
  默认让路——批量入单应用全部静默失去防护且无从归因；按钮/文案/逻辑整体移除，入口回归手动勾选。

## 四、测试面（1aaa46a 提交内完成，本会话复核）

| 项 | 结果 |
|---|---|
| jvmTest MatchInputsTest（1600ms 时序翻新 + postSplashBurstMergePacesUnsettledFloodsButNeverTheSplashWindow 专项：开屏窗内 20ms 洪流逐条接受/窗外 100ms 节拍/WindowState 永不合并） | ✓ 全绿 |
| jvmTest MatchDeadlinesTest | ✓ 全绿 |
| compileAndroidMain（签名铁闸注入） | ✓ |
| check-appjs 语义闸 | ✓ |
| check-version-record --expect-version 2.1.38 | ✓ |
| secret-scan | ✓ |
| E2E agent-browser 桩桥九断言（生成按钮移除/仅名单内生效三态/搁浅根治/排队释放/版本页就地渲染/下载中排队/终态补弹/同版不补弹/控制台零错误） | ✓ 全绿（reports/e2e-v2138-*.png） |

## 五、发布核验（本会话）

| 项 | 结果 |
|---|---|
| APK 签名（apksigner V2 证书） | `05ada6e3f7a4…738e6f79` == 官方基线 ✓ |
| APK 版本（aapt badging） | versionName 2.1.38 · versionCode 97000 · com.zai.adshield ✓ |
| APK SHA-256 | `3bf39fe46692077cc64c2212c0b438897cb504cae76baa0dc5c00df2729de559` · 3857172 字节 |
| 清单三处一致（update/ · dist/ · skip-ad-v8/update/） | 2.1.38 / 97000 / SHA 同源 ✓ |
| 清单通道（update_manifest.py 生成） | Gitee @cdn 首道 + 三 Release 代理 + 三 @cdn CDN + 官方殿后（7 条）✓ |
| test_update_manifest.py | 52/52 ✓ |
| 通道抽检（发布后实测） | 见 §六 |

## 六、通道抽检记录（发布后实测 · 2026-12-14 04:30 UTC）

| 通道 | 结果 |
|---|---|
| GitHub Release 资产 | ✓ 3857172 B · digest `sha256:3bf39fe4…` 与实算一致（Release ID 481109746） |
| Gitee raw cdn APK | ✓ 200 · 3857172 B · SHA-256 `3bf39fe4…` 逐字节一致（302 签名链跟随后全等） |
| jsDelivr @cdn gcore | ✓ 200 |
| jsDelivr @cdn testingcf | ✓ 200 |
| jsDelivr @cdn cdn | ⚠ 301（fastly 域 301 历史已知形态，不收——v2.1.8 定案） |
| gh-proxy.com Release 资产代理 | ✓ 200 |
| ghfast.top Release 资产代理 | ✓ 200 |
| 清单（Gitee raw） | ✓ 2.1.38 / 97000 / tag v2.1.38 |
| 清单（ghfast 代理 GitHub raw） | ✓ 2.1.38 / 97000 |
| 清单（GitHub raw 境内） | 沙箱不可达（常态——境外可达，多源合流已覆盖） |

## 七、答复反馈（2026-12-14 · GitHub 评论 3 条）

- **#2732**（Samsung SM-S9380 · v2.1.37 日志 · 能耗画像①）：能耗三阶治理说明 + v2.1.38 升级指引
- **#2714**（Xiaomi 23046RP50C · v2.1.27 反馈 · com.kylin.read 无规则 + 极端能耗画像 86936 事件）：无规则定位 + 拍屏自建规则教学 + v2.1.38 能耗修复说明
- **#2737**（realme RMX8899 · v2.1.37 日志 · 能耗画像③）：防护正常确认 + v2.1.38 说明
- 答复脚本：scripts/release-tmp/reply-issues-v2138.mjs（3/3 OK）
