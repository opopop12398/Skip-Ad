# v8.1.8 发布证据与错签事故归档（2026-11-30）

> 用户手机实锤（截图两份）：①update-manifest 工作流五连红；②更新弹窗「版本：8.1.7 -> 8.1.8-4dc70c6」+ 安装失败(-7)「与已安装应用签名不同」。用户指令：赶快优化 + 版本记录与推送版本一致 + 永久记录。

## 一、事故全链复盘（五次工作流失败 = 五道闸依次拦截错误构建输入）

| # | run | 触发 | 拦截闸 | 根因 |
|---|---|---|---|---|
| 1 | 46393472132 | release | 同名同码闸：APK versionName `8.1.8-4dc70c6` != tag `8.1.8` | 构建时未打 tag（git 后缀） |
| 2 | 46395214958 | dispatch | 解析 Release 失败 | 删 tag 后 Release 自动变 draft（GitHub 行为） |
| 3 | 46395667447 | release | 元数据行闸：正文无 `versionCode:` 行 | 正文只写了「versionCode 89000」无冒号 |
| 4 | 46396086490 | dispatch | 元数据行闸：`- versionCode: 89000` 带列表前缀 | 解析器要求 strip 后行首 startswith |
| 5 | 46396629117 | dispatch | **签名闸**：v2 证书 `f475f9f0…` != 期望 `05ada6e3…` | **构建未注入 GKD_* 属性 → GkdSigning 回退 debug 签名** |

**根因归纳**：APK 构建流程错误（未注入签名属性 + 构建时序颠倒），工作流各闸全部正确工作并依次拦截；但错签 APK 在闸门拦截期间已通过手动推送的清单暴露给用户（09:20–10:15 窗口内检查更新的用户可能拿到错签包，安装被 Android 系统拒绝，无任何用户被升级到坏包——签名不匹配本身就是系统级防线）。

## 二、修复过程

1. **定位**：`GkdSigning.resolveSigningConfig` 在 `GKD_STORE_FILE` 缺失时静默回退 `configs.getByName("debug")`；正确凭据在 v7 `android-app/build.sh`（keystore `android-app/keystore/adshield.keystore` · alias `adshield` · 密码 `adshield2026`）。
2. **重建**：tag 打在构建提交上（消后缀）+ GKD_* 四属性注入 → `versionName=8.1.8` 无后缀 · `versionCode=89000` · 证书 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（== v8.1.7 官方证书）· sha256 `f94190c44fdf1030604048edf8a31e5b43fd32318d7f27c30bba35e019f07246` · 3,593,691 字节。
3. **本地预检**（新增强制步骤）：`update_manifest.py --release-json /tmp/rel.json --apk dist/adshield-v8.1.8.apk` → 签名闸 ✓ 抬码 ✓ SHA/大小 ✓ → exit 3 幂等态（工作流同款校验本地全绿后才推送）。
4. **发布链**：e902521 提交 → tag 移至该提交 → main 推送 → 远端 tag 删+推（Release 转 draft）→ 删错签资产 + 传官方签资产（digest 三处一致）→ PATCH draft:false 重发布 → release 事件触发工作流。
5. **工作流转绿**：run 46398529806 `success`——签名闸/同名同码/元数据行/SHA/大小全过，清单由工作流提交至 main。

## 三、线上终验

| 检查面 | 结果 |
|---|---|
| releases/latest API | v8.1.8 · 资产 `adshield-v8.1.8.apk` 3,593,691B · digest `sha256:f94190c4…` ✓ |
| raw 主源清单 | 8.1.8 / 89000 / f94190c4 ✓ |
| ghfast.top / gh-proxy.com（Release 代理） | 3,593,691B == 新 APK ✓ |
| jsDelivr 四接入点（@main） | 清单+APK 解析层缓存陈旧（分支引用 12h TTL，purge 只清文件层）；客户端 SHA-256 完整性闸拒绝陈旧字节自动换道，12h 内自然愈合（CLAUDE.md §5.4） |
| kilo 仓清单 | 已同步官方签名版（commit ac3ddfb）✓ |
| 版本七链一致性 | APK 8.1.8/89000 = tag = 双清单 = Release 正文（versionCode: 89000 行首）= app.js CURRENT_RELEASE = check-version-record ✓ |

## 四、永久规则固化（CLAUDE.md §五，用户指令）

- **§5.1 签名铁律**：构建必须注入 GKD_* 属性（命令原文入库）；上传前 `apk_cert.py` 验签必须等于 `05ada6e3…86f79`；验签不过禁止上传任何发布面。
- **§5.2 版本一致性七链**：APK versionName（无后缀，构建前打 tag）/ versionCode / tag / 双清单 / Release 正文行首 `versionCode: N` / app.js / 用户可见版本——七处一一对齐；tag 移动 → Release 变 draft 的副作用备忘。
- **§5.3 发布前本地预检（强制零例外）**：`update_manifest.py` 本地全闸预跑（exit 0/3 = 过），不过禁止推送。本次五连红全部可被此预检提前拦截。
- **§5.4 jsDelivr @main 缓存局限**与三重防护（主源恒新 + 代理恒新 + 客户端完整性闸）。

## 五、残余影响与自愈路径

- 09:20–10:15 窗口内检查过更新的用户：拿到错签包 → 安装被系统拒绝（-7）→ **再次检查更新即获得官方签名包**（清单与 Release 资产现已正确）；v8.1.8 客户端自带 SHA-256 闸不会装陈旧镜像字节。
- jsDelivr @main 镜像 12h 内自愈；期间 ghfast/gh-proxy/主源三通道全量供应。
