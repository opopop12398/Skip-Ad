# 开屏卫士 · ui-motion 动效审查表（v2.1.73）

依据官方仓库 [linyi-ui/ui-motion-skill](https://github.com/linyi-ui/ui-motion-skill) 的通则与分类实施，未安装插件，直接读取仓库文档：

- `skills/ui-motion/SKILL.md`
- `references/foundations.md`、`references/anti-cheap.md`
- `references/motions/`：按钮与开关、导航与转场、弹窗与菜单、加载与刷新、列表与滚动、卡片与图片、表单与筛选、设置与材质、反馈与引导

通用底线落地口径：小元素 150–250ms、面板/折叠 300–450ms、只动 transform/opacity、进场 ease-out / 退场 ease-in、不动 `width/height/top/margin`、同屏无常驻循环装饰动画、`prefers-reduced-motion` 下 H5 关闭或降到 ≤150ms 淡入淡出、Compose 动画跟随系统动画缩放（`MotionDurationScale` 为 0 时瞬时完成）、确认键不延迟业务动作。

## 审查表

| 页面 / 交互 | 当前实现（审查时） | 参考分类 | 优化建议 | 优先级 | 是否实施 |
| --- | --- | --- | --- | --- | --- |
| H5 首页 · 手动同步按钮 | 品牌绿按钮 + 图标旋转 + `.ok` 亮绿 1.6s | 按钮与开关 · 提交三连变 | 需求变更：整个模块移除（阶段二） | — | 已移除（模块 + 事件绑定 + 死样式） |
| H5 首页 · 订阅自动同步开关 | H5 `.switch` 48×28，三绿渐变，`active` 球钮 `scaleX(1.12)`，弹簧 `cubic-bezier(.34,1.56,.64,1)` | 按钮与开关 · 果冻开关 / 液态玻璃开关 | 已符合；一次点击只改一次真实状态 | — | 保持 |
| H5 首页 · 攻击战绩 / 卡片 | `.card:active scale(.988)`，`--dur-press 140ms` | 卡片与图片 | 已符合（只动 transform） | — | 保持 |
| H5 全站 · 按钮 | `.btn:active scale(.97)`，`transition transform .08s` | 按钮与开关 | 已符合；按下 60–80ms 反馈 | — | 保持 |
| H5 全站 · 功能列表行 | `:active opacity .62`，无过渡 | 按钮与开关 / 列表与滚动 | 改为缩放 + 透明度，带 140ms 可逆过渡；开关行不缩放 | P1 | 已实施（`.feat-row` 加 `transition`，`:active scale(.985)`） |
| H5 全站 · 底部 Tab | 按压 `scale(.9)`、激活图标 `tabPop` 320ms、颜色过渡 | 导航与转场 · 水滴导航 | 已符合；滑动胶囊指示器需改 DOM/多处绑定，收益低风险高，不实施 | P2 | 部分保持（不做滑动胶囊） |
| H5 页面切换（首页/功能/版本/我的 + 功能子页） | v2.1.72：纯 opacity 160ms；子页 `featIn` 右滑 16px 180ms；重渲染页首帧后填充 | 导航与转场 | 已符合：切页无位移抖动、方向一致、无白帧滞留；时长不拖慢操作 | — | 保持（v2.1.72 已实施） |
| H5 弹窗 · 打开 | `.dlg-mask` 无入场；`.dlg-card` `dlgIn` 340ms 弹簧（位移+缩放） | 弹窗与菜单 · 底部弹窗 / 确认对话框 | 遮罩 200ms 淡入，卡片保留弹簧弹入 | P1 | 已实施（`dlgMaskIn` 200ms） |
| H5 弹窗 · 关闭（取消/遮罩/返回/`dlgClose`） | 节点直接 `remove()`，卡片瞬间消失 | 弹窗与菜单 | 与打开对称 170ms 淡出+缩回 0.96，结束后移除；减少动态效果 20ms；顶替旧弹窗时立即清掉不重叠；确认键仍立即执行 | P0 | 已实施（`dismissDlgEl` / `dlgClose(immediate)` + CSS `dlgOut`） |
| H5 弹窗 · 页内 Toast | 底部胶囊 220ms 淡入上滑，2.2s 后淡出 | 反馈与引导 | 已可逆；原生环境走系统 Toast（不占 WebView 渲染） | — | 保持 |
| H5 功能页 · 未读徽标 | 红底白字胶囊，2.2s 呼吸脉冲 | 消息与对话 · 角标 | 已符合；`prefers-reduced-motion` 停止 | — | 保持 |
| H5 星空/云/流星/吉祥物等装饰 | 循环 keyframes，全部受 `prefers-reduced-motion` 总闸约束 | 设置与材质 / 反馈与引导 | 只作氛围、不在关键操作路径，不新增 | P3 | 保持 |
| H5 设置 · 深色/材质/字体 | 开关 + 滑杆 + 即时生效；材质页滑杆联动玻璃变量 | 设置与材质 · 主题切换 | 主题切换已是全局变量换色（无整页重排），圆形扩散需重做主题结构，不实施 | P3 | 不实施（成本高、与当前版本稳定性冲突） |
| Compose 开关 `LSSwitch` | 48×28 轨道/22 球钮，品牌绿三段，LowBouncy 弹簧，无按压形态变化 | 按钮与开关 · 果冻开关 | 按下时球钮 `scaleX 1.12 / scaleY .96`，120ms 过渡回弹（与 H5 `.switch:active` 对齐） | P1 | 已实施 |
| Compose 按钮 `ModuleButton` / `PillSurface` / `TextAction` | 按压缩放 0.96–0.98 + 涟漪，145–150ms 内收敛；主按钮渐变+内高光+阴影 | 按钮与开关 | 已符合；加载/成功态沿用真实结果（检查中/已更新），不伪造成功 | — | 保持 |
| Compose 列表行（应用/白名单/局部关闭） | `bouncyClickable` 0.985–0.99 + 涟漪；分组玻璃面板 `GlassRowFrame` | 列表与滚动 | 已符合；不做逐行入场 stagger（长列表滚动优先） | P3 | 不实施逐行 stagger |
| Compose 列表加载 / 空态 | 静态同构骨架 `SkeletonRows`（省电无 shimmer）；统一 `EmptyState`；骨架→内容 220ms 淡入 | 加载与刷新 · 骨架屏 | 已符合；列表无反复进场动画 | — | 保持 |
| Compose 弹窗 `LsAlertDialog` | 0.94→1 弹簧弹入 + 150ms 淡入；取消/遮罩/返回直接消失 | 弹窗与菜单 · 确认对话框 | 补对称退场：取消/遮罩/返回先 150ms 缩回 0.96+淡出再回调；确认键立即执行不延迟；底部按钮加按压缩放 | P0 | 已实施 |
| Compose 页面内切页 `ModulePager` | 260ms/170ms 位移 ≤14% + 淡入淡出，方向跟页深 | 导航与转场 · 返回视差 | 已符合；时长有界、纯合成层、不延迟触摸 | — | 保持 |
| Compose 跨页（Activity 互跳） | 统一短淡入淡出（`enableModuleWindowTransition` + finish 覆写） | 导航与转场 | 已符合；不起白屏/黑闪 | — | 保持（v2.1.72） |
| Compose 特权服务 · 状态变化 | priv-kit 状态面板按 MaterialTheme 角色换色；顶栏无状态提示 | 导航与转场 / 反馈与引导 | 顶栏状态胶囊（AnimatedContent 180ms 淡入缩放）+ 副标题文案随真实状态变化 | P1 | 已实施 |
| Compose 特权服务 · 操作反馈 | `onShowToast` 走系统 Toast，易被忽略、与页面风格割裂 | 反馈与引导 · 通知提醒 | 页内玻璃提示条：失败类警示色+警示图标、成功类品牌浅绿+对勾；220ms 展开/180ms 收起，4.2s 自动收起，点按收起；消息全部来自真实业务回调 | P1 | 已实施 |
| Compose 特权服务 · 授权说明 | 信息按钮弹一条 Toast，信息无处展开 | 列表与滚动 · 手风琴展开 | 页内折叠卡：展开 300ms ease-out / 收起 220ms ease-in（高度+透明度），箭头旋转 90°，五组说明可滚动（封顶 260dp） | P1 | 已实施 |
| Compose 搜索 / 筛选（应用、白名单、局部关闭） | 输入即时过滤、无动画；筛选下拉菜单 Material 默认展开 | 表单与筛选 | 本地即时过滤感知 <16ms，不做逐条进出场（避免列表抖动）；下拉菜单保持系统过渡 | P2 | 不实施（收益低） |
| Compose 长按确认 / 滑动确认 | 未使用长按确认；危险操作统一 `LsAlertDialog` 二次确认（白名单移出、订阅删除等） | 按钮与开关 · 长按确认 | 危险操作保留二次确认弹窗（更慎重），不改为长按 | — | 不实施（语义更合适） |

## 实施明细

- 文件：`skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ModuleUi.kt`、`skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/PrivilegeServiceActivity.kt`、`skip-ad-v8/gkd-android/src/main/assets/www/style.css`、`skip-ad-v8/gkd-android/src/main/assets/www/app.js`
- 动效参数：H5 全部沿用 `:root` 四档动效令牌（`--dur-press 140ms` / `--dur-expand 240ms` / `--ease-fluid` / `--ease-emphasized`）；新增关闭动效 170ms ease-in、遮罩淡入 200ms ease-out；Compose 新增 120ms 按压拉伸、150ms 弹窗退场、180–300ms 状态/折叠/提示条过渡，均只动 `transform` / `scale` / `alpha` / 高度裁剪（`expandVertically` 用裁剪层，不改子布局）。
- 可逆性：开关按下/松开、弹窗打开/取消关闭、折叠展开/收起、提示条进入/自动或点按收起、页内切页进/退均为对称路径；确认后业务结果不被动画延迟。
- 减少动态效果：H5 弹窗退场 170ms → 20ms、其余由全局 `prefers-reduced-motion` 块收敛；Compose 沿用系统 `MotionDurationScale`（系统关闭动画时 Compose `animate*` 直接到终态）。
- 未采用的高成本项：H5 底栏滑动胶囊指示器、主题圆形扩散切换、Compose 列表逐行 stagger、长按确认——原因见上表，均不影响本轮交互质量底线。
