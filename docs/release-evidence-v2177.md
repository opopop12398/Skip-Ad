# v2.1.77 发布证据档（正式发布 · 无障碍开启与重绑修复版）

> 发布日期：2026-12-26（UTC）· 发布完成态
> 基线：`main` = `1c9d1fee`（v2.1.76 正式版发布后的证据档补记提交；v2.1.76 发布 tag = `cbd1c87c`）· 合并方式：fast-forward（领先 4 个提交：迭代修复 `eada6c9c` + 排查文档 `be9dbdeb` + release 提交 `f2ba649c` + dist 提交 `35f44c70`）
> 远端状态：`main` = `35f44c70` · `tag v2.1.77` = `35f44c70` · GitHub `cdn` = `a31874b0`（孤儿提交，树内仅 `adshield-v2.1.77.apk`）· Gitee `cdn` = `e0c65899`（tree `d91bcadd`）· 本证据档随后作为证据提交推进 `main`（不改 tag）

---

## 一、发布结论

| 项目 | 结果 |
| --- | --- |
| 全量 JVM 测试 | ⚠️ 132 个测试类 / 819 项：**818 通过 · 1 失败**。失败项 `UpdateDownloaderSlowLaneTest.twoSlowSourcesKeepTheSurvivor` 为**预存并发计时 flaky**（v2.1.75 证据档已记录同文件两项同因失败；该测试文件自 v2.1.54 起零改动，本版未触及 `network` 包；全量复跑与隔离复跑均在本机调度下失败，v2.1.76 全量时曾恰好通过）。本版新增 `A11yEnableFlowSimulationTest` 13/13 全绿 |
| 正式构建（官方签名） | ✅ 成功（`scripts/release-build.sh 2.1.77 dist/adshield-v2.1.77.apk` 四闸全过 · `BUILD SUCCESSFUL in 6m 55s`） |
| 版本记录三方一致 | ✅ `check-version-record.py --expect-version 2.1.77` exit 0（发布完成态） |
| 发布正文契约 | ✅ `check-release-notes.py --manifest update/latest.json` exit 0（裸行 `versionCode: 100900`、releaseTag v2.1.77、versionName 2.1.77） |
| 页面资产闸 | ✅ `check-appjs.sh` exit 0（语法解析 + 顶层执行 + 14 项关键符号 + JS 对话框禁令零调用） |
| 密钥泄露扫描 | ✅ `secret-scan.sh` exit 0（金库零容忍 / 无令牌形态 / 无内嵌凭据） |
| 清单预检 | ✅ `update_manifest.py` 预检 exit 3（幂等/陈旧守卫命中 = 通过） |
| GitHub Release 自动创建 | ✅ `release-on-tag` Run `51949059308` completed/success；Release 为 Latest、非 Draft、非 Pre-release；资产 digest 与本地 SHA-256 一致 |
| 资产与清单 | ✅ Release 资产 `adshield-v2.1.77.apk` · 5,424,368 B · SHA-256 `998092b1…e2a1dc`；双清单已提交 `35f44c70`；raw main 与 raw tag 实读一致；Gitee 两道位首 |
| 远端指针 | ✅ `main`=`35f44c70` · `tag v2.1.77`=`35f44c70` · GitHub `cdn`=`a31874b0` · Gitee `cdn`=`e0c65899` |
| 发布后通道抽检 | ✅ gh-proxy / gcore / testingcf / Gitee Release / Gitee raw `@cdn` 五路完整下载 SHA-256 一致；GitHub 官方直链本机连接被重置（API 资产 digest/size 已一致）、cdn.jsdelivr 返回 301→raw.githubusercontent.com（本机随 raw 直连超时）——如实记录 |
| 反馈回复 | ✅ #3801 与 #3793 已在对应 Issue 回复根因、修复与更新指引（见 §六） |
| 已知限制 | ⚠️ 两台反馈机（Xiaomi 23116PN5BC / Redmi M511CD · Android 17）真机未复测；无 `WRITE_SECURE_SETTINGS` 的设备若被 ROM 强行收回无障碍，系统边界内无法自动写回；Gitee `main` 源码镜像仍停在 v2.1.45（同 v2.1.76 §7.3）；`update-manifest` 工作流未因 Actions 内 GITHUB_TOKEN 的 `release.published` 递归触发（同前两版，清单已预置并经闸门与线上实读核验） |

---

## 二、构建与签名四闸

1. **干净树**：release 提交 `f2ba649c` 后 `git status --porcelain` 为空；构建启动时工作树干净。
2. **精确 tag**：构建时 `HEAD == tag v2.1.77`（指向 `f2ba649c`，`versionNameSuffix=null`）；构建完成后 tag 同步到 dist 提交 `35f44c70`（该提交不改动任何 APK 输入文件，仅归档 `dist/` APK、双清单、README 与发布说明的字节数/哈希回填）。
3. **官方签名注入**：注入 `GKD_STORE_FILE` / `GKD_STORE_PASSWORD` / `GKD_KEY_ALIAS` / `GKD_KEY_PASSWORD` 四属性。
4. **产物三验证**：

| 校验项 | 实测值 | 结论 |
| --- | --- | --- |
| versionName | `2.1.77`（无 `-hash` 后缀） | ✅ 等于 tag 去 v |
| versionCode | `100900` | ✅ 高于全部历史（v2.1.74=100600、v2.1.75=100700、v2.1.76=100800） |
| 包名 | `com.zai.adshield` | ✅ |
| 签名证书 SHA-256 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | ✅ == 历史全部正式版基线 |
| 文件大小 | `5424368` bytes | ✅ |
| SHA-256 | `998092b1947bb98b592cf019570ab3ef4cc75217454d2ed175a7e38baae2a1dc` | ✅ 与 Release 资产 digest 一致 |
| APK 内 `app.js` | `CURRENT_RELEASE = 2.1.77/100900/2026-12-26/无障碍开启与重绑修复版`（5 条功能）；`appVer()=2.1.77` · `appCode()=100900` | ✅ 与清单/构建三方一致 |

构建日志摘要（`scripts/release-build.sh 2.1.77 dist/adshield-v2.1.77.apk`）：
```
✓ 闸1：工作树干净
✓ 闸2：HEAD == tag v2.1.77（versionNameSuffix=null）
✓ 闸3：keystore 在位，注入 GKD_* 四属性
BUILD SUCCESSFUL in 6m 55s
150 actionable tasks: 33 executed, 117 up-to-date
✓ 闸4：versionName=2.1.77（无后缀）· versionCode=100900（>100800）· 官方证书 ✓
✓ 产物：/e/skid-ad/Skip-Ad/dist/adshield-v2.1.77.apk · 5424368 bytes
✓ SHA-256：998092b1947bb98b592cf019570ab3ef4cc75217454d2ed175a7e38baae2a1dc
```

---

## 三、测试记录（真实执行）

### 3.1 全量 JVM

- 命令：`.\gradlew.bat :gkd-app:jvmTest --console=plain`（全量复跑两次，结果一致）
- XML 汇总：`classes=132 tests=819 skipped=0 failures=1 errors=0`
- 唯一失败项：`UpdateDownloaderSlowLaneTest.twoSlowSourcesKeepTheSurvivor`
  - 断言：`[a.slow->更快线路, 下载中断->自动重试（第1次，已完成部分保留）, a.slow->更快线路] expected:<1> but was:<2>`
  - 归因：预存并发计时 flaky——该文件自 v2.1.54 后零改动、本版 diff 仅触及无障碍服务/清单/app.js/文档，未改 `network` 包；v2.1.75 正式发布证据档已记录同一文件两项同因失败（隔离复跑仍失败，本机调度偏慢）；v2.1.76 全量时曾恰好全绿。隔离复跑 `--tests "li.gkd.app.network.UpdateDownloaderSlowLaneTest"`：5 项中 1 项失败（同一用例）。
  - 结论：与本版改动无关，如实记录、不修改测试基线。

### 3.2 本版定向套件

- `A11yEnableFlowSimulationTest`：13/13 通过（旧病灶复刻 / 受控重启 / 迟到绑定 / 总闸+匹配同开 / 系统回收重绑与 10 秒限频 / 用户关闭滞后复核 / 覆盖安装恢复矩阵与端到端 / 切自动化模式中止 / 内部组件显隐 / 自动重绑守卫 / 关总闸真值表）。
- `:gkd-app:compileAndroidMain`：`BUILD SUCCESSFUL in 4m 5s`（Android 主源集编译通过，用于确认 Android 侧改动无编译问题；使用受限内存配方 `-Xmx2g` 等，`ANDROID_HOME` 指向本机 Android SDK）。

### 3.3 真机

- 本轮正式 APK 未上真机（反馈机型 Xiaomi 23116PN5BC / Redmi M511CD · Android 17 本环境不可用）。
- 待真机复测项（不隐瞒）：手动开关无障碍、切模式后手动启用、覆盖安装后 ROM 清登记后的自动恢复、系统回收后的自动重绑。

---

## 四、更新清单与发布产物

- 双清单逐字节一致（SHA-256 `5AB7CAF86D0B462F3D1DA7D32B462503383856CB48EE22B93A0D6333B6FB3010`）：
  - `update/latest.json` = `skip-ad-v8/update/latest.json`
  - `versionName: 2.1.77` · `versionCode: 100900` · `releaseTag: v2.1.77` · `releaseName: v2.1.77 · 无障碍开启与重绑修复版`
  - `publishedAt: 2026-12-26T12:37:24Z` · `CURRENT_RELEASE.date = 2026-12-26`（同版本同一天）
  - `apkSha256: 998092b1947bb98b592cf019570ab3ef4cc75217454d2ed175a7e38baae2a1dc` · `apkSize: 5424368`
  - `apkUrl: https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.77/adshield-v2.1.77.apk`
  - `apkMirrors`（6 条，Gitee 两道位首）：gitee Release → gitee raw `@cdn` → gh-proxy → gcore → testingcf → cdn.jsdelivr
- GitHub Release：<https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.77>
  - 标题：`开屏卫士 v2.1.77 · 无障碍开启与重绑修复版` · Latest · 非 Draft / 非 Pre-release · `published_at 2026-12-26T12:40:36Z`
  - 正文含行首裸行 `versionCode: 100900`（工作流由 `docs/release-notes-v2.1.77.md` 直出，`vc_line=True`）
  - 资产：`adshield-v2.1.77.apk` · 5,424,368 B · `sha256:998092b1947bb98b592cf019570ab3ef4cc75217454d2ed175a7e38baae2a1dc` · state uploaded
  - 触发：`release-on-tag` Run `51949059308`（push tag v2.1.77）completed/success
- raw 主源核验：
  - `raw…/main/update/latest.json`：2.1.77 / 100900 / `998092b1947bb98b` / 5424368 / 2026-12-26T12:37:24Z / 6 镜像 / 前两位 gitee
  - `raw…/v2.1.77/update/latest.json`：同上（tag 树自含本版清单）

---

## 五、发布后通道抽检（真实下载 + SHA-256）

| 通道 | 结果 |
| --- | --- |
| GitHub Release 直链 | ⚠️ 本机下载 curl 多次连接被重置（`Recv failure: Connection was reset`）未完成；Release 资产 API `size=5,424,368` / `digest=sha256:998092b1…` 与本地一致，状态 uploaded；上一版 v2.1.76 直链重试后可下载 |
| gh-proxy.com | ✅ 200 · 5,424,368 B · SHA-256 一致（18.2s） |
| gcore.jsdelivr.net `@cdn` | ✅ 200 · 5,424,368 B · SHA-256 一致（10.5s） |
| testingcf.jsdelivr.net `@cdn` | ✅ 200 · 5,424,368 B · SHA-256 一致（21.8s） |
| cdn.jsdelivr.net `@cdn` | ⚠️ 301 → `raw.githubusercontent.com/…/cdn/adshield-v2.1.77.apk`（jsDelivr 新路径未缓存时跳源；本机随后随 raw 直连超时未完成下载）——第三备线，gcore/testingcf 两线已覆盖 |
| Gitee Release 直链 | ✅ 200 · 5,424,368 B · SHA-256 一致（3.6s ≈ 1.47 MB/s） |
| Gitee raw `@cdn` | ✅ 200 · 5,424,368 B · SHA-256 一致（3.1s ≈ 1.70 MB/s） |

> 说明：Gitee 两道实测 3 秒级全量下载（大陆快线）；gh-proxy 与 jsDelivr gcore/testingcf 三线均完整通过；GitHub 官方与 cdn.jsdelivr 的失败属本机出网抖动/跳源路径超时，非产物差异（API 资产 digest 与其余五路下载字节全部一致）。

---

## 六、反馈回复

| Issue | 回复要点 | 评论链接 |
| --- | --- | --- |
| #3801 | 定位受控重启竞态（移除→1 秒→中止留下空登记）与系统回收误判；说明 v2.1.77 五项修复、更新链接与「允许受限的设置 / 系统安装器覆盖安装 / 写安全设置权限自动恢复」指引 | <https://github.com/xiaobaiba999/Skip-Ad/issues/3801#issuecomment-8093614727> |
| #3793 | 定位内部无障碍组件（触摸优化/伴生）暴露误开即弹回 + 开启竞态；说明 v2.1.77 默认隐藏内部入口与恢复链路修复、更新链接与开启步骤 | <https://github.com/xiaobaiba999/Skip-Ad/issues/3793#issuecomment-8093615018> |

> 说明：本轮回复直接通过 GitHub API 评论写入；`extras` 分支的卫士内回复 JSON 未重生成/未推送（仓库内回复脚本 `gen-replies-json.mjs` / `push-extras-branch.sh` 属设备内回复面，本轮未改，如需要可后续补推）。

---

## 七、Gitee 镜像与已知限制

- **Gitee 本版已就地更新下载面**：
  - `cdn` 孤儿分支：新提交 `e0c65899`（tree `d91bcadd`，blob `99447c1e` = `adshield-v2.1.77.apk`，与 GitHub `cdn` 树 `d91bcadd` 同树同 blob）；
  - Gitee Release `v2.1.77`（Release id `1519951`）· 标题 `开屏卫士 v2.1.77 · 无障碍开启与重绑修复版` · 附件 `adshield-v2.1.77.apk`（5,424,368 B）；
  - 清单重生成时 Gitee 凭据在场 → `apkMirrors` Gitee Release / Gitee raw 两道回链首（与 v2.1.76 §7.1 口径一致）。
- **Gitee `main` 源码镜像仍停在 v2.1.45**：原因同 v2.1.76 §7.3（本地 `blob:none` 部分克隆缺 v2.1.46 起约 140MB 历史对象，本机直连 GitHub 拉取被重置）；下载面不依赖 Gitee `main`（仅用 Release 附件与 `cdn` 分支 raw），源码镜像可在具备完整克隆的环境执行 `scripts/push-gitee-mirror.sh` 补齐。
- **Gitee 凭据**：仅在进程环境变量中使用，未写入仓库/远程 URL/配置；本机 git 全局代理 `127.0.0.1:65532` 未监听，推送 Gitee `cdn` 时以 `-c http.proxy=` 绕过（仅当次命令）。
- **`update-manifest` 工作流**未因 Actions 内 GITHUB_TOKEN 的 `release.published` 事件递归触发（与 v2.1.74/75/76 一致）；清单已随 dist 提交 `35f44c70` 预置并经闸门与 raw 实读核验。
- **未做真机复测**（见 §3.3）；无写安全设置权限的设备被 ROM 收回无障碍时仍需手动重开（系统边界），参考实现的 ColorOS 豁免名单 / 无障碍快捷方式 / Job 级进程恢复本轮未纳入。
- **禁止字样扫描**：本轮新增/修改文件及提交信息扫描零命中（参考实现相关表述统一用「参考实现」）。
