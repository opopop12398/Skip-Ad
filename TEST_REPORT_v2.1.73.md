# Skip-Ad v2.1.73 测试与验收报告

- 分支：`ui/v2.1.72-privilege-motion`（基线 `92c2857` v2.1.72 / 100400）
- Tag：`v2.1.73`（指向代码提交 `c5f6de4`）
- 版本：`2.1.73` / `versionCode 100500`

## 一、构建

| 项 | 结果 |
| --- | --- |
| Release 构建 `:gkd-android:assembleGkdRelease` | 成功（Gradle 9.8.2，compileSdk 37，R8 + lintVital 通过） |
| Debug 构建 `:gkd-android:assembleGkdDebug` | 成功 |
| Release APK | `gkd-android-gkd-release.apk`，`com.zai.adshield`，versionName `2.1.73`，versionCode `100500`，5,384,304 字节 |
| Release SHA-256 | `9c09b45f309069f018c8fa5975f538f56263ed1492d5c6676ed2b7ba4c10aa88` |
| Debug APK | `gkd-android-gkd-debug.apk`，`com.zai.adshield.debug`，33,879,269 字节 |
| Debug SHA-256 | `73599cc5d3d18224d513a2e1e2b876abb5d3d4bdcf7475e29801d19bfeb52ea3` |
| 签名验证 | `apksigner verify --print-certs`：`CN=AdShield, OU=Personal, O=AdShield, C=CN`，证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（既有正式签名材料，未从历史恢复或更换） |

## 二、JVM 测试（`:gkd-app:jvmTest`）

- 合计：**124 个测试套件 / 757 个用例 / 1 个失败 / 0 跳过**。
- 通过：756。
- 失败：`UpdateDownloaderSlowLaneTest.twoSlowSourcesKeepTheSurvivor`（同包 `slowSourceIsEvictedAndFastSourceFinishes` 本轮通过，v2.1.72 记录中二者均失败——表现为**非确定性**）。

### 对 `UpdateDownloaderSlowLaneTest` 的单独复核（未修改下载逻辑与业务代码）

1. 失败断言：
   - `twoSlowSourcesKeepTheSurvivor`：`switching` 事件为 `[a.slow->更快线路, 下载中断->自动重试（第1次，已完成部分保留）, a.slow->更快线路]`，期望 1 条换道文案、实际 2 条（重试后的新会话再次发换道文字）。
   - v2.1.72 运行时 `slowSourceIsEvictedAndFastSourceFinishes` 还出现 `download_route_slow_evicted: fast.test (10s 仅 48KB)`——快线被慢线判慢。
2. 根因定位（测试夹具层，非生产下载逻辑）：
   - 测试用 `Clock` 是**整个测试类共享的可变假时钟**（`private val clock = Clock()`），`FakeSource.streamer` 在慢源每个 16KB 块后同步把假时钟推进 1500ms（第 70–95 行）。
   - `UpdateDownloader` 的慢线窗口以 `clock()` 的 `now` 计算（`UpdateDownloader.kt` 第 1188–1202 行：`slowWindowBytes += n`，`now - slowWindowStart >= 10_000` 判慢）。多源并行（`parallel = true`）时快慢两个协程在同线程 runBlocking 上交替执行，慢源推进的假时钟会被快源的窗口读取到——快源在假时钟上被拉长到「10s 只下了 48KB」，于是被误判为慢线退场；重试用例中第二次会话同理多发一次换道事件。
   - 生产路径使用系统墙上时钟单调推进、每个源独立窗口，不共享测试里的可变时钟，因此该失败不代表生产多源下载逻辑回归；本轮未触碰 `UpdateDownloader` / `DownloadSource` / 任何网络代码（diff 仅 UI、H5 首页模块、文档与版本号）。
3. 结论：这是 v2.1.72 即存在的测试夹具时间竞态（同一提交下不同运行结果不同），按「不要为了通过测试随意修改下载逻辑」的要求未改动；建议后续把测试夹具改为按源独立假时钟或虚拟调度器，再恢复该用例的稳定性。

## 三、H5 页面 / Bridge 回归范围

- `node --check app.js`：通过（移除手动同步 IIFE 后语法完整）。
- 首页 DOM：仅删除 `.subs-sync-row`、`#subs-sync-btn`、`#subs-sync-note`；`#toggle-learning`（订阅自动同步）与 `#toggle-hide-recent`（后台隐藏）保留，二者之间仍为 `.switch-row + .switch-row` 的细分隔线，无空白占位。
- 底层同步能力核查：`WebUiBridge.subscriptionRefreshAsync`（`WebUiBridge.kt:1698`）与 `SubscriptionRepository.refresh`（`SubscriptionRepository.kt:706`）保留未改；自动同步开关 `bindToggle("toggle-learning", ...)` 与 `state.learning` 回显保留；定时/后台调度与规则更新链路未触碰。
- 弹窗关闭：`dlgClose()` 改为 170ms 对称淡出后移除（减少动态效果 20ms）；`dlgOpen()` 顶替旧弹窗时立即清掉旧节点；无障碍解法弹窗的关闭/遮罩路径同步走 `dismissDlgEl`。
- 其余 H5 页面未改 DOM 结构、id、class、data-* 与 Bridge 契约。

## 四、Compose 回归范围

- 特权服务页：只改 `PrivilegeServiceActivity` 的视觉容器（`ModuleTheme` 色板角色 + `ModuleBackground` + `SubpageBar` 顶栏 + 页内反馈条 + 说明折叠卡）与 `onShowToast` 消费方式；`PrivilegeUiViewModel` / `PrivilegeScaffold` 的授权、启动、停止、状态检测、ROOT/ADB/手动/外部四通道、从系统设置返回后的 `Lifecycle ON_RESUME → dispatchHostResume` 刷新、权限请求与系统提示全部走原组件，未重写、未绕过、未伪造状态。
- `ModuleTheme` 新增的 `surfaceContainer*` / `*Container` 角色与 `Shapes` 只影响 Material 组件取色与圆角；规则 / 应用 / 白名单页均使用自有 `LSCard`/`ModuleTopBar` 等组件，色板值未变。
- `LSSwitch` 增加按压态球钮拉伸（`scaleX 1.12 / scaleY .96`，120ms），`toggleable` 仍一次点击触发一次 `onCheckedChange`，真实业务回调未改。
- `LsAlertDialog` 取消/遮罩/返回增加 150ms 退出动画后再回调；确认键仍立即调用 `onConfirm`，白名单移出、订阅删除等真实接口不变。

### 未能完成的实测项（如实标记）

| 项 | 状态 | 原因 |
| --- | --- | --- |
| 特权服务页真机/模拟器截图、系统授权跳转与返回刷新实测 | **未完成实测（BLOCKED）** | 当前环境无 Android 模拟器（无 emulator 组件、无 AVD）且 `adb devices` 无连接设备；仅完成编译、构建与代码级链路核对，不以构建成功替代授权功能验收 |
| 首页移除手动同步后的真机截图、交互目检 | **未完成实测** | 同上，无设备/模拟器；仅完成 HTML/JS 静态核对与语法检查 |
| 动效真机帧率 / 视觉验收 | **未完成实测** | 无设备/模拟器，未生成任何伪造截图或性能数字 |
| Compose 页面级 UI 测试 / H5 DOM 自动化测试 | 仓库无对应测试目标 | 本轮以构建 + JVM 单测 + 静态核对为准 |
| `@google/design.md` lint | 未能在本机再次运行 | `npx` 缓存目录权限被拒（本轮仅新增正文、未改 frontmatter token 表） |

## 五、Git 记录

- 分支：`ui/v2.1.72-privilege-motion`
- 提交：
  1. `8646f1a` v2.1.73 阶段一：特权服务页 UI 深度优化
  2. `58ba6cb` v2.1.73 阶段二：移除首页手动同步模块
  3. `c5f6de4` v2.1.73 阶段三：ui-motion 动效适配 + 动效审查表 + 设计文档 + 版本 100500
  4. 本报告与测试归档提交（见 `git log`）
- Tag：`v2.1.73`（本地；未推送 tag）
- 推送：见交付说明中的 `PUSH_BLOCKED` / 成功状态（GitHub 需经本地代理 `127.0.0.1:65532` 访问）
