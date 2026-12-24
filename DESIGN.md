---
version: alpha
name: 开屏卫士 (Skip-Ad)
description: Android 无障碍开屏广告跳过工具的界面设计系统——品牌翠绿主色、液态玻璃材质分层与合成器友好的微交互；同时约束 H5 WebView 页面（gkd-android/src/main/assets/www）与原生 Compose 模块页（gkd-app/ui/module）。
colors:
  bg: "#f7fbf8"
  bg2: "#f2f7f3"
  card: "#ffffff"
  line: "#eaf2ec"
  ink: "#0c2015"
  sub: "#66796e"
  primary: "#059669"
  brand: "#059669"
  brand-deep: "#047857"
  brand-soft: "#e2f5ea"
  warn: "#b45309"
  warn-bg: "#fff8ec"
  danger: "#DC2626"
  danger-deep: "#B91C1C"
  danger-bg: "#FDF3F2"
  ok: "#10B981"
typography:
  base:
    fontFamily: -apple-system, "PingFang SC", "HarmonyOS Sans SC", "MiSans", "Noto Sans SC", "Source Han Sans SC", sans-serif
    fontSize: 15px
    lineHeight: 1.5
  title:
    fontSize: 17px
    lineHeight: 1.35
    fontWeight: 700
  card-title:
    fontSize: 15px
    lineHeight: 1.4
    fontWeight: 700
  caption:
    fontSize: 12.5px
    lineHeight: 1.6
  micro:
    fontSize: 11.5px
    lineHeight: 1.4
    fontWeight: 700
  mono:
    fontFamily: ui-monospace, "SF Mono", "JetBrains Mono", Menlo, Consolas, monospace
    fontSize: 12px
rounded:
  base: 18px
  sm: 10px
  md: 14px
  xl: 22px
  pill: 999px
spacing:
  group: 22px
  card: 16px
  title-card: 8px
---

# 开屏卫士 · 设计系统

## Overview

开屏卫士是面向 Android 的无障碍开屏广告跳过工具。界面只有一件事要讲清楚：**守护是否在生效**。设计语言因此围绕三个词收敛：安静的浅绿底、清晰的状态层级、毫不拖延的反馈。视觉身份由「品牌翠绿 + 液态玻璃」构成，但玻璃只用在需要浮在内容之上的容器，正文与长列表永远优先可读性。

## Colors

主色只有一个：品牌翠绿 `brand`（#059669），深阶 `brand-deep` 用于文字与按压态，浅阶 `brand-soft` 用于选中底与胶囊底。开关开启态、主按钮、Tab 激活态、进度条全部引用同一色族（#34D399 → #10B981 → #059669 三段渐变），不得出现第二套「iOS 绿」。

- 背景 `bg` 铺底，`bg2` 仅用于按压态与小面积衬底；卡片 `card` 为纯白基准（玻璃态下由 `--lg-c1/2/3` 派生半透渐变）。
- 文字仅两阶：`ink` 正文、`sub` 辅助；禁用态用 `sub` + 透明度，不引入第三种灰。
- 状态色：`warn` / `warn-bg` 提示类（电池白名单、限流），`danger` / `danger-deep` / `danger-bg` 破坏性操作与错误，`ok` 成功与在线。
- 分隔线只用 `line`，不得用 rgba 黑线代替。

## Themes

默认浅色；`html[data-theme="dark"]` 覆写同名 Token，组件不写第二套样式。

| Token | 浅色 | 深色 |
| --- | --- | --- |
| bg | #f7fbf8 | #101713 |
| bg2 | #f2f7f3 | #1a2620 |
| card | #ffffff | #17211c |
| line | #eaf2ec | #26352e |
| ink | #0c2015 | #e6efe9 |
| sub | #66796e | #93a89b |
| brand | #059669 | #10b981 |
| brand-deep | #047857 | #34d399 |
| brand-soft | #e2f5ea | rgba(16,185,129,.16) |
| warn | #b45309 | #f5a623 |
| danger | #DC2626 | #f2555a |

## Typography

字体栈跟随系统（`-apple-system` → 各厂商中文字体 → Noto/Source Han 兜底），不内嵌 Web 字体。正文 15px / 行高 1.5；卡片标题 15px / 700；页面标题 17px / 700；辅助说明 12.5px / 1.6；徽标与标签 11.5px / 700。数字统一 `font-variant-numeric: tabular-nums`（统计、时间、版本号），避免跳数抖动。密集文本用单行省略（`overflow: hidden; text-overflow: ellipsis; white-space: nowrap`），不折行撑破卡片。

## Layout

页面内容最大宽 480px 居中，左右边距 16px，底部为悬浮底栏让出 `96px + safe-area-inset-bottom`。间距只允许引用三档 Token：`--space-group`(22px) 组与组、`--space-card`(16px) 组内卡片、`--space-title-card`(8px) 标题与卡片。顶部与底部固定元素必须尊重 `env(safe-area-inset-*)`。点击目标不小于 44×44（按钮最小高 48px；行内小钮用小尺寸但命中区外扩）。

## Elevation & Depth

深度由三件事表达，不靠重阴影：① 卡片间 12px 间距与 1px 玻璃描边；② 顶栏/底栏/弹窗的液态玻璃浮层（透明底 + 模糊 + 上下不对称 rim 内发光：顶部亮、底部弱）；③ 弹窗遮罩 `rgba(4,12,8,.55)`。

**模糊预算（硬约束）**：同屏 `backdrop-filter` 层最多 3 层——顶栏、底栏、弹窗卡。卡片一律不叠 `backdrop-filter`（卡底光斑层本身已是静态模糊，再叠只会让滚动每帧整层重采样）。键盘弹出（`html.kb`）期间全部玻璃层降载为同色系实底。不支持 `backdrop-filter` 的 WebView 由 `@supports not` 回退为实底白卡。

## Shapes

圆角五档：`sm` 10px（小按钮、输入框内元素）、`md` 14px（行内卡片、次级容器）、`base/lg` 18px（标准卡片）、`xl` 22px（首页守护卡、弹窗）、`pill` 999px（主按钮、胶囊、徽标、开关轨道）。同一层级不得出现 13px/16px/17px 这类「差 1px」的野生圆角。

## Components

- **Button**：`.btn` 基础 15px/700；主操作 `.btn-primary` 品牌绿实底；次操作 `.btn-ghost` 品牌浅底；破坏性 `.btn-danger` 引用 `danger`。弹窗底条按钮与功能页整宽按钮为 48px 高胶囊（`border-radius: pill`）。按下 `scale(.97)`（140ms 内反馈，只用 transform）。原生 `ModuleButton` 与 `.sync-btn` 同参数：14dp 圆角、46dp 高、品牌绿 160° 渐变 + 顶部内高光。
- **Card**：`.card` 半透渐变 + 镜面高光（`::after`）+ 可选的 1px 渐变描边环（`::before`，仅支持 `mask-composite` 时渲染）。整卡按下 `scale(.988)`。原生 `LSCard` 同配方：135° 玻璃三停 + 1dp 四停描边环 + 160° 镜面提亮 + 4dp 墨绿软投影；`ModuleHero` 对应 `.hero-card`（22dp、白→浅绿 160° 渐变、浅绿描边）。
- **Switch**：轨道 48×28、球钮 22px；关=灰三段，开=品牌翠绿三段；球钮位移走 `transform`，松手用阻尼 0.75 的弹簧（约 140ms 收敛）。原生模块页 `LSSwitch` 与 H5 `.switch` 同参数。
- **ListItem**：`min-height` ≥ 46px；标题 + 一行辅助说明；右侧为开关或箭头；按下只改背景/文字色，不动布局。原生分组列表用 `GlassRowFrame`（连续玻璃面板分行，首尾圆角、行间内缩细线）而不是「整卡内滚」。
- **Dialog / BottomSheet**：`.dlg-mask` + `.dlg-card`（max-width 400px，圆角 `xl`，底部锚定 `--dlg-anchor: 56px`），弹入 340ms `--ease-emphasized`（transform/opacity）；危险操作必须二次确认（`uiConfirm`，禁用 `window.confirm`）。原生 `LsAlertDialog` 同结构：22dp 玻璃卡、四停高光描边环、弹簧弹入（scale 0.94→1 + 淡入）、底部双等宽 48dp 胶囊。
- **TopBar**：H5 `.topbar` = 玻璃条（`--lg-top`）+ 品牌盾牌标识 + 版本胶囊；原生 `ModuleTopBar` 与其逐项对应（同一底色/rim 内发光/品牌标识/版本胶囊），子页用玻璃 `SubpageBar`（品牌浅底圆形返回键 + 17sp 标题 + 可选状态副标题）。特权服务页顶栏即 `SubpageBar` + 真实服务状态胶囊（运行中 / 恢复中 / 未启动，圆点+文字双编码）与说明按钮。
- **Privilege Page（特权服务）**：业务仍由 priv-kit `PrivilegeScaffold` 承载（ROOT / ADB / 手动 / 外部 四通道授权、启动/停止/状态检测/日志）；视觉通过 `ModuleTheme` 的完整 Material 角色统一——`surfaceContainerLow` 半透玻璃面板压在液态光斑上、`tertiaryContainer` 品牌浅绿（运行中）、`errorContainer` 危险浅底（停止/受限）、`secondaryContainer` 警示浅底（自动恢复提示）、圆角四档映射 DESIGN.md。页内反馈条与「授权说明」手风琴折叠卡位于顶栏下方，不遮挡授权面板与系统跳转。
- **SearchField**：半透玻璃渐变面 + 白色描边环 + 圆角 14px；清除键为品牌浅底圆形。
- **Toast / Badge**：徽标 11.5px/700 胶囊；未读点仅红点 `#E5484D`，不常驻脉冲（`prefers-reduced-motion` 下停止）。原生 `TinyBadge` 为胶囊形 11sp/700。
- **Skeleton / EmptyState**：首读用与真实行同构的骨架；空态必须给一个明确的下一步动作（如「添加应用」）。原生统一用 `EmptyState`（品牌浅底图标块 + 15sp 标题 + 12.5sp 说明 + 唯一主按钮）。
- **Tab**：底栏悬浮胶囊（26px 圆角、玻璃材质），激活态 = 品牌绿 + 图标轻弹（`tabPop` 320ms）；未读点挂在图标右上。

## Compose Mapping

原生模块页（`gkd-app/ui/module`）不另立一套参数，全部从 `ModuleUi.kt` 的令牌表派生，与 H5 `:root` 一一对应：

| 语义 | H5 Token | Compose Token（`ModuleColors`） |
| --- | --- | --- |
| 页面底色 | `--bg` | `background` |
| 分隔线 / 输入框描边 | `--line` | `cardBorder` / `divider` |
| 品牌主色 | `--brand` | `accent` / `primaryC1` |
| 品牌深阶 | `--brand-deep` | `accentText` / `primaryC2` |
| 品牌浅底 | `--brand-soft` | `accentSoft` / `actionPillBg` |
| 正文 / 辅助 | `--ink` / `--sub` | `textPrimary` / `textSecondary` |
| 卡片玻璃三停 | `--lg-c1/2/3` | `glassC1/2/3` |
| 高光描边环 | `.card::before` 四停 | `glassRing1..4` |
| 镜面提亮 | `.card::after` 两停 | `glassSpec1/2` |
| 弹窗卡面 | `--lg-dlg` | `dialogFill` |
| 警告 / 危险 | `--warn` / `--danger` | `warn` / `danger` |
| 圆角 | `--radius-sm/md/lg/xl/pill` | `10/14/18/22dp`、`RoundedCornerShape(50)` |
| 间距 | `--space-group/card/title-card` | `ModuleSpace.page/card/groupAfter/rulesGap` |

`ModuleTheme` 同时把上表写入 Material3 `ColorScheme`（primary / primaryContainer / secondary / background / surface / outline / error），特权服务页等复用 Material 组件的页面因此与 H5、原生模块页得到同一组品牌参数。深色模式：H5 走 `html[data-theme="dark"]`，Compose 走 `resolveModuleDark()`（同一份 `webui_kv` 设置：on / custom / sys / 空）。

## Motion & Page Transitions

- 切页统一轻量：H5 `.page` 淡入改纯 `opacity` 160ms（去掉 `translateY`，避免切页位移感）；卡片 stagger 仅 `opacity/transform`。重渲染型页面（日志 / 反馈回复 / 快照学习 / 字体）在 `onPageShow` 中延后到首帧绘制后填充（双 `requestAnimationFrame`），不让主线程重排阻塞新页上屏。
- 原生页内切换：`ModulePager` 260ms 进场 / 170ms 退场（位移 ≤ 屏宽 14% + 淡入淡出，纯合成层属性，方向跟随页深）。
- 原生 Activity 互跳（规则 / 应用 / 白名单 / 特权服务 ↔ H5）：窗口进出统一短淡入淡出（`enableModuleWindowTransition` / `finish()` 覆写），避免默认转场的一帧黑白闪。
- 交互反馈：按压弹簧阻尼 0.75（约 140ms 收敛）；弹窗弹入 scale 0.94→1，取消/遮罩/返回先 150–170ms 缩回淡出再落状态（确认键不延迟业务）；开关弹簧同参数，按下时球钮 `scaleX 1.12 / scaleY .96`（H5 与 `LSSwitch` 同款）；全部动画短促、无常驻循环（循环动效仅在可见页面运行并受 `prefers-reduced-motion` 约束）。
- 状态与折叠：特权服务状态胶囊 `AnimatedContent` 180ms 淡入缩放；页内反馈条展开 220ms ease-out / 收起 180ms ease-in、4.2s 自动收起；授权说明手风琴展开 300ms ease-out / 收起 220ms ease-in（高度裁剪 + 透明度 + 箭头旋转 90°）。动效审查全表见 [MOTION_AUDIT.md](MOTION_AUDIT.md)。

## Do's and Don'ts

- Do 只用合成器属性（`transform` / `opacity`）做动画；交互反馈 ≤ 200ms。
- Do 给所有循环动画加 `prefers-reduced-motion` 闸门，并且只在可见页面运行。
- Do 开关切换后以原生真实状态为准：失败要回滚视觉状态，不允许只改前端。
- Do 保留所有既有 DOM 的 `id` / `class` / `data-*` 与 JS Bridge 契约，样式调整不得改名。
- Don't 给 `.card` 或大面积容器叠加 `backdrop-filter`，也不要在其上做模糊动画。
- Don't 使用 `transition: all`，必须枚举真正会变化的属性。
- Don't 引入第二套绿色或渐变彩色主按钮；强调色每个视图最多一处。
- Don't 用 `window.confirm` / `window.alert`（无 WebChromeClient 的 WebView 恒返回 false）。
- Don't 在正文区域使用 `will-change` 常驻；只在按住/动画进行中存在。
