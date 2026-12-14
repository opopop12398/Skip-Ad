# 发布证据档案 · v2.1.39「微信小程序广告关闭版」

> 本档案为 v2.1.39 发布过程的永久证据记录。前序档案：`release-evidence-v2138.md`。
> 驱动指令（IM 2026-12-14）：「新增一个任务，用户打开微信小程序有广告不能去掉」。

## 一、根因定案

**规则缺失（结构性）**——引擎侧零改动需求：

| 检查面 | 结论 | 证据 |
|---|---|---|
| 引擎窗口归属 | AppBrandUI（含 00/01 序号窗）正确归属 com.tencent.mm + activityId 前缀匹配正常 | 全仓 appbrand/miniapp 引擎代码 0 命中排除逻辑；AppRule.matchActivity startsWith 前缀 |
| 667 订阅微信 46 组 | 仅组10「开屏广告-微信小程序」（跳过文案，默认开）与组37「全屏广告-小程序弹窗广告」（GDT X 钮——挂 enable:false 全屏广告分类默认不生效）触及小程序 | 667.json5 组10/37 原文提取 |
| 激励视频 / Banner | 全订阅 0 条规则 | 4478 选择器全文扫描 |
| AIsouler 社区订阅 | 微信段仅朋友圈组（2348 字节段 4 组名） | dist/AIsouler_gkd.json5 提取（2026-12-14） |

用户主诉「打开小程序有广告不能去掉」= 插屏广告（X 钮结构变体——组37 默认关故不生效）+ 激励视频（零规则）。

## 二、修复面（VendorSplashRules 批次 v7）

- `RULES_VERSION` 6→7（App.kt `merged_v7` 守卫自动合入存量设备）；
- **微信拆双条目**（mergeApp 组名重复即整应用拒绝——单条目混合新旧组 = 升级设备永不合入）：
  - v6 朋友圈条目（原样保留——新设备合入；老设备同名拒绝按设计跳过）；
  - v7 小程序条目（新增两组）：
    - 「全屏广告-小程序插屏广告」（默认开）：matchTime 30s + forcedTime 30s + actionMaximum 2；三规则 = 跳过文案（长度闸 <10）/ 关闭广告·关闭此广告·跳过广告文案 / GDT 容器 X 钮（与 667 组37 逐字节同源 + 保留跳过文案豁免 excludeMatches）；
    - 「全屏广告-小程序激励视频」（默认开）：matchTime 60s + actionMaximum 1；关闭广告/跳过广告文案 + GDT 结构（倒计时中无钮可点不会误触）；
    - activityIds 三类 AppBrand 容器（AppBrandUI/AppBrandLaunchProxyUI/AppBrandPluginUI——前缀匹配覆盖序号窗）；
- **resetMatch 默认 activity**（AppBrandUI 窗口进入即重新武装——微信常驻前台时 'app' 锚早已超时）；
- **胶囊误触红线**：绝不裸匹配「关闭」文本/描述（胶囊钮 desc="关闭" 点击 = 退出小程序）；静态断言固化于 VendorSplashRulesTest（含「关闭」的选择器必须广告上下文锚定）。

## 三、测试面

| 项 | 结果 |
|---|---|
| VendorSplashRulesTest.everyAppJson5Parses…（11 条目标准校验链 + 微信双条目计数） | ✓ |
| VendorSplashRulesTest.v7BatchWechatMiniProgramAdsContract（组参数 / GDT 选择器逐字节 / 胶囊红线静态断言） | ✓ |
| VendorSplashRulesTest.v7DualEntryMergePathsBothSucceed（老设备拒绝+追加 / 新设备全量 / 组键归一化） | ✓ |
| VendorSplashRulesTest 既有批次回归（v1-v6 断言翻新适配双条目） | ✓ |
| VendorSplashRulesWechatMomentsMatchTest（条目定位修正后 6 用例） | ✓ |
| 订阅包全量（li.gkd.app.subscription.*） | ✓ 全绿 |
| jvmTest 结果目录 21 文件 | ✓ 零失败 |
| check-version-record --expect-version 2.1.39 | ✓ |
| check-appjs 语义闸 | ✓ |
| secret-scan | ✓ |
| release-build.sh 四闸（干净树/精确tag/官方签名注入/产物三验证） | ✓ versionName=2.1.39 无后缀 · 97100>97000 · 官方证书 |

## 四、产物

| 项 | 值 |
|---|---|
| APK | dist/adshield-v2.1.39.apk · 3,856,800 字节 |
| SHA-256 | `def8885b0ee89df990ce980370416da2fbe01a197d57f98dc3ffd40c408c8d34` |
| 签名证书 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（官方基线） |
| 清单三处 | update/ · dist/ · skip-ad-v8/update/ 同步 2.1.39 / 97100 / def8885b… |

## 五、通道抽检记录（发布后实测 · 2026-12-14 05:45 UTC）

| 通道 | 结果 |
|---|---|
| GitHub Release 资产 | ✓ 3856800 B · digest `sha256:def8885b…` 与实算一致（Release ID 481146231） |
| Gitee raw cdn APK | ✓ 200 · 3856800 B · SHA-256 `def8885b…` 逐字节一致 |
| jsDelivr @cdn gcore | ✓ 200 |
| jsDelivr @cdn testingcf | ✓ 200 |
| gh-proxy.com Release 资产代理 | ✓ 200 |
| ghfast.top Release 资产代理 | ✓ 200 |
| 清单（Gitee raw） | ✓ 2.1.39 / 97100 / tag v2.1.39 |
| 清单（ghfast 代理 GitHub raw） | ✓ 2.1.39 / 97100 |
| Gitee main / tag / cdn | ✓ 59d1b36..d4d2508 main + tag v2.1.39 + cdn 78aa33c |

## 六、答复反馈

本轮驱动为 IM 用户新增任务（非 GitHub Issue 反馈驱动）——无对应 Issue 需答复；
微信小程序规则如遇点不到的关闭钮，组 desc 已内置「音量下键拍快照反馈」引导，后续按快照迭代（CLAUDE.md §五十二.6 规约）。
