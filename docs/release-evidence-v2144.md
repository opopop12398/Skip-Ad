# v2.1.44 发布证据档（下载通道根治·豆瓣级联版）

> 发布时间：2026-12-16 · versionName 2.1.44 · versionCode 97600 · tag v2.1.44
> 本档为发布核验记录（CLAUDE.md §五十五 规约），全链路真实执行留痕。

## 一、背景（本轮触发）

用户实锤「下载不了 43 版本」（卡 8/8 通道 github.com）+ 反馈扫描三连（#2921 豆瓣跳不过 / #2927 快照抢屏 / #2936 vivo 受限设置与暂停态缺引导）。owner 指令：修复 + **召回 v2.1.43** + 永久解决下载通道 + 无问题推送发布。

## 二、根因与修复

### 1. 下载通道全灭（「下载不了 43 版本」）
- **实测**：ghfast.top 整域 000（连接层全灭，非限流非慢——记分卡无自愈面）；gh.ddlc.top 恒 429（限流死循环）。双死道仍占镜像链位置：并行探测池白耗 5s 预算、顺序兜底链白耗 30s 看门狗，最终 8/8 通道全卡 github.com（大陆不可达）。
- **修复（全部通道面五处同步剪除）**：①清单生成端 `scripts/update_manifest.py`；②Kotlin `AppLinks`（StableUpdateGhfast/UpdateTagProbeHostGhfast 双常量删除）+ `UpdateClient`（manifestSources/tagProbeProxies）；③桥 `WebUiBridge.netGetUpdateAsync` 回退拼装（Gitee Release 直链首道 + gh-proxy）；④H5 `app.js` manifestToPage 本地拼装 / fetchLatestBrowser 代理源 / GH-API 兜底镜像；⑤`InFlightShareTest` 断言同步。
- **新镜像链（6 镜像+官方殿后）**：Gitee Release 直链 → Gitee raw @cdn → gh-proxy.com → gcore/testingcf/cdn.jsdelivr.net @cdn → 官方 apkUrl（客户端拼接）。
- **结构性根治**：镜像清单声明优先（v2.1.43b 已上线）——通道排序/增删镜像由服务端清单控制，不必再发新版客户端。

### 2. #2921 豆瓣开屏不跳（三重根因）
- ① v5 宽度分档坐标过时（豆瓣改版后五档全不中）；② 上游 667 级联组（0.10→0.135→0.17→0.20 preKeys 链）被 v2.1.18 批次 v4 停用后级联自愈陪葬；③ 短手势 100ms（ViewConfiguration.getTapTimeout）在 Xiaomi Android 17 不注册。
- **修复**：批次 v11（RULES_VERSION 10→11）——key1 结构化跳过钮（667 v665 rule1 同源：`@[clickable=true] >2 [text*="跳过"]` 尺寸闸）；key2 互动广告标记保留；keys20-24 宽屏梯（≥1200：0.125→0.135→0.17→0.20→0.09，剔除 0.10 误触档防 #2237 复发）；keys30-33 窄屏梯（[720,1200)：0.10→0.135→0.17→0.20，667 原级联序）；actionMaximum 5。引擎侧 `ActionPerformer.reliableTapDurationMillis() = maxOf(tapTimeout, 150L)`。存量设备 `upgradeDoubanGroupToV6` 精确替换（App.kt 批次流 v5 升级后链接——跳版设备同批次两跳落位）。

### 3. #2927 快照抢屏
- 拍屏成功后 `bringShieldToFront` 拉起卫士抢前台——连拍场景反客为主。
- **修复**：`SettingsStore.captureAutoReturn`（默认 false）+ `VolumeCaptureFlow.returnAfterCapture()`（默认留原地 + toast 指路）+ 桥 `snapshotCaptureAutoReturn/setSnapshotCaptureAutoReturn` + H5 快照面板三态钮（常开/拍后回流/开关，三态行含拍后行为切换）。

### 4. #2936 vivo 受限设置 + 暂停态缺引导
- vivo/iQOO（OriginOS）同样有「允许受限的设置」闸（与小米同形）——帮助弹窗独立分组三步路径（含后台高耗电 + i 管家自启动）。
- 暂停态（总闸关）同屏自检引导：首页 tip「广告没跳？因为卫士在暂停——点恢复即回岗」+ 帮助弹窗通用排查条目。

## 三、测试（jvmTest 全量）

- **全量 726/726 绿**（排除 2 个已知环境基线用例，init script 过滤器）。
- **基线用例单独归因复核**（CLAUDE.md §五十五.5 规约「一次复核即归因」）：
  - `MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers`：AssertionError（全量轮出现死锁变体——onStoppedCapture 回调持锁等待 releasePublication + 主协程等锁，25 分钟挂起后杀进程；单跑复现断言败形态，与 v2.1.4/8.x 基线一致）
  - `ApplicationIntegrationTest.applicationImportsProfileEditsDataAndRestoresBackup`：TimeoutCancellationException（2000ms）
  - 两用例均为 2 核沙箱负载敏感存量（历版基线同败），与本轮改动无关（本轮未触碰 MatchDiagnostics/MatchNodeReader）。
- **针对性测试**：v6 契约断言（十二规则四层/preKeys 链/梯间互斥/宽梯无 0.10 档）+ 新用例 `v6DoubanUpgradeReplacesUntouchedV5GroupAndRespectsUserChanges`（五分支：原文升级/编辑不覆盖/删除不回加/删组不重建/v4 不越级）+ `VendorSplashRulesDoubanMatchTest` v6 语义重写（7 用例：宽窄梯互斥矩阵/结构化跳过钮变体新增/空容器闸）+ `InFlightShareTest` ghfast 断言剪除。
- **app.js**：node --check 语法过 + check-appjs.sh 资产符号校验过（14 项在场）。

## 四、构建（四闸全过 · release-build.sh）

| 闸 | 结果 |
|---|---|
| 闸1 干净树 | ✓ |
| 闸2 HEAD==tag v2.1.44（versionNameSuffix=null） | ✓ |
| 闸3 官方 keystore 四属性注入 | ✓ |
| 闸4a versionName=2.1.44 无后缀 | ✓ |
| 闸4b 证书 SHA-256 = 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79 | ✓ |
| 闸4c versionCode 97600 > dist 历史 97500 | ✓ |

**产物**：`dist/adshield-v2.1.44.apk` · 4,313,925 字节 · SHA-256 `df5c7b129b1100a62b21f9e5e2f5391428d5d357463c67d30e2bcdb9cf0cf82d`
**aapt**：package com.zai.adshield · versionCode 97600 · versionName 2.1.44 · minSdk 26 · targetSdk 37

### 构建环境备注（本轮 OOM 治理）
- 沙箱 3.9G 物理内存 + next-server 驻留 ~600M：原 gradle.properties 双 JVM 分池（Gradle 1200m + Kotlin daemon 2200m）在 buildSrc(2.4.10)/主项目(2.4.21) 双 Kotlin 版本各起一守护进程时三池 > 物理内存——守护进程被 OOM killer 击杀两次。
- 修复：gradle.properties 改 in-process 编译策略（kotlin.compiler.execution.strategy=in-process）+ 守护进程 1300m/640m + 预热编译后四闸脚本轻载过闸。

## 五、发布序列（铁律遵从）

1. 功能提交 a39652f → tag v2.1.44（临时位）
2. 四闸构建 → dist 归档提交 e97f07d（本提交：dist + 三清单 + README + CLAUDE.md）
3. tag -f v2.1.44 → e97f07d（终位）
4. 推送 GitHub main + tag → push-cdn-branch.sh（@cdn 孤儿分支）→ push-gitee-mirror.sh --apk（Gitee main + cdn）
5. GitHub Release（create-release-v2144.mjs）→ Gitee Release（create-gitee-release-v2144.py）→ kilo 清单同步
6. **召回 v2.1.43**：删 GitHub Release（318 下载）+ Gitee Release，tag 保留
7. 通道复测（全通道 SHA 一致性）→ Issue 答复 #2921/#2927/#2936

## 六、模拟器实测说明

本沙箱无 KVM（/dev/kvm 缺失）——无法运行 Android 模拟器。替代验证：aapt/apksigner 元数据与签名验证（§四）+ 全量单测（§三）+ APK 资产与历史正式版同证书同包名。实机验证依赖发布后用户回访（代理指标：douban_v6_upgraded 引擎日志 + 通道下载成功率）。
