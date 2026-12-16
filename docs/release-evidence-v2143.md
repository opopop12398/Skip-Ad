# v2.1.43 发布证据归档（2026-12-16）

## 24h 反馈扫描（本轮修复输入）
- 64 条（56 引擎日志 + 8 意见反馈）全量解析：reports/issue-parse-24h-v2143/
- 意见反馈画像：#2917 无障碍无法开启（小米 14 重启后勾选无效）· #2915 喜马拉雅不跳 · #2904 快照 30s 太短求常开回归 · #2902/#2901 微信全家桶失效（跳过/支付/原图）· #2897/#2882 微信小程序/朋友圈广告不跳 · #2858 v2.1.41 特权服务跳转失败（v2.1.42 已根治，指引升级）
- 引擎日志错误 TOP：微信小程序弹窗/公众号文章内广告多次 clickCenter action_failed（Shizuku 通道 IOException——特权在场且失败直接判负，本轮引擎根治根因）· 易校园 coordinate_calculation_failed · 天气卡片广告 5 次

## 修复对照（反馈 → 实现 → 验证）
| 反馈 | 修复 | 验证 |
|---|---|---|
| 「跳转不了」（#2870/#2915 + owner 指令结合 GKD 源码） | ActionPerformer privilegedTapOrGesture：特权 tap/长按/滑动 false（尝试过但失败）降级无障碍手势补发（旧实现 elvis 只在 null 走手势） | Kotlin 编译 + jvmTest + 语义走查（GKD PrivilegeContext.injectInputIfPermitted 三态对齐） |
| 快照 30s 自动关 + 按钮（owner 指令）+ #2904 常开回归 | SettingsStore.captureVolumeKeepOn + VolumeCaptureFlow（开启即计时/每拍重置/常开不起窗/autoOffDeadline 暴露）+ H5 三态面板（500ms 实时倒计时 + 立即关闭 + 常开） | E2E 断言 3（未开启态双钮 + 文案）+ AndroidMain 编译 |
| #2902/#2882 微信「所有都用不了」 | SubsCategoryControls.enableAppAdGroupsJson（广告四分类批量强制开，功能类一概不碰）+ 桥 subsAppAdGroupsEnableAsync + H5 搜索/浏览双视图钮 | E2E 断言 5（函数 + body 委托 + 按钮禁用 + netCall 错误反馈链） |
| #2915 喜马拉雅不跳 | VendorSplashRules 批次 v10（RULES_VERSION 9→10）：六档全铺 + close 小钮尺寸闸 + 误触红线全项 | jvmTest v10BatchXimalayaSplashContract（新增契约用例）+ 结构断言 11 项 |
| #2917 无障碍无法开启 | H5 openA11yHelpDialog 按机型分组解法（小米受限的设置/自启动/省电策略 + 荣耀/华为/OPPO/vivo 路径）+ hero 未开启态入口 | E2E 断言 1/2（按钮可见 + 弹窗四品牌内容 + 全屏渲染 1280×577） |

## 针对性测试
- check-appjs.sh 全绿（语法 + 顶层执行 + 关键符号 14 项 + JS 对话框禁令零调用）
- check-version-record.py 三方一致全绿（构建 2.1.43/97500 ↔ 页面记录 ↔ 清单；发布完成态）
- Kotlin 编译：compileAndroidMain 通过（产物时间戳 11:44 晚于全部源文件 10:22-10:23）
- jvmTest 针对性 20 用例全绿：VendorSplashRulesTest 17（含新增 v10BatchXimalayaSplashContract）+ BundledSubscriptionAssetsTest 3——**首轮 3 败均为测试断言未随批次 v10 同步**（规模 13→14 / RULES_VERSION 9→10 / 合入清单），同步后全绿（非功能缺陷）
- 浏览器 E2E（agent-browser）七断言全绿：① btn-a11y-help 在位可见 ② 解法弹窗内容（受限的设置/小米/荣耀/vivo/我知道了 + display:flex 1280×577 全屏）③ 快照面板未开启态（常开模式 + 一键开启钮 + 「默认开 30 秒自动关」文案）④ 无桥守卫 toast「仅 APK 内可用——快照存于手机本地」⑤ sgAdEnableAllFire 函数 + body 委托 sgAdAllBound=1 + 调用即禁用 + netCall 无桥错误反馈 ⑥ ver-chip = v2.1.43 ⑦ 全程零 console 错误零页面错误

## 构建（两轮 · v2.1.42 同流程）
- 功能提交 a377815f → 预建（assembleGkdRelease 低内存配方）：versionCode 97500 · 官方证书 05ada6e3… ✓ · versionName 2.1.43-a377815（带提交后缀——预建轮预期，仅用于清单占位与体积验证 4,309,717 bytes · SHA 1e5b2ff9…）
- 发布树提交 6270ca8c → tag v2.1.43 → release-build.sh 四闸构建定稿资产：
  **versionName=2.1.43（无后缀）· versionCode=97500（>97400 dist 历史最大）· 官方证书 05ada6e3… ✓ · 4,309,709 bytes · SHA-256 `025960c602cdd603e647f93e316ba2c0b7af4483cfaeb785792d51c1a0676c38`**（与预建轮 1e5b2ff9/4,309,717 差异 = AndroidManifest meta-data 内嵌构建哈希/时间戳——v2.1.42 资产定稿裁决同形态；三清单同步定稿 SHA）
- 收尾提交：dist=四闸定稿产物 + 三清单同 SHA 025960c6 + README 同步 + 本证据档回填

## 推送拓扑
- GitHub：main + tag v2.1.43 + Release（rel-v2143-body.md + APK 定稿资产）
- Gitee：main + cdn（v2.1.43 APK 孤儿分支）双分支 + Release（附件 + body）
- 清单：三处 v2.1.43/97500（**v2.1.43b 修订：首道 Gitee Release 附件直链** + raw @cdn 备线 + 三代理 + @cdn 三线 + 官方殿后，8 条）
- extras 分支：反馈答复数据（8 条意见反馈答复 App 内可见）

## 发布结果（全渠道回执）
| 通道 | 回执 |
|---|---|
| GitHub Release | #484896996 创建（上一会话）+ APK 资产（4,309,709 bytes · API digest sha256:025960c6… 与清单逐字节一致）|
| Gitee Release | **#1463951 创建（本会话）+ APK 附件**（create-gitee-release-v2143.py · target_commitish=main 适配 + tags 端点 null 形状适配；附件直链全量实测 1.9MB/s · SHA 逐字节一致）|
| GitHub main + tag | 3fb415c0 → f9fcfdff → 21592cbe 推送 ✓ + tag v2.1.43 ✓ |
| Gitee main + tag + cdn | main 2a906b5c → 3fb415c0 ✓（上一会话推送实际失败——本会话补推）+ tag v2.1.43 ✓ + cdn 孤儿分支 d7aabebb ✓（42ca89ed 强推更新）|
| 下载通道九线抽检（2026-12-16 15:0x） | **① Gitee Release 直链 200·SHA 一致 ✓（新首道·1.9MB/s）② Gitee raw @cdn 200·SHA 一致 ✓（缓存窗已过）③ gh-proxy 200·SHA 一致 ✓ ④ ghfast 沙箱出口超时 000（链中 fast-fail 位，记分卡自动降权）⑤ gh.ddlc 429 限流（同族高峰形态，fast-fail）⑥ gcore @cdn 200·SHA 一致 ✓ ⑦ testingcf @cdn 200·SHA 一致 ✓ ⑧ cdn @cdn 200·SHA 一致 ✓ ⑨ GitHub 官方 200·SHA 一致 ✓**——7/9 健康 + 2 降级均在链中 fast-fail 位，首两道（Gitee 双通道）全速健康 |
| GitHub Actions | update-manifest #112 success（14:04 · head 6270ca8c——预置清单与工作流再生一致零提交；生成器镜像序修订 f9fcfdff 后未来运行自动新序）；jsdelivr-purge 周期自动（gcore/testingcf @main 清单边缘滞后 2.1.42 为已知形态，≤12h 源站到期自愈 + @tag 不可变键零缓存保新鲜）|
| 反馈答复 | 8 条全部发布：#2917（#issuecomment-7774988631）· #2915（…89120）· #2904（…89587）· #2902（…90047）· #2901（…90558）· #2897（…90980）· #2882（…91451）· #2858（…91952）——每条附 Gitee 直链下载指引 |
| extras 分支 | 963f5008 → 803eda51 双端推送 ✓（128 设备答复文件 · 00886c75.json 双端 200 · 字体 20 件全量核验 · Gitee release 字体通道 200 全量 13,949,472B）|

## v2.1.43b 附录：下载链路根治（同日 · 用户实锤「下载不了」）
**根因链（通道实测定位，三层叠加）**：
1. **Gitee 推送失败残留**（上一会话推送输出截断未核实）：Gitee main 停在 2a906b5c（v2.1.42 证据档）、cdn 分支停在 42ca89ed（v2.1.42 APK）——清单首道镜像指向的 `raw/cdn/adshield-v2.1.43.apk` 在 Gitee 侧**根本不存在**（404），README「大陆直连推荐」链接同死
2. **Gitee raw @cdn 缓存窗**（结构性·每次发布必踩）：cdn 分支 force-push 后 ~10 分钟内 branch-ref raw 404（CDN 缓存仍指旧 commit，旧 commit 无当版 APK）——窗口恰逢升级高峰；commit-ref（raw/d7aabebb/…）同刻 302 正常实证为缓存而非文件问题
3. **App 侧结构性缺口**（双线）：Java 线合成首渠道 `gcore @main/android-app/dist/` 自 v2.1.26 起即死路径（发布树已迁根 dist/，实测 403）恒空转；Java 线白名单缺 gitee.com/gh.ddlc.top；v8 线 H5 浏览器路径 manifestToPage/GH-API 兜底均为本地拼装（raw/cdn 首道——APK 内桥路径 v8.1.1 已消费清单 apkMirrors 无此问题）

**修复（四层）**：
- 通道层：Gitee Release #1463951 + APK 附件（附件直链 `releases/download/<tag>/<file>` 无缓存窗，实测 1.9MB/s + SHA 逐字节一致）
- 清单层：三清单 apkMirrors 首道改 Gitee Release 直链（raw @cdn 降第②道备线，7→8 条）+ README 下载表重排 + update_manifest.py 生成器同修（f9fcfdff）——**存量 v2.1.43 用户经桥侧 v8.1.1 清单声明消费即刻受益，无需发版**
- App 层（21592cbe，双线下版生效）：v8 H5 manifestToPage 清单声明优先 + GH-API 兜底 Gitee Release 首道合成；Java 线 UpdateHosts.cdnApkUrl 根 dist/ 路径根治 + UpdateManifest apkMirrors 消费 + Downloader.hostAllowed 收编 UpdateHosts.isReleaseHost 纯函数（android/skills intent-security 集中 allowlist 规范）+ 三域收编（gitee.com/giteeusercontent.com/gh.ddlc.top）
- 工具层：create-release-v2143.mjs / create-gitee-release-v2143.py（幂等）入库；fix-mirrors-v2143.py 通道修订脚本入库

**验证**：android-app JVM 全套 **4560/4560 全绿**（新增 UpdateHostsTest S6 isReleaseHost 22 项：三域收编/归一化/攻击构造全拒——子串注入/前后缀仿冒/双级注入/尾点 FQDN）；gkd-app jvmTest 736/738（2 败 = MatchNodeReader+ApplicationIntegration 已归档存量环境性 flaky，v2.1.15/17/19/20/42 同基线）；双线 app.js node --check + check-appjs.sh 三重校验全绿；九通道抽检见上表
