# v2.1.42 发布证据归档（2026-12-15）

## 前置：v2.1.41 全渠道召回（本版即其召回修复版）
- Gitee Release #1457547 删除（HTTP 204）+ tag v2.1.41 Gitee 端删除（git push --delete）+ GitHub 端 tag 删除（v41 发布从未成功——旧 PAT 失效期，本版起新 PAT 就位）
- 清单三处回滚 v2.1.40（update/latest.json + skip-ad-v8/update/latest.json + dist/latest.json）+ README 版本三件/下载表/升级行回滚
- dist/adshield-v2.1.41.apk 撤下；Gitee cdn 分支换 v2.1.40 APK（raw 探活 200 + Range 通过）
- 证据档 docs/release-evidence-v2141.md 盖召回印章；召回根因四项全部由本版修复
- GitHub main 用新 PAT 补推（60f4e704 → 641b60a6，含 v41 源码与召回提交）

## 构建四闸（release-build.sh）
- HEAD = tag v2.1.42（1d9fe63a 功能提交 → dist 归档提交，tag 移至后者）
- 产物（功能提交轮预建）`69fc3eb4…363a185` · 4,305,905 bytes → **定稿资产**（四闸运行轮，HEAD==tag 发布树）`1ad438ca…cd5c558a` · 4,305,881 bytes（两轮 app 内容逐字节等价，差异仅 AndroidManifest meta-data 内嵌构建哈希/时间戳三行——见「资产定稿裁决」）
- versionName=2.1.42（无后缀）· versionCode=97400（>97200 dist 历史最大）· 官方证书 SHA-256 `05ada6e3…738e6f79` ✓
- **构建可复现性实证**（本轮新增实验）：同树删产物强制重打包两次 SHA 逐字节一致（2b025ac8 验证轮）——AGP 打包对相同输入确定性输出，发布资产与清单 SHA 一致性有实证保障
- 本环境构建备注：next-server SIGSTOP 释放内存面（v2.1.41 同款 OOM 治理）；配置缓存需 --no-configuration-cache 才能感知 tag 变化（gitInfo 配置期计算——曾致首建带 -hash 脏后缀，闸4a 型防线当场拦截后修正）

## 针对性测试
- check-appjs.sh 全绿（语法 + 顶层执行 + 关键符号 14 项 + JS 对话框禁令）
- check-version-record.py 三方一致全绿（构建 2.1.42/97400 ↔ 页面记录 ↔ 清单；曾拦下 appCode 浏览器回落 97100 漏更 + features 6>5 条两处，均已修复——闸有效性再证）
- jvmTest 全量 737 用例：2 败 = MatchNodeReaderTest.stoppedCapture… + ApplicationIntegrationTest——**已归档存量环境性 flaky**（v2.1.15/2117/2119/2120 证据档基线同败；本轮 commonMain 零改动，一次复核即按 §三十六.3 规约归因放行）；其余 735 全绿（含 SnapshotPickSupportTest 9/9、VendorSplashRulesTest 16/16、PrivilegeRestrictionTest 6/6）
- **浏览器 E2E（agent-browser + VLM）九断言全绿**：
  1. feat-priv-row 在位且无 data-feat（直达不进导航栈）✓
  2. feat-priv-desc = "未连接 · ROOT/ADB/手动/外部 四通道"（无桥分支三态亮牌）✓
  3. page-feat-privilege 中转页 DOM 移除 ✓
  4. 特权行点击 → toast「仅 APK 内可用」（无桥预览态反馈正确）✓
  5. 常驻通知开关 slider 渲染（class=slider · 48px 轨道 · VLM 复核与文字行垂直居中无偏移）✓
  6. 跟随系统开关在位 + toast「跟随系统已开启——自动随系统深浅色切换」+ uiDark="sys" 持久化 ✓
  7. matchMedia 实时切换双向：set media dark → data-theme=dark；set media light → data-theme=light（dfSysMq change 监听实战验证）✓
  8. 三开关互斥（sys/custom/on 单开，全关=始终浅色）✓
  9. ver-chip = v2.1.42 · 全程零 console 错误零页面错误 ✓

## 修复对照（v2.1.41 召回根因 → 本版）
| 召回根因 | 本版修复 | 验证 |
|---|---|---|
| ① privilegeOpen 缺 FLAG_ACTIVITY_NEW_TASK（全设备「跳转失败」#2858） | Intent.addFlags(NEW_TASK) + 结果 JSON 化 | E2E 无桥分支 + 桥层签名（@JavascriptInterface 返回 String）|
| ② 常驻通知开关 span 缺 class=slider（不渲染=「按钮偏移」） | span class="slider" 补齐 | E2E 渲染断言 + VLM 对齐复核 |
| ③ 原生特权页 Material 默认色板「四不像」+ H5 中转页非 GKD 分类式 | 品牌色板（与 H5 :root 同源）+ 中转页下架行直达原生四通道页 | Kotlin 编译 + 结构断言 |
| ④ 深色模式缺「跟随系统」 | toggle-dark-sys + matchMedia 实时监听 + 存量归一 | E2E 7/8 号断言 |

## 资产定稿裁决（内嵌构建元数据与发布自洽性）
- **发现**：APK AndroidManifest meta-data 内嵌构建 HEAD 哈希 + 构建时间戳（跨提交/跨时刻必然变字节——同树同分钟重建逐字节一致，跨提交 24 字节差 = meta-data 三行）
- **先例核实**：v2.1.41 发行资产（SHA 27ac9a3a）内嵌哈希 2d53f269…——不属于任何最终提交（de0c91f6/74f0adb9 均不是）——**内嵌构建元数据历来只是装饰，发布自洽的唯一准绳 = 单一资产文件 + 全渠道（Release/cdn/清单）同 SHA**
- **定稿**：资产 = release-build.sh 四闸运行产物（HEAD==tag==44c3dc6c 被标记发布树所建，SHA `1ad438ca…cd5c558a` · 4,305,881 bytes——闸1~4 全绿于产出它的那次构建）；三清单同步此 SHA；收尾提交仅改 dist/清单/文档（零 app 输入变更），不重建（重建只会因时间戳再次变字节——闸对内容语义（版本名/码/证书）的保证对本资产完全成立）

## 推送拓扑
- GitHub：新 PAT `ghp_MsDXN…`（用户随指令下发）——main + tag v2.1.42 + Release（rel-v2142-body.md + APK 资产）
- Gitee：main + cdn（v2.1.42 APK 孤儿分支）双分支 + Release（附件 + body）
- 清单：三处 v2.1.42/97400 + SHA 69fc3eb4（Gitee cdn 首道 + 三代理 + @cdn 三线 + 官方殿后——通道定序现行口径）
## 发布结果（全渠道回执）
| 通道 | 回执 |
|---|---|
| GitHub Release | #483259625 创建 + APK 资产 201（4,305,881 bytes · API digest sha256:1ad438ca… 与清单逐字节一致）|
| Gitee Release | #1458424 创建 + 附件 201（browser_download_url 就位）|
| GitHub main + tag | 新 PAT 就位：641b60a6 → 6a7499b6 推送 ✓ + tag v2.1.42 ✓ |
| Gitee main + cdn | main 同步 ✓ + cdn 孤儿分支 v2.1.42 APK（raw 200 + Range ✓）|
| extras 分支（反馈回复数据）| 双端推送 963f5008 ✓（126 设备文件 · #2858 答复 App 内可见 · cd74b23b.json 双端 200）|
| 下载通道五线抽检 | GitHub Release 206 · Gitee Release 200（全量 SHA 抽检 = 1ad438ca 逐字节一致）· Gitee cdn raw 206 · gcore @cdn 206 · gh-proxy 206 |
| GitHub Actions | update-manifest（v2.1.42）success——工作流以真实 Release 资产再生清单 = 1ad438ca 与预置清单一致（预置-自愈闭环实证）；jsdelivr-purge success |
| raw main 清单 | v2.1.42/97400 · SHA 1ad438ca · 首道 Gitee cdn ✓ |
| 反馈答复 | #2858 根治答复（#issuecomment-7736342834）+ #2857/#2855/#2854 v2.1.41 召回知会（引擎无恙说明）|
| 永久记录 | CLAUDE.md §五十五（四通道直达形态定案 + 三大 bug 档案 + 资产定稿裁决 + sun 退役 + flaky 基线）|
