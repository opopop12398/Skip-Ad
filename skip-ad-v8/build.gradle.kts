import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.dsl.LibraryExtension
import com.android.build.gradle.AppPlugin
import com.android.build.gradle.LibraryPlugin
import li.gkd.gradle.gitInfo
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsPlugin
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.cmp) apply false
    alias(libs.plugins.google.ksp) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.remap) apply false
    alias(libs.plugins.codeorigin) apply false
    alias(libs.plugins.littlerobots.version)
}

// 8.0.x 系列自 8.0.7 起 versionCode 跨入 87xxx 段（显式抬码）：旧版 7.15.x 存量
// versionCode 为 85000-86400，旧客户端「检查更新」只按 versionCode 数值比较，
// 80700 < 86400 将导致 v7.15.x 永远发现不了新版本且系统拒绝降级覆盖安装。
// 87100 = 首个高于历史最大 versionCode(86400) 的兼容码；versionName 与
// versionCode 的 7.x 公式(major*10000+minor*1000+patch*100)自 8.0.7 起解耦，
// 发布链(update_manifest.py --version-code)按显式码校验。
// v8.0.9：更新系统根治轮（2026-11-27 事故：v8.0.7 用户检测不到 v8.0.8——
// 多源解析恢复 7.15.x 传承的「多源合流取最大 versionCode + @tag 不可变键
// 探测链 + GitHub API 兜底」架构，单一 CDN 陈旧缓存不再能掩盖新版本）。
// v8.1.0：规则覆盖与诊断轮——内置 667 订阅截断根治（Lin-arm v646 全量）+
// 失败诊断日志体系（13 类分类链）+ 卫士进出残影根治 + 液态柔光玻璃提示重制。
// v8.1.1：日志准确性 + 更新下载链路轮——「已跳过却记为未命中」根治（eventId
// 状态机 + 抑制闸）+ 断点续传多源下载（Range/ETag/停滞闸/失败分类/富进度）+
// 意见反馈双入口（底栏反馈页 + 开屏提示反馈小按钮）+ 玻璃材质五层升级。
// v8.1.2：专项修复轮——开屏提示反馈入口彻底移除（提示只提示，不承担反馈）+
// 反馈入口收敛为「我的 → 意见反馈」+ 清单检查失败分类（DNS/超时/重置/TLS/
// HTTP/解析）+ isNewer 改 versionCode 同口径比较。
// v8.1.3：脱敏对齐轮——身份证脱敏正则 19→18 位差一修正（Java/Kotlin/Web
// 三处同源对齐服务端，分组 3+11+4）；发布回归实测：v7 Host 4594/4594、
// v8 JVM 524/527（3 预存基线：MatchNodeReader 并发 + UpdateClient 镜像回退 +
// ApplicationIntegration 快照分享时序，均与本版无关）、androidHostTest
// 100/101（1 预存）、脱敏 Java/Kotlin/JS = 9/3/9。
// v8.1.4：12h 日志专项双修复——订阅通道大陆可达性（gcore 迁移）+ 自动日志
// Issue 归并更新（激增治理）；发布回归：v8 JVM 557/559（2 预存基线）·
// FeedbackConsolidationTest 9/9 · 订阅包 65/65 · 清单闸 42/42。
// v8.1.7：下载通道择优三件套补全（用户指令「测试通道速度，自动切换最优的
// 通道，这次永久记住」）——测速选道缓存真正接线（此前漏传 routeCache 从未
// 生效）+ 慢而未停滞线路 30s 窗口主动换道（末道豁免/预算 2 次）+ 换道后
// 实际完成线路回写缓存；下载失败分类补全（停滞/慢速/完整性/HTTP 自有文案）。
// v8.2.0：进卫士卡顿根治（白名单/state 零阻塞桥 + 启动看门狗自动重载 +
// 预热线）+ 新版本顶部通知（进入卫士静默检查 GitHub → 精美横幅 + 每版
// 一封邮件提醒）。
// v8.2.1：下载提速（镜像前置直连 + 连接 6s/读写 12s 快换道 + 记分卡接
// WebView 路径）+ 反馈升底栏一级页（应用自动预填/标题留空自动生成）+
// 自身事件全量闸 + 引擎日志降噪（LRU 节流闸 + 同因失败 10s 熔断）。
// v8.2.2：顶部新版本通知横幅半截截断修复（用户实锤截图）——旧序在 wrap
// 仍 display:none 时测 offsetHeight 得 0，高度卡死 0px 仅剩 padding+border
// 的 30px 条；改为先显式化再测量 + 强制回流 + 高度回交自适应（transitionend
// 只认 height + 超时兑底），收起移除 380→440ms 消除残留跳变。
// v8.2.3：用户三项实锤修复——①「点击版本底栏上移」根治（底栏 sticky→fixed
// + 切页一律回顶）；②「点暂停防护后整个界面动也不能动」根治（桥线程全部
// 同步调用加 3s 限时 + bootOk 升级持续心跳 + 启动看门狗升级周期自愈看门狗）；
// ③日志 Issue 激增治理（自动上传尝试预占 1h 防在途被杀重传风暴——ETL 实锤
// 同设备 5 分钟连建两条）。
// v8.2.6（2026-12-02）：用户实锤「点击下载和查看弹窗都还在」双根因修复——
// ①「立即更新」链 v8.2.0 引入时就漏写收起（点击后横幅继续挂在顶部）；
// ②弱网下静默检查在途回队时 !updBannerActive 即重弹（用户刚收起又被怼回）。
// 修复：三按钮动作即收起（Material Design Banner 规范）+ acted 版本钉。
// v8.3.0（2026-12-02）：版本号重启桥接版——下一正式版起 versionName 重启为
// v2.1.0（versionName 压档：8.x → 2.x，用户指令）；本版先落「码优先比较 +
// 重启阶梯」两件套保证重启后更新链不断（详见 CLAUDE.md §十八）。
// v2.1.2（2026-12-03）：版本更新弹窗与下载链根治版（用户实锤「2.1.0 下载一直
// 卡在下载中，正在连接下载源」「弹窗导致首页卡顿」「一直往首页跳」——
// v8.2.0~v2.1.1 六轮修补未触及的结构根因，CLAUDE.md §二十六）——①下载引擎
// 整体迁 Dispatchers.IO（64KB 块写盘/SHA-256/rename 旧实现全在主线程 = 首页
// 卡顿真身）；②连接看门狗 + 每源 connecting 可见事件 + cancelUpdateDownload
// 取消通道（按钮三态）；③轮询防死 + idle 兜底；④横幅只留「知道了」（钉后
// 同版本默认不再推送）+ 动画轻量化；⑤tab 记忆；⑥RESTART_LADDER 补 v2.1.2 档。
// v2.1.1（2026-12-03）：12h 反馈驱动版——①版本横幅提速三件套（启动预热在途
// 共享 + @tag 相加速通道 + 回前台周期再检查）；②match_miss 同款跨窗口节流
// （日志降噪 ~98%）；③荣耀三件套/飞鸟听书官方补充规则（本地订阅一次性合入）；
// ④「跳过触发提示」首页开关（12h 反馈 #2092——此前无入口可关）。
// v2.1.3（2026-12-04）：自定义规则版（反馈 #2148「希望增加自定义规则入口」，
// 用户晒出自用 App 表单：备注/包名/前置文字/按钮文字/完全一致开关——实现
// 对照 GKD 本地订阅源码）——①H5 首页新增「自定义规则」卡 + 新增规则底部
// 抽屉表单，表单 → 标准 GKD 规则组合入本地订阅 #−2（引擎统一调度）；②前置
// 文字 = preKeys 前置规则（action none 绝不点击）防误触；③组级保险丝
// actionCd 2000ms / actionMaximum 6（切页复位）；④本地订阅恒启用修复
// （v2.1.1 官方补充规则合入本地订阅但种子行 enable=false 从未被拉起——
// 实际从未生效）；⑤首页底部「规则」说明栏（适合谁用 + 怎么使用 + 保险丝）；
// ⑥反馈页亮牌将附带的版本/设备信息；⑦反馈页 TDZ 根治（反馈页作为 lastPage
// 重进时首帧 chips 未渲染/提交按钮无绑定——反馈模块移至启动 IIFE 之前）。
// v2.1.4（2026-12-04）：优化 2.1.3 版（用户指令：优化下载速度——不开 VPN
// 慢得要死/几乎下载不了；自定义规则按 GKD 源码重写，不要自己独创；规则
// 单开底栏独立页；版本记录写明优化 2.1.3 版本的东西）——①UpdateDownloader
// 并行分段引擎（探测有界 Range 后 3-6 段并发，每段独立停滞闸，段位图断点
// 重试只拉未完段；无 Range 源回退单流，v8.1.x 语义不变；H5/Compose 双路径
// 同代）；②CustomRules GKD 源码路线定案（SubscriptionInputParser +
// SubscriptionEditor DSL 统一 upsert 增改；H5 表单即 GKD 组 JSON5，实时预览
// 所见即所存 + 源码模式；保险丝升级为 GKD 组级字段可调 0.5-60s/1-50 次）；
// ③自定义规则模块迁「规则」底栏独立页（首页摘除，底栏六页）；④RESTART_LADDER
// 补 v2.1.4 档（Kotlin+JS 双侧）。
// v2.1.6（2026-12-05）：召回修复版（用户实锤 v2.1.5「拍照选按钮根本看不见
// 也不能用，手动填写也不能用」+「？」冻结仍复发）——①自定义规则弹窗整体
// 重做：居中对话框体系（.dlg-mask/.dlg-card 类选择器共用——v2.1.5 #snap-dialog
// 未命中 #cr-dialog .cr-sheet 作用域 → 快照面板无背景透底叠页的结构性复发
// 根），字段对照用户晒图（备注/包名/前置文字/按钮文字/完全一致勾选）；②键盘
// 遮挡根治：manifest 补 adjustResize + Compose imePadding（edge-to-edge 下
// WebView 随键盘让位），H5 visualViewport 守卫双保险；③「？」冻结真根治：
// onRenderProcessGone（渲染器死亡权威信号，minSdk 26 全设备）即刻整体重建
// WebView——v2.1.5 心跳阶梯要 ~41s 用户等不到；看门狗提速（1 发无效 reload
// 即重建）；④2.1.5 已召回（Release 预发布 + 清单回滚 2.1.2），本版 90100 接续。
// v2.1.7（2026-12-04）：召回修复版（用户实锤 v2.1.6「音量下键触发不了，
// 还是直接减音量了，没有实现拍快照」）——①音量下键拍快照真拦截：
// a11y_info_standard/privileged.xml 声明 canRequestFilterKeyEvents +
// flagRequestFilterKeyEvents，A11yService.onKeyEvent 装载 VolumeKeySnapshotTrigger
//（拍屏模式开启时消费音量下键——音量不减小、必定拍屏；锁屏/通话响铃 VOIP/
// 本应用前台自动放行；v2.1.5/2.1.6 的 VOLUME_CHANGED_ACTION 广播方案两结构性
// 缺陷：拦不住音量 + Android 14+/国产 ROM 限投不投，降级为兜底：仅音量减小
// 方向+非本应用前台）；②快照规则执行修复：SnapshotRulePicks 描述型节点（图标
// 按钮：关闭×/跳过▶，无 text 只有 contentDescription）原先预填生成永不匹配的
// [text=…] 规则，现自动按 [desc=…] 建规则（H5 表单新增按钮类型切换，回填/
// 徽标/预览全链支持 desc）；③2.1.6 已召回（Release 预发布 + 清单回滚 2.1.2），
// 本版 90200 接续。
// v2.1.8（2026-12-06）：召回修复版（用户实锤 v2.1.7「新增的规则那个删除按钮
// 点了没用」+「经常性出现？然后无法点击控制，只能退出重进」+「下载更新下载的
// 还是太慢」）——①删除按钮根治：window.confirm 在无 WebChromeClient 的 WebView
// 恒静默 false → 页内确认弹窗 uiConfirm（.dlg-mask/.dlg-card + .btn-danger；
// CLAUDE.md §三十三.1 JS 对话框禁令）；②「？」冻结第 12+ 次复发终局：
// 全局移除 pauseTimers/resumeTimers（进程级暂停态在「暂停中 destroy」泄漏 =
// 新建 WebView 全部 JS 挂起、reload/重建全无效、只有进程重启能救——7.15.14
// 原版从未用过此调用，v8.0.9 讹传引入；§三十三.2）+ WebViewRelease 协议首步
// resumeIfPaused（泄漏兜底，单测钉死）+ 后台渲染器死亡改 pendingRendererRebuild
// 回前台重建（不再白烧风暴预算）+ 风暴闸 3→6 闸满转待办（死视图永不永久搁浅）
// + 回前台快路（曾活过后冻死直接重建，跳过 reload 阶梯）；③下载第六轮提速：
// gh-proxy.com 除名（206 应答正文 25s 零字节半死态实测）+ @cdn 孤儿分支通道
// （gcore/testingcf jsDelivr，实测 206+Range ✓）+ 车道三方对齐（段数 2-8MB 档
// 4→6 + 下载客户端 maxRequestsPerHost 5→16 防工人静默排队伪并行）；④永久问题
// 档案制度（docs/recurring-problems.md P1-P10 一题一档 + §0 防复发检查清单；
// CLAUDE.md §三十三.0）；⑤2.1.7 已召回（Release 预发布 + 清单回滚 2.1.2），
// 本版 90300 接续。
// v2.1.9（2026-12-05）：用户实锤两问题——①「国内必须开vpn才可以正常下载」：
// v2.1.8 三通道（jsDelivr CDN 双线 + ghfast 单代理）大陆裸连全覆没（jsDelivr
// DNS 污染间歇不可达、单代理劣化即无路可走）。下载通道 3→8 条：ghfast（固定
// 首选）→ gh-proxy.com（v2.1.8 期半死态、12-05 复测复活重新收编）→ ghproxy.vip →
// gh.ddlc.top（均 512KB 正文实测健康 252-359KB/s）→ github.moeyu.xyz（国内向
// 公益镜像，海外测点连接快失败不吃停滞预算）→ gcore/testingcf/cdn.jsdelivr
// @cdn 孤儿分支三线（fastly @cdn 301 异常不收）；全部过同一 SHA-256/大小闸 +
// 停滞闸 15s 自动换道 + 记分卡（host 键）跨版本累积（scripts/update_manifest.py
// apkMirrors + app.js manifestToPage 双侧同步）；②「日志出现内置令牌无效（401）」
// （用户截图实锤）：v7.15.3 二代内置令牌被 GitHub 吊销（401 Bad credentials
// 实测复核），FeedbackUploader L2 三代令牌轮换（repo scope：createIssue/
// updateIssue/putDeviceLogFile 三通道共用）；内置令牌属易损件入永久档案
// （docs/recurring-problems.md P11）：每次发布前实测 Issues 通道可用。
// v2.1.10（2026-12-05）：用户交付提交专用令牌并指令「先把日志提交打通」——
// 内置令牌第四次轮换 + 提交/运维令牌分离架构定案（CLAUDE.md §三十四）：
// v2.1.9 三代令牌与运维令牌同源共享，设备日志洪水一旦再触发 GitHub 二级
// 限流（12-03 事故形态），被连坐封禁的将是运维令牌本体——断流期间无法
// push/发版救灾。本轮换入用户专用提交令牌（classic PAT repo scope，
// createIssue/updateIssue/putDeviceLogFile 三通道共用），与运维令牌物理
// 分离；发布前探针实测 POST /issues 201 + PATCH close 200 + device-logs
// contents 200（分支已建）。轮换工具 scripts/rotate-app-token.mjs（三硬闸：
// 形态/探活/回读互逆）；check-release-readiness.mjs F 闸自本版起探真实
// 构建面 FeedbackUploader.kt（此前误探遗留 Net.java——盲区修复）。
// v2.1.12（2026-12-05）：今日反馈全量扫描（#2157-#2168 + device-logs 56 台）
// 定位统一根因——社区订阅作者默认只启用「开屏广告」分类（#86/#667 的
// categories 里局部/全屏/分段/更新/权限/功能类等全部 enable:false），GKD
// 用户靠订阅详情分类开关自行启用，而本产品 H5 无任何开关入口：多台设备
// 日志「已停用组」59/36/30/20/10 组实证，用户感知为「朋友圈广告没有跳过
// （#2165）/除了开屏其它规则不触发（#2166）」。本版把 GKD 原生分类开关
// （CategorySetting 三态：on/off/follow 作者默认）接进 H5 规则页
// （SubsCategoryControls + 桥 subsCategoriesJson/subsCategorySetAsync），
// 写入走原生 SubsCategoryConfig 表，引擎响应式刷新保存即生效。
// v2.1.17（2026-12-06）：自定义提示多条随机 + 规则滑动删除（反馈 #2195
// 追加 + #2213 + 用户 IM 指令）——
// ①自定义提示一次添加多条：H5 input 改 textarea（每行一条），H5
//   toastNormalize 与桥 normalizeActionToastText 双侧同规则归一化（每条
//   trim + 截 20 字、滤空、最多 10 条；归一化最长 10×20+9=209 字符，
//   saveActionToast require 上限 64→240）；触发时 ActionToastTemplate
//   .pick 随机选一条（单行模板恒原值——存量数据完全兼容），showAction/
//   showSystemFallback/预览三处接入；「试一试」与真实触发同源随机。
// ②保存自定义内容后自动开启精简小气泡（用户实锤「保存了也还是跳默认
//   内容」——自定义文字仅小气泡承载，默认大卡固定卫士品牌内容）：H5
//   toastEnsureCompactOn 程序化置勾 + 派发 change，走 bindToggle 完整链
//   （本地缓存合并 + setStateBool 写原生 + 提示语）；留空恢复默认不动开关。
// ③精简小气泡背景改为与默认提示相同的五层玻璃材质（用户指令）：glassBackground
//   参数化半径，compact 传胶囊半径 999f——v2.1.15 两层轻量版退役。
// ④历史规则改滑动删除（#2213「还有能做滑动的动作吗 光点击有些不够用」
//   + 指令「历史的规则不要点击删除，改为滑动删除」）：.cr-item 改裁切
//   容器 + .cr-del 沉底红色删除位 + .cr-card 可横移（Pointer Events 方向
//   锁 6px、touch-action:pan-y 竖向滚动不受影响、橡皮筋边界、过半吸附
//   展开）；原 .cr-ops 删除按钮退役（编辑/启停保留），删除仍走页内确认
//   弹窗防误触。版本记录功能条目更新两条（多条随机/左滑删除）仍 5 条。
// v2.1.16（2026-12-06）：体验打磨四件（用户 IM 反馈）——
// ①侧边返回手势（全面屏习惯迁移）：功能子页栈有层/任一弹窗在场时侧滑
//   返回 = 逐层返回（setH5CanBack 旗标桥 + MainActivity 单例
//   OnBackPressedCallback 拦截回调 window.__h5Back；根页侧滑仍退出）。
// ②自定义提示输入框溢出修复（用户截图实锤：右侧超出卡片边框直至屏幕
//   边缘）——与 v2.1.14 搜索行同款根因，包 .wl-search-row flex 容器。
// ③「试一试」预览草稿（用户实锤「弹出的还是默认的」）：actionToastPreview
//   桥增 text 参数，预览输入框当前值而非已保存文案。
// ④开关自动关闭根治（用户实锤「功能里多个按钮开启了有时候会自动关闭」）
//   ——三层修复：bindToggle 本地缓存即时合并 + setStateBool 写后强制刷
//   memo 推送新鲜 state（__stateCb）+ __stateCb 无条件应用（不再仅首页）。
// 版本记录（CURRENT_RELEASE.features）保持 v2.1.15 原 5 条不变（用户指令）。
// v2.1.15（2026-12-06）：UI 功能层次重构 + 双反馈落地（#2195/#2196）——
// ①底栏四 Tab（首页/功能/版本/我的）+ 功能页垂直列（应用白名单/反馈/
//   规则四子模块入口/弹窗广告屏蔽/跳过广告触发提示，子页可多层下钻）。
// ②跳过广告触发提示可自定义文字（setActionToastText 桥 + ${1}/${2}/${3}
//   变量 + 实时预览，默认卫士卡片样式不变）+ 精简小气泡开关（默认关）
//   （#2195「可以让跳过通知变成可自定义吗 做小一点」）。③快照列表支持
//   删除（snapshotDeleteAsync 桥，页内确认弹窗）（#2196「快照怎么没有
//   删除选项」）。④弹窗广告屏蔽开关迁入功能页（默认开启）。⑤使用报告
//   六磁贴（新增信息流跳过，2×3 对称网格）。⑥全局毛玻璃（backdrop-
//   filter + 渐变光斑背景层，@supports 回退）。⑦功耗三处——触发提示
//   Toast 移除 FLAG_KEEP_SCREEN_ON（不再阻屏熄）、H5 页面隐藏时看门狗
//   休眠（visibilitychange 拆/建 interval；文件尾心跳轮询刻意不门控）、
//   日志提交新增能耗估算行（与 energyStats 同口径）。
// v2.1.14（2026-12-06）：用户 IM 八点反馈——
// ①按应用精确开关输入框溢出边界（v2.1.13 创建 .subs-cat-search-row 类
//   遗漏 CSS 规则定义——block 容器里 flex:1 失效，WebView 大字号下溢出；
//   补 display:flex 修复）+ ②开关卡置顶规则页 + ③分类描述新增功耗挂钩
//   （「功耗与开启的订阅挂钩：开的分类越多、代点越频繁、耗电越多——
//   按需开启」）+ ④订阅单源化（覆盖实测 667 v654 1325 款覆盖奥怪 v89
//   82 款中的 81 款，唯一例外智联招聘移植官方本地补充 v3 默认关语义保留；
//   86 移入 removedSeeds——功耗与订阅数量挂钩，单源更省电）+ ⑤帮助页
//   退役（卫士状态卡迁入我的页顶部，五 Tab：首页/规则/版本/反馈/我的）+
// ⑥使用报告五磁贴精简（累计拦截整行主数字 + 开屏秒跳/弹窗关闭/拦截应用/
//   能耗估算 2×2——饼图/Top5/分组标题/尾注全退役，报告区零滚动条）+
// ⑦我的页底注纠错（日志自动提交实为 72h 一次，非 8h 三次）+ ⑧下载「中途
//   失败一次需手动重下」根治（多源会话级自动重试×2 + 顺序单流兜底 + 工人
//   微退避；位图断点复用只拉缺失段——CancellationException 如实上抛）。
// v2.1.13（2026-12-05）：用户三件反馈（IM 截图实锤）——
// ①「无论什么版本，检查更新直接可以下载最新版本」：UpdateClient 相间
//   合流 + 相内全等（废除两处快路径——@tag 命中步长内中间版本即返回会让
//   用户逐级爬升 v2.1.9→2.1.10→2.1.11→2.1.12，#2122「更新五六次才好」
//   残留根因）；RESTART_LADDER 补 v2.1.12 档；任何版本一步直达最新版。
// ②「规则模块的功能显示很乱」：每订阅独立分组容器（浅绿分组头）+ 分类
//   条目两行制（状态徽标升主行）+ 按应用搜索独立成卡 + 大段说明折叠化。
// ③「卫士使用报告重新构造——不用展开直接看数据，矩形一块一块显示」：
//   磁贴网格重构（大数字+小标签两列网格常驻，五段折叠明细退役）。
// v2.1.18（2026-12-07）：用户 IM 实锤四项 + 反馈 #2234/#2237——
// ①下载通道治理（「下载 3 次才成功」）：实测 ghproxy.vip（12s 超时零
//   字节）/github.moeyu.xyz（连接即拒）已死，镜像链剪除；首选 ghfast→
//   gh-proxy.com（实测 256KB 首块 1.36s vs 1.62s，ghfast 高峰 429 限流
//   频发）；清单 apkMirrors/H5 本地拼装/浏览器预览链三源同序。
// ②自定义规则防误触（搜索学习 gkd.li 选择器文档 + 社区订阅惯例定案）：
//   包含匹配选择器追加动态长度闸 [text.length<所填长度+6]（正文长句不
//   误点，按钮本体与短变体在射程）；完全一致档锚定正则不动。
// ③「自定义规则无效」自诊断（#2234 + #2238/39 日志实锤：无障碍服务
//   未运行而页面无提示）：自定义规则页顶部琥珀警示横幅实况显示 +
//   「去开启」（与首页同一动作链 enableServiceAction），回前台即刷新。
// ④恢复默认对称关精简小气泡（「点击恢复默认就关闭精简小气泡，现在
//   关不掉」）：toastEnsureCompactOff 与 On 完全镜像（程序化取消勾选 +
//   change 派发走 bindToggle 完整链）。
// ⑤快照列表接入左滑删除（「历史规则还是点击按钮删除」——规则列表
//   v2.1.17 已滑删、快照列表仍按钮，同模块手势统一）：滑动手势抽共享
//   bindSwipeDelete（规则/快照同源），v2.1.17 误复制到订阅分类容器的
//   死绑定移除，.cr-card 追加 -webkit-touch-callout:none 真机硬化。
// ⑥豆瓣开屏误触治理（#2237：坐标点击① left=width*0.875 布局偏移即
//   点中广告本体）：VendorSplashRules 批次 v4——官方安全规则（六档 +
//   sdk_view 控件面）合入本地订阅 + 上游 667 坐标组一次性默认停用
//   （disableUpstreamDoubanCoordinateGroup，组配置跨订阅同步持久）。
// v2.1.34 公开首版（96600）：在 9650 手动测试版基础上按用户指令收敛为「简化直达」；
// versionCode 96600 = 96500 + 100——tag v2.1.34 从未发布（零 CDN 缓存风险），
// 96500 从未上过渠道（跳过不复用，§三十.1 码永不回收）；96400(v2.1.33) 与
// 96500(手动测试构建) 两条升级路径均被 96600 覆盖。
// v2.1.35（96700，已召回）：「按需订阅回归 + 提速功耗版」——用户指令四件：
// ①弹窗防护模块整体移除（入口/页面/默认开 onboarding 全链下架），
//   弹窗类分类开关唯一入口回归「规则 → 订阅规则分类」按需自开；
// ②「只看本机应用显示 0」根治（installedPackageIds 三段式：AppInfoRepository
//   快照主路 + 失败不投毒 30s 缓存 + 目录刷新兜底）；
// ③冷启动 Splash 黑块根治（#2690：gkd_black 方块底图换 splash_mascot
//   透明底吉祥物）；
// ④引擎提速+功耗（consumeEvent 闸门前置/root 新鲜度复用/无规则 memo/
//   RuleQuery 动作后脏标记刷新）＋ #2668 更新日志 30→60 字 ＋ #2661 浏览视图
//   开关后就地刷新。→ 发布后用户实锤「更新后广告全没有拦截」（#2709：
//   270 事件 0 扫描），引擎两项（②root 跳读④脏标记）由 v2.1.36 回退，
//   其余非引擎修复全量继承。
// v2.1.37（96900）：「核心引擎回源重造版」——v2.1.35/v2.1.36 双召回终局
// （用户实锤两版「更新后广告全不拦截」核心跳转功能完全失效；用户指令：
// 按 GKD 源码与 33 版核心跳转代码修复，务必检查测试）：
// ①【引擎整体回源】AndroidMatchHost.consumeEvent 前置闸门（blockMatch/
//   无规则判定 + hasNoRulesForApp 三元组 memo，v35 引入 v36 保留——v34→
//   v36 引擎面唯一语义差异）整体移除，恢复 v33/v34 已验证语义：root 每批
//   必读在前、无规则判定回内联位、不缓存判定结果——假阳性自锁风险面
//   归零（#2709 复盘：前置判定一旦误判即断 root/窗口身份链且 memo 锁死，
//   270 事件 0 扫描；v34 位序下每批用最新摘要现算，天然自愈）；
// ②【节点缓存回源】A11yQueryContext TTL 回退 v33 值（text 1s/无 text 2s，
//   v34 曾放宽 1.5s/3s）——树读新鲜度最大化，跳过命中率红线优先；
// ③【新增 RuleStateSelfHeal】规则状态自愈哨兵（App 启动常驻，5s 轮询）：
//   设置归一（enableMatch:=enableAutomator，与 H5 heroNormalizeOnce 同义）
//   + 零规则态自动重建（订阅解析失败/启用行缺失/内容空壳 → 限频拉起
//   SubscriptionRepository.refresh 远程重建；纯用户开关面只告警不越权）
//   + 恢复播报——升级后状态异常（#2709 型设备残留）自动治愈不靠反馈；
// ④【保留】GlobalRuleAudit 审计（v36）+ v35 非引擎修复全量继承（弹窗防护
//   移除按需订阅/只看本机 0/黑块 #2690/#2668/#2661）。
// 引擎代码现与 v2.1.34 逐字节同语义（仅注释差异），核心跳转链路回到
// 两轮召回前全场验证的实现。versionCode 96900（96800 已召回但码不复用）。
// v2.1.36（96800）：「召回修复 + 引擎语义回归版」——v2.1.35 全渠道召回
// （用户实锤「更新后广告全没有拦截」；#2709 Xiaomi 2410DPN6CC 更新后
//  无障碍事件 270 / 规则扫描 0）后的修复版：
// ①【引擎回退·root 新鲜度复用】AndroidMatchHost.consumeEvent 恢复 v2.1.34
//   无条件 requestRoot（v2.1.35 的 availablePageRoot<1s 跳读承担扫描树
//   新鲜度/窗口身份链，无设备复现条件下无法排除风险面）；
// ②【引擎回退·sourceDirty 脏标记】RuleQuery.queryRules 恢复 v34 每规则
//   refresh（树新鲜度是开屏命中率直接变量——广告节点常在首批事件后才
//   渲染且部分广告 SDK 不再派发后续内容事件）；回归测试
//   sourceNodeRefreshedFromSecondRuleOnwards 钉住 N-1 语义；
// ③【保留·安全项】内容事件 blockMatch/无规则 memo 前置闸门保留（判定式
//   与 v34 内联检查完全一致——保守上界：仅「任何 activity 下都不可能有
//   规则」才丢弃，memo 按规则摘要实例失效）；
// ④【新增诊断】GlobalRuleAudit 全局规则组健康审计（服务连接/摘要变化时
//   复核，全局组缺席 → WARNING 落库+用户自救指引——#2709 型「全局组
//   缺席即广告全不拦截」显性化）。
// v2.1.35 的其余非引擎修复（弹窗防护移除/只看本机 0/黑块 #2668/#2661）
// 全量继承——本轮只动引擎与诊断，UI 零变更。
// versionCode 96800 = 96700 + 100（公开版序列，96700 已召回但码不复用）。
// v2.1.40（97200）：图标/无字按钮全覆盖（快照「图标」区 + 表单第三档
// 「图标控件钮」[vid=…] + 快照树浏览 GKD 模块 H5 化）+ 拼多多 back 误触
// 根治（#2804：上游组一次性停用 + 官方安全版合入，VendorSplashRules 批次
// v8 同批云马校园六档）。能耗/提速基线（v2.1.38 三阶治理）零回退——
// 本轮全部改动为纯函数/桥层/UI 层，不触碰引擎调度与扫描路径。
// v2.1.42（97400）：v2.1.41 召回修复版（四不像整改）——#2858 特权服务
// 入口「跳转失败」根治（privilegeOpen 补 FLAG_ACTIVITY_NEW_TASK）+ 特权
// 页对齐 GKD 四通道分类（ROOT/ADB/手动/外部，品牌绿主题）+ 常驻通知开关
// 滑块补齐 + 深色模式日出日落→跟随系统（matchMedia）。引擎/规则零触碰
// ——v2.1.41 引擎侧修复（快照点选/批次 v9）全量继承（召回仅涉 UI 入口层）。
// v2.1.43（97500）：24h 反馈六连修 + 快照常开（owner 指令「开启后30秒自动
// 关闭加个按钮，默认30秒可以点击按钮关闭」+ #2904 常开回归）——① 引擎
// 根治：特权 tap/swipe「尝试过但失败」回退无障碍手势（#2870/#2915
// action_failed——Shizuku 设备微信小程序/公众号广告点击失败根因）；
// ② 快照三态面板（30s 实时倒计时 + 立即关闭 + 常开模式，开启即计时）；
// ③ 应用广告规则一键开（#2902/#2901/#2882/#2897 微信全家桶——广告四
// 分类批量强制开，功能类不碰）；④ 喜马拉雅开屏补盲（#2915——667/AIsouler
// 均无开屏组，VendorSplashRules 批次 v10 六档全铺）；⑤ 无障碍打不开解法
// 弹窗（#2917 小米受限设置/自启动被杀按机型给路径）。
// v2.1.44（97600）：下载通道根治 + 反馈三连修（#2921/#2927/#2936）——
// ① 下载通道永久修复：ghfast.top（整域 000）/gh.ddlc.top（恒 429）双死道
// 从全部通道面剪除（AppLinks 双常量删 + UpdateClient manifestSources/
// tagProbeProxies + WebUiBridge/app.js 拼装链 + update_manifest.py 清单
// 生成端），镜像链改 6 镜像 + 官方殿后（Gitee Release 直链首道）；
// ② #2921 豆瓣跳过三重根因根治：v5 宽度分档坐标过时 + 上游 667 级联组
// 被批次 v4 停用 + 短手势(100ms) 在 Xiaomi Android 17 不注册——官方批次
// v6 合入 667 结构化跳过钮 + preKeys 级联（keys20-24 宽屏 0.125→0.135→
// 0.17→0.20→0.09 / keys30-33 窄屏 0.10→0.135→0.17→0.20）+ actionMaximum 5
// + ActionPerformer reliableTapDurationMillis（手势时长 ≥150ms 防短手势
// 不注册）；③ #2927 快照抢屏：captureAutoReturn 默认 false（拍后留原地，
// 快照面板三态钮可开回卫士直达）；④ #2936 vivo 受限设置分组 + 暂停态
// 自检引导。
// v2.1.45（97700）：跳转延迟根治·GKD v1.13.2 对照回归（上轮诊断报告
// 五处差异实锤：同版本事件→动作 52ms(#2864) vs 2028ms(#2889 vivo，微信
// 小程序广告投诉设备) 40 倍差，动作 API 三台均 39~108ms——差异全在
// 检出调度侧）——① 稳态内容地板 1600→800ms（v2.1.34 零召回值）+
// 被吞事件 ContentFloorDeferred→scheduleFloorCompensation 到期补偿
// 扫描（根治「突发尾部渲入+页面静止=永不检出」）；② forced 轮询与
// 地板解耦：稳态节拍独立 settledFollowUpMillis=500ms（v2.1.20 值；此前
// 派生地板被 v2.1.38 抬到 1600ms，#2889 p95 主因——微信小程序 v9 组
// forcedTime=30000 提速版复活）；③ 节点缓存 TTL 回滚上游 1s/2s
// （1.5s/3s 陈旧子树遮蔽新渲入广告节点）；④ 突发合并回滚上游语义
// （仅稳态页；v2.1.38「页龄>1.5s 即合并」方向相反）；⑤ 上轮 #5
// actionDelay=800 叠加维持评估（667 组10 数据属上游订阅，GKD 同有；
// 本地 v9 已在 2.1.41 移除）。测试：MatchInputsTest 重写断言（地板/
// 合并/补偿锚三用例）+ 新增 settledContentFloorExpiry 桥接用例；
// android-cli（谷歌官方 agent 工具 v1.1.17205650）实测 build 验证。
// v2.1.46（97800）：诊断轮三修复（两轮反馈闭环）——① 豆瓣盲坐标级联
// 终局剪除（#3018/#2986 点进广告根治·批次 v12：#2921 同设备四轮病程
// 收官，APPS_JSON5 豆瓣 keys20-24/30-33 坐标档全量剪除 + actionMaximum
// 5→3，V6 原文冻结常量化 + upgradeDoubanGroupToV7 存量三跳链 v4→v5→
// v6→v7）；② 拍屏回流 extra 类型暗病根治（#3011：v2.1.30 起 putExtra
// 传 Long、getBooleanExtra 读永远 false——拍屏回流直达规则页 16 版未
// 生效；getLongExtra 修复 + 60s 窗内手动打开卫士同达点选流，#2927
// 留原地默认不动）；③ 朋友圈官方精准组默认开启（#3030/#2969/#2967
// 不跳根治·批次 v13：v6→v13 仅翻转 enable+desc 两行，规则内容/误触
// 三收紧字节级冻结——V6_WECHAT_MOMENTS_JSON5 冻结原文精确匹配，用户
// 改动/删除/手动开过一概不覆盖，upgradeWechatMomentsGroupToV13）。
// 测试：jvmTest 744 用例（1 失败=MatchNodeReader 并发时序 flaky 家族，
// 隔离复跑全绿——2 核沙箱调度器线程数依赖，与本版改动无关）；host
// 82 用例（1 失败=A11yWindowReadTest，v8.0.7 起基线预存）；selector
// 88/88 全绿；本版三修复源码级核验全过。
// v2.1.67（99900）：规则 / 应用 / 白名单模块液态玻璃化与层级重排——规则页移除
// 「开屏跳过文案」「自定义名单」，白名单独立成原生页（功能页「应用」行下方，
// 行内显示应用图标）；原生页光斑背景 + 渐变卡面 + 镜面提亮对齐 H5；页内切页
// 转场、窗口转场、进程内数据缓存（再次进入即时成帧）、图标降采样；常驻通知
// 页按钮行去掉误用的弹窗底条底色。不涉及匹配引擎 / 服务 / 轮询。
// v2.1.68（100000）：规则 / 应用 / 白名单模块版式重排（用户反馈「层次堆叠、界面
// 割裂」）——玻璃只做一层容器：一个分组一张卡，卡内只放文字、实色图标底块、
// 实色按钮、开关和通栏细线；统计数字去掉白色磁贴，辅助订阅源 / 应用列表 /
// 局部关闭名单 / 白名单 / 快照与已学习规则各合并成一张卡；行尾小胶囊与圆形
// 图标钮改为文字操作；子页顶栏补状态栏内边距；应用详情的悬浮「+」移到顶栏。
// 订阅源可用性巡检：8 源规则全部可解析可编译；修正 CKy 订阅源上游改名的地址。
// 不涉及匹配引擎 / 服务 / 轮询。
// v2.1.69（100100）：规则 / 应用 / 白名单模块按 ui-skills 基线再修（用户实锤
// 「顶部空白、卡片里套矩形框、仍然割裂」）——① 状态栏：androidx.activity 1.13 的
// SystemBarStyle.light 在 Android 10+ 把 90% 白遮罩设成状态栏背景，页面顶部被盖成
// 白带，改 auto 样式后状态栏透明、页面底色铺到状态栏后面；② 卡片：半透明渐变卡面
// 在实机上透出与内容边界重合的方角色块，改为不透明实色 + 细描边 + 2dp 浅投影；
// ③ 开关换成与 H5 同款的 48×28 极简开关；④ 应用列表第二行用类型名称代替整行
// 表情；⑤ 标题去掉负字距并降一档字重，数字与分组标题同步减重；⑥ 首次进入应用
// 列表用结构骨架占位，白名单空状态给出「添加应用」按钮。
// 不涉及匹配引擎 / 服务 / 轮询。
// v2.1.70（100200）：模块交互顺滑轮（用户实锤「应用页首次进入不显示列表、
// 退出重进才显示；规则/应用/白名单交互有卡顿掉帧感、颜色不太好」）——
// ① 应用列表首次不显示根治：installedApps() 内部先把结果写进 cache.installed，
//   回来后 samePackages(fresh) 拿新缓存和自己比恒为 true → installed 状态永不更新
//   → 骨架屏卡死；改为调用前留存旧值再比对，首次进入即正确加载；
// ② 开关切换顺滑：列表行开关不再 refreshKey++ 触发整表分页重算（每次拨开关都
//   全列表重建 = 掉帧实锤），改为只重算该应用的规则行（appRows 单应用路径），
//   白名单变化由 Flow 自动驱动；③ 弹簧调校：按压层与开关从 MediumBouncy（阻尼
//   0.5、过冲 ~16%、拖尾 ~500ms）降到 LowBouncy（阻尼 0.75、过冲 ~3%、
//   ~140ms 收敛）——高频控件响应变脆；④ 开启态渐变从 iOS 绿换成品牌翠绿
//   （#34D399→#10B981→#059669），全站一种绿；⑤ 浅色光斑透明度 42/35/38% →
//   28/22/26%：卡面不透明后光斑只在卡间隙露出，成片发绿减淡为安静底衬；
// ⑥ 骨架屏 → 真实列表首次切换加 220ms 强 ease-out 淡入（合成层属性），
//   缓存命中直接成帧的场合不播；局部关闭 / 白名单添加页首读也换同构骨架占位。
// 不涉及匹配引擎 / 服务 / 轮询。
// v2.1.71（100300）：全项目 UI/UX 视觉与动效优化轮（按 ibelick/skills 六项
// 规范落地 DESIGN.md，主题绿不变，无业务/Bridge/DOM 契约改动）——
// ① DESIGN.md 设计系统落档（色彩/液态玻璃/圆角/字体/间距/组件/Do&Don't）；
// ② 模糊预算落地：.card 全部移除 backdrop-filter（一屏 5-6 张卡各自整层
//   模糊采样，远超 --glass-layers-max:3——顶栏/底栏/弹窗；卡底光斑本身已是
//   blur(80px) 静态模糊，去掉后观感一致，滚动/切页零整层重采样）；
// ③ Token 补齐：--text/--fg/--ink-soft/--bg2/--mono 此前被引用从未定义
//   （输入框文字色继承失效、按压底色无回退）→ :root 落表并随深色主题覆写；
//   补 danger/ok 状态色与圆角阶梯 sm/md/lg/xl/pill；
// ④ 颜色统一：H5 开关开启态从 iOS 绿（#20B848/#34C759/#42D666）换成品牌翠绿
//   （#34D399→#10B981→#059669），与原生模块开关一致；触点涟漪同步；
// ⑤ 动效纪律：transition: all 两处改为枚举属性；新增 prefers-reduced-motion
//   总闸（星空闪烁/云漂移/流星/吉祥物浮动等循环动效停摆，过渡降到 0.01ms）。
// 不涉及匹配引擎 / 服务 / 轮询。
// v2.1.72（100400）：第二轮 UI/UX 深度重构——原生 Compose 四页真重做 + H5/Compose
// 双端液态玻璃统一（DESIGN.md Token 双端映射，业务/引擎/Bridge/Manifest/签名零改动）——
// ① Compose 令牌与 H5 逐项对齐：#EAF2EC 线 / #E2F5EA 浅绿 / 深色 #17211C·#26352E·
//   #E6EFE9·#93A89B·#26352E，光斑按 H5 同族色与柔边衰减重绘；
// ② LSCard 回归液态玻璃卡面（135° 半透白三停 + 1dp 四停高光描边环 + 160° 镜面提亮 +
//   墨绿软投影），ModuleHero 22dp 主卡、ModuleButton 160° 品牌绿渐变 + 顶部内高光；
// ③ 新增 ModuleTopBar（品牌盾牌 + 标题 + 版本胶囊，对齐 H5 .topbar）与玻璃 SubpageBar、
//   玻璃 SearchField、胶囊 TinyBadge、统一 EmptyState、连续分组面板 GlassRowFrame；
//   LsAlertDialog 22dp 玻璃卡 + 弹簧弹入；弹窗/输入/开关/按钮全站同一材质语言；
// ④ 规则页重构：玻璃顶栏 → 22dp 主卡（订阅摘要 + 三格战绩 + 梯度检查更新 + 次操作）
//   → 「防护」分组玻璃卡；业务调用链（refreshAll/setGlobalSplash/统计）原样保留；
// ⑤ 应用页重构：玻璃顶栏（计数副注 + 筛选）→ 玻璃搜索框 → 局部关闭卡 → 分组行面板
//   （不再整卡内滚），状态徽标化，滚动更顺；开关仍走 repo.setApp 真实接口；
// ⑥ 白名单页重构：同套顶栏/模式卡/分组行/空态；移出加二次确认弹窗，确认后仍走
//   repo.setWhitelisted/setApp；添加页同构分组行 + 清除搜索空态；
// ⑦ 特权服务页：改用 ModuleTheme（与 H5/原生同色板，深色跟随 resolveModuleDark）+
//   模块通用玻璃 SubpageBar，授权流程/VM 配置零改动；
// ⑧ 切换流畅：原生四 Activity 窗口进出统一短淡入淡出；H5 切页动效改纯 opacity 160ms
//   （去掉位移），重渲染页（日志/反馈/快照/字体）延后到首帧绘制后填充，避免白帧滞留。
// 不涉及匹配引擎 / 服务 / 轮询 / Bridge / Manifest / 签名。
// v2.1.73（100500）：三阶段后续优化——特权服务 UI 深度优化 + 移除首页手动同步模块 +
// ui-motion 动效体系适配（业务/引擎/Bridge/Manifest/签名零改动）——
// ① 特权服务页：顶栏 SubpageBar + 真实状态胶囊（运行中/恢复中/未启动，AnimatedContent）
//   + 说明钮；ModuleTheme 补齐 Material surfaceContainer* / *Container 角色与四档 Shapes，
//   priv-kit 状态卡/面板/Tab/弹窗统一为半透玻璃面 + 品牌绿；onShowToast 收进页内反馈条
//   （失败警示色/成功品牌浅绿，220ms 展开、4.2s 自动收起、可点按收起）；信息钮展开
//   「授权说明」手风琴折叠卡（五组：为什么需要/用途/你需要做什么/如何判断成功/失败处理）；
//   授权、启动、停止、状态检测、从系统设置返回刷新仍全部由 priv-kit 原链路承担；
// ② 首页手动同步模块移除：删除「手动同步」行、「立即同步」按钮、结果提示条及其页面
//   事件绑定与死样式；自动同步开关、Bridge subscriptionRefreshAsync、
//   SubscriptionRepository.refresh、后台调度与规则更新链路全部保留未改；
// ③ ui-motion 动效适配（见 MOTION_AUDIT.md）：H5 弹窗关闭对称收起 170ms（取消/遮罩/
//   返回/顶替）、遮罩 200ms 淡入；功能列表行按压缩放+透明度可逆过渡；Compose LSSwitch
//   按压球钮拉伸（对齐 H5）；LsAlertDialog 取消/遮罩/返回 150ms 缩回淡出后回调（确认键
//   立即执行不延迟）且底部按钮加按压缩放；全部尊重减少动态效果。
// 不涉及匹配引擎 / 服务 / 轮询 / Bridge / Manifest / 签名。
// v2.1.74（100600）：v2.1.73 全量测试缺陷修复（仅 UI/主题/反馈层，不涉及引擎/Bridge/Manifest/签名）——
// ① D1（P1）H5 深色模式同步到原生页面：H5 store.set 以 JSON.stringify 写入 webui_kv，实际值为
//   带引号的 "on"/"sys"/"\"19:00\""；新增 readKvString 统一按 JSON 字符串解码（兼容历史裸值），
//   resolveModuleDark 的 uiDark 与自定义时段起止时间均改走该解码——修复「夜晚 / 自定义时段」
//   下规则/应用/白名单/特权服务页仍为浅色的问题；
// ② D2（P1/P2）特权服务页中英混排：priv-kit 文案默认跟随系统 Locale，进入页面前调用
//   PrivilegeUi.setLocale(Locale.SIMPLIFIED_CHINESE) 与全站中文文案统一；
// ③ D3（P2）特权页失败反馈误标成功：isPrivilegeFailureMessage 补齐英文失败关键词
//   （failed/error/not available/exception/denied/timeout/cannot/unavailable 等），
//   Root is not available / Startup failed 等错误改显警示色+警示图标。
// v2.1.75（100700）：v2.1.74 用户反馈与日志整改（测试构建，不发布）——
// ① #3631/#3633 快照失败兜底：新增原生「手动创建规则」页（选择器 / 文案 / 控件 ID +
//   强制坐标百分比 0-100，屏幕根节点 [parent=null] 定位 + clickCenter，最多次数 1 /
//   冷却 1000ms），规则→自定义规则与应用详情「+」均可直达；失败提示指向手动入口；
// ② #3644 微信朋友圈 8.0.81：新增 v14 朋友圈精准组（文案直点广告 + 关闭该广告/直接关闭/
//   关闭广告 + .ui.widget.dialog.f4 关闭原因弹窗），启动幂等升级 v13/v6 原样组；
// ③ #3636/#3637 微信小程序：治理多订阅同名「开屏广告-微信小程序」「🧩小程序-开屏广告-跳过」
//   并发抢点（本地 v9 组在场时默认停用上游重复组，尊重已有覆写）；反馈同内容 60s 去重。
// v2.1.76（100800）：合并 v2.1.75（已召回）全部整改 + 本版修复——
// ① 快照学习：本地/自建规则优先评估（order=-1000000，先于厂商 priorityTime）、同目标重拍原地更新、
//    根节点不可用补读与空壳事件 source 回退、点选精度提升、反馈日志降噪与按页面归因；
// ② 无障碍：手动启用不再被服务自禁用（小米等机型开关回弹）；
// ③ 微信朋友圈：隐藏 getWindowInfos 窗口栈真实树 + 顶层内容窗口根，v16 四规则对齐（广告入口 /
//    关闭该广告 / 直接关闭 / 关闭原因弹窗），去掉重叠兜底，本地优先评估，单轮单动作；
// ④ 微信小程序：v11 提速（保持 v10 选择器，本地优先评估 + 2.5s/220ms 短窗快扫 + 300ms 重试）；
// ⑤ 引擎：一轮评估只提交一个成功动作，防止重叠规则对同一棵树二次点击。
// v2.1.77（100900）：无障碍开启/重绑/覆盖安装恢复修复版（#3793/#3801「更新后无障碍开启不了」）——
// ① 受控重启（移除→延时→补回）竞态根治：全程置位 controlledRestart，移除触发的断开不再关总闸，
//    续行只看模式/首选组件，避免「组件被移出却没补回」；已绑定直接成功不误拆；
// ② 系统回收（系统登记仍在）不再误判用户关闭：1200ms 复核 + 10 秒限频自动重绑；
//    确认移出登记才关总闸并记显式关闭（覆盖安装/开机不复活用户主动关闭的服务）；
// ③ 新增 A11yEnablePolicy 纯策略表 + A11yRecovery 意图台账；服务连上同时恢复 enableAutomator
//    与 enableMatch（消除 5 秒 matching_disabled 假暂停）；
// ④ BootReceiver 增 MY_PACKAGE_REPLACED：覆盖安装后按用户意图恢复无障碍登记（需写安全设置权限）；
// ⑤ 触摸优化/伴生服务清单 enabled=false 默认隐藏，需要时动态启用并等系统重新注册；
//    H5 无障碍帮助补「开关能点但马上弹回 → 用文件管理器走系统安装器覆盖安装」提示；
// ⑥ 新增 A11yEnableFlowSimulationTest 13 项纯 JVM 模拟测试。
extra["gkdVersionName"] = "2.1.77" + project.gitInfo.versionNameSuffix.orEmpty()

extra["gkdVersionCode"] = 100900

object Cfg {
    val compileSdk
        get() = 37

    val buildToolsVersion
        get() = "37.0.0"

    val minSdk
        get() = 26

    val targetSdk
        get() = compileSdk

    val sourceVersion = JavaVersion.VERSION_11
    val targetVersion
        get() = sourceVersion

    val kotlinTargetVersion
        get() = JvmTarget.fromTarget(targetVersion.majorVersion)

    // 统一应用于所有子项目；未依赖对应库的模块允许出现 unresolved opt-in marker 警告。
    val kotlinCompilerArgs =
        listOf(
            "-opt-in=kotlin.contracts.ExperimentalContracts",
            "-opt-in=kotlinx.coroutines.FlowPreview",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-XXLanguage:+ExplicitBackingFields",
            "-Xexpect-actual-classes",
        )
}

val androidKmpLibraryPluginId = libs.plugins.android.kotlin.multiplatform.library.get().pluginId
val composeCompilerPluginId = libs.plugins.kotlin.compose.get().pluginId

allprojects {
    plugins.withType<NodeJsPlugin> {
        extensions.configure<NodeJsEnvSpec> {
            download.set(false)
        }
    }
}

subprojects {
    plugins.withId(composeCompilerPluginId) {
        extensions.configure<ComposeCompilerGradlePluginExtension> {
            if (providers.gradleProperty("composeReports").isPresent) {
                reportsDestination.set(layout.buildDirectory.dir("compose_compiler"))
            }
            stabilityConfigurationFiles.add(
                rootProject.layout.projectDirectory.file("stability_config.conf"),
            )
        }
    }
    tasks.withType<KotlinCompilationTask<*>>().configureEach {
        compilerOptions {
            freeCompilerArgs.addAll(Cfg.kotlinCompilerArgs)
        }
    }
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(Cfg.kotlinTargetVersion)
        }
    }
    plugins.withType<AppPlugin> {
        extensions.getByType(ApplicationExtension::class.java).apply {
            compileSdk = Cfg.compileSdk
            buildToolsVersion = Cfg.buildToolsVersion
            defaultConfig {
                minSdk = Cfg.minSdk
                targetSdk = Cfg.targetSdk
            }
            compileOptions {
                sourceCompatibility = Cfg.sourceVersion
                targetCompatibility = Cfg.targetVersion
            }
        }
    }
    plugins.withType<LibraryPlugin> {
        extensions.getByType(LibraryExtension::class.java).apply {
            compileSdk = Cfg.compileSdk
            buildToolsVersion = Cfg.buildToolsVersion
            defaultConfig {
                minSdk = Cfg.minSdk
            }
            compileOptions {
                sourceCompatibility = Cfg.sourceVersion
                targetCompatibility = Cfg.targetVersion
            }
        }
    }
    plugins.withId(androidKmpLibraryPluginId) {
        extensions
            .getByType(KotlinMultiplatformExtension::class.java)
            .targets
            .withType(
                KotlinMultiplatformAndroidLibraryTarget::class.java,
            )
            .configureEach {
                compileSdk = Cfg.compileSdk
                buildToolsVersion = Cfg.buildToolsVersion
                minSdk = Cfg.minSdk
            }
    }
}
