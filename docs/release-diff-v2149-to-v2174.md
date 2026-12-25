# 版本变更记录：v2.1.49（正式版）→ v2.1.74（正式版）

> 对比基线：`origin/main` = `9cbcf725`（v2.1.49 · versionCode 98100，线上正式版）
> 对比目标：v2.1.74（测试分支 `ui/v2.1.72-privilege-motion` / `test/v2.1.54-iteration` 迭代后的正式发布；发布 tag 指向 `f1d48ceb`，迭代源码尖端为 `3a84851f`）
> 迭代提交范围：`9cbcf725..3a84851f`，共 **51 个提交**，变更 **100 个文件**（新增 61 / 修改 31 / 删除 8）；正式发布在其上追加 2 个发布提交（`29e3814c` 版本三件套 / 文档 / 自动发布工作流、`f1d48ceb` dist 正式 APK + 双清单 + README），发布会话另追加发布证据档（不改源码）
> 合并关系：merge-base = `9cbcf725`，测试分支领先 51 个提交、落后 0 个提交——对 main 为干净快进（fast-forward）

---

## 一、版本线概览

| 项目 | v2.1.49（基线） | v2.1.74（本次发布） |
| --- | --- | --- |
| versionName | 2.1.49 | **2.1.74** |
| versionCode | 98100 | **100600** |
| 包名 | com.zai.adshield | com.zai.adshield（不变） |
| 签名证书 SHA-256 | `05ada6e3…8e6f79` | `05ada6e3…8e6f79`（不变） |
| 内核 | GKD 1.13.2 + 卫士产品层 | GKD 1.13.2 + 卫士产品层（引擎语义未改动） |
| 发布性质 | 正式版（2026-12-22） | 正式版（2026-12-24，v2.1.49 之后首个正式推送） |

中间版本（v2.1.54–v2.1.73）均为测试迭代构建（`dist/` 归档，仅内部实测，未打正式 tag / 未更新线上清单）；本次 v2.1.74 汇总全部 51 个提交作为正式版推送。

---

## 二、逐提交变更记录（共 51 个，按时间升序）

| # | 提交 | 日期 | 类型 | 变更摘要 |
| --- | --- | --- | --- | --- |
| 1 | `7616a77b` | 2026-12-22 | 功能/安全 | v2.1.54 R0 更新链安全补强：安装前四重校验、并行池慢线让段、错误文案脱敏、装后清理 |
| 2 | `4491a70f` | 2026-12-22 | 功能/UI | v2.1.54 R1 交互统一：动效令牌、弹窗底部锚定、功能页分组与常见问题、版本行状态、SearchField/CollapseGroup |
| 3 | `348dc222` | 2026-12-22 | 版本/配置 | release(v2.1.54)：版本 2.1.54 / 98600 + 更新日志（测试迭代分支，不发布；清单保持线上 v2.1.49） |
| 4 | `e1b889d6` | 2026-12-22 | 构建归档 | dist: v2.1.54 测试构建归档（四闸全过 · versionCode 98600 · SHA-256 29320855） |
| 5 | `b52d9ea4` | 2026-12-23 | 功能/UI | v2.1.55 规则与应用改为原生模块，外观三选一，常见问题重排 |
| 6 | `2c239495` | 2026-12-23 | 构建归档 | dist: v2.1.55 测试构建归档（四闸全过 · versionCode 98700 · SHA-256 9d2e7ff4） |
| 7 | `6b645f61` | 2026-12-23 | 功能/UI | v2.1.56 规则与应用模块按参考实现收敛，新增开屏跳过文案与局部关闭 |
| 8 | `e1a33aaa` | 2026-12-23 | 构建归档 | dist: v2.1.56 测试构建归档（四闸全过 · versionCode 98800 · SHA-256 0df9aa81） |
| 9 | `79d048c8` | 2026-12-23 | 功能/重构 | v2.1.57 自定义规则新链路：快照学习整体替换旧拍屏/手动表单 |
| 10 | `7ba30512` | 2026-12-23 | 构建归档 | dist: v2.1.57 测试构建归档（四闸全过 · versionCode 98900 · SHA-256 f469f6d5） |
| 11 | `8172968a` | 2026-12-23 | 修复/功能 | v2.1.58 快照学习真机三连修复 + 应用模块全量并集与详情信息卡 |
| 12 | `a442167f` | 2026-12-23 | 构建归档 | dist: v2.1.58 测试构建归档（四闸全过 · versionCode 99000 · SHA-256 4c926360） |
| 13 | `a81bc89e` | 2026-12-23 | 功能/修复 | v2.1.59 快照无图回退点选 + 辅助订阅七源离线内置 |
| 14 | `61370e4f` | 2026-12-23 | 构建归档 | dist: v2.1.59 测试构建归档（四闸全过 · versionCode 99100 · SHA-256 1c3e9a08） |
| 15 | `33dd7df9` | 2026-12-23 | 修复/UI | v2.1.60 快照真图链路加固 + 模块视觉令牌对齐 H5 |
| 16 | `a37accb3` | 2026-12-23 | 构建归档 | dist: v2.1.60 测试构建归档（四闸全过 · versionCode 99200 · SHA-256 b78c60ff） |
| 17 | `0dbe70ae` | 2026-12-23 | 功能/重构 | v2.1.61 快照定格层：采集后原地冻结直选直存（架构对齐参考实现） |
| 18 | `1a562db8` | 2026-12-23 | 构建归档 | dist: v2.1.61 测试构建归档（四闸全过 · versionCode 99300 · SHA-256 b580af11） |
| 19 | `a3fcb3e0` | 2026-12-23 | 修复 | v2.1.62 快照点选三修复：截图状态直判 + 定格层兜底接线 + 多窗口 pid 映射 |
| 20 | `b05991bf` | 2026-12-24 | 功能/重构 | v2.1.63 快照学习核心重做：拍后自动回流选点页（全链路重构 + 引擎学习期休眠） |
| 21 | `c8ee8651` | 2026-12-24 | 构建归档 | dist: v2.1.63 测试构建归档（四闸全过 · versionCode 99500 · SHA-256 3a7ea084） |
| 22 | `a4b6d840` | 2026-12-24 | 功能/修复 | v2.1.64 快照取图加固 + 选点画布缩放 + 取图诊断常驻 |
| 23 | `290774b8` | 2026-12-24 | 构建归档 | dist: v2.1.64 测试构建归档（四闸全过 · versionCode 99600 · SHA-256 541d3e52） |
| 24 | `ae9a0562` | 2026-12-24 | 修复 | v2.1.65 快照图片改存有损 WebP（修复高分屏开屏画面保存失败） |
| 25 | `dbba725a` | 2026-12-24 | 构建归档 | dist: v2.1.65 测试构建归档（四闸全过 · versionCode 99700 · SHA-256 828f57b4） |
| 26 | `94b524b2` | 2026-12-24 | 修复/测试 | v2.1.66 选点画布滚动修复 + 学习规则生效链路端到端回归（LearnedRuleRuntimeTest） |
| 27 | `81b82d71` | 2026-12-24 | 构建归档 | dist: v2.1.66 测试构建归档（四闸全过 · versionCode 99800 · SHA-256 f8b1716a） |
| 28 | `70031ff2` | 2026-12-24 | UI | v2.1.67 规则 / 应用 / 白名单模块液态玻璃化 + 层级重排 + 进入退出顺滑度 |
| 29 | `3eb1d6fb` | 2026-12-24 | 构建归档 | dist: v2.1.67 测试构建归档（四闸全过 · versionCode 99900 · SHA-256 e810ea4d） |
| 30 | `0060498b` | 2026-12-24 | UI/配置 | v2.1.68 规则 / 应用 / 白名单模块版式重排（单层玻璃容器）+ 订阅源巡检与 CKy 地址修正 |
| 31 | `649cfa9b` | 2026-12-24 | 构建归档 | dist: v2.1.68 测试构建归档（四闸全过 · versionCode 100000 · SHA-256 26fb81d6） |
| 32 | `37f62549` | 2026-12-24 | 修复/UI | v2.1.69 原生模块第二轮返修：状态栏白带 + 卡内矩形色块 + 按 ui-skills 基线减重 |
| 33 | `49780e80` | 2026-12-24 | 构建归档 | dist: v2.1.69 测试构建归档（四闸全过 · versionCode 100100 · SHA-256 5552f656） |
| 34 | `f5d8e0a4` | 2026-12-24 | 修复/性能 | v2.1.70 原生模块交互顺滑轮：应用列表首进根治 + 开关局部刷新 + 弹簧调校 + 品牌绿统一 |
| 35 | `b363921c` | 2026-12-24 | 设计系统 | v2.1.71 全项目 UI/UX 优化轮：DESIGN.md 设计系统 + 模糊预算落地 + Token 补齐 + 品牌绿统一 |
| 36 | `ce9bbe0f` | 2026-12-24 | UI/设计系统 | v2.1.72 双端设计系统统一：Compose 令牌对齐 H5 DESIGN.md + 液态玻璃组件层重做 |
| 37 | `a6ae904c` | 2026-12-24 | UI | v2.1.72 规则页重构：玻璃顶栏 + 22dp 主卡（订阅摘要 / 三格战绩 / 渐变主按钮）+ 防护分组玻璃卡 |
| 38 | `1a52b24f` | 2026-12-24 | UI | v2.1.72 应用页重构：玻璃顶栏 / 搜索框 + 局部关闭卡 + 连续分组行面板 + 状态徽标 |
| 39 | `96c24c7f` | 2026-12-24 | UI | v2.1.72 白名单页重构：同套顶栏 / 模式卡 / 分组行 / 空态 + 移出二次确认（真实接口不变） |
| 40 | `f62c035d` | 2026-12-24 | UI | v2.1.72 特权服务页视觉统一：ModuleTheme 双端色板 + 模块通用玻璃 SubpageBar |
| 41 | `7b51f3f4` | 2026-12-24 | UI/性能 | v2.1.72 H5 切页顺滑：纯 opacity 淡入 160ms + 重渲染页首帧后填充 |
| 42 | `3e579daf` | 2026-12-24 | 版本/配置 | v2.1.72 版本号 100400 + 变更记录 |
| 43 | `92c28577` | 2026-12-24 | 构建归档 | dist: v2.1.72 测试构建归档（versionCode 100400 · 官方证书基线 · SHA-256 34242f01） |
| 44 | `8646f1aa` | 2026-12-24 | UI/功能 | v2.1.73 阶段一：特权服务页 UI 深度优化（状态胶囊 / 页内反馈条 / 授权说明折叠卡） |
| 45 | `58ba6cba` | 2026-12-24 | 功能精简 | v2.1.73 阶段二：移除首页手动同步模块（保留自动同步与底层订阅刷新能力） |
| 46 | `c5f6de42` | 2026-12-24 | 动效/文档 | v2.1.73 阶段三：ui-motion 动效适配（H5 弹窗对称收起 / 遮罩淡入 / 按压缩放；MOTION_AUDIT.md） |
| 47 | `33cece1d` | 2026-12-24 | 测试/文档 | v2.1.73 阶段四：测试与验收报告（构建 / JVM 756÷757 / 慢线测试根因复核 / 未完成实测项） |
| 48 | `1eec1a38` | 2026-12-24 | 构建归档 | dist: v2.1.73 测试构建归档（versionCode 100500 · 官方证书基线 · SHA-256 9c09b45f） |
| 49 | `819bda40` | 2026-12-24 | 修复 | v2.1.74 测试缺陷修复：D1 H5 深色模式同步原生页 + D2 特权页固定简体中文 + D3 失败反馈中英双语识别（版本 100600） |
| 50 | `f50cad5a` | 2026-12-24 | 修复 | v2.1.74 D2 复验修正：特权页中文化改为 Activity 资源配置 + LocalConfiguration（修复 LocalActivity 空指针）并全部复验通过 |
| 51 | `3a84851f` | 2026-12-24 | 构建归档 | dist: v2.1.74 测试构建归档（versionCode 100600 · SHA-256 f36e3c2f）——不发布 |

> 说明：上表编号为按时间升序的线性序号，与 `git log --oneline origin/main..test/v2.1.54-iteration` 的 51 行一一对应。完整原始列表（新→旧）：
>
> `3a84851f` `f50cad5a` `819bda40` `1eec1a38` `33cece1d` `c5f6de42` `58ba6cba` `8646f1aa` `92c28577` `3e579daf` `7b51f3f4` `f62c035d` `96c24c7f` `1a52b24f` `a6ae904c` `ce9bbe0f` `b363921c` `f5d8e0a4` `49780e80` `37f62549` `649cfa9b` `0060498b` `3eb1d6fb` `70031ff2` `81b82d71` `94b524b2` `dbba725a` `ae9a0562` `290774b8` `a4b6d840` `c8ee8651` `b05991bf` `a3fcb3e0` `1a562db8` `0dbe70ae` `a37accb3` `33dd7df9` `61370e4f` `a81bc89e` `a442167f` `8172968a` `7ba30512` `79d048c8` `e1a33aaa` `6b645f61` `2c239495` `b52d9ea4` `e1b889d6` `348dc222` `4491a70f` `7616a77b`

> 注：v2.1.74 正式发布时在测试分支之上追加发布提交（app.js 版本记录同步、清单 / dist 正式产物 / README / CHANGELOG / 发布说明与自动发布工作流），不改变上述 51 个迭代提交的源码内容。

---

## 三、范围统计

### 3.1 变更文件统计（`git diff-tree -r --no-renames 9cbcf725 3a84851f`，共 100 个文件）

| 状态 | 数量 | 说明 |
| --- | --- | --- |
| A（新增） | 61 | 原生模块页、快照学习模块、更新校验、资源、订阅快照、测试、归档与文档 |
| M（修改） | 31 | app.js / index.html / style.css、AndroidManifest、build.gradle.kts、WebUiBridge、App/MainActivity、更新下载器等 |
| D（删除） | 8 | 旧快照选点 / 自定义规则试金石实现与对应测试（4 个源文件 + 4 个测试类） |

### 3.2 主要文件改动规模（相对 v2.1.49）

| 文件 | 变化 |
| --- | --- |
| `skip-ad-v8/gkd-android/src/main/assets/www/app.js` | +935 / −2168 行（H5 页面精简与原生模块桥接、快照学习入口、版本记录） |
| `skip-ad-v8/gkd-android/src/main/assets/www/index.html` | +319 / −341 行 |
| `skip-ad-v8/gkd-android/src/main/assets/www/style.css` | +288 / −75 行 |
| `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ModuleUi.kt` | 新增约 1848 行（原生液态玻璃组件层） |
| `docs/CHANGELOG.md` | +48 行（v2.1.54 / 55 / 56 及本次 v2.1.74 正式记录） |

---

## 四、逐文件变更清单（100 个文件）

### 4.1 构建、配置与仓库档案（11 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| M | `skip-ad-v8/build.gradle.kts` | `gkdVersionName` 2.1.49 → 2.1.74；`gkdVersionCode` 98100 → 100600；追加 v2.1.67–v2.1.74 版本注释说明 |
| M | `CLAUDE.md` | 补充本轮版本发布、签名与流程规约记录 |
| M | `docs/CHANGELOG.md` | 追加 v2.1.54–v2.1.56 测试记录与 v2.1.74 正式版本记录 |
| A | `DESIGN.md` | 设计系统规范（色彩 / 液态玻璃 / 圆角 / 字体 / 间距 / 组件 / 动效 / 禁止项） |
| A | `MOTION_AUDIT.md` | ui-motion 动效审查表（H5 与 Compose 双端） |
| A | `FIX_REPORT_v2.1.74.md` | v2.1.74 D1–D3 缺陷修复复验报告 |
| A | `TEST_REPORT_v2.1.73.md` | v2.1.73 阶段四测试与验收报告（JVM 756/757 等） |
| A | `reports/subscription-audit-v218/subscription-audit.txt` | 订阅源可用性巡检记录（v2.1.68 加入） |
| A※ | `docs/release-notes-v2.1.74.md` | 本次 Release 正文（含行首 `versionCode: 100600`）——发布提交追加 |
| A※ | `docs/release-diff-v2149-to-v2174.md` | 本文档（版本差异记录）——发布提交追加 |
| A※ | `docs/release-evidence-v2174.md` | 本次发布证据档（构建 / 校验 / 推送 / 历史兼容核验）——发布会话追加 |
| A※ | `.github/workflows/release-on-tag.yml` | tag 推送自动创建 GitHub Release（幂等，含产物与元数据行校验）——发布提交追加 |

> 注：带 ※ 的 4 项为发布提交新增的发布元文件，不计入 3.1 的 100 个迭代变更文件。

### 4.2 H5 前端资产（4 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| M | `skip-ad-v8/gkd-android/src/main/assets/www/app.js` | 下架旧规则 / 应用 / 白名单 H5 页面与首页手动同步模块；接入原生模块桥与快照学习链路；新增版本记录自愈；CURRENT_RELEASE 2.1.74/100600 |
| M | `skip-ad-v8/gkd-android/src/main/assets/www/index.html` | 同步下架旧页面结构，补充原生模块入口、常见问题六部分 28 条与快照学习相关节点 |
| M | `skip-ad-v8/gkd-android/src/main/assets/www/style.css` | 设计 Token 补齐、模糊预算落地、按压 / 弹窗动效令牌、品牌绿统一、prefers-reduced-motion 总闸 |
| M | `skip-ad-v8/scripts/e2e-www/stub-bridge.js` | 桩桥补齐新桥方法签名（原生模块 / 快照学习 / Toast 等），供无头 E2E |

### 4.3 Android 清单、资源与主题（8 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| M | `skip-ad-v8/gkd-android/src/main/AndroidManifest.xml` | 新增 RulesActivity / AppsActivity / WhitelistActivity（exported=false，ModulePageTheme）与 LearningTileService（快捷设置磁贴）声明 |
| A | `skip-ad-v8/gkd-android/src/main/res/anim/module_open_enter.xml` | 原生模块页进入动画 |
| A | `skip-ad-v8/gkd-android/src/main/res/anim/module_open_exit.xml` | 原生模块页退出动画 |
| A | `skip-ad-v8/gkd-android/src/main/res/anim/module_close_enter.xml` | 弹窗 / 子页关闭进入动画 |
| A | `skip-ad-v8/gkd-android/src/main/res/anim/module_close_exit.xml` | 弹窗 / 子页关闭退出动画 |
| M | `skip-ad-v8/gkd-android/src/main/res/values/strings.xml` | 新增模块页、白名单、学习页等英文字符串 |
| M | `skip-ad-v8/gkd-android/src/main/res/values-zh/strings.xml` | 新增对应简体中文字符串 |
| M | `skip-ad-v8/gkd-android/src/main/res/values/themes.xml` | 新增 `ModulePageTheme` 等模块主题 |

### 4.4 内置订阅快照（7 项，均为新增）

| 状态 | 文件 | 说明 |
| --- | --- | --- |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/1.json5` | 辅助订阅源快照（梦念逍遥 1） |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/233.json5` | 辅助订阅源快照（甘霖 233） |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/5506.json5` | 辅助订阅源快照 |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/557.json5` | 辅助订阅源快照（火山虾 557） |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/666.json5` | 辅助订阅源快照（AIsouler 666） |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/777.json5` | 辅助订阅源快照（少年阿鲲 777） |
| A | `skip-ad-v8/gkd-android/src/main/assets/subscriptions/825.json5` | 辅助订阅源快照（Adpro 825） |

### 4.5 原生模块 UI 与业务适配层（9 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/RulesActivity.kt` | 规则原生页（订阅源 / 全局开屏 / 分类开关 / 自定义规则与名单 / 白名单弹窗） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/AppsActivity.kt` | 应用原生页（筛选排序 / 搜索 / 局部关闭卡 / 详情规则组开关） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/WhitelistActivity.kt` | 白名单原生页与添加页（模式卡 / 分组行 / 二次确认） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ModuleRepository.kt` | 原生模块数据适配层（落到引擎既有存储，不新造数据层） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ModuleUi.kt` | 液态玻璃组件层（LSCard / ModuleTopBar / SubpageBar / SearchField / LsAlertDialog 等） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ModuleNav.kt` | 原生模块导航与转场 |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/LearningPages.kt` | 快照选点页 / 已学习规则列表页 |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/LearningRuleForm.kt` | 学习规则表单（全字段编辑 / 回放校验） |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/PrivilegeServiceActivity.kt` | 特权服务页视觉与交互优化：ModuleTheme、通用玻璃顶栏、状态胶囊、页内反馈条、授权说明折叠卡、简体中文固定、深色同步修复 |

### 4.6 快照学习 / 规则生成（21 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/learning/AndroidAiCaptureNode.kt` | Android 节点采集实现 |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/learning/LearningOverlay.kt` | 快照学习悬浮球与学习态覆盖层 |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/learning/LearningRuleStore.kt` | 学习元数据侧车存储 |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/learning/LearningSession.kt` | 学习会话（采集 / 收口 / 拉起选点页） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/learning/LearningSnapshot.kt` | 学习快照落盘与读回（WebP 截图字段） |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/LearningTileService.kt` | 快捷设置磁贴（一键开/关快照悬浮球） |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/AiRuleReview.kt` | 生成规则的回放校验与审阅 |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/AiSnapshot.kt` | 快照数据模型与序列化 |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/GkdRuleDocument.kt` | 原生文档层（生成 / 读回 / 编辑 / 类型切换 / 替换 / 删除） |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/LearnModels.kt` | 学习模型定义 |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/LearnedRuleFactory.kt` | 学习规则工厂（选择器 / 类型 / 动作生成） |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/SelectorCache.kt` | 选择器缓存 |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/SkipType.kt` | 跳过类型枚举与启发式 |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/learning/SnapshotLearning.kt` | 快照学习门面（旧学习入口迁移到该门面） |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/snapshot/SnapshotStore.kt` | 快照存储扩展（WebP / 诊断字段兼容） |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/ui/snapshot/SnapshotSettingsPage.kt` | 快照设置页适配新学习链路 |
| D | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/snapshot/SnapshotPickSupport.kt` | 旧选点支撑实现下架 |
| D | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/snapshot/SnapshotTreeRender.kt` | 旧快照树渲染实现下架 |
| D | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/CustomRuleTester.kt` | 旧自定义规则试金石下架（由快照学习回放校验替代） |
| D | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/SnapshotRulePicks.kt` | 旧快照选点规则下架 |

### 4.7 更新与网络、安装安全（5 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| A | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/platform/UpdateApkVerifier.kt` | 安装前四重校验（大小 / SHA-256 / 包名与 versionCode / 签名证书） |
| A | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/UpdateErrorTexts.kt` | 更新失败文案脱敏（剥离 URL / 主机 / IP） |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/UpdateDownloader.kt` | 多源并行池慢线让段（10s 观测窗、16KB/s 阈值、整源退场） |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/network/UpdateCheckFailures.kt` | 更新检查失败分类适配脱敏 |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/platform/PackageInstall.android.kt` | 安装链接入四重校验与校验戳续装、Compose 路径签名受信集合校验 |

### 4.8 应用入口、桥与引擎接线（11 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/App.kt` | 应用初始化接线（模块页主题 / 学习浮层生命周期） |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/MainActivity.kt` | 新增原生页直达（EXTRA_OPEN_PAGE / EXTRA_OPEN_LEARNING_SNAPSHOT）与学习入口门面 |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/webui/WebUiBridge.kt` | 新增 openRules / openApps / openWhitelist / Toast / 快照学习等桥方法 |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/AndroidMatchHost.kt` | 学习会话期间引擎休眠闸门（learning_active） |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt` | 前台会话复位、学习会话联动 |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/data/NodeInfoCapture.kt` | 节点采集与截图配对容错 |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/snapshot/A11ySnapshotTriggers.kt` | 快照触发链适配新学习入口 |
| M | `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/snapshot/SnapshotCaptureHost.kt` | 截图重试 / 诊断原因常驻 / 页面代际复核 |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/settings/SettingsStore.kt` | 设置项与轻量读写扩展 |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/CustomRules.kt` | 自定义规则与本地订阅 #−2 写入口径适配 |
| M | `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/EmbeddedSubscriptions.kt` | 随包内置辅助订阅源加载逻辑 |

### 4.9 测试（10 项）

| 状态 | 文件 | 变更说明 |
| --- | --- | --- |
| A | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/learning/SnapshotLearningTest.kt` | 快照学习核心单测 |
| A | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/learning/LearnedRuleRuntimeTest.kt` | 学习规则 → 本地订阅 → 引擎求值端到端回归 |
| A | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/network/UpdateDownloaderSlowLaneTest.kt` | 并行池慢线让段与错误脱敏测试 |
| M | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/settings/SettingsRepositoryChecks.kt` | 设置项检查同步 |
| M | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/BundledSubscriptionAssetsTest.kt` | 内置订阅资产断言扩展 |
| M | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/EmbeddedSubscriptionsTest.kt` | 内置订阅源断言扩展 |
| D | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/snapshot/SnapshotPickSupportTest.kt` | 对应旧实现下架 |
| D | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/snapshot/SnapshotTreeRenderTest.kt` | 对应旧实现下架 |
| D | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/CustomRuleTesterTest.kt` | 对应旧实现下架 |
| D | `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/SnapshotRulePicksTest.kt` | 对应旧实现下架 |

### 4.10 构建产物归档（18 项，均为新增，仅测试归档不入 Release）

| 状态 | 文件 |
| --- | --- |
| A | `dist/adshield-v2.1.54.apk`、`dist/adshield-v2.1.55.apk`、`dist/adshield-v2.1.56.apk`、`dist/adshield-v2.1.57.apk`、`dist/adshield-v2.1.58.apk`、`dist/adshield-v2.1.59.apk`、`dist/adshield-v2.1.60.apk`、`dist/adshield-v2.1.61.apk`、`dist/adshield-v2.1.63.apk`、`dist/adshield-v2.1.64.apk`、`dist/adshield-v2.1.65.apk`、`dist/adshield-v2.1.66.apk`、`dist/adshield-v2.1.67.apk`、`dist/adshield-v2.1.68.apk`、`dist/adshield-v2.1.69.apk`、`dist/adshield-v2.1.72.apk`、`dist/adshield-v2.1.73.apk`、`dist/adshield-v2.1.74.apk`（正式发布时替换为正式签名构建产物，见发布提交） |

---

## 五、按类型归纳的功能与修复清单

### 5.1 功能新增
1. **原生规则 / 应用 / 白名单模块**（v2.1.55、v2.1.56、v2.1.67–v2.1.72）：规则源管理、开屏跳过文案关键词规则、内置辅助订阅源、应用筛选排序与搜索、局部关闭独立名单页、应用详情规则组开关与命中统计、白名单弹窗 / 移出二次确认。
2. **快照学习链路**（v2.1.57–v2.1.66）：悬浮球拍屏 → 自动回流选点页 → 点选目标（画布缩放 / 无图布局回退 / 定格层）→ 原生文档回放校验 → 写入本地订阅并即时生效；学习会话期间引擎休眠、会话结束恢复；快捷设置磁贴启停悬浮球。
3. **外观与显示**：深色模式改为外观卡三选一「跟随系统 / 白天 / 夜晚」+ 自定义时段；原生页与 H5 共用深色判定；设计系统 `DESIGN.md`。
4. **更新安全**：安装前四重校验、慢线让段、错误文案脱敏、装后清理。
5. **交互组件**：原生 Toast 桥、版本行状态徽标、`SearchField`、`CollapseGroup`、常见问题页（六部分 28 条）。

### 5.2 代码修改与重构
1. H5 下架旧规则 / 应用 / 白名单页面与旧快照选点 / 检测实现，改由原生模块 + 快照学习承担；`app.js` 净减约 1233 行。
2. 原生四页统一到 `ModuleTheme` / `ModuleUi.kt` 液态玻璃组件层，业务读写统一经 `ModuleRepository` 落回引擎既有链路。
3. 修复应用列表首次进入不显示（`installedApps` 缓存自我比较）、开关切换整表重建、弹簧参数过冲、状态栏白带、卡内矩形色块。
4. H5 切页改为纯 opacity 160ms 淡入；弹窗关闭对称收起 170ms；遮罩 200ms 淡入；Compose 开关按压拉伸与弹窗退场。
5. 移除首页「手动同步」行 / 立即同步按钮 / 结果提示条（保留自动同步与底层订阅刷新）。
6. 注入 `readKvString` 统一解码 `webui_kv` 的 JSON 字符串值，修复原生页深色模式同步；特权页固定简体中文与双语失败识别。
7. H5 `CURRENT_RELEASE` 与构建版本 / 更新清单三方对齐（版本页记录不再混版）。

### 5.3 Bug 修复
| 版本 | 问题 | 修复 |
| --- | --- | --- |
| v2.1.58 | 快照学习真机流程异常 | 真机三连修复 + 应用模块全量并集与详情信息卡 |
| v2.1.59 | 无截图时无法选点 | 无图布局回退点选；辅助订阅七源离线内置 |
| v2.1.62 | 截图状态 / 定格层 / 多窗口 pid 映射 | 三处修复 |
| v2.1.64 | 截图瞬态失败导致无图 | 3.5s 内最多重试 3 次；配对容错；诊断原因常驻；画布缩放与无图标签排布 |
| v2.1.65 | 高分屏开屏画面 PNG base64 超 16MB 保存失败 | 改存有损 WebP（质量 90，超限降质重试），旧 PNG 字段只读兼容 |
| v2.1.66 | 选点画布未放大时单指拖动被拦截 | 未放大时放行页面滚动，放大后才接管平移 / 缩放 |
| v2.1.69 | 状态栏白带 / 卡内矩形色块 / 视觉过重 | SystemBarStyle 改 auto、说明卡改不透明实色 + 细描边 + 浅投影、开关换极简款 |
| v2.1.70 | 应用列表首次进入骨架屏卡死 / 开关掉帧 / 过冲拖尾 | 修复缓存比较、单应用局部刷新、LowBouncy 弹簧、品牌绿统一 |
| v2.1.71 | `--text/--fg/--ink-soft/--bg2/--mono` 未定义、卡片过度模糊 | Token 落表、卡片移除 backdrop-filter、prefers-reduced-motion 总闸 |
| v2.1.74 | D1 深色模式不同步原生页 / D2 特权页中英混排 / D3 英文失败误标成功 | `readKvString` 解码 + Activity 资源配置固定简体中文 + 中英双语失败关键词 |

### 5.4 配置与构建调整
- `skip-ad-v8/build.gradle.kts`：版本 `2.1.49/98100` → `2.1.74/100600`；追加 v2.1.67–v2.1.74 变更注释；**无第三方依赖 / 插件版本变更**（`libs.versions.toml`、`settings.gradle.kts` 等无改动）。
- `AndroidManifest.xml`：新增 3 个不导出 Activity 与 1 个快捷设置磁贴 Service 声明。
- 资源：新增 4 个转场动画 XML、`ModulePageTheme` 主题、模块与学习页中英文字符串；新增 7 个辅助订阅快照 json5。
- 仓库配置：新增 `.github/workflows/release-on-tag.yml` 自动创建 Release 工作流；新增 `DESIGN.md`、`MOTION_AUDIT.md`、`FIX_REPORT_v2.1.74.md`、`TEST_REPORT_v2.1.73.md` 与订阅巡检报告；`dist/` 累积测试归档并在正式发布时归档 v2.1.74 正式 APK。
- 发布物：`update/latest.json` 与 `skip-ad-v8/update/latest.json` 双副本更新为 `2.1.74 / 100600`（正式发布提交，见 `docs/release-evidence-v2174.md`）。

### 5.5 删除与下架
- H5 旧规则页 / 应用白名单页 / 旧「我的」组织方式相关 DOM 与脚本（v2.1.55 / 2.1.56 / 2.1.67 起逐步下架）。
- 首页手动同步模块（行、按钮、提示条、事件绑定与死样式）。
- 旧快照选点与旧自定义规则试金石实现及测试（`SnapshotPickSupport` / `SnapshotTreeRender` / `CustomRuleTester` / `SnapshotRulePicks` 及其 4 个测试类）。

---

## 六、升级与兼容性结论

1. **覆盖升级**：`versionCode` 100600 > 98100（v2.1.49）且高于 v2.1.54–v2.1.73 全部测试构建（98600–100500）、v2.1.x 更早版本、v8.x（85000–89300）与 v7.15.x（85000–86400 存量段），所有历史客户端均可发现并直接覆盖安装。
2. **签名一致**：正式构建证书 SHA-256 维持 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`，Android 覆盖安装不触发签名冲突。
3. **数据与授权**：无数据库表结构破坏性迁移；无障碍授权、白名单、订阅与自定义规则沿用既有存储路径（原生模块读写 `ModuleRepository` → 既有链路），旧「无障碍也让路」名单在升级时迁移到局部关闭独立名单。
4. **回滚注意**：不支持降级安装（versionCode 只升不降）；回退需卸载重装旧版。

---

*本记录由 `git diff-tree -r --no-renames 9cbcf725 HEAD`、`git log --name-status 9cbcf725..HEAD` 与各版本提交说明整理；上线后核验结果见 [release-evidence-v2174.md](release-evidence-v2174.md)。*
