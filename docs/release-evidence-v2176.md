# v2.1.76 发布证据档（正式发布 · 快照规则与微信适配修复版）

> 发布日期：2026-12-25（UTC）· 发布完成态
> 基线：`main` = `515297df`（v2.1.75 召回提交；v2.1.75 已召回落回 v2.1.74 清单）· 合并方式：fast-forward（领先 10 个提交：8 个迭代修复 + release 提交 `f9534c17` + dist 提交 `cbd1c87c`）
> 代码提交：`cbd1c87c`（dist：正式 APK + 双清单 + README + 发布说明）← `f9534c17`（release：版本记录正式化 / 发布说明 / 差异档 / CHANGELOG）← `ed1e3a60`（微信适配修复）← `82df7e30` ← `f10d5438` ← `0945c2e5` ← `1c5c5c87` ← `562a1104` ← `fabd0b02` ← `6fda0a6a`
> 远端状态：`main` = `cbd1c87c` · `tag v2.1.76` = `cbd1c87c` · `cdn` = `c003c711`（孤儿提交，树内仅 `adshield-v2.1.76.apk`）· 本证据档随后作为证据提交推进 `main`（不改 tag）

---

## 一、发布结论

| 项目 | 结果 |
| --- | --- |
| 全量 JVM 测试 | ✅ `:gkd-app:jvmTest` BUILD SUCCESSFUL 3m26s：131 个测试类 / 806 项 / 0 失败 / 0 错误 / 0 跳过 |
| 正式构建（官方签名） | ✅ 成功（`scripts/release-build.sh 2.1.76 dist/adshield-v2.1.76.apk` 四闸全过 · 构建 6m39s） |
| 版本记录三方一致 | ✅ `check-version-record.py --expect-version 2.1.76` exit 0（发布完成态） |
| 发布正文契约 | ✅ `check-release-notes.py --manifest update/latest.json` exit 0（裸行 `versionCode: 100800`、releaseTag v2.1.76、versionName 2.1.76） |
| 页面资产闸 | ✅ `check-appjs.sh` exit 0（语法解析 + 顶层执行 + 14 项关键符号 + JS 对话框禁令零调用） |
| 密钥泄露扫描 | ✅ `secret-scan.sh` exit 0（金库零容忍 / 无令牌形态 / 无内嵌凭据） |
| GitHub Release 自动创建 | ✅ `release-on-tag` Run `51796955153` completed/success；Release 为 Latest、非 Draft、非 Pre-release；资产 digest 与本地 SHA-256 一致 |
| 资产与清单 | ✅ Release 资产 `adshield-v2.1.76.apk` · 5,421,360 B · SHA-256 `45eb2f69…a7cc121`；双清单已提交 `cbd1c87c`；raw main 与 raw tag 实读一致 |
| 远端 main / tag / cdn | ✅ 同步并复核指针一致（`main`=`cbd1c87c`、`tag v2.1.76`=`cbd1c87c`、`cdn`=`c003c711`） |
| 发布后通道抽检 | ✅ GitHub Release 直链 / gh-proxy / gcore / testingcf / cdn.jsdelivr 五路均下载验 SHA-256 一致；Gitee 两路 404（无凭据未更新，BLOCKED） |
| 已知限制 | ⚠️ Gitee 镜像无凭据（`~/.gitee-token` 与 `GITEE_TOKEN` 均不存在）→ 两条 Gitee 镜像 404；`update-manifest` 工作流未因 Actions 内 GITHUB_TOKEN 的 `release.published` 事件递归触发（与 v2.1.74/v2.1.75 记录一致；清单已在 `cbd1c87c` 预置并经闸门与线上实读核验）；`scripts/test_update_manifest.py` 在本机 Windows 环境下 58 项中 33 项报错（ISO 时间戳含冒号不能作文件名 + 稀疏检出下 `android-app/dist` 旧夹具为空，属环境限制非回归）；最终正式 APK 本轮未做新真机复测 |

---

## 二、构建与签名四闸

1. **干净树**：release 提交 `f9534c17` 后 `git status --porcelain` 为空；构建启动时工作树干净。
2. **精确 tag**：构建时 `HEAD == tag v2.1.76`（指向 `f9534c17`，`versionNameSuffix=null`）；构建完成后 tag 同步到 dist 提交 `cbd1c87c`（该提交不改动任何 APK 输入文件，仅归档 `dist/` APK、双清单、README 与发布说明的哈希/字节数）。
3. **官方签名注入**：注入 `GKD_STORE_FILE` / `GKD_STORE_PASSWORD` / `GKD_KEY_ALIAS` / `GKD_KEY_PASSWORD` 四属性（官方 keystore）。
4. **产物三验证**：

| 校验项 | 实测值 | 结论 |
| --- | --- | --- |
| versionName | `2.1.76`（无 `-hash` 后缀） | ✅ 等于 tag 去 v |
| versionCode | `100800` | ✅ 高于全部历史（v2.1.74=100600、v2.1.75=100700） |
| 包名 | `com.zai.adshield` | ✅ |
| 签名证书 SHA-256 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | ✅ == 历史全部正式版基线 |
| 文件大小 | `5421360` bytes | ✅ |
| SHA-256 | `45eb2f6956e4d9212854f3dd04307b0f1927d3ef60a1b1ae2c9df7814a7cc121` | ✅ 与 Release 资产 digest 一致 |
| APK 内 `app.js` | `CURRENT_RELEASE = 2.1.76/100800/2026-12-25/快照规则与微信适配修复版`（5 条功能）；`appVer()=2.1.76` · `appCode()=100800` | ✅ 与清单/构建三方一致 |

构建日志摘要（`scripts/release-build.sh 2.1.76 dist/adshield-v2.1.76.apk`）：
```
✓ 闸1：工作树干净
✓ 闸2：HEAD == tag v2.1.76（versionNameSuffix=null）
✓ 闸3：keystore 在位，注入 GKD_* 四属性
BUILD SUCCESSFUL in 6m 39s
✓ 闸4：versionName=2.1.76（无后缀）· versionCode=100800（>100700）· 官方证书 ✓
✓ 产物：/e/skid-ad/Skip-Ad/dist/adshield-v2.1.76.apk · 5421360 bytes
✓ SHA-256：45eb2f6956e4d9212854f3dd04307b0f1927d3ef60a1b1ae2c9df7814a7cc121
```

---

## 三、测试记录（真实执行）

### 3.1 全量 JVM

- 命令：`.\gradlew.bat :gkd-app:jvmTest --console=plain`
- 结果：`BUILD SUCCESSFUL in 3m 26s`；测试结果 XML 汇总：`classes=131 tests=806 skipped=0 failures=0 errors=0`
- 覆盖重点：快照学习与会话（`SnapshotLearningTest`、`SnapshotDeviceSimulationTest`）、规则查询/快照（`RuleQueryTest`、`ForegroundRuleSnapshotTest`）、微信朋友圈与小程序（`VendorSplashRulesWechatMomentsMatchTest`、`VendorSplashRulesWechatMiniProgramMatchTest`、`VendorSplashRulesV14Test`、`WechatAdSimulationTest`）、反馈日志（`EngineMessagesTest`）、手动规则、更新清单与下载相关既有套组等。

### 3.2 发布前闸门

| 闸门 | 结果 |
| --- | --- |
| `update_manifest.py` 预检（`--release-json rel-v2176.json --apk dist/adshield-v2.1.76.apk --repo-manifest update/latest.json`） | exit 3（幂等/陈旧守卫命中 = 通过） |
| `check-release-notes.py --manifest update/latest.json` | exit 0 |
| `check-version-record.py --expect-version 2.1.76` | exit 0 |
| 双清单逐字节一致 | ✅ SHA-256 `54c48e2b214ff169f49d07fa2e0cbf8860acc827d53ef867e717c21abf3ac8b4` |
| `check-appjs.sh`（Git Bash） | exit 0 |
| `secret-scan.sh`（Git Bash） | exit 0 |
| `scripts/test_update_manifest.py` | ⚠️ Windows 环境限制：58 项中 33 项报错（ISO 时间戳作文件名含冒号 + 稀疏检出下 `android-app/dist` 旧夹具为空）；未修改脚本、如实记录 |
| 禁用字样扫描 | ✅ 新增提交（`f9534c17` / `cbd1c87c`）差异零命中；最终树全仓扫描零命中；APK 二进制扫描零命中（历史基线 `515297df` 及更早提交中遗留的旧文档表述不在本轮新增范围内，已在本轮链路 `82df7e30` 起清理） |

### 3.3 真机

- 本轮最终正式 APK 未再上真机复测（发布环境未连接无线 ADB 设备）。
- 开发过程中已完成真机复验的结论沿用：小米 18 Pro（Android 16）手动启用无障碍不再被服务自动禁用；微信朋友圈窗口栈真实树与 v16 规则、小程序 v11 提速经真机日志核对；最终 APK 与真机测试构建为同一源码树 + 官方签名，仅发布构建变体差异。
- 待真机复测项（不隐瞒）：最终正式包在微信朋友圈广告 / 小程序开屏实际广告位上的逐次跳过成功率。

---

## 四、更新清单与发布产物

- 双清单逐字节一致（SHA-256 `54C48E2B214FF169F49D07FA2E0CBF8860ACC827D53EF867E717C21ABF3AC8B4`）：
  - `update/latest.json` = `skip-ad-v8/update/latest.json`
  - `versionName: 2.1.76` · `versionCode: 100800` · `releaseTag: v2.1.76`
  - `publishedAt: 2026-12-25T13:35:40Z` · `CURRENT_RELEASE.date = 2026-12-25`（同版本同一天）
  - `apkSha256: 45eb2f6956e4d9212854f3dd04307b0f1927d3ef60a1b1ae2c9df7814a7cc121` · `apkSize: 5421360`
  - `apkUrl: https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.76/adshield-v2.1.76.apk`
  - `apkMirrors`（6 条）：gh-proxy → gcore/testingcf/cdn.jsdelivr `@cdn` 三线 → gitee Release → gitee raw `@cdn`
- GitHub Release：<https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.76>
  - 标题：`开屏卫士 v2.1.76 · 快照规则与微信适配修复版` · Latest · 非 Draft / 非 Pre-release · `published_at 2026-12-25T14:06:21Z`
  - 正文含行首裸行 `versionCode: 100800`（工作流由 `docs/release-notes-v2.1.76.md` 直出）
  - 资产：`adshield-v2.1.76.apk` · 5,421,360 B · `sha256:45eb2f6956e4d9212854f3dd04307b0f1927d3ef60a1b1ae2c9df7814a7cc121`
  - 触发：`release-on-tag` Run `51796955153`（push tag v2.1.76）completed/success
- `cdn` 孤儿分支：`c003c711`（tree `b2ed9746`，blob `242fb609` = `adshield-v2.1.76.apk`），供 jsDelivr `@cdn` 三线使用；已在 Release 创建前先行推送。
- raw 主源核验：
  - `raw.githubusercontent.com/…/main/update/latest.json`：2.1.76 / 100800 / `45eb2f6956e4d921` / 5421360 / 2026-12-25T13:35:40Z / 6 镜像
  - `raw.githubusercontent.com/…/v2.1.76/update/latest.json`：同上（tag 树自含本版清单）

---

## 五、发布后通道抽检（真实下载 + SHA-256）

| 通道 | 结果 |
| --- | --- |
| GitHub Release 直链 | ✅ 206 · 5,421,360 B · SHA-256 一致（首次传输 IncompleteRead，重试通过） |
| gh-proxy.com | ✅ 206 · 5,421,360 B · SHA-256 一致 |
| gcore.jsdelivr.net `@cdn` | ✅ 206 · 5,421,360 B · SHA-256 一致（首次 IncompleteRead，重试通过） |
| testingcf.jsdelivr.net `@cdn` | ✅ 206 · 5,421,360 B · SHA-256 一致 |
| cdn.jsdelivr.net `@cdn` | ✅ 206 · 5,421,360 B · SHA-256 一致 |
| Gitee Release 直链 | ❌ HTTP 404（首次抽检时镜像未更新：无 `GITEE_TOKEN`，BLOCKED）→ ✅ 随后补齐，见 §七 |
| Gitee raw `@cdn` | ❌ HTTP 404（同上）→ ✅ 随后补齐，见 §七 |

> 说明：本机至 GitHub/jsDelivr 边缘偶发连接中途断开（IncompleteRead），各通道均在重试后完成完整下载并通过 SHA-256 校验；两路 Gitee 镜像在首次抽检时属凭据缺失项，后续用户提供凭据后已补齐并复检，详见 §七。

---

## 六、远端同步方式与已知限制

- `git push` 直连 `github.com` 被重置（本机代理端口未监听），本轮按仓库既有通道改用 GitHub Git Data API（与 `scripts/push-dbapi.py` 同流程：blob base64 + 逐文件 sha 自检 + 树等价核验）：
  - 10 个提交逐个上传 blob/tree/commit，返回 SHA 与本地提交 SHA **全部一一相等**（`6fda0a6a` → `fabd0b02` → `562a1104` → `1c5c5c87` → `0945c2e5` → `f10d5438` → `82df7e30` → `ed1e3a60` → `f9534c17` → `cbd1c87c`），远端树 SHA 与本地树 SHA 逐字节一致；
  - `refs/heads/main` 由 `515297df` 快进到 `cbd1c87c`（非强推）；
  - `refs/tags/v2.1.76` 指向 `cbd1c87c`（轻量 tag，由 tag 树上的 `release-on-tag` 工作流自动创建 Release，避免 Release API 在旧 HEAD 打 tag 的竞态）；
  - `refs/heads/cdn` 用 `force=true` 替换为新的孤儿提交 `c003c711`（分支尖端始终只有当版 APK，无历史累积）。
- `update-manifest` 工作流未因 Actions 内 GITHUB_TOKEN 的 `release.published` 事件递归触发（与 v2.1.74 / v2.1.75 一致）；清单已随 dist 提交 `cbd1c87c` 预置到 main 与 tag 树，并经 `check-release-notes.py` / `check-version-record.py` / raw 实读核验，客户端更新链可用。
- Gitee 镜像首次发布时未更新（无凭据）；`gh-proxy` 与 jsDelivr `@cdn` 三线已随 Release 资产与 `cdn` 孤儿分支就绪并通过抽检；Gitee 镜像随后凭据恢复后补齐，见 §七。
- 最终正式 APK 未做新真机复测（见 §3.3）。

---

## 七、补记：Gitee 镜像补齐与清单回链首（凭据恢复后）

> 时间：2026-12-25 14:40–14:55 UTC。用户提供 Gitee 私人令牌（账号 `zhao-zhao-lu123`，对镜像仓 `zhao-zhao-lu123/skid-ad` 具备 push/admin 权限；令牌仅经进程环境变量使用，未写入仓库/远程 URL/日志）。

### 7.1 补齐动作与结果

| 项目 | 结果 |
| --- | --- |
| Gitee `cdn` 孤儿分支 | ✅ 新孤儿提交 `60d80b97`（tree `b2ed9746`，blob `242fb609` = `adshield-v2.1.76.apk`，与 GitHub `cdn` 提交 `c003c711` 同树同 blob），强制替换旧 v2.1.45 尖端 |
| Gitee Release | ✅ 新建 `v2.1.76`（Release id `1515008`）· 标题 `开屏卫士 v2.1.76 · 快照规则与微信适配修复版` · 附件 `adshield-v2.1.76.apk`（5,421,360 B） |
| Gitee Release 直链实测 | ✅ `https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/v2.1.76/adshield-v2.1.76.apk`：全量 5,421,360 B · 3.31s ≈ **1.64 MB/s** · SHA-256 一致（该直链不支持 Range，返回 200 全量） |
| Gitee raw `@cdn` 实测 | ✅ `https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.76.apk`：302 → `raw.giteeusercontent.com`，206 Range 支持，ETag=`242fb609…`；全量 5,421,360 B · 3.35s ≈ **1.62 MB/s** · SHA-256 一致 |
| 清单重生成 | ✅ 以真实 GitHub Release JSON（`published_at 2026-12-25T14:06:21Z`）重跑 `scripts/update_manifest.py`（Gitee 凭据在场）：`apkMirrors` 恢复 Gitee 首道 → `gitee Release` → `gitee raw @cdn` → `gh-proxy` → `gcore` → `testingcf` → `cdn.jsdelivr`（6 条）；`releaseName` = `开屏卫士 v2.1.76 · 快照规则与微信适配修复版`；`publishedAt` / `manifestUpdatedAt` = `2026-12-25T14:06:21Z` |
| 清单入库 | ✅ 双清单同步更新并提交 main：`9fe84e14`（tag `v2.1.76` 保持 `cbd1c87c` 不动）；双副本 SHA-256 `EB1FF769A1851A44A06F108D2BBE1935D125F7E3C7033F074A56EFA521E652E3` |
| 闸门复跑 | ✅ `check-release-notes.py` exit 0；`check-version-record.py --expect-version 2.1.76` exit 0（清单 publishedAt 2026-12-25T14:06:21Z == CURRENT_RELEASE.date 2026-12-25） |
| raw 主源复核 | ✅ `raw.githubusercontent.com/…/main/update/latest.json` 实读：2.1.76 / 100800 / `45eb2f69…` / 2026-12-25T14:06:21Z / Gitee 两道位首 |

### 7.2 速度对比（本机实测，5,421,360 B 全量）

| 通道 | 实测耗时 | 速率 |
| --- | --- | --- |
| Gitee Release 直链 | 3.31s | ≈1.64 MB/s |
| Gitee raw `@cdn` | 3.35s | ≈1.62 MB/s |
| GitHub Release 直链 | 24–47s | ≈0.11–0.22 MB/s（单连接，偶发断传需重试） |
| gh-proxy / jsDelivr 三线 | 25–93s | ≈0.06–0.22 MB/s（单连接，偶发断传） |

> 结论：Gitee 两道比境外通道快约 8–10 倍，且完整稳定；清单回链首后客户端静态序/新装机首选即 Gitee Release → Gitee raw `@cdn`。

### 7.3 本轮未完成的 Gitee 项（如实记录）

- **Gitee `main` 源码镜像仍停在 v2.1.45（`d6124fcf`）**：本地仓库为 `blob:none` 部分克隆且 sparse 检出，向 Gitee `main` 快进需要补传 v2.1.46–v2.1.76 期间的全部历史对象（含约 30 个历史 `dist/*.apk`，合计约 140 MB），其中大量旧 APK blob 本地缺失且本机直连 GitHub 拉取被重置，本轮未强行补传。下载通道不依赖 Gitee `main`（仅使用 Gitee Release 附件与 `cdn` 分支 raw），故下载面已完整可用；源码镜像可在具备完整克隆的环境执行 `scripts/push-gitee-mirror.sh` 补齐。
- 未把 Gitee 凭据写入仓库或任何持久配置文件；本轮临时脚本已清理。
