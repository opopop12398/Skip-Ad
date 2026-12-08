# v2.1.17 发布证据（自定义提示多条随机 + 保存自动开精简气泡 + 小气泡五层玻璃 + 规则滑动删除 · 全用户正式推送）

> 用户反馈（2026-12-06/07 · #2195 追加 + #2213 + IM 指令）：「跳过广告触发提示在自定义提示内容保存后就自定开启精简小气泡按钮，不然保存了也还是跳默认内容」「精简小气泡的背景也改为默认提示的那个背景」「自定义提示内容能不能一次添加多个，根据显示美观度限制其每条长度，并且每次可以随机显示其自定义内容」（#2195 追加）；「快照能做可以删除的吗 还有能做滑动的动作吗 光点击有些不够用」+ 指令「历史的规则不要点击删除，改为滑动删除」（#2213）；「扫描8小时之内的反馈和日志进行解决和修复以及回复」+「对每个用户都进行回复就不要再执行」。
> 定案档案：CLAUDE.md §四十一（§四十 v2.1.16 归档因沙箱重置丢失，本轮按会话记录重建）。

## 一、需求定位（根因诊断 · 不臆测）

- **「保存了也还是跳默认内容」**：自定义文字（actionToast 设置）只在 compact 小气泡 / 系统 Toast 两形态渲染；**默认大卡 buildGlassView 硬编码「开屏卫士 + 正在守护」品牌内容**——用户保存文案但 compact 开关未开（默认关，v2.1.15「文案与样式开关互不联动」设计）→ 触发仍走大卡 → 看到的还是默认内容。修法：保存非空内容自动开启 compact（走 bindToggle 完整链），而非改大卡渲染自定义文字（大卡是品牌形态，塞用户格言破坏视觉层级）。
- **多条随机**：v2.1.15/v2.1.16 的 actionToast 是单行字符串（≤40 字）；多条=存储协议升级（\n 分隔多行）+ 选取策略（每触发随机一条）+ 双侧归一化（H5/原生同规：每条 20 字 / 最多 10 条）。
- **小气泡背景**：v2.1.15 compactBackground 是两层轻量版（磨砂底+描边），与大卡五层玻璃（磨砂+内反射+斜高光+描边+品牌绿）视觉不一致——用户要求统一。
- **规则滑动删除**：v2.1.6 以来删除=卡片上「删除」按钮 + 页内确认（uiConfirm）；用户要全面屏手势习惯（左滑展开删除位），点按按钮易误触。

## 二、实现清单

### Kotlin（4 文件 · commonMain 1 + androidMain 2 + 设置仓库）

- **ActionToastTemplate.kt**（commonMain）：新增 `pick(template)` ——按行拆分（trim/滤空）随机返一条；**单行/全空白模板恒原值**（v2.1.16 存量零迁移完全兼容）。
- **AndroidToastUtils.kt**：①`showAction` / `showSystemFallback` 渲染前先 `pick`（多行随机一条再展开 ${1}/${2}/${3} 变量）；②`glassBackground(radius: Float = glassRadius)` 参数化半径——五层材质参数零改动，仅 cornerRadius 参数化；③`buildCompactView` 背景 `compactBackground()` → `glassBackground(999f)`（胶囊半径，GradientDrawable 超半高自动钳制）；④两层轻量版 compactBackground 退役删除。
- **WebUiBridge.kt**：①新增 `normalizeActionToastText`（每行 trim+截 20 字→滤空→取前 10→\n 拼；全空=「开屏卫士」；归一化上限 209 字符）；②`setActionToastText` 接归一化；③`actionToastPreview` 预览草稿先 `pick` 再渲染（与真实触发同源随机）。
- **SettingsRepository.kt**：`saveActionToast` require 长度上限 64→240（多行协议容量）。

### H5（index.html + app.js + style.css + 版本记录）

- **index.html**：input→`<textarea rows=3 maxlength=209 class="wl-search wl-search-area">`（placeholder 三行示例：每行一条随机显示）；v2.1.16 的 `.wl-search-row` flex 包裹保持（溢出修复不回退）；「保存后自动开启精简小气泡」双处文案明示（子说明+变量说明）；自定义规则卡提示「左滑规则可删除」。
- **app.js**：①`TOAST_LINE_MAX=20/TOAST_LINES_MAX=10` + `toastNormalize`（与原生同规）+ `toastCustomSave` 重写（归一化保存 + 条数反馈「已保存 N 条——每次跳过广告随机显示一条」）；②`toastEnsureCompactOn`——保存非空时程序化置勾+派发 change 走 bindToggle 完整链（本地缓存合并+setStateBool+提示语）；留空恢复默认不动开关；③滑动删除：renderCustomRules 新结构（.cr-item 裁切容器 > .cr-del 沉底 + .cr-card 可横移）+ Pointer Events 手势（方向锁 6px/touch-action:pan-y 竖向交还滚动/橡皮筋 clamp[-delW-24,0]/过半吸附展开/同刻单槽/点展开卡片本体收回），删除链走既有 uiConfirm 页内确认；④CURRENT_RELEASE → 2.1.17/91200（2026-12-07，功能条目更新两条仍 5 条：多条随机/左滑删除）；appVer/appCode 回落值同步。
- **style.css**：.cr-item 体系重构（裁切容器/.cr-del 红删除位/.cr-card 过渡横移）+ `.wl-search-area`（resize:none/line-height:1.6/min-height:66px）。

### 测试（2 文件）

- **ActionToastTemplateTest**：+3 用例（50 次抽样必属非空行集合且两条都被采到 / 单行空白恒原值 / pick→render 变量在选中行展开）。
- **SettingsRepositoryChecks**：+多行模板落盘断言（"一\n二\n三" 原样逐行保留）。

## 三、门禁与测试

- **check-appjs.sh** ✓（四重语义闸：语法/顶层执行/14 符号在场/JS 对话框禁令零调用）。
- **check-version-record.py --expect-version 2.1.17** ✓（构建 91200 与页面记录同名同码、记录形态完整、发布中状态警告不拒）。
- **E2E 37/37 全绿**（Playwright 390×844，mock 桥 + 合成 PointerEvent）：textarea 在场/maxlength=209/溢出修复保持（flex 容器）· 多行归一化（空行滤除 3 条）· 条数反馈 · **保存自动开精简气泡（勾上+setStateBool 通道+本地缓存合并）** · 留空恢复默认不动开关 · 每条截 20 字 · 最多 10 条 · 试一试传多行草稿（随机在原生侧）· 卡片无删除按钮（仅编辑）· 删除位/横移结构在场 · 左滑展开（translateX(-76px)）· 同刻仅一行 · 点展开卡片收回 · 竖向方向锁 · 不足半程弹回 · 删除全链（确认弹窗→参数正确→列表重渲染）· 启停/编辑保留 · 版本号/5 条记录/两条更新条目 · console 零错误 · 桌面 480px 居中。测试脚本 `/home/z/v2117-tests/e2e_v2117.py`。
- **jvmTest 全量 668 用例**（665 基线 + 本轮新增 3 个 pick 用例）：仅 MatchNodeReaderTest 2 败——**已知 2 核沙箱负载敏感存量 flaky**（§三十九.11 基线：v2.1.4/v8.2.0/v8.1.3/v2.1.15 同败，matching/ 域本轮零改动，按 §三十六.3 规约归因放行；伞形用例含多行落盘断言全绿）。
- **伞形用例时序敏感发现（本轮新增工程结论）**：DesktopAppCatalogTest（3s 防抖窗 + 2s 等待，余量仅 0.8s）——在先行 Checks 类**新增任何 saveActionToast 磁盘写周期**都会在本沙箱把发布推过余量（对照实验：v2.1.16 代码绿 / +1 次保存必败 / 多行断言改搭既有保存周期绿）。多行落盘断言最终落在「My draft」成功保存位（零新增周期，同覆盖）。已录 CLAUDE.md §四十一.7。

## 四、构建与验签

- 本地提交 `ff16868` 打 tag `v2.1.17-build` → `assembleGkdRelease` BUILD SUCCESSFUL（首轮 lintVitalAnalyzeRelease 因内存高压 worker 卡死失败——gkd-aidl 零改动，清场重试 1m33s 一次过，lint 缓存已热）。
- versionName `2.1.17` **无后缀** ✓ · versionCode `91200` ✓ · package `com.zai.adshield` ✓
- v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方证书（与历史全部正式版一致）✓ · apksigner Verifies ✓
- APK **3,661,852 字节** · SHA-256 `a3aa0c5402eb43dd73fc4dc90fd8b7a1131096a1c546eb7d75c160ea1f7cd8a4`
- www 资产（app.js/index.html/style.css）与源**字节级一致** ✓

## 五、发布链路（全用户正式推送 · 非分阶段）

1. **主链推送**（本轮 HTTPS git 协议恢复可用——历轮 Git Data API 重放退役）：本地三提交（d85b5f8 功能实现 → db09cb6 测试修正+文档 → 791f954 发布物料）经 rebase --onto 远端 main（616f460a）后推送；tarball 恢复+全新 git init 曾漏掉 7 个远端已跟踪但被 .gitignore 忽略的历史文件（.env/.zscripts/dev.pid/tool-results 等），rebase 挂回 origin/main 基树时正确找回（零误删）。tag v2.1.17-build → db09cb6（APK 构建提交）。
2. **cdn 孤儿分支**（Release 发布前）：git plumbing（hash-object→mktree→commit-tree 无父提交）→ commit 9f1b7d56（tree 221afe7b，仅 adshield-v2.1.17.apk，blob 307bd278 与本地 APK hash-object 全等）→ 强推 refs/heads/cdn（0343be5f→9f1b7d56）；gcore @cdn 200 + content-length 3,661,852 验证 ✓（cdn.jsdelivr 301→raw 属正常跳转）。
3. **Release 471761370**（**prerelease=false 正式发布**，tag v2.1.17）+ APK 资产 843635588（uploaded 3,661,852 B，与本地 SHA-256 a3aa0c54…f7cd8a4 全等）。
4. **清单工作流** run 47740261568 completed/success → `update/latest.json` 自动接管 **91200**（blob 40a88956；八镜像：五 Release 代理 + jsDelivr @cdn 三域；7/7 字段验证：versionName/versionCode/SHA-256/size/apkUrl/releaseTag/mirrors）。
5. **tag 重打**（§5.5.5 时序规约）：v2.1.17 删除后重指向清单提交 21bdab3d（@tag 通道含新鲜清单）；删 tag 副作用 Release 转 draft 已 PATCH 复发布（make_latest=true，published_at 03:10:45Z）。
6. **kilo 历史仓同步**：kilo/update/latest.json 91100 → 91200（commit e20bd998；blob 与主仓字节级一致 40a88956；老 v8.0.x 设备兜底检查源）。
7. **CDN 缓存清洗**：purge-update-cdn.mjs 双仓 purge（CF+FY 生效）；kilo @main gcore 即时 91200，主仓 @main 四域边缘陈旧（cdn/fastly 91100、gcore 90800、testingcf 90900）——多源合流取 max 架构保证任一新鲜源即可发现，≤12h 自然过期自愈，不阻塞。
8. **反馈答复**（仅驱动反馈，逐人回复活动按用户指令不执行）：#2195（多条随机+自动开气泡+玻璃背景三项落地）/#2213（快照删除已上线+左滑删除本版落地）/#2232（得到内部广告 380+ 轮未命中实证+自助拍屏建规则引导；#2230/#2231 同设备不重复轰炸）——评论 7470667476/7470667782/7470668043。

## 六、反馈答复（本轮仅答驱动反馈 · 逐人回复活动按用户指令不执行）

- **#2195**（多条随机+自动开气泡+玻璃背景——本版三项全部落地）：如实描述三项改进与用法（每行一条/随机显示/保存自动开气泡+背景统一），致谢。
- **#2213**（滑动动作——规则左滑删除落地）：如实描述左滑交互（方向锁/过半吸附/页内确认），致谢。
- **#2230/#2231/#2232**（同设备 HONOR PNM-AN10 得到/喜马拉雅未拦截，8h 窗口扫描发现）：引擎日志实证得到内部广告页 667 零规则覆盖（380+ 轮 not_matched）+ 上游 gkd-kit/subscription 已归档；按 §三十六反臆测铁律不盲写规则，引导拍屏选按钮一拍即建（同设备三条只答最新一条 #2232，避免重复轰炸）。
- 引擎日志类 issue（#2221-#2229 等）不答复（用户指令：逐人回复活动不执行）。

## 七、灾备记录（沙箱重置 2026-12-07）

本轮开发跨沙箱重置（12-06 22:50 UTC 中断 → 12-07 01:27 UTC 恢复）：v2.1.17 首轮实现与测试脚本全灭。恢复链：API tarball 拉远端 main（86MB 一次到位）→ 令牌重建 → Android SDK 重装（platforms;android-37.0 + build-tools;37.0.0 + platform-tools）→ local.properties → 全部改动按会话记录重放（本文件即为重放后的完整证据）。永久教训已录 CLAUDE.md §四十一.6：**可提交里程碑立即推送**。
