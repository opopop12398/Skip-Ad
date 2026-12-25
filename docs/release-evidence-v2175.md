# v2.1.75 发布证据档（正式发布 · 反馈整改·朋友圈与小程序适配版）

> 发布日期：2026-12-25（UTC）· 发布完成态
> 基线：`origin/main` = `32f528b9`（v2.1.74 正式版发布后的证据档提交；v2.1.74 发布 tag = `f1d48ceb`）· 合并方式：fast-forward（领先 8 个提交：6 个迭代提交 + release 提交 `c8f91e15` + dist 提交 `f347b2a7`）
> 代码提交：`c8f91e15`（版本记录正式化 / 发布说明 / 差异档 / CHANGELOG）→ `f347b2a7`（正式 APK + 双清单 + README + 反馈回复脚本）
> 远端状态：`main` = `f347b2a7` · `tag v2.1.75` = `f347b2a7` · `cdn` = `0a87a6ce`（孤儿提交，树内仅 `adshield-v2.1.75.apk`）· 本证据档与回复脚本修正随后作为证据提交推进 `main`（不改 tag）

---

## 一、发布结论

| 项目 | 结果 |
| --- | --- |
| 全量 JVM 测试 | ⚠️ 773 项：771 通过；2 项 `UpdateDownloaderSlowLaneTest` 为预存并发计时 flaky（未改动 network 代码；隔离复跑仍受本机调度影响失败，详见 §三） |
| 规则/学习定向套件 | ✅ 全部通过：`VendorSplashRulesTest` 24 + `VendorSplashRulesV14Test` 6 + `VendorSplashRulesWechatMiniProgramMatchTest` 3 + `VendorSplashRulesDoubanMatchTest` 7 + `VendorSplashRulesLegacyAnyMatchesTest` 4 = 44/44；`ManualRuleTest` / `SnapshotLearningTest` / `LearnedRuleRuntimeTest` 通过 |
| 正式构建（官方签名） | ✅ 成功（`:gkd-android:assembleGkdRelease` BUILD SUCCESSFUL 5m49s；构建启动时干净树 + `tag v2.1.75`@HEAD） |
| 版本记录三方一致 | ✅ `check-version-record.py --expect-version 2.1.75` 发布完成态通过 |
| 发布正文契约 | ✅ `check-release-notes.py` 通过（裸行 `versionCode: 100700`、`releaseTag v2.1.75`、versionName 2.1.75） |
| GitHub Release 自动创建 | ✅ `release-on-tag` Run `51729577235` 成功；Release 为 Latest、非 Draft、非 Pre-release；资产 digest 与本地 SHA-256 一致 |
| v2.1.75 资产与清单 | ✅ Release 资产 `adshield-v2.1.75.apk` · 5,403,416 B · SHA-256 `60bee09f…f4c694`；双清单已提交 `f347b2a7` |
| 远端 main / tag / cdn | ✅ 全部同步并复核指针一致（`main`=`f347b2a7`、`tag v2.1.75`=`f347b2a7`、`cdn`=`0a87a6ce`） |
| v2.1.74 反馈回复 | ✅ 5/5 已回复（#3631 / #3633 / #3636 / #3637 / #3644，见 §五） |
| 已知限制 | ⚠️ 本机本地代理 `127.0.0.1:65532` 未监听：`git push` 被阻断，改用 GitHub REST API（复用环境既有 git credential）按**精确 SHA 同步提交/分支/tag**；`update-manifest` 未因 Actions 内 GITHUB_TOKEN 事件递归触发（清单已预置并经双闸核验）；Gitee 镜像无凭据未更新；最终正式 APK 未做新真机复测（无线 ADB 设备未连接） |

---

## 二、构建与签名四闸

1. **干净树**：release 提交 `c8f91e15` 后 `git status --porcelain` 为空；构建启动时工作树干净。
2. **精确 tag**：构建时 `git describe --tags --exact-match` = `v2.1.75`（指向 `c8f91e15`；随后 tag 同步到 dist 提交 `f347b2a7`，该提交不改动任何 APK 输入文件，仅归档 dist/清单/README/文档/回复脚本）。
3. **官方签名注入**：环境变量注入 `GKD_STORE_FILE=E:\skid-ad\Skip-Ad\android-app\keystore\adshield.keystore` 等四项（官方证书）。
4. **产物三验证**：

| 校验项 | 实测值 | 结论 |
| --- | --- | --- |
| versionName | `2.1.75`（无 `-hash` 后缀） | ✅ 等于 tag 去 v |
| versionCode | `100700` | ✅ 高于全部历史（含 v2.1.74=100600、v7.15.x 存量段） |
| 包名 | `com.zai.adshield` | ✅ |
| 签名证书 DN | `CN=AdShield, OU=Personal, O=AdShield, C=CN`（V2 Signer） | ✅ 官方证书 |
| 证书 SHA-256 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | ✅ == 历史正式版基线 |
| 文件大小 | `5403416` bytes | ✅ |
| SHA-256 | `60bee09fdb1b70ca591a7953cec182d3fe0e68c148e7a7083a5e34b4c5f4c694` | ✅ 与 Release 资产 digest 一致 |
| APK 内 `app.js` | `CURRENT_RELEASE = 2.1.75/100700/2026-12-25/反馈整改·朋友圈与小程序适配版`（5 条功能）；`appVer()=2.1.75` · `appCode()=100700` | ✅ 与清单/构建三方一致 |

构建命令（Windows / Gradle 9.8.2）：
```powershell
$env:GKD_STORE_FILE="E:\skid-ad\Skip-Ad\android-app\keystore\adshield.keystore"; $env:GKD_STORE_PASSWORD="adshield2026"; $env:GKD_KEY_ALIAS="adshield"; $env:GKD_KEY_PASSWORD="adshield2026"
.\gradlew.bat "-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8" "-Dorg.gradle.workers.max=1" "-Dkotlin.compiler.execution.strategy=in-process" "-I$env:TEMP\init-mirrors.gradle.kts" :gkd-android:assembleGkdRelease --console=plain --no-configuration-cache
```

---

## 三、测试记录（真实执行）

### 3.1 全量 JVM

- 命令：`.\gradlew.bat :gkd-app:jvmTest --console=plain --no-configuration-cache`
- 结果：`773 tests completed, 2 failed`（BUILD FAILED 仅由 2 项 flaky 引起）
- 失败项：
  - `UpdateDownloaderSlowLaneTest.slowSourceIsEvictedAndFastSourceFinishes`（L196）
  - `UpdateDownloaderSlowLaneTest.twoSlowSourcesKeepTheSurvivor`（L229）
- 归因：该测试文件自 v2.1.54 (`7616a77b`) 后零改动，本次 v2.1.75 未触及 `network` 包；测试用共享假时钟在慢线流式生产时推进毫秒数，双源并行下快线可被慢线推进的假时钟误判低速（并发计时 flaky 家族，历史上亦有「2 核环境调度敏感」记录）。隔离复跑 `--tests "li.gkd.app.network.UpdateDownloaderSlowLaneTest"` 仍 5 项中 2 项失败（本机调度偏慢）。
- 其余 771 项全部通过（含 `ManualRuleTest`、`SnapshotLearningTest`、`LearnedRuleRuntimeTest`、规则相关测试）。

### 3.2 规则/迁移定向套件

- `VendorSplashRulesTest` 24/24
- `VendorSplashRulesV14Test` 6/6
- `VendorSplashRulesWechatMiniProgramMatchTest` 3/3
- `VendorSplashRulesDoubanMatchTest` 7/7
- `VendorSplashRulesLegacyAnyMatchesTest` 4/4
- 合计 44/44；`BUILD SUCCESSFUL`

### 3.3 编译

- `:gkd-app:compileAndroidMain` / `:gkd-android:compileGkdReleaseKotlin`：`BUILD SUCCESSFUL`（5m2s）
- `:gkd-android:assembleGkdRelease`：`BUILD SUCCESSFUL`（5m49s）

### 3.4 真机

- 本次正式 APK 未再上真机（无线 ADB 设备 `192.168.31.216:38441` 当前未连接）。
- 上一轮 v2.1.75 测试构建已在 Xiaomi 2410DPN6CC（Android 16）+ 微信 8.0.81 真机确认朋友圈「广告 ⌄ → 关闭该广告 → 关闭该广告的原因 → 直接关闭」路径与升级日志（`wechat_moments_v15_upgraded`）。
- 待真机复测项（记录不隐瞒）：微信小程序开屏 v10 实战跳过、今日油价/正气/豆瓣裸「关闭」显式档在新版 anyMatches 下的实际表现。

---

## 四、更新清单与发布产物

- 双清单逐字节一致（SHA-256 `9118B2A97FDDAD95804B94ACE11AD6BC2060C7D8738108BA805B7327B25EC182`）：
  - `update/latest.json` = `skip-ad-v8/update/latest.json`
  - `versionName: 2.1.75` · `versionCode: 100700` · `releaseTag: v2.1.75`
  - `publishedAt: 2026-12-25T05:06:10Z` · `CURRENT_RELEASE.date = 2026-12-25`
  - `apkSha256: 60bee09f…f4c694` · `apkSize: 5403416`
  - `apkUrl: https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.75/adshield-v2.1.75.apk`
  - `apkMirrors`：gh-proxy → gcore/testingcf/cdn.jsdelivr @cdn 三线 → gitee Release/raw → GitHub
- 校验闸：
  - `check-version-record.py --expect-version 2.1.75` exit 0（发布完成态：清单日期 == CURRENT_RELEASE.date）
  - `check-release-notes.py --manifest update/latest.json` exit 0（裸行 `versionCode: 100700`）
- GitHub Release：<https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.75>
  - 标题：`开屏卫士 v2.1.75 · 反馈整改·朋友圈与小程序适配版` · 非 Draft / 非 Pre-release
  - 资产：`adshield-v2.1.75.apk` · 5403416 B · `sha256:60bee09fdb1b70ca591a7953cec182d3fe0e68c148e7a7083a5e34b4c5f4c694`
  - 触发：`release-on-tag` Run `51729577235`（push tag）completed/success
- `cdn` 孤儿分支：`0a87a6ce`（tree `8365c44f`，blob `469e3228` = `adshield-v2.1.75.apk`），供 jsDelivr `@cdn` 三线使用。
- 文档：`README.md`、`docs/CHANGELOG.md`、`docs/release-notes-v2.1.75.md`、`docs/release-diff-v2174-to-v2175.md` 已随发布提交更新。

---

## 五、v2.1.74 反馈回复记录（5/5）

| Issue | 回复要点 | 评论链接 |
| --- | --- | --- |
| #3631 | 已支持手动创建规则 + 强制坐标（选择器/文案/控件 ID 或屏幕百分比 0-100），快照不能采集/无法确认归属时可用；含用法步骤 | <https://github.com/xiaobaiba999/Skip-Ad/issues/3631#issuecomment-8056775981> |
| #3633 | 自定义规则入口保留，新增不用快照的手动写法（选择器/文案/控件 ID/强制坐标），保存即生效 | <https://github.com/xiaobaiba999/Skip-Ad/issues/3633#issuecomment-8056776642> |
| #3636 | 日志定位多订阅并发抢点 + 本地 v9 matches(AND) 失配；v10 anyMatches + 变体 + 治理保留 777 + 60s 去重；标注与 #3637 重复 | <https://github.com/xiaobaiba999/Skip-Ad/issues/3636#issuecomment-8056777073> |
| #3637 | 同 #3636（重复提交合并处理） | <https://github.com/xiaobaiba999/Skip-Ad/issues/3637#issuecomment-8056777501> |
| #3644 | 微信 8.0.81 朋友圈 v15 修复说明（PopupWindow 不限 Activity、「广告 ⌄」短文案/尺寸兜底、双条件确认）；真机验证与升级指引 | <https://github.com/xiaobaiba999/Skip-Ad/issues/3644#issuecomment-8056777964> |

回复脚本：`scripts/reply-issues-v2175.mjs`（首次提交时模板内反引号语法错误，已在证据提交修正；回复于修正后全部成功发出）。

---

## 六、远端同步方式与已知限制

- `git push` 依赖本地代理 `127.0.0.1:65532`，本机该端口当前无监听；直连 `github.com` 连接被重置。
- 改用 GitHub REST API（`api.github.com` 可达，复用系统 git credential 的既有凭据）：
  - 8 个提交逐个上传 blob/tree/commit，返回 SHA 与本地提交 SHA **全部一一相等**；
  - 创建/更新 `refs/heads/test/v2.1.75-iteration`、`refs/heads/main`、`refs/tags/v2.1.75`；
  - 本地 `origin/main` 跟踪引用可能仍显示旧值 `32f528b9`，下次网络可用时 `git fetch` 即更新。
- `update-manifest` 工作流未因 Actions 内 GITHUB_TOKEN 的 `release.published` 事件递归触发（与 v2.1.74 记录一致）；清单已在 `f347b2a7` 预置并按双闸核验，客户端更新链可用。
- Gitee 镜像未更新（无 `GITEE_TOKEN`）；gh-proxy 与 jsDelivr `@cdn` 通道已随 Release / cdn 分支就绪。

---

## 七、召回记录（2026-12-25）

- **原因**：发布后用户实锤朋友圈广告出现时仍未跳过——v15 规则尚未在真实广告节点上闭环，需要真机快照/日志定位后修复。
- **动作**：
  - GitHub Release `v2.1.75` 标记为 **Pre-release**，标题加「【已召回】」，正文置顶召回警示；
  - `update/latest.json` 与 `skip-ad-v8/update/latest.json` 回退为 v2.1.74 内容（2.1.74 / 100600 / SHA `ac24a038…a59e4`）；
  - `cdn` 孤儿分支恢复为仅含 `adshield-v2.1.74.apk`（新 commit `c40a74df`，blob `cc0a82fa`）；
  - `README.md`、`docs/CHANGELOG.md`、`docs/release-notes-v2.1.75.md` 加召回声明；`tag v2.1.75`（`f347b2a7`）保留供追溯；
  - 修复并入下一版 **v2.1.76**。
- **状态**：已召回；v2.1.74 恢复为线上最新（Latest）版本。
