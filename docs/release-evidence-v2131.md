# v2.1.31 召回事故档案（永久记录 · release-evidence-v2131）

> **本文件为事故档案，永久保留。任何后续发布流程、会话、自动化改造必须先读本文件。**
> 事故日期：2026-12-10 · 召回执行：同日 · 重发版本：v2.1.32

## 一、事故现象（用户实锤）

- MIUI 包安装器截图：**安装失败(-7)** `INSTALL_FAILED_UPDATE_INCOMPATIBLE`
- 「失败原因：与已安装应用签名不同」「处理建议：卸载当前已安装版本，再重新安装」
- 版本显示 `2.1.30 -> 2.1.31-7b632e7`（版本号带 git 哈希后缀）

## 二、双重根因（apksigner 实证）

| 维度 | 历史版本（v2.1.28/v2.1.30） | v2.1.31（坏版） |
|---|---|---|
| 证书 DN | `CN=AdShield, OU=Personal, O=AdShield, C=CN` | `CN=Android Debug`（`C=US, O=Android`） |
| 证书 SHA-256 | `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` | `c2423bdf0f86ebf9b776442fb84c607de0b8fa564eea2f6ec3b514e464c1c9c9` |
| versionName | `2.1.30`（无后缀） | `2.1.31-7b632e7`（脏树后缀） |

1. **签名回退**：`skip-ad-v8/buildSrc/.../GkdSigning.kt` 的 `resolveSigningConfig` 在 `GKD_STORE_FILE` 构建属性缺失时**静默回退 `configs.getByName("debug")`**（`~/.android/debug.keystore`）。发布构建时未注入 `-PGKD_*` 四属性 → v2.1.31 以 debug 签名产出。
2. **版本后缀**：`Git.kt` 的 `versionNameSuffix` 仅在 `git describe --tags --exact-match` 命中 tag 时为 null。构建发生在「代码改完未提交/未打 tag」的脏树上 → `2.1.31-7b632e7`。

**这是 v8.1.8 同型事故第 2 次复发**（v8.1.8 修复仅靠发布流程人工注入属性，纪律未硬化）。

## 三、召回动作（2026-12-10 执行）

- GitHub Release `v2.1.31`（id 476408145）**已删除**（HTTP 204）；tag `v2.1.31` **已删除**（HTTP 204）
- 下载七通道：GitHub Release 主源即失效；gh-proxy/ghfast/gh.ddlc/jsDelivr @cdn/Gitee cdn raw 本轮**均未更新到 v2.1.31**（发布即召回，cdm 分支实测仍为 v2.1.30 `6920e73`）——坏 APK 实际分发窗口极小
- 仓库工作树：dist 删除 `adshield-v2.1.31.apk`、恢复 v2.1.30 发布树（dist/清单三处/README 回滚）
- extras 分支（replies 数据面）：35ae90b 保留有效（与 APK 无关，答复数据不回滚）

## 四、三层根治（v2.1.32 落地）

1. **构建期签名铁闸**（`skip-ad-v8/gkd-android/build.gradle.kts` afterEvaluate）：任何 release 变体构建，`gkd` 签名 `storeFile` 必须指向 `android-app/keystore/adshield.keystore`（官方证书 SHA-256 基线 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`），否则 GradleException 配置阶段失败。**不再存在任何静默回退路径。** debug buildType 不受影响（开发调试照常）。
2. **唯一发布构建入口**（`scripts/release-build.sh`）：四道闸缺一失败——
   - 闸1 干净树（`git status --porcelain` 为空）；
   - 闸2 HEAD 精确命中 tag（`git describe --tags --exact-match`——保证 `versionNameSuffix=null` 消后缀）；
   - 闸3 `-PGKD_*` 四属性注入（keystore/密码/alias 注入）；
   - 闸4 产物验证：`apksigner` 证书 SHA-256 == 官方基线 + `aapt dump badging` versionName 无 `-` 后缀且等于期望 + versionCode 严格大于 dist 历史。
3. **流程顺序铁律**（与历史 v2.1.30 配方一致，写入 CLAUDE.md）：
   feat 提交 → 发布树提交（README/清单/证据）→ **tag 打在发布树提交上** → `release-build.sh` 构建（HEAD=tag=干净树）→ 产物 cp 进 dist → 后续 chore 提交 → push main+tag → GitHub Release → cdn 孤儿分支 → extras（如本轮有新答复）。

## 五、发布操作人备忘（keystore 凭据）

- keystore：`android-app/keystore/adshield.keystore`（随 git 分发，不受 `skip-ad-v8/.gitignore` 管辖——完整克隆即在位）
- alias `adshield` · store/key 密码 `adshield2026`（与 v7 `android-app/README.md` 既有明文一致，keystore 面已收敛）
- 注入命令即 `scripts/release-build.sh` 内置，无需手敲。

## 六、影响面与用户指引

- 误装过 v2.1.31 的用户：v2.1.31 的 versionCode(96200) 高于 v2.1.30(96100)，**且签名不同无法被 v2.1.30 覆盖，也无法覆盖升级到 v2.1.32**——必须**先卸载 v2.1.31 再安装 v2.1.32**（卸载会丢失卫士内配置；本地订阅与快照数据亦清）。此指引已写入 v2.1.32 发布说明与回复。
- 未装过 v2.1.31 的用户：v2.1.32 正常覆盖安装。
