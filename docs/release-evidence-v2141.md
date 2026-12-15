# v2.1.41 发布证据归档（2026-12-15）

## 构建四闸（release-build.sh 全绿）
- 闸1 干净树 ✓ · 闸2 HEAD==tag v2.1.41 ✓ · 闸3 官方 keystore ✓ · 闸4 产物三验证 ✓
- versionName=2.1.41（无后缀）· versionCode=97300（>97200）· 官方证书 SHA-256 `05ada6e3…738e6f79` ✓
- 产物 `dist/adshield-v2.1.41.apk` · 4,308,717 bytes · SHA-256 `27ac9a3af59361b98bb778e8cfcd71bf8d897f2d0ab67e66aca022d3c6ff1c81`
- 本环境构建备注：沙箱重置后 Android SDK 丢失，重建 platform 37.0.0 + build-tools 37.0.0（/home/z/android-sdk）；4GB 内存下 daemon 两度被 OOM 杀（next-server 常驻 ~700MB），第三次增量续跑完成

## 针对性测试（jvmTest 全绿）
- SnapshotPickSupportTest 9/9（新增：截图点位命中链/三无钮 shape 选择器+vid 祖先锚/desc/vid 档优先级/空白近邻兜底/越界收敛/上限截断/无锚兜底）
- VendorSplashRulesTest 16/16（v9 新增 3 用例：提速契约 actionDelay 800→0 + 支付宝条目六档 + 升级函数四态（Upgraded/GroupsAbsent/GroupsModified/AppAbsent）+ 键保号替换事务仿真；既有用例随批次抬升更新：键集 0-3/activityIds+WebViewUI/胶囊红线区分 matches 与 excludeMatches）
- SnapshotNodeTreeTest + SnapshotTreeRenderTest 既有套件全绿
- H5 资产符号校验闸（check-appjs.sh）全绿：语法+顶层执行+关键符号 14 项 + JS 对话框禁令

## 24h 反馈修复对照
| 反馈 | 根因 | 修复 |
|---|---|---|
| #2816 拼多多·微信小程序跳过太慢（v2.1.39 回归：「5秒开屏2秒后才跳过，上一版本开屏就跳」） | v7 批次插屏组规则① actionDelay=800（命中后等 0.8s 才点） | 插屏① actionDelay 归零（命中即点）+ GDT 钮 300→100；存量设备 upgradeWechatMiniProgramGroupsToV9 按组名定位+键保号替换（v7 组键在合入时被 normalizeAppGroupKeys 重映射——按键升级不可行，此为豆瓣 v5 路径不可复用的坑，已永久记录 CLAUDE.md §五十四.4） |
| #2817 微信小程序广告仍不跳（v2.1.39，无触发记录） | X 钮无标准 GDT 容器结构的变体 + 网页小程序（WebViewUI）不在 activityIds | 两组新增 vid close 档（≤130px 小钮闸 + 胶囊 desc="关闭" excludeMatches 排除闸——误触红线不动）+ WebViewUI 补入两组 |
| #2823 支付宝无法跳过（v2.1.40） | 667 订阅支付宝应用级 enable:false（引擎日志零触发实证） | 官方本地订阅补盲条目（六档：跳过 text/desc + vid skip/close + 图标 X 结构；matchTime 10s + actionMaximum 1 + resetMatch app） |
| 用户截图（美团开屏左下角无字 ✕） | v2.1.40 快照候选清单形态闸（clickable+32~256px+子≤4）外的按钮永不可见 + 操作繁琐 | **快照点选**（本轮主特性）：截图直显 + 点位命中（SnapshotNodeTree.hit 同源）+ 近邻兜底 + shape 结构选择器（类名+尺寸±24px+vid 祖先锚）；拍屏回流直达最新快照 |

## 模块移植与 GKD 同步核对
- 特权服务：PrivilegeServiceActivity（v2.1.29 基底 = GKD priv-kit PrivilegeScaffold 官方连接页）恢复 + H5 功能模块页（三态状态卡/能力说明/连接/停止）；桥 privilegeStatusAsync/privilegeOpen/privilegeStopAsync
- 常驻通知：StatusService（GKD 同源）H5 化——setStateBool statusService（ServiceController.setStatusEnabled 全链）+ notifInfoAsync/setNotifCustomAsync + 权限检查跳转
- 引擎同步：matching 全目录与 gkd-kit/gkd 上游 diff 核对——差异全为我方叠加优化（稳态扫描地板/自身事件闸/节点缓存 TTL/每规则 refresh/bounds 单 Rect 优化），上游无我方缺失的改进；MatchTimingPolicy 核心 8 参数与上游逐字一致（我方仅 +settledContentFloorMillis/+splashFastWindowMillis 两个功耗自 有参数）；priv/notif/service 三目录与上游完全同步（priv 100% 一致）

## 推送拓扑（本轮特殊：GitHub PAT 失效）
- **GitHub**：remote 内嵌 PAT 实测 401 Bad credentials（/user 与 Releases API 均拒；git push 密码提示=凭据被拒）——**代码/Release/Issue 答复全部 BLOCKED**，待所有者轮换令牌后补推（补推清单见下）
- **Gitee**（全部成功）：main（发布树 60f4e704→74f0adb9）+ tag v2.1.41 + cdn（APK 单文件孤儿分支 e95380fa→cead160d）双分支推送 ✓；Gitee Release #1457547 创建 ✓ + APK 附件（4,308,717 bytes）201 ✓
- **通道抽检**：Gitee cdn raw APK 下载实测 SHA-256 `27ac9a3a…c81` 与构建产物逐字节一致 ✓；Gitee main `update/latest.json` 实测返回 2.1.41/97300 ✓（App 更新发现链即通）
- 用户更新链（PAT 失效期间照常工作）：App 检查更新读 Gitee main `update/latest.json`（StableUpdateGitee 源）→ v2.1.41 清单已推 → 下载首道 Gitee cdn raw APK（其余 GitHub 依赖通道待 PAT 恢复后自愈）
- 补推清单（PAT 恢复后）：①main + tag v2.1.41 推 GitHub ②GitHub Release 创建 + APK 资产（create-release.mjs）③Actions update-manifest 自动重生成权威清单 ④#2816/#2817/#2823 Issue 答复（scripts/release-tmp/reply-issues-v2141.mjs 已就绪）

---

## ⚠ 召回印章（2026-12-15 · v2.1.41 全渠道召回）

**召回决定**：用户实锤（#2858 vivo V2338A + 三张截图）——「特权模式有很大问题…现在我们这里纯属四不像…最重要的是把功能拿过来能用」。根因四项：

1. **H5「连接特权服务」按钮全设备拉起必败**：`WebUiBridge.privilegeOpen` 的 Intent 从 Application 上下文启动 Activity 却**缺 `FLAG_ACTIVITY_NEW_TASK`**——`startActivity` 必抛 `AndroidRuntimeException`，`tryStartActivity` 捕获后 toast「跳转失败…」（#2858 原文「点击报跳转失败」）。**特权服务入口在 v2.1.41 上从未可用**（#2857/#2855/#2854 日志均无连接记录佐证）。
2. **常驻通知开关不渲染**：`page-feat-notify` 开关 HTML `<span></span>` 缺 `class="slider"`（全仓 8 处 switch 唯此一处漏）——轨道零渲染，用户实锤「常驻通知按钮偏移」（按钮缺失观感=偏移）。
3. **原生特权页未跟主题**：PrivilegeServiceActivity 沿用 Material 默认色板（深色系统下深底蓝调，用户截图实锤）+ H5 中转页（状态卡+营销文案）非 GKD 式「ROOT/ADB/手动/外部」分类形态——「四不像」。
4. **深色模式缺「跟随系统」档**：现有 sun（日出日落）/custom/on 三态，无 GKD 同款 follow-system。

**召回动作**：Gitee Release #1457547 删除（HTTP 204）+ tag v2.1.41 Gitee 端删除（GitHub 端发布从未成功无 tag）；三处清单回滚 v2.1.40（update/latest.json + dist/latest.json + README 版本三件/下载表/升级行）；dist/adshield-v2.1.41.apk 撤下；Gitee cdn 分支换 v2.1.40 APK；本档加盖召回印章。

**继承关系**：v2.1.41 其余修复（快照截图点选 SnapshotPickSupport 9/9 测试全绿 / 小程序提速批次 v9 / 支付宝补盲 #2823）引擎侧无恙——召回仅涉 UI 入口层，全部由 v2.1.42 全量继承。
