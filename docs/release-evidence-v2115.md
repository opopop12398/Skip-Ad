# v2.1.15 发布证据（快照可删除 + 触发提示自定义 + 功能中心重构 + 报告六磁贴 + 全局毛玻璃 · 分阶段 prerelease 零 OTA）

> 用户反馈（2026-12-06 · vivo V2338A · 酷安场景反馈通道）：#2195「可以让跳过通知变成可自定义吗 做小一点 这样可以改成格言之类的」、#2196「快照怎么没有删除选项这样没用快照删不掉」+ IM 大重构指令要点：底栏四页（首页/功能/版本/我的）、功能页垂直列固定五行（应用白名单/反馈/规则/弹窗广告屏蔽/跳过广告触发提示）、规则拆四子模块（订阅规则分类/自定义规则/两份使用说明）、子页多层下钻、弹窗广告屏蔽默认开启、报告磁贴「对称一点更好看」、全局毛玻璃、功耗优化。
> 定案档案：CLAUDE.md §三十九。

## 一、需求定位（以反馈原文与真实代码为准 · 不臆测）

- **#2195**（v2.1.13 · 其他类）：触发提示（Toast）文案硬编码「开屏卫士」且为卫士卡片大形态——用户想要自定义文字（格言）+ 更小的显示形态。既有基础：`SettingsStore.actionToast` 文案字段与 `${1}/${2}/${3}` 模板渲染链（ActionToastTemplate）v2.1.x 已在场，缺 H5 写入入口与紧凑形态。
- **#2196**（v2.1.13 · 功能建议类）：快照列表（「拍屏选按钮」弹窗）只读——没用的快照永久堆积，无删除入口。既有基础：`SnapshotStore.delete`（文件+DB 行同事务清理）原生能力在场，缺桥暴露与 UI。
- **IM 大重构指令**：v2.1.14 底栏五 Tab（含规则/反馈两个重页）信息层次过密——规则与反馈收拢进新「功能」Tab 垂直列，首页只留守护状态与全局开关；弹窗广告屏蔽功能移入功能模块且默认开启；报告磁贴对称化。

## 二、实现清单

### Kotlin（6 文件 · 零引擎/匹配域改动）

- **WebUiBridge.kt**：①`snapshotDeleteAsync(id, cb)`（netCb 异步回调，签名与 `snapshotNodesAsync` 镜像：数据参数在前回调名殿后；按 id 查 `Db.snapshotDao` 命中即 `SnapshotStore.delete`（文件+DB 同事务）；正被规则引用不阻断——规则入库时已拷贝选择器文本；附契约字面重载兜底「回调名在前」直调形态，L1155-1185）；②`setActionToastText(text)`（trim 后空串=恢复默认「开屏卫士」，长度截 40；只改 text——enabled/useSystemToast 读设置现值原样回写，避免覆盖用户样式选择；落盘丢后台协程，桥线程瞬时返回，L332）；③`actionToastPreview()`（按当前已保存设置真实弹一次——文案渲染+精简开关+useSystemToast 全取 settings.value，L361）；④`setStateBool` 新增 `actionToastCompact` 键（L295）。
- **SettingsStore.kt**：state 两字段——`actionToast: String = "开屏卫士"`（既有）、`actionToastCompact: Boolean = false`（新增，L26-29；默认关=不改任何设置保持原样式）。
- **WebUiState.kt**：state 快照 JSON 下发 `actionToast`/`actionToastText`/`actionToastCompact` 三键（L190-194）+ `state.stats.feed` 信息流跳过真实统计（buildStateJson 按组名分类）。
- **AndroidToastUtils.kt**：compact 单行小气泡形态（`buildCompactView` 圆角胶囊，L590+）+ `previewAction` compact 感知三参重载（与真实触发同形态，L172）+ 触发提示 Toast **移除 FLAG_KEEP_SCREEN_ON**（L460/L582——提示只在用户刚交互后出现，屏幕必然已亮，不再阻止熄屏）。
- **SnapshotViewModel.kt / FeedbackReport.kt**：快照删除联动；日志「基本环境」新增能耗估算行（L124：`事件 ${events}×0.22 + 扫描 ${scans}×0.72 µWh`——与页面能耗磁贴同整数式口径，沿用旧版 7.15.14 PowerGovernor 系数，标注估算非实测）。

### H5（3 文件）

- **index.html**：底栏四 Tab（首页/功能/版本/我的）；功能页垂直列五行固定顺序（①应用白名单②反馈③规则四子模块枢纽④弹窗广告屏蔽——行内开关默认开、整行 ≥44px 可点⑤跳过广告触发提示，L112-150）；触发提示子页（精简小气泡开关+自定义内容卡：40 字输入框/变量说明/保存/恢复默认/试一试，L279-317）；规则二级列表（订阅规则分类/自定义规则/两份使用说明）；`.glass-bg` 三光斑背景层。
- **app.js**：四 Tab 路由+功能子页导航栈（featStack 多层下钻，返回头逐层回退；tab 记忆映射 rules/feedback→features，历史记忆值迁移，L201-272）；快照删除 UI（每张右侧删除按钮+`uiConfirm` 页内确认弹窗「删除后不可恢复；已按它创建的规则不受影响」，L1906-1931——`data-snap-del` 先判防误开节点清单）；触发提示读写（toggle-action-toast/toggle-toast-compact/toast-custom-save|reset|preview 三按钮组）；报告六磁贴 `renderReport`（`.rp-tiles-6` 2×3 对称：累计拦截/开屏秒跳/弹窗关闭/**信息流跳过**/拦截应用/能耗估算，L3164-3170）；页面隐藏时看门狗休眠（visibilitychange 门控：隐藏即 clearInterval、可见即恢复，start 幂等，L599-645；**文件尾 5s 心跳轮询刻意不门控**——后台心跳是前台看门狗续命通道，门控会让回前台误判「曾活过后冻死」整建 WebView）；appVer/appCode 浏览器回落值回正 2.1.15/91000（L37-38，自 v2.1.10 四版漂移）。
- **style.css**：毛玻璃体系（`.glass-bg` 三光斑 fixed z0 emerald/teal blur66-88 **零动画**；`.card/.dlg-card` blur14/18+saturate1.35；topbar/tabbar 统一 blur14；`@supports not (backdrop-filter)` 双前缀回退实底白——老 WebView 视觉语义不丢，L38-132+文件尾回退块）；`.rp-tiles-6` 六磁贴网格（`.rp-tiles-5/.rp-tile-wide` 退役）；`feat-*` 全系；`.feat-desc` 两行 `-webkit-line-clamp`（修 390px 窄屏截断：弹窗广告屏蔽行因行内开关占宽最窄，单行 ellipsis 把「——默认开启」整段截掉，L1044-1050）。

### 版本记录回正（门禁副产物）

`appVer()/appCode()` 浏览器回落值自 v2.1.10 起四版未随版本迭代（v2.1.14 轮未跑 check-version-record 闸未暴露）——本轮回正 2.1.15/91000 并纳入 `check-version-record.py` 硬闸（scripts/check-version-record.py L141-146：回落值与构建版本分叉即 fail，「桥真回落假」形态入闸）。

## 三、门禁与测试（先测后推）

| 门面 | 结果 |
|---|---|
| check-appjs.sh | 四重语义闸 ✓（语法/执行/符号/禁令——window.confirm/alert/prompt 零调用点） |
| check-version-record.py --expect-version 2.1.15 | ✓（构建 v2.1.15/91000 · 页面记录同名同码 · appVer/appCode 回落值同源 · 记录形态完整；发布中状态警告=清单 2.1.14 落后于构建，属分阶段预期） |
| 针对性批次 | SettingsRepositoryChecks（actionToastCompact 落盘）/ FeedbackReportChecks（能耗估算行同口径断言）/ SnapshotShareChecks（分享竞态终局根治：移交前取消闸+高熵夹具——v2.1.14 证据文档「环境性说明②」的遗留竞态本轮根治）/ ApplicationIntegrationTest（同步 v2.1.15 契约）全绿 |
| 全量 `:gkd-app:jvmTest` | **665 用例 664 绿 + 1 败**：`MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers`——2 核沙箱负载敏感存量 flaky：matching/ 域自 v2.1.14 零改动（git diff 实证）；v2.1.4/v8.2.0/v8.1.3 证据文档均基线同败（该用例历史即环境敏感）；本轮两次复核（独跑/定向复跑）同败——按 §三十六.3 规约「干净基线复现归因=环境性，如实记录放行，禁止无限重试也禁止静默忽略」 |
| 视觉验证（agent-browser mock 桥） | 23 截图（a-m 系列）全过、console 零 error：四 Tab/功能页五行/规则二级四入口/触发提示子页（开关+自定义卡+三按钮）/快照删除按钮与确认弹窗/报告恰六磁贴（1+2×3 对称，标签数值全对）/毛玻璃回退形态/**窄屏截断修复后弹窗广告屏蔽行描述两行完整显示** |
| 冒烟（可见性门控） | **18/18**：隐藏→看门狗 interval 拆除（零定时器唤醒）→可见→恢复（幂等，重复 visible 零重复注册）；心跳轮询不受门控（后台持续）；全部断言过、零回归 |

## 四、构建与验签

- 构建：tag `v2.1.15-build` 打在集成提交 820d569 → `GKD_STORE_FILE/…:gkd-android:assembleGkdRelease` → **BUILD SUCCESSFUL in 8m 56s**（gradle daemon 配方 `-Xmx1150m -XX:MaxMetaspaceSize=440m`——2 核沙箱低内存配方，daemon-24039 日志实证）
- 验签全表（scripts/apk_meta.py + scripts/apk_cert.py + apksigner）：

| 项 | 值 | 判定 |
|---|---|---|
| package | `com.zai.adshield` | ✓ |
| versionName | `2.1.15`（无 git 后缀——tag 打在构建提交） | ✓ |
| versionCode | `91000` | ✓ |
| v2 签名证书 SHA-256 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方基准 | ✓ |
| apksigner verify | `Verifies` | ✓ |
| APK 字节数 | 3,654,244 | ✓ |
| APK SHA-256 | `df5a556ee9582fc41365d250a0fb998a5f52d32073a3234082379d1593bdb1fd` | ✓ |
| www 资产（app.js/index.html/style.css） | APK 内与源码 **字节级一致**（cmp 全等） | ✓ |

## 五、发布链路（分阶段 prerelease · 零 OTA 推送）

发布顺序：提交（本地 3 提交 214152a→3dd399d→820d569）→ tag `v2.1.15-build` → 构建 → 验签 → 门禁双绿 → **Git Data API 逐提交字节级重放**（github.com git 协议封锁期，/home/z/push_v2115.py：blob(base64 逐字节)→tree(base_tree 增量+tree SHA 全等校验)→commit(原始对象解析 message/author/committer+commit SHA 全等校验)→PATCH main fast-forward+双 tag）→ Release 471183801（**prerelease=true**）+ APK 资产 → 答复。

**发布后核验（逐步状态码）**：
- push：main `820d569` ✓ · tag `v2.1.15-build`/`v2.1.15` 同点 `820d569` ✓ · 树级全量比对（远端递归树 vs 本地 ls-tree -r）零差异零多余 ✓ · compare v2.1.14...v2.1.15-build ahead 3 ✓
- Release `v2.1.15`（id 471183801）prerelease=true · draft=false · APK 资产 `adshield-v2.1.15.apk`（3,654,244 字节 uploaded）✓ · 正文含 `versionCode: 91000` 行与分阶段说明 ✓
- **清单未动（分阶段核心证据）**：`update/latest.json` @main = blob `db0ad42dc4c153927fcfc96ca6adaff51379be0b` 仍为 2.1.14/90900/releaseTag v2.1.14 ✓；`releases/latest` API 仍 v2.1.14 ✓（prerelease 不进 latest 通道）——存量设备 OTA 零推送
- manifest 工作流 run **#47651652584**（update-manifest · head_branch v2.1.15 · conclusion success）：步骤「Pre-release 优雅跳过（不覆盖正式清单）」success，后续全部步骤（下载资产/生成清单/提交 latest.json/Pages/purge/核验）**skipped**——零提交 ✓
- 答复：#2195/#2196 两条全部 201 ✓（URL 见下节）

## 六、答复记录（2026-12-06）

- #2195（触发提示自定义+做小）：https://github.com/xiaobaiba999/Skip-Ad/issues/2195#issuecomment-7457845276 ——已上线+入口路径+变量说明+预览+默认样式保持+直链+镜像+「本版暂不通过检查更新推送」
- #2196（快照删除）：https://github.com/xiaobaiba999/Skip-Ad/issues/2196#issuecomment-7457845532 ——已上线+确认弹窗+「只删快照本体，已建规则不受影响」+入口+同链说明

## 七、已知事项

1. **MatchNodeReaderTest 沙箱基线**：`stoppedCaptureCannotDelayResultOrOccupyReaderWorkers` 为 2 核沙箱负载敏感存量 flaky（v2.1.4/v8.2.0/v8.1.3 基线同败、本轮两次复核同败、matching/ 域零改动）——已按 §三十六.3 规约归因入档；真机/CI 多核环境不受影响，不修复不重试。
2. **cdn 孤儿分支未动**：分阶段发布不更新 cdn 分支 APK 池（latest.json 未动，cdn 资产无新版本可指）；转正式发布时随清单接管同步补充。
3. **转正式 OTA 的操作路径**：观察期结束后把 Release 471183801 **编辑为非 prerelease**（releases API PATCH `prerelease=false`）即可——release published/edit 事件触发 update-manifest 工作流自动接管 `update/latest.json`（2.1.15/91000/SHA/镜像全量校验链自动执行），无需手动改清单；接管后建议同步 cdn 孤儿分支补 APK 并按 §5.5.6 六通道抽检。
4. 首批直链用户升级路径：本版 APK 直链下载覆盖安装（versionCode 91000 > 90900 持续递增）；「检查更新」在转正前仍指 2.1.14——属分阶段预期行为，答复中已如实注明。
