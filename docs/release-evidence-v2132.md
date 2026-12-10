# v2.1.32 发布证据归档（release-evidence-v2132）

- 发布时间：2026-12-10 09:40 UTC
- 版本：2.1.32 · versionCode 96300 · tag `v2.1.32`（落点 7a0968a，HEAD=tag=干净树）
- APK：`adshield-v2.1.32.apk` · 3761816 bytes
- SHA-256：`87946fcb695a0b3b79610e1b8a301b37acff6a3c1302ffd1c714315cfb91ef0d`
- **证书（apksigner 独立复核）**：`CN=AdShield, OU=Personal, O=AdShield, C=CN` · SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（== v2.1.28/v2.1.30 官方证书，覆盖安装链恢复）

## 一、本轮任务（用户指令）

「修复此问题，召回 31 版本，永久记录此问题，不要再出现」——v2.1.31 签名事故（MIUI 安装器实锤：安装失败(-7) 与已安装应用签名不同，版本号 `2.1.31-7b632e7` 带脏树后缀）。

## 二、四闸发布构建实证（scripts/release-build.sh）

| 闸 | 内容 | 结果 |
|---|---|---|
| 1 | 干净树（git status --porcelain 空） | ✓ |
| 2 | HEAD 精确命中 tag v2.1.32（versionNameSuffix=null 消后缀） | ✓ |
| 3 | GKD_* 四属性注入（android-app/keystore/adshield.keystore） | ✓ |
| 4a | versionName=`2.1.32`（无 -hash 后缀） | ✓ |
| 4b | 证书 SHA-256 == 官方基线 05ada6e3...（非 debug c2423bdf...） | ✓ |
| 4c | versionCode 96300 > dist 历史最大 96100 | ✓ |

构建：BUILD SUCCESSFUL 6m39s（daemon -Xmx1300m in-process Kotlin · 4GB 沙箱配方；1500m 实测 OOM 已在脚本内调优）。脚本路径 bug 修复：OUT 一律锚定仓库根。

## 三、召回核验（v2.1.31）

- GitHub Release id 476408145 已删（204）；tag v2.1.31 已删（204）
- cdn 分支保持 v2.1.30（6920e73）未污染——坏 APK 实际分发窗口极小
- 仓库工作树已回滚至 v2.1.30 发布树再叠加 v2.1.32
- 事故档案：docs/release-evidence-v2131.md（永久记录，含 v8.1.8 复发链）

## 四、发布通道

| 通道 | 结果 |
|---|---|
| GitHub Release（主源） | ✓ v2.1.32 + APK digest 一致 |
| Gitee cdn raw | ✓ 孤儿分支携 v2.1.32（清 2.1.27 保 pack ≤4MB） |
| gh-proxy / ghfast / gh.ddlc | ✓ 清单镜像表 |
| jsDelivr @cdn 三线 | ✓ |
| extras（replies） | 35ae90b 沿用（本轮无新答复轮——上轮已同步 81 设备） |

## 五、版本一致性

- check-version-record.py：构建 2.1.32/96300 == 页面记录 == appVer/appCode 回落；清单三处 v2.1.32（发布完成态）
- check-appjs.sh：14 项符号在场零违规
