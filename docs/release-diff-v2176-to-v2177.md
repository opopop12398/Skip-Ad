# 版本变更记录：v2.1.76（正式版）→ v2.1.77（正式版）

> 对比基线：`main` = `1c9d1fee`（v2.1.76 正式版发布后的证据档补记提交；v2.1.76 发布 tag = `cbd1c87c`）
> 对比目标：v2.1.77 正式版（versionName 2.1.77 · versionCode 100900）
> 迭代提交范围：`1c9d1fee..be9dbdeb`，共 **2 个提交**、**11 个文件**（+1150 / -21）；正式发布在其上追加 release 提交（版本三件套 / 发布说明 / 本差异档 / CHANGELOG）与 dist 提交（正式 APK / 双清单 / README / 发布说明哈希回填）
> 合并关系：基线 `1c9d1fee` 是 `test/v2.1.77-iteration` 的直接祖先，对 `main` 为干净快进（fast-forward）

---

## 一、版本线概览

| 项目 | v2.1.76（基线） | v2.1.77（本次发布） |
| --- | --- | --- |
| versionName | 2.1.76 | **2.1.77** |
| versionCode | 100800 | **100900** |
| 包名 | com.zai.adshield | com.zai.adshield（不变） |
| 签名证书 SHA-256 | `05ada6e3…8e6f79` | `05ada6e3…8e6f79`（不变） |
| 内核 | GKD 1.13.2 + 卫士产品层 | GKD 1.13.2 + 卫士产品层（匹配引擎语义未改动） |
| 发布性质 | 正式版（2026-12-25） | 正式版（2026-12-26，无障碍开启/重绑修复版） |
| 规则数据 | RULES_VERSION 14 | 不变（本版未改规则内容） |

---

## 二、逐提交变更记录（迭代 2 个，按时间升序）

| # | 提交 | 日期 | 类型 | 变更摘要 |
| --- | --- | --- | --- | --- |
| 1 | `eada6c9c` | 2026-12-26 | 修复 | 无障碍开启/重绑竞态修复 + 覆盖安装自愈 + 隐藏内部组件（`A11yEnablePolicy` / `A11yRecovery` 新增；`A11yService` / `AutomatorServiceSwitching` / `CompanionServiceController` / `BootReceiver` / `App` / Manifest / app.js 帮助 + 13 项模拟测试） |
| 2 | `be9dbdeb` | 2026-12-26 | 文档 | v2.1.77 无障碍开启问题排查与修复记录（参考实现/GKD/我方三方源码对照、线上日志证据、根因、模拟测试矩阵） |

> 正式发布追加：release 提交（版本三件套 2.1.77/100900 + 发布说明 + 本差异档 + CHANGELOG）→ dist 提交（官方签名四闸 APK 归档 / 双清单 / README / 发布说明哈希回填）→ 发布证据档 `docs/release-evidence-v2177.md`。

---

## 三、问题闭环（#3793 / #3801）

| Issue | 反馈现象 | 根因定位（对照参考实现与 GKD 上游） | 本版修复与验证 |
| --- | --- | --- | --- |
| #3801 | Xiaomi 23116PN5BC · Android 17 · v2.1.76：一直开不了，按教程也不行。日志：`无障碍服务已连接` → 约 1s 后 `无障碍服务已断开` → `设置归一 enableMatch := false`，反复 | ① 受控重启（移除→等 1 秒→补回）移除时触发的 `onDestroyed` 把总闸关成 false，延时后 `canContinueA11yRequest(automatic=true)` 误判中止，组件留在系统登记之外；② 系统回收（登记仍在）被当成用户关闭；③ 无覆盖安装恢复入口；④ 连上后 `enableMatch` 要靠 5 秒自愈才恢复 | 全程 `controlledRestart` 标志 + 续行只看模式/首选组件；系统回收 1200ms 复核 + 限频自动重绑；`MY_PACKAGE_REPLACED` 恢复；连上即总闸+匹配同开。`A11yEnableFlowSimulationTest` 复刻旧病灶并锁死修复后结局（13/13） |
| #3793 | Redmi M511CD · Android 17 · v2.1.76：无法开启；主服务从未连上、服务未运行 | 内部无障碍组件（触摸优化/伴生服务）全量暴露在系统列表；误开「伴生服务（请勿手动开启）」会立即 `disableSelf()`，体感「点不开/马上弹回」；另叠加与 #3801 相同的开启竞态与无恢复缺口 | 清单将触摸优化/伴生服务设为 `enabled=false` 默认隐藏，需要时动态启用并等系统注册；系统列表只留「开屏卫士」入口；H5 帮助补系统安装器覆盖安装引导 |

---

## 四、文件变更统计（迭代 11 个文件，+1150 / -21）

### 功能源码与测试
- `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/service/A11yEnablePolicy.kt`（新增）：断开关总闸判定 / 受控重启续行 / 自动重绑限频 / 系统事件恢复动作 / 连接后主状态 / 内部组件显隐 纯策略表
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yRecovery.kt`（新增）：用户意图台账（`last_known_on` / `explicit_off`）、`controlledRestart`、内部组件对账显隐与 `ensureComponentReady`
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt`：连接即恢复总闸+匹配并记用户开启；断开按受控重启/临时关闭/系统回收/用户关闭分路；系统回收延迟复核 + 限频自动重绑
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/AutomatorServiceSwitching.kt`：`enableA11yService` 已绑定直返、内部组件就绪检查、受控重启保护与 finally 复位、续行只看模式/首选组件；`switchAutomatorService` 关闭记显式关闭；新增 `recoverA11yAfterSystemEvent`
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/service/CompanionServiceController.kt`：写入伴生前确保组件已启用并注册；写入后同步内部组件显隐
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/App.kt`：启动对账内部组件显隐
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/receiver/BootReceiver.kt`：`BOOT_COMPLETED` + `MY_PACKAGE_REPLACED` 系统事件恢复（goAsync + 独立线程）
- `skip-ad-v8/gkd-android/src/main/AndroidManifest.xml`：`BootReceiver` 增 `MY_PACKAGE_REPLACED`；`SelectToSpeakServicePrivileged` / `SelectToSpeakServiceCompanion` 增 `android:enabled="false"`
- `skip-ad-v8/gkd-android/src/main/assets/www/app.js`：无障碍帮助补充系统安装器覆盖安装提示；版本三件套 2.1.77 / 100900 / `CURRENT_RELEASE`
- `skip-ad-v8/build.gradle.kts`：`gkdVersionName` 2.1.77 / `gkdVersionCode` 100900
- `skip-ad-v8/gkd-app/src/jvmTest/kotlin/li/gkd/app/service/A11yEnableFlowSimulationTest.kt`（新增）：13 项纯 JVM 状态机模拟测试

### 发布文档
- `docs/CHANGELOG.md`、`docs/release-notes-v2.1.77.md`、本文件、`docs/a11y-enable-investigation-v2177.md`、`docs/release-evidence-v2177.md`
- `dist/adshield-v2.1.77.apk`、`update/latest.json`、`skip-ad-v8/update/latest.json`、`README.md`（dist 提交）
