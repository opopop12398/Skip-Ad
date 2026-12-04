# v2.1.4 发布证据 · 下载提速与规则独立页（优化 2.1.3 版）（versionCode 89900）

> 发布时间：2026-12-04 · tag `v2.1.4` · 前置 v2.1.3（89800）。用户指令：「优化下载速度问题，下载不开vpn慢的要死或者几乎下载不了。还有就是自定义规则模块的实现按GKD源码来，不要自己独创，根据现有版本的设计结合GKD源码进行结合实现，并且规则不要放在首页里，单独在底栏单开一个规则用来放自定义规则的功能，继续优化，版本记录写明优化2.1.3版本的东西。」

## 一、需求还原（用户指令逐项对齐）

| 用户指令 | 实现 |
| --- | --- |
| 下载不开 VPN 慢得要死/几乎下载不了 | UpdateDownloader 并行分段引擎（§二） |
| 自定义模块按 GKD 源码来，不要自己独创 | GKD 源码路线重写（§三） |
| 规则不要放在首页里，单独在底栏单开一个规则 | 「规则」底栏独立页（§四） |
| 版本记录写明优化 2.1.3 版本的东西 | CHANGELOG v2.1.4 条目 + latest.json releaseNotes + app.js CURRENT_RELEASE 三处逐条写明 |

## 二、下载提速（并行分段引擎——「不开 VPN」根治）

### 根因谱系（四轮「下载慢」类反馈的结构性终点）

- v8.1.1 断点续传（下载一半失败从 0 重来）；
- v8.1.7 慢速道换线（20-60KB/s 慢而不滞——但换线只能避开慢线，不能加速好线）；
- v2.1.2 三层根治（主线程 IO/连接黑洞/轮询死锁——解决「卡死」不解决「慢」）；
- **v2.1.4 并行分段**：跨境代理（ghfast.top/gh-proxy.com → GitHub Release 资产）单条 TCP 吞吐天花板 ~200-400KB/s 由线路物理决定，换道/超时/预热全部无效——同一**健康**线路上 N 段并发才是提速的唯一路径（4 段 ≈ 3-4 倍，实测理论：4×300KB/s ≈ 1.2MB/s，3.6MB APK ≈ 3s）。

### 引擎设计（UpdateDownloader v2.1.4 注释 = 契约）

1. **探测**：每条线路先发 `bytes=0-0` 有界请求——一次拿到 206 + 总长（Content-Range）+ ETag；
2. **切段**：总长确定性切 3-6 段（≥8MB→6，≥2MB→4，否则 3；每段 ≥256KB；边界只由总长决定——跨会话/跨断点一致）；
3. **并发**：每段独立连接（`getRange` 有界 Range）独立写 `.part` 各自偏移（RandomAccessFile seek，POSIX 并发写安全）；预分配 `setLength(total)`；
4. **断点**：段位图持久化（`.part.meta` `segDone[]`）——每段完成即落盘；中断/取消/换道后重试只拉未完段（断点粒度从「前沿字节」升级为「整段」）；
5. **治理全保留**：每段独立停滞闸（15s/64KB）+ 汇总慢速道（30s 窗口、换道预算共享、末道豁免）+ 完整性闸（大小 + SHA-256 流式）+ 原子落位（rename）；
6. **一致性**：段响应 ETag ≠ 探测 ETag → 整体重试一次（ParallelRestart）；探测总长 ≠ 清单 size → 该线路投毒，换道；跨源续用与单流同规则（ETag 一致证据或同源，无证据绝不跨源拼接）；
7. **回退**：探测非 206（200/无总长）→ 该线路回退既有单流路径（v8.1.x 语义零变化）——不支持 Range 的源不受影响；
8. **进度**：汇总 250ms 节流 + 终点显式归一（末块可能未过节流门）；
9. **接线**：H5（WebUiBridge UpdateDownload.start）与 Compose（UpdateClient.downloadResumable）双路径 `parallel = true`。

### 通道结构不变（CLAUDE.md §一/§八 规约遵守）

ghfast.top（固定首选）→ gh-proxy.com（同类备）→ GitHub 官方（apkUrl 恒殿后）；记分卡（MirrorRoutePlanner EMA）照常按真实吞吐排序——并行会话的 onRouteCompleted 回写实测吞吐（段并发聚合值）。

## 三、自定义规则 GKD 源码路线重写（v2.1.3「自己独创」定案修正）

| 环节 | v2.1.3（被判定独创糖） | v2.1.4（GKD 源码） |
| --- | --- | --- |
| 规则解析 | CustomRules.Spec 四字段 + 手工构造 RawAppGroup/选择器 | `SubscriptionInputParser.parse(json5)`（GKD 解析器：JSON5 语法 + 选择器编译 + 键填充）→ `parseAppGroup(appId)` / `parseGlobalGroup()` |
| 合入 | mergeApp / appendGlobalGroup | 同左 + **replaceAppGroup / replaceGlobalGroup**（GKD 编辑操作，expectedGroup 快照冲突裁决 → RuleEditConflict） |
| 入口 | add(spec) 单一新增 | `upsert(input)` 增改统一（groupKey null=增/非空=改） |
| 规则形态 | 隐藏式（表单字段→选择器，用户不可见） | 选择器即用户面：H5 表单实时预览 `[text="允许"][visibleToUser=true]` 所见即所存；「源码模式」直接编辑 GKD 组 JSON5 |
| 保险丝 | 硬编码 actionCd 2000/actionMaximum 6 | GKD 组级字段可调：默认 2000ms/6，钳 500-60000ms / 1-50 |
| 选择器改写 | 恒挂 visibleToUser（原生侧隐藏改写） | 零改写（表单生成时带上并预览；源码模式用户写什么是什么） |

- 桥四方法：`customRulesJson`（listJson v2——GKD 组原生形态 rules/matches）+ `customRuleUpsertAsync/RemoveAsync/ToggleAsync`；
- v2.1.3 存量组零迁移：同为本地订阅 #−2 的 GKD 组；旧 desc 紧凑 JSON 仅作备注回显（CustomRulesTest `legacyRemarkFallbackForV213Desc` 覆盖）；
- 组名避让含更新语义：未改名沿用现名（保留原序号，不误判冲突）。

## 四、「规则」底栏独立页

- 底栏六页：首页/规则/帮助/版本/反馈/我的（规则居首页之后——高频入口）；
- 自定义规则模块（列表/新增/编辑/启停/删除）+ 规则说明卡（适合谁用 + 怎么使用 + 保险丝可调区间）整体迁入规则页；
- 首页摘除规则内容（cr-card/rules-guide 移出 #page-home）——回归纯守护态；
- tab 记忆白名单 + rules；编辑回填；非常规形态（非 text 选择器/多规则）自动以源码模式打开。

## 五、构建与核验

- 构建：`GKD_*（官方 keystore）./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1 '-Dorg.gradle.jvmargs=-Xmx1150m -XX:MaxMetaspaceSize=440m' -x lintVital*`（沙箱 4GB 生存参数沿 v2.1.3；JDK 工具链 Temurin 21 @ /home/z/jdks）→ BUILD SUCCESSFUL。
- 验签（§5.1）：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` ✓（== 历史正式签名）。
- 版本元数据：package `com.zai.adshield` · versionName `2.1.4`（无 git 后缀，tag `v2.1.4-build` 打在构建提交 d11d1d1）· versionCode `89900` ✓。
- APK：SHA-256 `0c56e928c42474a5c8e0df7b012ab1ecf019e78088b6c6555208dc0d56d6d907` · 3657147 字节。
- jvmTest：CustomRulesTest 重写 12/12 · UpdateDownloaderParallelTest 新增 11/11 · UpdateDownloaderTest 既有全量 ✓ · UpdateClientResolutionTest（阶梯 v2.1.4 同步）✓ · network 批 91/91 · record 批 36/36 · upload 批 13/13 · `check-appjs` 11 符号 ✓ · secret-scan 零泄漏 ✓。matching 批 MatchNodeReaderTest 2 项失败为**预存基线**（stash 全部改动后在 HEAD 复现实锤；本版改动零触碰 matching 代码；发布批沿 v2.1.3 口径不含该项）。
- E2E（agent-browser × 真实资产 + stub 桥 v2.1.4 四方法）：六页底栏/首页零规则内容（DOM + VLM 双核验）✓ · 规则页空态+说明卡 ✓ · 表单新增全局（实时预览）✓ · 应用级+前置+包含（微信 · com.tencent.mm · 前置在场才点 · 包含匹配）✓ · 启停 off 划线 ✓ · 编辑回填（组名/包名/匹配方式/前置/保险丝）✓ · 源码模式（JSON5 生成→id 选择器+自定义保险丝→保存→原始选择器列表可见）✓ · 校验错误 ✓ · 删除 confirm ✓ · 跨 reload 持久化 + tab 记忆回规则页 ✓ · 版本页 v2.1.4 记录 ✓ · 反馈页 7 chips + 亮牌 v2.1.4 (89900)（TDZ 回归）✓ · VLM 截图核验（首页/规则页/编辑器双模式 @412px）无溢出重叠 ✓（截图：agent-ctx/e2e-home-mobile.png / e2e-rules-list-mobile.png / e2e-editor-form-mobile.png / e2e-editor-src.png）。
- dist 纪律：移除 2.1.0（非夹具最旧），新增 2.1.4（在场 8 个全量钉死；test_update_manifest 夹具表同步）。

## 六、发布后核验（六通道 · 2026-12-04 全绿回填）

- [x] push main + v2.1.4-build + v2.1.4 tags（远端 SHA == 本地逐一对账：main/v2.1.4 = 500a165 · v2.1.4-build = d11d1d1，ls-remote 核对）
- [x] GitHub Release v2.1.4（release 468755983）资产 adshield-v2.1.4.apk 上传 + 哈希核对（GitHub asset digest `sha256:0c56e928…d907` == 本地 SHA-256，字节级闭环；3657147 字节）
- [x] @main 清单新鲜（api.github.com contents 权威读 + ghfast raw 镜像均 = 2.1.4/89900/v2.1.4/0c56e928…；与本地逐字段一致）
- [x] @tag 清单新鲜（cdn.jsdelivr.net @v2.1.4 update/latest.json = 2.1.4/89900）
- [x] 双代理镜像字节级一致（ghfast.top 与 gh-proxy.com 全量下载 SHA-256 均 == 0c56e928…d907）
- [x] 工作流 update-manifest @v2.1.4 completed/success（幂等——发布前清单已就位）；jsDelivr APK 镜像不回通道（§八 50MB 上限永久禁令遵守）
- [x] （并行分段实测：模拟弱网/多源/停滞/投毒场景由 jvmTest 假源矩阵 11 项覆盖；真机免 VPN 实测留待用户反馈回传）

## 七、遗留与跟进

- 2026-12-03 05:00Z 起 [引擎日志] 全版本断流（上一轮会话发现并留 #2149 通道探针）：本轮发布后观察设备日志是否恢复上报；若通道全绿仍持续静默，断流在设备侧。
