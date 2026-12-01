# v8.2.2 发布证据归档（顶部更新通知修复版）

> 发布日期：2026-12-01 · versionCode 89220 · 单缺陷修复版。
> 用户实锤：v8.2.1 顶部「发现新版本」横幅只剩 30px 半截条，文字/图标/按钮下半全部被裁（截图取证）。

## 1. 缺陷定位与复现

- **症状**：进入卫士发现新版本时，顶部横幅高度仅 30px，仅露出图标与标题上半截，「立即更新/查看详情」按钮不可见不可点。
- **复现**（agent-browser · 412×915 视口 · 仓库 www 资产直跑）：
  - 调 `showUpdateBanner(...)` 后实测：`inlineH:"0px"` · `offsetH:30` · `scrollH:139` · `clientH:28` · `clipped:true`。
  - 30px = height:0 + padding 14×2 + border 1×2——与截图半截条形态一致。
- **根因**：`showUpdateBanner` 时序缺陷——`wrap.appendChild(el)` 后在 `#upd-banner-wrap` 仍 `display:none` 时读 `el.offsetHeight` 恒得 0；随后高度动画 0→0 空转，`transitionend` 把 `height` 留在 `0px`，内容整体被 `overflow:hidden` 裁掉。
- **影响面**：v8.2.0 引入（d31f626），v8.2.1 原样继承（885192c 未触碰横幅代码，git diff 实证零相关改动）。所有旧版在「存在更新」时横幅均残废——横幅代码跑在**旧 App** 里，修复必须随新版 APK 下发。

## 2. 修复内容（skip-ad-v8/gkd-android/src/main/assets/www/app.js）

1. **时序纠正**：先 `wrap.style.display = ""` 再测量（h=真实高度 139px）；塌缩态 `void el.offsetHeight` 强制回流，保证 0→h 过渡真实发生。
2. **高度回交自适应加固**：`transitionend` 只认 `propertyName == "height"`（opacity/transform 的 transitionend 不再误触发）；`handBack` 幂等 + `isConnected` 防护 + 收起中不接手；640ms 超时兜底——reduced-motion、过渡被跳过/中断也绝不卡定高。
3. **收起移除 380→440ms**：覆盖 420ms 收起过渡全程，消除横幅移除瞬间 4px 残留跳变。

## 3. 浏览器实测矩阵（全部通过）

| 路径 | 结果 |
| --- | --- |
| 展开满高 | `inlineH:""` · `clientH=scrollH=139` · `clipped:false`（VLM 截图复核：图标/标题/胶囊/两行说明/双按钮/关闭键完整） |
| 点击 ✕ 关闭 | 横幅移除 · wrap 归隐 `display:none` · children=0 |
| 二次唤起 | 同样满高，无残留态 |
| 动画中点关闭 | 正常收起移除，无卡死 |
| 控制台 | 零错误零警告 |

## 4. 构建与签名

- 命令：`GKD_STORE_FILE=../../android-app/keystore/adshield.keystore … :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`（§5.1 铁律属性注入）
- 版本：versionName **8.2.2 无后缀**（tag 先行 exact-match：release 提交 fa6f941 上打 v8.2.2 后构建）· versionCode **89220**（§5.2 百位递增）
- 签名：v2 证书 SHA-256 **05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79**（apk_cert.py 实测 == 历史正式签名）
- 产物：3605603 字节 · SHA-256 **1bf666aa848942435d33aaa51469db0f5ece604442bd5806aa243c4435c0b068**

## 5. 测试基线

- jvmTest（:gkd-app）：network/input/record 批 + subscription/upload 批全绿（零新增失败）
- `python3 scripts/test_update_manifest.py`：夹具换防 v8.2.2 后 52/52
- `bash scripts/check-appjs.sh`：11 符号在场 ✓
- `python3 scripts/check-version-record.py --expect-version 8.2.2`：三方一致（build.gradle.kts / app.js / manifest）✓
- `bash scripts/secret-scan.sh`：零泄漏 ✓

## 6. 发布形态（为何不覆盖 v8.2.1）

用户原始诉求为「修复后覆盖 v8.2.1」。按 §5.5 分发一致性铁律改为抬码 v8.2.2 发布，三理由：
1. **jsDelivr 同名缓存锁定**（v8.1.8/8.1.9 事故实锤，purge 无效）——覆盖后部分镜像用户仍拿到坏包，必复现「重新下载还是这个问题」；
2. **已装 v8.2.1 用户同码（89210）收不到更新**——「已是最新」判定终身携带坏横幅代码；
3. **横幅代码跑在旧 App 内**——修复只能随「新版本」身份下发触达。

新文件名 = 全网全新缓存键，天然免疫全部缓存层。v8.2.0/v8.2.1 用户经版本页检查更新或横幅（按钮虽被裁，版本页可达）升级。

## 7. 通道清单（六通道核验）

| 通道 | URL | 核验 |
| --- | --- | --- |
| GitHub Release 主源 | releases/download/v8.2.2/adshield-v8.2.2.apk | ✓ SHA 一致（3605603 字节） |
| ghfast.top 镜像 | ghfast.top/https://github.com/…v8.2.2… | ✓ SHA 一致 |
| gh-proxy 镜像 | gh-proxy.com/https://github.com/…v8.2.2… | ✓ SHA 一致 |
| gcore jsDelivr @tag APK | gcore.jsdelivr.net/gh/…@v8.2.2/android-app/dist/… | ✓ SHA 一致 |
| cdn jsDelivr @tag APK | cdn.jsdelivr.net/gh/…@v8.2.2/android-app/dist/… | ✓ SHA 一致（首轮脚本误报，独立复验通过） |
| 清单链 | update/latest.json（主仓 + skip-ad-v8 双处） | ✓ test_update_manifest 52/52 |

**@tag manifest 陈旧窗口（tag 移动副作用，v8.2.1 同款历史）**：发布时序为 tag 先推 @release 提交（构建需 exact-match）→ dist 提交后 delete+re-push tag @最终提交。窗口期（本次 ~6 分钟）内工作流回源 `@v8.2.2/update/latest.json` 命中 release 提交 tree（manifest=8.2.1）→ jsDelivr 双域文件缓存锁定陈旧清单；purge 回执 success 但边缘回放（v8.1.9 同款行为）。**影响面可控**（客户端快路径语义为 versionCode>当前 才返回，非「命中即返回」）：
- v8.2.1 用户：@tag 陈旧 8.2.1（89210 不> 89210，不返回）→ main 链 raw 源（立即新鲜 8.2.2）→ 正常拿到 v8.2.2 ✓；raw 不可达时 API 链兜底（releases/latest = v8.2.2 实测）✓
- v8.2.0 用户：@tag candidateTags 命中 @v8.2.1 → 引导升 8.2.1（相邻步长设计内行为）→ 升级后走上一条路径拿 8.2.2 ✓
- 自愈：jsDelivr 文件缓存 12h TTL 后 @v8.2.2 全新鲜，快路径恢复
- **教训固化**：构建用本地 tag（不 push）；dist 提交完成后重打 tag 至最终提交**一次性 push**——工作流回源窗口命中的即含正确 manifest 的 tree，杜绝同类陈旧窗口。v8.2.1 tag 同样指向 dist 提交（历史同款时序，当时未被察觉）。

## 8. dist 纪律

- 新增 `android-app/dist/adshield-v8.2.2.apk`；移除 `adshield-v8.1.8.apk`（近 3 版外最旧非基线）。
- 归档后 8 个 APK：测试基线 7.15.14 / 8.0.7 / 8.0.8 / 8.0.9 + 近版 8.1.9 / 8.2.0 / 8.2.1 / 8.2.2（§5.5.6 八个上限）。

## 9. 时间戳核验

- Release publishedAt：2026-12-01T12:41:18Z
- latest.json publishedAt / manifestUpdatedAt：2026-12-01T12:41:18Z（同源）
- CHANGELOG 日期 / app.js CURRENT_RELEASE.date：2026-12-01
- 四处对应同一版本同一天 ✓
