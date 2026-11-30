# v8.1.9 发布证据归档（2026-11-30）

## 事故背景（用户实锤「我现在重新下载更新还是这个问题」）

v8.1.8 首发 APK 为 debug 签名（f475f9f0…），虽经 e902521 以官方签名（05ada6e3…）同名重建替换，
**用户重新下载仍安装失败 -7**。取证（2026-11-30 10:37-11:25 UTC）：

| 通道 | 实测 SHA | 签名 | versionName | 判定 |
| --- | --- | --- | --- | --- |
| GitHub Release v8.1.8 asset | f94190c4… | 05ada6e3 官方 | 8.1.9 无后缀 → 8.1.8 | 正确 |
| ghfast.top / gh-proxy.com | f94190c4… | 同上 | — | 正确 |
| gcore/cdn/testingcf `@main` APK | 815baa10… | **f475f9f0 debug 错签** | **8.1.8-4dc70c6** | **缓存污染** |
| `@main` latest.json（cdn 域） | — | — | 09:45 首发清单（SHA=815baa10） | **毒清单锁定** |
| `@main` latest.json（gcore 域） | — | — | 11-29 13:03 清单（>31h 未刷新） | 解析层缓存 |
| purge.jsdelivr.net（latest.json ×2 轮） | — | — | 第 1 轮后三域原样回放 | **purge 无效实证** |

事故链：`@main` 解析层缓存（分支引用→commit）把「首发毒清单 + 错签字节」同代锁定回放——
客户端快路径（89000 > 88900 即返回）采纳毒清单，SHA 与同代缓存自洽（**完整性闸对同代缓存天然失效**），
@tag/API 链永不探测，用户反复重下反复 -7。testingcf 对新路径返回 "Package size exceeded 50MB"
（git pack 49.66MiB 贴线）。

## 修复（v8.1.9 · versionCode 89100）

1. **`UpdateResolution.resolveLatest` 探测序 @tag → @main → API**：「发现更新」结论必出自
   不可变键（tag 固定 commit 零分支缓存），@main 缓存再脏也无法伪造/掩盖更新。
2. **镜像 @tag 锁定**：latest.json `apkMirrors` → `@v8.1.9` URL（gcore/cdn）+ ghfast/gh-proxy；
   弃 @main 形式与 testingcf/fastly。
3. 测试：`tagFirstChainImmuneToPoisonedMainCache`（事故复现）；`earlyExit` 断言随前置更新；
   `downloadFirstAvailableFallsBackToMirror` 对齐 v8.1.7 日志脱敏（消灭预存基线失败）。network 66 项全绿。
4. dist 瘦身 71→8 APK（71MB→21MB）。
5. CLAUDE.md §5.5 分发一致性铁律六条（禁同名替换 / 镜像 @tag / @tag 前置 / 步长连续 / 六通道抽检 / 50MB 红线）。

## 发布链证据

- 提交链：`4f9e14d`（fix：@tag 前置 + 测试 + 瘦身 + CLAUDE.md）→ `e76b91a`（release(v8): 8.1.9）→
  `cff5d1b`（dist + manifest + README/CHANGELOG）
- tag `v8.1.9` → `cff5d1b`（tag 树自含清单 + APK：`git show v8.1.9:update/latest.json` = 8.1.9/89100/13cdb37a；
  tag 树 APK SHA = 13cdb37a ✓）
- APK：versionName **8.1.9 无后缀** · versionCode 89100 · 官方签名 **05ada6e3…6f79** ·
  SHA-256 `13cdb37adb1b498163322aedefb8a7d96dc0c4ca685820e0a1ce5699c2009ee4` · 3593683 字节
- 本地预检（推送前全过）：update_manifest.py EXIT=0（签名闸 ✓ 抬码 81900→89100 ✓）·
  check-version-record.py 发布完成态 ✓ · test_update_manifest.py 52 项 OK · secret-scan ✓ ·
  check-appjs.sh 11 符号 ✓
- Release：#463269375（published 2026-11-30T11:21:23Z · draft:false · asset digest
  sha256:13cdb37a… 与本地一致）
- **发布后六通道抽检（全绿）**：

| 通道 | 实测 |
| --- | --- |
| 主源 Release asset | 3593683 字节 · sha256:13cdb37a ✓ |
| gcore `@v8.1.9` APK | 13cdb37a ✓ · 签名 05ada6e3 ✓ |
| cdn `@v8.1.9` APK | 13cdb37a ✓ |
| ghfast.top | 13cdb37a ✓ |
| gh-proxy.com | 13cdb37a ✓ |
| `@v8.1.9` latest.json（gcore/cdn） | 8.1.9/89100/13cdb37a + 4 镜像 ✓ |

- @main 清单 purge（发布后第 2 轮）：**cdn 已刷为 8.1.9**（第一清单源恢复——存量 8.1.7 用户
  app 内检查更新即可拿到新清单 + @tag 镜像正确字节，覆盖安装恢复）；gcore 仍 8.1.3 旧缓存
  （快路径 cdn 先行命中，无害）；testingcf 8.1.6（已剔除镜像，无害）。

## 存量用户恢复路径

- 8.1.7 用户（本次事故主体）：app 内检查更新 → cdn 新清单（8.1.9）→ `@v8.1.9` 镜像 → 官方签名覆盖安装 ✓
- 任何版本用户：浏览器直链 ghfast/gh-proxy/`@v8.1.9` 任一（见 README 下载区）手动覆盖安装 ✓
- 确认无用户装上错签 8.1.8（debug 签名与全部官方版本互斥，官方渠道用户安装必失败 -7 而保持原版本）

## 教训（已入 CLAUDE.md §5.5 永久铁律）

1. 已发布字节绝不同名替换——错则抬码发新版（新文件名 = 全网全新缓存键）
2. 完整性闸防不了「清单与字节同为陈旧」的同代缓存锁定——分发键必须不可变（@tag）
3. jsDelivr @main 解析层缓存 purge 无效（success ≠ 生效），不得作为「发布后可修正」的分发键
