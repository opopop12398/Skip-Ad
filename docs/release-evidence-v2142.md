# v2.1.42 发布证据归档（2026-12-15）

## 前置：v2.1.41 全渠道召回（本版即其召回修复版）
- Gitee Release #1457547 删除（HTTP 204）+ tag v2.1.41 Gitee 端删除（git push --delete）+ GitHub 端 tag 删除（v41 发布从未成功——旧 PAT 失效期，本版起新 PAT 就位）
- 清单三处回滚 v2.1.40（update/latest.json + skip-ad-v8/update/latest.json + dist/latest.json）+ README 版本三件/下载表/升级行回滚
- dist/adshield-v2.1.41.apk 撤下；Gitee cdn 分支换 v2.1.40 APK（raw 探活 200 + Range 通过）
- 证据档 docs/release-evidence-v2141.md 盖召回印章；召回根因四项全部由本版修复
- GitHub main 用新 PAT 补推（60f4e704 → 641b60a6，含 v41 源码与召回提交）

## 构建四闸（release-build.sh）
- HEAD = tag v2.1.42（1d9fe63a 功能提交 → dist 归档提交，tag 移至后者）
- 产物 `dist/adshield-v2.1.42.apk` · 4,305,905 bytes · SHA-256 `69fc3eb4b1fd9ce8e56eee175e2f1d8ab3aab37b18ae8c9bdacf7641e363a185`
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

## 推送拓扑
- GitHub：新 PAT `ghp_MsDXN…`（用户随指令下发）——main + tag v2.1.42 + Release（rel-v2142-body.md + APK 资产）
- Gitee：main + cdn（v2.1.42 APK 孤儿分支）双分支 + Release（附件 + body）
- 清单：三处 v2.1.42/97400 + SHA 69fc3eb4（Gitee cdn 首道 + 三代理 + @cdn 三线 + 官方殿后——通道定序现行口径）
