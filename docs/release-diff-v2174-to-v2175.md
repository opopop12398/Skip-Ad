# 版本变更记录：v2.1.74（正式版）→ v2.1.75（正式版）

> 对比基线：`origin/main` = `32f528b9`（v2.1.74 正式版发布后的证据档提交；v2.1.74 发布 tag = `f1d48ceb`）
> 对比目标：v2.1.75 正式版（versionName 2.1.75 · versionCode 100700）
> 迭代提交范围：`32f528b9..8535266a`，共 **6 个提交**、**22 个文件**（+2350 / -130）；正式发布在其上追加发布提交（版本三件套 / 发布说明 / 差异档 / CHANGELOG）与 dist 提交（正式 APK / 双清单 / README）
> 合并关系：merge-base = `32f528b9`，`test/v2.1.75-iteration` 对 `main` 为干净快进（fast-forward）

---

## 一、版本线概览

| 项目 | v2.1.74（基线） | v2.1.75（本次发布） |
| --- | --- | --- |
| versionName | 2.1.74 | **2.1.75** |
| versionCode | 100600 | **100700** |
| 包名 | com.zai.adshield | com.zai.adshield（不变） |
| 签名证书 SHA-256 | `05ada6e3…8e6f79` | `05ada6e3…8e6f79`（不变） |
| 内核 | GKD 1.13.2 + 卫士产品层 | GKD 1.13.2 + 卫士产品层（引擎语义未改动） |
| 发布性质 | 正式版（2026-12-24） | 正式版（2026-12-25，v2.1.74 反馈整改版） |
| RULES_VERSION | 13 | **14**（六档/八档模板 anyMatches 存量迁移） |

---

## 二、逐提交变更记录（迭代 6 个，按时间升序）

| # | 提交 | 日期 | 类型 | 变更摘要 |
| --- | --- | --- | --- | --- |
| 1 | `20c8ec6a` | 2026-12-25 | 修复/功能 | 按 v2.1.74 反馈/日志整改：手动创建规则+强制坐标 / 朋友圈 v14 精准组 / 小程序多订阅重复组治理 / 反馈 60s 去重 |
| 2 | `6ac23d24` | 2026-12-25 | 版本/配置 | release(v2.1.75)：版本 2.1.75 / 100700 + 更新日志（当时为测试构建） |
| 3 | `76b3c117` | 2026-12-25 | 构建归档 | dist: v2.1.75 测试构建归档（versionCode 100700 · 5,399,316 B · SHA-256 c75be5be） |
| 4 | `ec2a4052` | 2026-12-25 | 修复 | 朋友圈「广告⌄」真机闭环 v15：弹窗规则不限 Activity（PopupWindow）+ 广告标记短文案/尺寸兜底 + v6 手动开启存量可升级 |
| 5 | `32ddb2e1` | 2026-12-25 | 构建归档 | dist: v2.1.75 v15 修复重建归档（5,399,800 B · SHA-256 915dc57d） |
| 6 | `8535266a` | 2026-12-25 | 修复/规则 | 微信小程序 v10（跳过/关闭档 anyMatches + 变体 + 治理保留 777）；六档/八档模板 anyMatches 存量迁移（RULES_VERSION 14，10 款旧原文基线） |

> 正式发布追加：发布提交（app.js CURRENT_RELEASE 正式化 / docs/release-notes-v2.1.75.md / 本差异档 / CHANGELOG 正式条目）→ dist 提交（官方签名四闸 APK 归档 / 双清单 update/latest.json / README）→ 发布证据档。

---

## 三、反馈问题闭环（v2.1.74 全部 5 条意见反馈）

| Issue | 用户问题 | v2.1.75 修复 | 验证 |
| --- | --- | --- | --- |
| #3631 | 快照提示页面不能采集 / 无法确认归属，能否加强制坐标 | 新增原生「手动创建规则」页：GKD 选择器 / 文案 / 控件 ID + 屏幕百分比强制坐标（0-100%） | `ManualRuleTest` 通过；代码见 `ManualRulePage.kt` |
| #3633 | 不要完全关掉自定义规则，简单的想自己写，现在快照不行 | 保留自定义规则入口，新增手动创建规则页作为快照失败备用路径，保存即生效 | `ManualRuleTest` / `CustomRulesTest` 通过 |
| #3636 / #3637 | 微信小程序开屏广告没跳过（重复提交两条） | 本地小程序 v10：跳过/关闭广告 `matches`(AND) 误用改 `anyMatches`(OR) 并补 desc/vid 变体；治理仅停用 667 系同名组、保留 777 兜底；重复反馈 60s 去重 | `VendorSplashRulesWechatMiniProgramMatchTest` 3/3、`VendorSplashRulesV14Test` 6/6 |
| #3644 | 微信 8.0.81 朋友圈广告无法关闭 | 朋友圈 v15：PopupWindow 弹窗不再限定 Activity，「广告 ⌄」入口三页限定 + 短文案/尺寸兜底；兼容 v6/v13/v14 存量 | 合成节点契约/升级测试通过；小米 Android 16 + 微信 8.0.81 真机确认三层路径 |

---

## 四、文件变更统计（22 个文件，+2350 / -130）

### 功能与规则源码
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ManualRulePage.kt`（新增）：手动创建规则 + 强制坐标页面
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/App.kt`：启动迁移编排（朋友圈 v15、小程序 v10、小程序治理、六档模板 anyMatches 迁移）
- `skip-ad-v8/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/VendorSplashRules.kt`：朋友圈 v14/v15、小程序 v7/v9/v10、六档/八档旧基线冻结与 anyMatches 迁移、重复组治理收窄
- `skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/learning/LearningRuleStore.kt`、`LearningSession.kt`、`GkdRuleDocument.kt`、`SnapshotLearning.kt`、`ui/module/AppsActivity.kt`、`LearningPages.kt`、`LearningRuleForm.kt`、`RulesActivity.kt`、`WebUiBridge.kt`：快照不能确认归属时的手动规则入口与规则桥接
- `skip-ad-v8/gkd-android/src/main/assets/www/app.js`：版本记录 CURRENT_RELEASE 正式化为 2.1.75 / 100700
- `skip-ad-v8/build.gradle.kts`：gkdVersionName 2.1.75 / gkdVersionCode 100700

### 测试
- 新增 `ManualRuleTest.kt`（手动规则 + 强制坐标）
- 新增 `VendorSplashRulesWechatMiniProgramMatchTest.kt`（小程序合成节点 anyMatches 匹配）
- 新增 `VendorSplashRulesLegacyAnyMatchesTest.kt`（10 款旧基线迁移 / 用户改动与删除尊重 / 合成节点匹配）
- 更新 `VendorSplashRulesV14Test.kt`（朋友圈 v15 / 小程序 v10 / 治理收窄 / v10 升级）
- 更新 `VendorSplashRulesTest.kt`、`VendorSplashRulesDoubanMatchTest.kt`（契约与豆瓣安全面迁 anyMatches）
- 全量 JVM 测试与 Android release 编译结果见发布证据档

### 发布文档
- `docs/CHANGELOG.md`、`docs/release-notes-v2.1.75.md`、本文件、`docs/release-evidence-v2175.md`
- `dist/adshield-v2.1.75.apk`、`update/latest.json`、`skip-ad-v8/update/latest.json`、`README.md`（dist 提交）
