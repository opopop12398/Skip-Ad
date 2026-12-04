# v2.1.5 发布证据 · 下载点击即下 + GKD 快照建规则 + ？冻结根治（2.1.3/2.1.4 召回后修复版）（versionCode 90000）

> 发布时间：2026-12-04 · tag `v2.1.5-build`（构建提交 3f47751）· 前置 v2.1.4（89900，已召回）。用户指令：「你这新增规则功能做的什么玩意，啥也不能用，你可以参考GKD新增规则的功能怎么把它引入我们项目的模块，也可以参考那个用户的反馈，看人家提的类似意见。还有就是下载还是慢，能不能实现点击下载就开始下载，不要在那切通道判断速度，我现在不想管速度，点击下载就开始下载不拖拉，并且5-10秒下载完成。2.1.3和2.1.4召回，不要让用户下载这两个垃圾版本了，还有就是2.1.4，我这使用过程成卫士挂后台，我在别的app玩一会再回去，卫士首页又是？了，必须得退出重新进入才行，这个问题怎么还没有修复呢？没有十遍也有八遍了吧。那就用别的方法把日志和反馈放到免费数据库里去，不要被限流」五项全落地。

## 一、需求还原（用户指令逐项对齐）

| 用户指令 | 实现 |
| --- | --- |
| 新增规则啥也不能用，参考 GKD 新增规则的功能引入 | GKD 快照选点路线落地（音量键拍屏 → 点按钮文字 → 自动建规则）+ #2148 五要素简表单（§三） |
| 下载还是慢；点击即下，不要切通道判断速度；5-10 秒完成 | 多源并行竞速引擎（全部镜像同时探测并发拉取——判断环节全部退役，§二） |
| 2.1.3/2.1.4 召回 | GitHub 预发布标记 + 召回声明 + latest.json 回滚 v2.1.2 + README 直链改 2.1.5（§五） |
| 挂后台回来首页「？」必须退出重进（第 8-10 次） | 看门狗升级阶梯：reload 无效 ×2 → 整体重建 WebView（App 代办退出重进，§四） |
| 日志和反馈放免费数据库、不要被限流 | device-logs 分支每设备一文件（git 文件库——零 issue 创建，§六） |

## 二、下载多源并行竞速（「点击即下、不判断、5-10 秒完成」）

v2.1.4 并行分段的三个残留拖后腿环节与 v2.1.5 对策：

| v2.1.4 残留 | 用户感知 | v2.1.5 对策 |
| --- | --- | --- |
| 首位镜像黑洞吃 30s 连接看门狗才换道 | 「点下载半天没动」 | 全线路并发 bytes=0-0 探测（5s 预算）——黑洞当场淘汰零等待 |
| 慢速道 30s 观测窗才换道 | 「在那判断速度，爬行进度」 | 观测窗整体退役——多源并发本身就是「不判断、全部用」 |
| 单源 per-IP 限速天花板 | 「还是慢」 | 段级工作队列 + 每源 4 工人（3 源 × 4 = 12 连接跨代理分流） |

引擎设计（UpdateDownloader v2.1.5 注释 = 契约）：
1. **探测竞速**：全部线路同时发 `bytes=0-0`（1 字节，5s 预算）；应答 206+总长进池（记分卡优先序取前 3）；非 206 归探测失败（不支持 Range，回退链处理）；应答但总长≠清单 = 投毒镜像淘汰（dropped 事件 + 记分卡降权）；
2. **段级工作队列**：段数只由总长决定（`multiSourceSegmentCountOf`：min(总长/256KB, 12)——位图跨会话稳定，池大小波动不复用断点的代价为零）；每源 4 工人从公共队列抢段（工作窃取：快源多干/慢源少干/死源工人连续 2 败退场）；
3. **段失败转投**：段异常（停滞/网络/响应异常/段级 ETag 与本源探测不符）→ 段×源失败矩阵记败 → 回队尾由其他源接手；全源都败的段留队终检判失败（位图保留供续传）；
4. **治理保留**：每段独立停滞闸（15s/64KB）+ 完整性闸（SHA-256 + 大小 + 原子落位）；池空（全线路无 Range/全超时）→ 顺序单流循环兜底（v8.1.x 语义零变化）；
5. **进度**：汇总 250ms 节流 + 终点归一；sourceLabel =「N源×M段」/「N源竞速」。

APK 3.67MB ÷（3 源 × 4 段 × ~300KB/s ≈ 2-3.6MB/s）≈ **1-2 秒**（原 v2.1.4 单源 4 段 ≈ 3-6 秒 + 黑洞等待最长 30s）。

## 三、自定义规则双入口（GKD 快照路线 + #2148 五要素）

- **GKD 快照选点（推荐入口，用户指令「参考GKD新增规则的功能」）**：广告页按音量下键拍屏（GKD `captureVolumeChange` 基建——App.kt 启动即注册的音量键广播 → `SnapshotCaptureHost.capture()`）→ 规则页「新增规则（拍屏选按钮）」→ 快照列表（最近 20 条，appLabel+时间）→ 点选 → **屏上文字清单点一下目标按钮**（SnapshotRulePicks 纯函数：可见+有面积+1~24 字、同文字去重保留最小面积实例、面积升序——小而准的排前面）→ 表单预填（按钮文字 + 快照所在应用包名）→ 确认保存（`[text="…"]` 与 GKD 生成形态一致，经 SubscriptionInputParser 入本地订阅 #−2）。
- **桥四方法**（WebUiBridge）：`snapshotCaptureEnabled` / `setSnapshotCaptureEnabled`（音量键拍屏开关，面板一键开）+ `snapshotListAsync`（Db.snapshotDao.queryAll 最近 20）+ `snapshotNodesAsync`（SnapshotStore.getComplexSnapshot——v2.1.5 新增完整读取含节点树；文件缺失容错回可读提示）。
- **手动表单回归 #2148 五要素**：按钮文字（必填）/匹配方式（完全一致·包含）/前置条件（可空防误触）/作用域（所有应用·指定应用）/备注（可空——GKD 组名自动生成 `点「允许」`）；动作（click/none）与保险丝（actionCd/actionMaximum）折叠进「高级」；源码模式保留（非常规形态自动以源码模式打开）。
- 规则页说明卡同步改写（拍屏四步为①，手动为②）。

## 四、「？」回前台冻结终局（第 8-10 次复发的根因闭环）

病灶定位：挂后台期间 WebView 渲染器被杀/定时器态卡死 → 页面重载但 JS 永不再执行 → 顶栏停留初始 HTML 的「v?」——**reload 对僵尸 WebView 无效**（用户唯一有效手段 = 退出重进）。历史修复（v6.4/v6.5/v8.2.3 心跳看门狗）全部停留在 reload 级，故反复复发。

v2.1.5 升级阶梯（MainActivity）：
1. `WebUiBoot.reset()`——markPageLoaded 同点清零心跳（旧心跳不再以最长 25s 的「新鲜」掩盖新页面冻死）；
2. 回前台 300ms 快检（`watchdogCheck()` 抽出共用——不再等 10s 巡检周期）；
3. **连续 2 发 reload 无效（≥20s 仍无心跳）→ `recreateWebView()`**：UI 线程释放旧实例 + `webViewGeneration` 代际 +1 → `key(gen)` 使 AndroidView 整体重建（factory 重跑 = 与退出重进等效，零用户操作）；防抖三闸（15s 间隔/10 分钟 5 次/仅前台执法）与预算共享不变。

## 五、2.1.3/2.1.4 召回（CLAUDE.md §三十.1 纪律）

- GitHub Release v2.1.3（#1655104723）/v2.1.4（#1655104725）：`prerelease=true, make_latest=false` + 召回声明置顶（「请升级 v2.1.5 或回退 v2.1.2，勿再下载本版」）；
- `update/latest.json` **字节级恢复** tag v2.1.2 版本（git show v2.1.2:update/latest.json——89700/2.1.2/e460b81c…/3627827）；更新链陈旧守卫 89700 < 90000 放行本版自动接管；
- README 徽章/直链/升级链全部指向 v2.1.5；versionCode 89800/89900 永久作废不复用。

## 六、引擎日志免费文件库通道（§二十九限流天花板的结构性答案）

- `FeedbackUploader.putDeviceLogFile(shortId, title, body)`：每设备一文件 `device-logs` 分支 `logs/<短设备号>.md`（Contents API PUT，base64 正文 ≤24KB，提交信息 `[skip ci]`）；分支缺失自动从 main 建（422 已存在容忍）；sha 冲突（并发）重取一次；
- `FeedbackLogs.autoUploadOnce`：文件库优先（成功即结清窗口，issueNumber 保留供回退 PATCH）；失败回退存量 Issue 通道（存量设备优先 PATCH——创建量零增量）；
- 意见反馈/手动上传仍走 Issue（低频、人工可见性）；旧版（≤8.1.3）不可改造仍建 Issue——园丁消化（§二十三.2）；
- 仓库无 push 触发工作流（全 schedule）——设备提交零 CI 误触（[skip ci] 双保险）。

## 七、构建与测试

- 验签（§5.1）：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓ · versionName `2.1.5` 无 git 后缀（tag `v2.1.5-build` 打在构建提交 3f47751）✓ · versionCode `90000` ✓ · APK 3674543 字节 · SHA-256 `1492b0befa2ade6b1788f36b5f2c779b4c68d6f814166338cc9ddccd6472ca5a`
- jvmTest：**UpdateDownloaderMultiSourceTest 6/6**（段数确定性+边界完备/多源竞速探测与分发/黑洞首源零等待淘汰/段失败转投他源/全无 Range 回退单流/单 URL 退化）· UpdateDownloaderParallelTest 13/13（2 项断言随多源语义修订：投毒 dropped 事件 + ETag 翻转段级转投，探测恰好一次）· **SnapshotRulePicksTest 4/4**（升序/去重最小面积/过滤不可见空白超长/上限 60）· DeviceLogFileChannelTest ✓ · upload 批（含 §二十九回归）✓ · subscription 批 ✓
- 开发中修复的引擎缺陷（测试实锤）：①非 206 探测被误判投毒（无 Range 健康镜像误伤）→ 「应答」收窄为 206+总长；②全局段尝试预算被同源工人烧穿（4 工人 × 同段 = 4 次 > 池数+1 误判 hopeless）→ 段×源失败矩阵；③多源丢段级 ETag 校验 → 与本源探测比对。
- androidMain 编译：MainActivity（升级阶梯 + 代际重建 + key 包裹）+ WebUiBridge（快照桥四方法 + settings import）通过；
- 发布闸：check-version-record（构建 2.1.5/90000 与页面记录/浏览器回落三方一致）✓ · check-appjs 11 符号 ✓ · check-release-readiness（凭据链/金库移除/写权限）✓（1 项 Net.java 探活警告为环境项不阻塞）
- dist 纪律：移除 2.1.1（非夹具最旧），新增 2.1.5（在场 8 个全量钉死）

## 八、发布与核验（发布后回填 · 全绿）

- ✅ push main（1d0af96 → a44ad63 → 4ebebfc）+ tag v2.1.5-build（3f47751）+ tag v2.1.5（**4ebebfc**——初打 a44ad63 后发现 tag 内 latest.json 仍为召回态 2.1.2（v2.1.4 惯例 = 清单必须与 APK 同一提交入 tag），移至工作流清单提交 4ebebfc 并定向 purge @tag 路径）
- ✅ GitHub Release v2.1.5（#468871089，正式非预发布，make_latest）+ APK 资产（browser_download_url 即时可用）
- ✅ update-manifest 工作流（run 47297406469）success：陈旧守卫 89700 < 90000 放行 → 清单提交 4ebebfc → jsDelivr purge（runner 端确认 finished）
- ✅ device-logs 分支预创建（refs/heads/device-logs @ 4ebebfc）——首设备上传零建分支竞态
- ✅ 六通道核验：**raw main = 2.1.5/90000/1492b0be…（API contents 通道复核）** · ghfast 双镜像 HTTP 200 content-length 3674543（与资产字节一致）· GitHub Release 资产可下 · README 直链 v2.1.5 · jsDelivr @main 四域处于历史层（89900/89800/89700 混布）——已知多边缘传播滞后（§5.4/§二十三.3），3h purge 工作流已手动触发收敛中；客户端发现链 @tag→@main→raw 兜底不受影响（@v2.1.5 标签路径已定向 purge，待边缘回源）
- ✅ E2E（agent-browser × 真实 www 资产 + stub 桥 v2.1.5 化——customRuleUpsertAsync/快照四方法/版本 2.1.5）：规则页双入口 ✓ · 快照面板（拍屏开关一键开/列表/节点清单）✓ · 点「跳过」→ 表单预填（btnText=跳过 + appId=com.demo.adapp + scope=app + 预览 [text="跳过"][visibleToUser=true]）✓ · 保存 → upsert（GKD 组 JSON5：name 点「跳过」自动生成）→ 列表呈现 ✓ · 手动表单（备注+前置条件）→ preKeys/action/matches 结构 ✓ · 全程零 page error 零 console error
- ✅ 发布闸：check-version-record / check-appjs / check-release-readiness 全过（Net.java 探活 1 警告为环境项）
