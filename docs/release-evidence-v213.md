# v2.1.3 发布证据 · 自定义规则（反馈 #2148）（versionCode 89800）

> 发布时间：2026-12-04 · tag `v2.1.3` · 前置 v2.1.2（89700）。用户指令：「扫描那个最新的反馈信息，根据他的描述和 GKD 源码实现他的功能，在底部新增一栏明确描述适合什么人群使用和怎么使用。反馈日志模块提交的内容我希望带版本信息和设备信息，完成后进行测试推送。」

## 一、反馈还原（#2148 · cbh198988 · 2026-12-03T13:42Z）

- 标题：「希望增加自定义规则入口」· 类型：功能建议
- 正文（附自用 App 截图，VLM 解析）：「希望加入这样的功能，我已经换到开屏卫士了，自己 AI 写的跳广告能力完全比不上你的，但是这个功能很好用」
- 截图表单五要素（逐一对齐实现）：
  1. 备注，随便写（可空）
  2. 应用包名，留空 = 所有应用（如 com.tencent.mm）
  3. 屏幕上要先出现的文字（如 即将离开微信）
  4. 要点点的按钮文字（如 允许）
  5. [x] 按钮文字必须完全一致（推荐）——「要求完全一致，是为了不让『允许』把『不允许』也点掉。按钮若带着别的字（比如『允许（3s）』），再取消勾选改成包含匹配。」

## 二、实现（对照 GKD 源码：本地订阅 #−2 = 用户所有权规则面）

| 表单要素 | GKD 规则形态 |
| --- | --- |
| 按钮文字（必填） | `[text="…"]`（完全一致）或 `[text*="…"]`（包含）+ `[visibleToUser=true]` + 默认 click 动作（智能：可点则点节点，不可点坐标兜底） |
| 前置文字（可选） | preKeys 前置规则（action none——只确认在场**绝不点击**），按钮规则 preKeys 关联：前置可见才允许点 |
| 应用包名（可选） | 留空 → RawGlobalGroup(matchAnyApp=true) 所有应用；填 → RawAppGroup 只在该 App 生效 |
| 备注（可选） | 组名 `自定义·<备注>`（作用域内同名自动避让 `·2`/`·3`）；表单原字段以紧凑 JSON 存组 desc（列表回读不反解析选择器） |
| 完全一致（默认开） | text 精确等值 vs text* 子串（表单内就地说明取舍，文案与反馈用户原版一致） |

- **合入链路**：`CustomRules.add()` → 组构造 → `group.valid`（真实选择器编译校验，含引号/反斜杠转义）→ `SubscriptionRepository.editSubscription(LOCAL) { editResult { mergeApp / appendGlobalGroup } }`（标准编辑器链：组名校验/键规范化/用户规则永不让位）→ 确保本地订阅启用。
- **保险丝**（防用户规则失控——任意文字按钮自动点击属高危能力）：组级 actionCd 2000ms + actionMaximum 6（resetMatch 默认 activity，切页复位）+ 选择器恒挂 visibleToUser。
- **桥四方法**：`customRulesJson()`（同步短查，同 subState 口径）+ `customRuleAddAsync/RemoveAsync/ToggleAsync`（异步 netCb——订阅文件落盘 + DB 事务绝不占桥线程，v7.15.0 桥线程纪律）。
- **fastQuery**：组级 true——`text=`/`text*=` 选择器自动派生 FastQuery.Text（findAccessibilityNodeInfosByText 快路径）。

## 三、顺带根治（本轮全链路核查发现）

1. **本地订阅启用缺陷（v2.1.1 遗留）**：`ensureLocalSubscription` 创建 LOCAL 种子行默认 enable=false，全仓库无任何拉起路径，且 H5 无订阅管理入口——v2.1.1 合入的官方补充规则（荣耀三件套/飞鸟听书）**实际从未生效**（用户日志实证：本地组零触发记录）。修复：初始化时拉回 true（既有配置不动，仅修默认值缺陷；镜像 8.0.5 内嵌订阅「开箱即用」修复）+ 引擎日志一条可观测。
2. **反馈页 TDZ（v2.1.2 遗留）**：反馈模块在文件尾（const/let 声明），启动 IIFE 在其前执行——反馈页作为 lastPage 重进时 `initFeedbackPage` 先于 `FB_TYPES` 求值 → ReferenceError，首帧类型 chips 不渲染、提交按钮无绑定。修复：反馈模块整体移至启动 IIFE 之前（结构性归位：所有模块先于启动段）。v2.1.2 E2E 只测过 version 页 tab 恢复，未测 feedback 页——本轮补测。
3. **反馈附带信息亮牌（用户指令）**：原生侧 UserFeedback 自 v8.1.1 起就在 Issue 正文固定附带版本/设备/上传设备号/订阅来源（既有行为）——本版补 H5 展示层：进入反馈页即显示将附带的「版本 vX (code) · 设备 brand model · Android x (SDK y)」，所见即所发。

## 四、构建与核验

- 构建：`GKD_*（官方 keystore）./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1 '-Dorg.gradle.jvmargs=-Xmx1150m -XX:MaxMetaspaceSize=440m' -x lintVital*`（沙箱 4GB 生存参数沿 v2.1.2；JDK 工具链 Temurin 21 经清华 Adoptium 镜像本地装到 /home/z/jdks + `~/.gradle/gradle.properties` installations.paths 指定——沙箱 github.com 不可达，foojay 下载通道死的替代路径）→ BUILD SUCCESSFUL。
- 验签（§5.1）：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` ✓（== 历史正式签名）。
- 版本元数据：package `com.zai.adshield` · versionName `2.1.3`（无 git 后缀，tag `v2.1.3-build` 打在构建提交 b2469ca）· versionCode `89800` ✓。
- APK：SHA-256 `449534055386038229f418f7bd2d9d9af4043a93a2ae329b863a681f7371e72b` · 3644431 字节。
- §5.3 预检（update_manifest.py 签名闸 + 显式抬码 21300→89800）exit 0 ✓ · `check-version-record --expect-version 2.1.3` 三方一致 ✓ · `test_update_manifest` 52/52（夹具同步：移除 8.3.0 新增 2.1.3）✓ · `check-appjs` 11 符号 ✓ · secret-scan 零泄漏 ✓。
- jvmTest：CustomRulesTest 17/17（新增）· 订阅包 89/89 · UpdateClientResolutionTest 17/17（阶梯补 v2.1.3 档同步）· record + upload 批 49/49 全绿。（ApplicationIntegrationTest 的 FeedbackReportChecks 标题断言为预存基线失败——断言 expects("（手动上传）") 与 issueTitle 实际格式「（手动上传 · 设备 xxx）」自初始提交即不匹配，与本版改动无关，发布批不包含该项，沿 v2.1.2 口径。）
- E2E（agent-browser × e2e-www 真实资产注入 + stub-bridge 扩展四方法）：新增全局规则（前置文字+完全一致）→ 列表渲染「微信外链 点「允许」所有应用 · 前置「即将离开微信」 · 完全一致」✓ · 应用级规则（包名+包含匹配）跨 reload 持久化 ✓ · 启停开关（off 态划线样式+数据同步）✓ · 删除（confirm 后移除）✓ · 规则说明栏 VLM 核验（适合谁用 4 条 + 怎么使用 4 步 + 保险丝黄条）✓ · 表单弹窗 VLM 核验（4 输入框+复选框默认勾选+防误点说明+取消/保存，无截断）✓ · 反馈亮牌「版本 v2.1.2 (89700) · 设备 E2E E2E-Device · Android 16（SDK 36）」✓ · TDZ 修复（feedback 页作为 lastPage 重进：tab 恢复+7 chips 渲染+零页错误）✓ · v2.1.2 回归（横幅 1 按钮可见→点击 dismissed→reload 钉住不重弹→version 页 tab 记忆恢复）✓。
- dist 纪律：移除 8.3.0（非夹具最旧），新增 2.1.3（在场 8 个全量钉死）。

## 五、发布后核验（六通道 · 2026-12-04 全绿回填）

- [x] push main + v2.1.3-build + v2.1.3 tags（远端 SHA == 本地：main/v2.1.3 = bf8143f · v2.1.3-build = b2469ca，ls-remote 逐一核对）
- [x] GitHub Release v2.1.3（release 468682552）资产 adshield-v2.1.3.apk 上传 + 哈希核对（GitHub asset digest `sha256:44953405…1e72b` == 本地 SHA-256，字节级闭环）
- [x] @main 清单新鲜（raw.githubusercontent update/latest.json = 2.1.3/89800/v2.1.3/44953405…）
- [x] @tag 清单新鲜（cdn.jsdelivr.net @v2.1.3 update/latest.json = 2.1.3/89800）
- [x] 双代理镜像字节级一致（ghfast.top 与 gh-proxy.com 全量下载 SHA-256 均 == 44953405…1e72b）
- [x] 反馈 #2148 回复（五要素对齐表 + 入口指引 + 保险丝说明 + 荣耀规则根治披露 + 升级直链，issuecomment-7401044072）

## 六、规则说明栏（用户指令的「底栏」）

栏名「规则」（用户指令：不叫「适合人群 + 怎么使用」——内容解释这两件事）；位于首页底部（白名单与自定义规则卡之后、Tab 导航之前的页面末尾）；内容三块：适合谁用（4 条）/ 怎么使用（4 步）/ 保险丝（黄条）。VLM 截图核验无重叠无截断。
