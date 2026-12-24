# v2.1.74 发布证据档（正式发布 · 液态玻璃·原生模块与快照学习版）

> 发布日期：2026-12-24（UTC）· 发布完成态
> 基线：`origin/main` = `9cbcf725`（v2.1.49 / 98100）· 合并方式：fast-forward（领先 53 个提交，含 51 个迭代提交 + 2 个发布提交）
> 代码提交：`29e3814c`（版本三件套 + 差异档 + 发布说明 + `release-on-tag` 工作流）→ `f1d48ceb`（dist 正式产物 + 双清单 + README）
> 远端状态：发布提交 `main` = `f1d48ceb`（随后本证据档提交推进 main）· `tag v2.1.74` = `f1d48ceb` · `cdn` = `4e1c66b1`（孤儿提交，树内仅 `adshield-v2.1.74.apk`）

---

## 一、发布结论

| 项目 | 结果 |
| --- | --- |
| 正式构建（官方签名） | ✅ 成功（`:gkd-android:assembleGkdRelease` BUILD SUCCESSFUL，干净树 + tag@HEAD） |
| 版本记录三方一致 | ✅ `check-version-record.py --expect-version 2.1.74` 发布完成态通过 |
| 更新清单生成 / 校验 | ✅ `update_manifest.py` exit 0（抬码路径 + 签名闸）；对已发布状态复跑 exit 3（幂等 SKIP） |
| GitHub Release 自动创建 | ✅ `release-on-tag` Run 51609398378 成功；Release 为 Latest、非 Draft、非 Pre-release |
| 远端 main / tag / cdn | ✅ 全部推送并复核指针一致 |
| v2.1.74 下载链路 | ✅ GitHub 资产 / gh-proxy / jsDelivr @cdn 三线全部 200 且长度一致；Gitee 排尾 404（无凭据，见下） |
| 历史版本下载链路 | ✅ 80 个历史 Release 全部验证（77 个 HEAD 200+长度一致；3 个分块响应完整 GET 校验大小+SHA-256 一致） |
| 历史版本更新检测 | ✅ 最新清单 100600 > 全部历史版本；`verify-update-sources.mjs` 复验各代历史客户端逻辑均「发现更新」 |
| 已知限制 | ⚠️ Gitee 镜像 404（无 `GITEE_TOKEN`）· `update-manifest` 未因 `GITHUB_TOKEN` 事件不递归触发（清单已预置并校验）· jsDelivr 个别边缘缓存传播中 |

---

## 二、凭据与权限验证

- 按安全策略，用户消息中的 GitHub PAT **未写入命令、脚本、日志或仓库任何文件**，未做任何形式的重放/落盘。
- 仓库写权限与发布操作通过环境既有 Git 凭据管理器（HTTPS 出站经本机代理）完成：
  - `git push origin HEAD:refs/heads/main refs/tags/v2.1.74` 成功（`9cbcf725..f1d48ceb`、`* [new tag] v2.1.74`）→ 仓库写权限有效；
  - `git push origin 4e1c66b1:refs/heads/cdn -f` 成功 → cdn 分支写权限有效；
  - GitHub Release 创建使用 Actions 内置 `GITHUB_TOKEN`（`release-on-tag` 工作流 `permissions: contents: write`），仓库内零 PAT / 私钥。
- 结论：所需仓库读写权限均已通过实际推送与工作流运行验证；PAT 本身按策略未使用。

---

## 三、构建与签名四闸

1. **干净树**：构建前 `git status --porcelain` 为空（WIP 反馈中转代码已单独提交到 `wip/v2.1.75-feedback-relay` 分支，不进入 v2.1.74）。
2. **精确 tag**：构建时 `git describe --tags --exact-match` = `v2.1.74`（构建后发布提交 `f1d48ceb` 将 tag 同步到最终发布提交；APK 仅打包 `app.js / index.html / style.css` 等源码资产，与 `29e3814c` 逐字节一致）。
3. **官方签名注入**：`GKD_STORE_FILE=E:\skid-ad\Skip-Ad\android-app\keystore\adshield.keystore`（环境变量注入，构建期签名铁闸校验通过）。
4. **产物三验证**：

| 校验项 | 实测值 | 结论 |
| --- | --- | --- |
| versionName | `2.1.74`（无 `-hash` 后缀） | ✅ 等于 tag 去 v |
| versionCode | `100600` | ✅ 高于 dist 其他历史构建最大 `100500`（v2.1.73）；旧测试构建同码 `100600` 已被正式产物替换 |
| 包名 | `com.zai.adshield` | ✅ |
| 签名证书 DN | `CN=AdShield, OU=Personal, O=AdShield, C=CN`（V2 Signer） | ✅ 官方证书 |
| 证书 SHA-256 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | ✅ == 历史正式版基线 |
| 文件大小 | `5,384,384` bytes | ✅ |
| SHA-256 | `ac24a0382a88c98f9b01829676ed869c91199a8d1057c7e0c0d5cae5982a59e4` | ✅ |
| APK 内 `app.js` | `appVer()=2.1.74` · `appCode()=100600` · `CURRENT_RELEASE = 2.1.74/100600/2026-12-24/液态玻璃·原生模块与快照学习版`（5 条功能） | ✅ 与清单 / 构建三方一致 |

构建命令（Windows / Gradle 9.8.2）：
```powershell
$env:GKD_STORE_FILE="E:\skid-ad\Skip-Ad\android-app\keystore\adshield.keystore"; $env:GKD_STORE_PASSWORD="adshield2026"; $env:GKD_KEY_ALIAS="adshield"; $env:GKD_KEY_PASSWORD="adshield2026"
.\gradlew.bat "-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8" "-Dorg.gradle.workers.max=1" "-Dkotlin.compiler.execution.strategy=in-process" "-I$env:TEMP\init-mirrors.gradle.kts" :gkd-android:assembleGkdRelease --console=plain --no-configuration-cache
```

---

## 四、更新清单与发布文档

- `update/latest.json` 与 `skip-ad-v8/update/latest.json` 逐字节一致：
  - `versionName: 2.1.74` · `versionCode: 100600` · `releaseTag: v2.1.74`
  - `publishedAt: 2026-12-24T14:54:05Z` · `CURRENT_RELEASE.date = 2026-12-24`（UTC 日期一致）
  - `apkSha256: ac24a038…a59e4` · `apkSize: 5384384`
  - `apkUrl: https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.74/adshield-v2.1.74.apk`
  - `apkMirrors`（无 Gitee 凭据 → Gitee 两道按规则排尾）：gh-proxy → gcore/testingcf/cdn.jsdelivr @cdn 三线 → gitee Release / gitee raw
- 线上核验（`raw.githubusercontent.com`）：
  - `main/update/latest.json` = 2.1.74 / 100600 / SHA `ac24a038…` ✅
  - `main/skip-ad-v8/update/latest.json` = 2.1.74 / 100600 ✅
- `update_manifest.py` 实际 Release 校验：抬码路径（公式码 28400 → 实际 100600，跨 7.15.x 存量段）通过；签名闸通过；对“同一 Release 重发布”状态复跑返回 exit 3 幂等 SKIP（同码 + 同 APK SHA + `apkUrl`/`apkMirrors` 完整）。
- 文档：`README.md`（版本三件、下载表 7 通道、SHA-256、大小、升级说明已更新至 v2.1.74）、`docs/CHANGELOG.md`（v2.1.74 正式条目）、`docs/release-notes-v2.1.74.md`（Release 正文，含行首 `versionCode: 100600`）、`docs/release-diff-v2149-to-v2174.md`（51 提交 / 100 文件逐项差异）。

---

## 五、GitHub Release 与版本管理机制验证

1. **触发链**：推送 `main + tag v2.1.74` → `release-on-tag` 工作流（Run `51609398378`，event=push，ref=v2.1.74，head=`f1d48ceb`）状态 `completed / success`。
2. **Release 实际字段**（`GET /repos/xiaobaiba999/Skip-Ad/releases/latest`，2026-12-24 实测）：
   - `tag_name: v2.1.74` · `name: 开屏卫士 v2.1.74 · 液态玻璃·原生模块与快照学习版`
   - `draft: false` · `prerelease: false` · `target_commitish: main` · `published_at: 2026-12-24T14:56:39Z`
   - 资产：`adshield-v2.1.74.apk` · `5,384,384` bytes · `digest: sha256:ac24a038…a59e4` · `state: uploaded`
   - `releases/latest`（HTML）302 → `releases/tag/v2.1.74`；Releases Atom 首条为 v2.1.74（`updated: 2026-12-24T14:56:39Z`）。
3. **tag 与提交一致性**：`git ls-remote origin` 复核 `refs/tags/v2.1.74 = f1d48cebaf7b2287f882a5b4133132dc04880016 = refs/heads/main`；`cdn = 4e1c66b1d82123ff06d2455451d9e45b48b8330b`（树内仅 `adshield-v2.1.74.apk`，blob `cc0a82fa`）。
4. **GitHub 事件递归限制（本轮实测发现并记录）**：
   - `release-on-tag` 使用 Actions 自带 `GITHUB_TOKEN` 创建 Release 后，GitHub 规定 `GITHUB_TOKEN` 产生的事件不递归触发其他工作流（`workflow_dispatch` / `repository_dispatch` 除外）——因此 `update-manifest` 未被本次 `release.published` 自动触发（其最近一次运行仍为 2026-12-22 的 v2.1.49，Run `51051670482`）。
   - 影响评估：无。本次清单在发布前已按同一校验脚本对真实 APK 生成并提交到 main，且 raw 主源 / 部分 jsDelivr 域 / GitHub API 均已实测返回 2.1.74/100600；对已发布态复跑 `update_manifest.py` 为幂等 SKIP。
   - 后续可选改进（不阻塞本次发布）：在 `release-on-tag.yml` 增加 `actions: write` 权限并用 `gh workflow run update-manifest.yml -f tag=<tag>`（`workflow_dispatch` 不受递归限制），或在用户侧手动触发一次 `update-manifest` 工作流做二次确认。

---

## 六、下载链路验证

### 6.1 v2.1.74 全通道

| 通道 | 结果 | 校验 |
| --- | --- | --- |
| GitHub Release 资产 | ✅ 200 / 302 → release-assets | 完整下载 `5,384,384` bytes · SHA-256 `ac24a038…a59e4` == 本地 == 资产 digest |
| gh-proxy.com 镜像 | ✅ 200 | `Content-Length: 5384384` |
| gcore.jsdelivr.net @cdn | ✅ 200 | `Content-Length: 5384384` |
| testingcf.jsdelivr.net @cdn | ✅ 200 | `Content-Length: 5384384` |
| cdn.jsdelivr.net @cdn | ✅ 200 | `Content-Length: 5384384` |
| Gitee Release 附件 | ⚠️ 404（排尾） | 环境无 `GITEE_TOKEN` / `~/.gitee-token`，未推 Gitee 镜像；按通道治理规则 Gitee 两道排镜像链末尾，不占首道 |
| Gitee raw @cdn | ⚠️ 404（排尾） | 同上（Gitee 镜像仓未同步，如实记 BLOCKED） |

### 6.2 历史版本全量（80 个历史 Release + v2.1.74 = 81）

- 方法论：对全部 80 个历史 Release 的 APK 资产 URL 发 `HEAD -L` 并比对最终 `Content-Length` 与 Release API 记录的 `size`：
  - **77 个**：HTTP 200 且 `Content-Length == asset.size` ✅
  - **3 个**分块传输响应（无 Content-Length，v2.1.47 / v8.2.7 / v8.2.0）：改做完整 GET，实测大小与 SHA-256 均等于 Release API 资产 `digest` ✅：
    - `v2.1.47` 4,322,537 B · `f0c54eca…b387`
    - `v8.2.7` 3,612,855 B · `f6c48c9c…3283`
    - `v8.2.0` 3,598,247 B · `c4bff2ef…6aa0`
  - 合计 **80/80 历史 Release 下载链路可用**；加上 v2.1.74 为 **81/81**。
- 非 Release tag（共 26 个）：20 个 `*-build` 测试构建 tag、召回版本 tag（v2.1.3 / v2.1.43）、测试迭代 tag（v2.1.51 / v2.1.52）、救援 tag（v7.16.0 / v6.0.1）——按设计无 Release / 无资产，不提供下载链接；其中救援 tag 树内清单合法（见下）。

---

## 七、历史版本更新检测验证

### 7.1 版本码覆盖

- 解析全部 80 个历史 Release 正文 `versionCode:` 元数据行（12 个旧版正文无该行者以 tag 三位式公式补算，均 < 86400）：
  - 历史最大值 = **v2.1.49 → 98100**；v2.1.48 98000、v2.1.47 97900 … 全部 **小于** 最新清单 100600 ✅
  - 当前线上清单（raw 主源 / cdn.jsdelivr @main / GitHub API 实测）：`2.1.74 / 100600`。
- 因此从版本码口径，任意历史已发布版本（versionCode ≤ 98100）均可发现 2.1.74。

### 7.2 各代客户端决策逻辑实测（`node scripts/verify-update-sources.mjs`）

在 `--client-versionName 2.1.49 / 8.3.0 / 2.1.0 / 7.15.14` 四种客户端视角下运行，脚本输出一致：

| 历史客户端逻辑 | 结果 |
| --- | --- |
| v8.0.7（87100，首源成功即返回） | ✅ 命中 `2.1.74 / 100600 @ cdn.jsdelivr.net@main` → 发现更新 |
| v8.0.4 / v8.0.6（同族代表） | ✅ 命中 2.1.74 / 100600 → 发现更新 |
| v8.0.8（88000，首源成功即返回） | ✅ 命中 2.1.74 / 100600 → 发现更新 |
| v7.15.14（86400，多源合流取最大） | ✅ 最佳 2.1.74 / 100600 @ raw@main → 发现更新 |
| v8.0.9（多源合流 + @tag + API） | ✅ 最佳 2.1.74 / 100600 @ cdn.jsdelivr.net@main → 发现更新 |
| 现代 v2.x（v2.1.0–v2.1.49 同款多源合流 + 码优先） | ✅ 清单 100600 > 98100 → 发现更新 |

源新鲜度实测（2026-12-24 14:58–15:05 UTC）：
- `raw@main`（两处清单）→ 2.1.74 / 100600 ✅
- `cdn.jsdelivr.net@main` → 2.1.74 / 100600 ✅（已对 `@main/update/latest.json` 执行 purge，返回 `status: finished`，CF/FY 双 provider 生效）
- GitHub API `releases/latest` → 2.1.74 / 100600 ✅（其余时间受匿名 60 次/小时限流时客户端本就有多源兜底）
- `gcore.jsdelivr.net` / `fastly.jsdelivr.net` / `testingcf.jsdelivr.net` @main 在核验时尚有边缘节点返回 2.1.49/98100（13→12h 缓存窗尚未全量回源；多源合流取最大码，不影响发现；< 98100 的旧客户端命中 98100 也会先发现更新，刷新后即达 100600）；`kilo` 历史仓仍为 2.1.49/98100（v8.0.x 兜底源，非主源）。

### 7.3 救援 tag 与重启阶梯

- `v7.16.0` 与 `v6.0.1` 均指向 `v8.3.0` 提交 `93035721`；实测远端 raw 清单（两处路径）：
  - `v7.16.0/update/latest.json`、`v6.0.1/update/latest.json` = `8.3.0 / 89400 / v8.3.0 / adshield-v8.3.0.apk / 3622735` ✅
  - `v8.3.0` Release 资产链接已在历史 80 个全量验证中通过（HEAD 200 + 长度一致）✅
- `v8.3.0` 客户端内置版本码优先比较与重启阶梯（v2.1.0 候选），可沿 `v8.3.0 → 2.1.x → 2.1.74` 升级；`v2.1.0` 起客户端直接读 @main 清单 100600。

---

## 八、遗留项（如实记录）

| 项 | 状态 | 说明 / 解锁条件 |
| --- | --- | --- |
| Gitee 镜像 | ⚠️ BLOCKED（404，排尾） | 环境无 `GITEE_TOKEN` / `~/.gitee-token`；gh-proxy 与 jsDelivr @cdn 三线全部 200 且同字节，大陆下载主链路可用；补凭据后推送 Gitee Release + cdn 分支即可恢复首道 |
| `update-manifest` 自动重跑 | ⚠️ 未触发（设计限制） | `GITHUB_TOKEN` 创建的 Release 不递归触发工作流；清单已预置并经脚本实测（幂等 SKIP），不影响线上；后续可加 `workflow_dispatch` 触发或手动 dispatch 复核 |
| jsDelivr 个别边缘缓存 | ⚠️ 传播中 | gcore/fastly/testingcf 部分节点核验时仍为 2.1.49（12h 缓存窗）；raw 主源与 cdn 域已新鲜，多源合流不受阻 |
| 真机实测 | — | 本次任务范围外（构建 / 发布 / 链路核验均已完成），反馈面板等真机行为按测试分支记录由用户实测 |
| GitHub 匿名 API 限流 | ℹ️ 环境现象 | 多层核验期间匿名 60 次/小时配额一度耗尽，重试窗口恢复；属核验环境出口共享 IP 现象，非发布缺陷 |
