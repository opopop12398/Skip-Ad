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
- 清单：三处 v2.1.43/97500（首道 Gitee cdn + 三代理 + @cdn 三线 + 官方殿后）
- extras 分支：反馈答复数据（8 条意见反馈答复 App 内可见）

## 发布结果（全渠道回执——构建后回填）
（待回填：GitHub Release ID + 资产 digest · Gitee Release · 通道抽检 · Actions）
